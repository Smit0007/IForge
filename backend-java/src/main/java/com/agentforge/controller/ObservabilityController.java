package com.agentforge.controller;

import com.agentforge.config.AiServiceProperties;
import com.agentforge.dto.ObservabilityDtos.KafkaTopicMetrics;
import com.agentforge.dto.ObservabilityDtos.ObservabilitySummaryResponse;
import com.agentforge.dto.ObservabilityDtos.SecurityPosture;
import com.agentforge.dto.ObservabilityDtos.ServiceHealthEntry;
import com.agentforge.security.RateLimitFilter;
import com.agentforge.service.EventPublisher;
import java.lang.management.ManagementFactory;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/observability")
public class ObservabilityController {

    private final RateLimitFilter rateLimitFilter;
    private final EventPublisher eventPublisher;
    private final AiServiceProperties aiServiceProperties;
    private final ObjectProvider<DataSource> dataSourceProvider;
    private final HttpClient healthHttpClient;

    public ObservabilityController(
            RateLimitFilter rateLimitFilter,
            EventPublisher eventPublisher,
            AiServiceProperties aiServiceProperties,
            ObjectProvider<DataSource> dataSourceProvider
    ) {
        this.rateLimitFilter = rateLimitFilter;
        this.eventPublisher = eventPublisher;
        this.aiServiceProperties = aiServiceProperties;
        this.dataSourceProvider = dataSourceProvider;
        this.healthHttpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(750))
                .build();
    }

    @GetMapping("/summary")
    public ResponseEntity<ObservabilitySummaryResponse> summary() {
        long uptimeSeconds = Math.max(0L, ManagementFactory.getRuntimeMXBean().getUptime() / 1_000L);
        double p95LatencyMs = rateLimitFilter.getP95LatencyMs();

        List<ServiceHealthEntry> services = List.of(
                new ServiceHealthEntry("backend-java", "UP", p95LatencyMs, "Spring Boot 3 control plane"),
                checkAiServiceHealth(),
                checkPostgresHealth(),
                checkKafkaHealth()
        );

        String overallStatus = services.stream().anyMatch(entry -> "DOWN".equals(entry.status()))
                ? "DEGRADED"
                : services.stream().anyMatch(entry -> "DEGRADED".equals(entry.status()))
                ? "DEGRADED"
                : "UP";

        Map<String, Long> publishedCounts = eventPublisher.getPublishedCounts();
        Map<String, Long> failedCounts = eventPublisher.getFailedCounts();
        String topicStatus = eventPublisher.isKafkaConnected() ? "CONNECTED" : "IN_MEMORY";

        List<KafkaTopicMetrics> kafkaTopics = new ArrayList<>();
        publishedCounts.forEach((topic, count) -> kafkaTopics.add(
                new KafkaTopicMetrics(topic, count, failedCounts.getOrDefault(topic, 0L), topicStatus)
        ));

        SecurityPosture posture = new SecurityPosture(
                true,
                rateLimitFilter.isEnabled(),
                true,
                true,
                true,
                rateLimitFilter.getRequestsPerMinute(),
                rateLimitFilter.getBurstCapacity()
        );

        ObservabilitySummaryResponse response = new ObservabilitySummaryResponse(
                "backend-java",
                overallStatus,
                uptimeSeconds,
                rateLimitFilter.getTotalRequests(),
                rateLimitFilter.getErrorCount(),
                rateLimitFilter.getErrorRate(),
                p95LatencyMs,
                rateLimitFilter.getRejectedCount(),
                eventPublisher.isKafkaConnected(),
                eventPublisher.getBrokerStatus(),
                services,
                kafkaTopics,
                posture,
                Instant.now()
        );
        return ResponseEntity.ok(response);
    }

    private ServiceHealthEntry checkAiServiceHealth() {
        String rawBase = aiServiceProperties.baseUrl() == null ? "http://localhost:8000" : aiServiceProperties.baseUrl().trim();
        String base = rawBase.endsWith("/") ? rawBase.substring(0, rawBase.length() - 1) : rawBase;
        long start = System.nanoTime();
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(base + "/health"))
                    .timeout(Duration.ofMillis(750))
                    .GET()
                    .build();
            HttpResponse<Void> res = healthHttpClient.send(req, HttpResponse.BodyHandlers.discarding());
            double latencyMs = elapsedMs(start);
            if (res.statusCode() >= 200 && res.statusCode() < 300) {
                return new ServiceHealthEntry("ai-service-python", "UP", latencyMs, "FastAPI LangGraph engine");
            }
            return new ServiceHealthEntry(
                    "ai-service-python",
                    "DEGRADED",
                    latencyMs,
                    "Health endpoint returned HTTP " + res.statusCode()
            );
        } catch (Exception ex) {
            return new ServiceHealthEntry(
                    "ai-service-python",
                    "DEGRADED",
                    elapsedMs(start),
                    "Unreachable (" + base + ")"
            );
        }
    }

    private ServiceHealthEntry checkPostgresHealth() {
        DataSource dataSource = dataSourceProvider.getIfAvailable();
        if (dataSource == null) {
            return new ServiceHealthEntry("postgres", "DEGRADED", 0.0, "DataSource unavailable");
        }
        long start = System.nanoTime();
        try (Connection connection = dataSource.getConnection()) {
            boolean valid = connection.isValid(1);
            double latencyMs = elapsedMs(start);
            return valid
                    ? new ServiceHealthEntry("postgres", "UP", latencyMs, "PostgreSQL + pgvector")
                    : new ServiceHealthEntry("postgres", "DOWN", latencyMs, "Connection validation failed");
        } catch (Exception ex) {
            return new ServiceHealthEntry("postgres", "DOWN", elapsedMs(start), "Connection error");
        }
    }

    private ServiceHealthEntry checkKafkaHealth() {
        boolean connected = eventPublisher.isKafkaConnected();
        return new ServiceHealthEntry(
                "kafka",
                connected ? "UP" : "DEGRADED",
                0.0,
                connected
                        ? "Broker configured (" + eventPublisher.getBootstrapServers() + ")"
                        : "In-memory structured-log fallback active"
        );
    }

    private static double elapsedMs(long startNanos) {
        return Math.round(((System.nanoTime() - startNanos) / 1_000_000.0) * 100.0) / 100.0;
    }
}
