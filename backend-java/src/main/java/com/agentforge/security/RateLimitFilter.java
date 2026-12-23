package com.agentforge.security;

import com.agentforge.config.RateLimitProperties;
import com.agentforge.exception.ErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Per-client-IP token-bucket rate limiter and lightweight request telemetry collector.
 * Exempts actuator and CORS preflight requests.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final int LATENCY_SAMPLE_SIZE = 512;
    private static final double MILLIS_PER_SECOND = 1_000.0;

    private final RateLimitProperties properties;
    private final ObjectMapper objectMapper;
    private final ConcurrentHashMap<String, TokenBucket> buckets = new ConcurrentHashMap<>();

    private final AtomicLong totalRequests = new AtomicLong(0);
    private final AtomicLong errorCount = new AtomicLong(0);
    private final AtomicLong rejectedCount = new AtomicLong(0);
    private final long[] latencySamples = new long[LATENCY_SAMPLE_SIZE];
    private final AtomicInteger latencyIndex = new AtomicInteger(0);
    private final AtomicInteger latencyCount = new AtomicInteger(0);

    public RateLimitFilter(RateLimitProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path != null && path.startsWith("/actuator/")) {
            return true;
        }
        return HttpMethod.OPTIONS.matches(request.getMethod());
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        long startNanos = System.nanoTime();
        totalRequests.incrementAndGet();

        if (properties.enabled()) {
            String clientIp = resolveClientIp(request);
            TokenBucket bucket = buckets.computeIfAbsent(
                    clientIp,
                    ignored -> new TokenBucket(properties.burstCapacity(), properties.requestsPerMinute())
            );
            long retryAfterSeconds = bucket.tryConsume();
            if (retryAfterSeconds > 0) {
                rejectedCount.incrementAndGet();
                errorCount.incrementAndGet();
                response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
                response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                objectMapper.writeValue(
                        response.getOutputStream(),
                        ErrorResponse.of(
                                HttpStatus.TOO_MANY_REQUESTS.value(),
                                "RATE_LIMIT_EXCEEDED",
                                "Rate limit exceeded. Please retry after " + retryAfterSeconds + " seconds.",
                                request.getRequestURI()
                        )
                );
                recordLatency(startNanos);
                return;
            }
        }

        try {
            filterChain.doFilter(request, response);
        } finally {
            if (response.getStatus() >= 400) {
                errorCount.incrementAndGet();
            }
            recordLatency(startNanos);
        }
    }

    private String resolveClientIp(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        if (StringUtils.hasText(remote) && isTrustedProxy(remote)) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (StringUtils.hasText(forwarded)) {
                int comma = forwarded.indexOf(',');
                String first = comma > 0 ? forwarded.substring(0, comma) : forwarded;
                if (StringUtils.hasText(first)) {
                    return first.trim();
                }
            }
        }
        return StringUtils.hasText(remote) ? remote : "unknown";
    }

    private boolean isTrustedProxy(String remoteAddr) {
        if (properties.trustedProxies() == null || properties.trustedProxies().isEmpty()) {
            return false;
        }
        return properties.trustedProxies().contains(remoteAddr.trim());
    }

    private void recordLatency(long startNanos) {
        long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
        int idx = Math.floorMod(latencyIndex.getAndIncrement(), LATENCY_SAMPLE_SIZE);
        latencySamples[idx] = elapsedMs;
        latencyCount.updateAndGet(current -> Math.min(LATENCY_SAMPLE_SIZE, current + 1));
    }

    public boolean isEnabled() {
        return properties.enabled();
    }

    public int getRequestsPerMinute() {
        return properties.requestsPerMinute();
    }

    public int getBurstCapacity() {
        return properties.burstCapacity();
    }

    public long getTotalRequests() {
        return totalRequests.get();
    }

    public long getErrorCount() {
        return errorCount.get();
    }

    public long getRejectedCount() {
        return rejectedCount.get();
    }

    public double getErrorRate() {
        long total = totalRequests.get();
        if (total == 0) {
            return 0.0;
        }
        double rate = (double) errorCount.get() / (double) total;
        return Math.round(rate * 10_000.0) / 10_000.0;
    }

    public double getP95LatencyMs() {
        int count = latencyCount.get();
        if (count == 0) {
            return 0.0;
        }
        long[] copy = new long[count];
        System.arraycopy(latencySamples, 0, copy, 0, count);
        Arrays.sort(copy);
        int rank = (int) Math.ceil(0.95 * count) - 1;
        int clamped = Math.max(0, Math.min(count - 1, rank));
        return copy[clamped];
    }

    private static final class TokenBucket {
        private final double capacity;
        private final double refillTokensPerSecond;
        private double tokens;
        private long lastRefillMillis;

        private TokenBucket(int burstCapacity, int requestsPerMinute) {
            this.capacity = Math.max(1, burstCapacity);
            this.refillTokensPerSecond = Math.max(1.0, requestsPerMinute / 60.0);
            this.tokens = this.capacity;
            this.lastRefillMillis = System.currentTimeMillis();
        }

        private synchronized long tryConsume() {
            long now = System.currentTimeMillis();
            double elapsedSeconds = Math.max(0.0, (now - lastRefillMillis) / MILLIS_PER_SECOND);
            if (elapsedSeconds > 0) {
                tokens = Math.min(capacity, tokens + elapsedSeconds * refillTokensPerSecond);
                lastRefillMillis = now;
            }
            if (tokens >= 1.0) {
                tokens -= 1.0;
                return 0L;
            }
            double deficit = 1.0 - tokens;
            return Math.max(1L, (long) Math.ceil(deficit / refillTokensPerSecond));
        }
    }
}
