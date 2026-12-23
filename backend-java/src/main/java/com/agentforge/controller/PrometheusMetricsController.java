package com.agentforge.controller;

import com.agentforge.security.RateLimitFilter;
import com.agentforge.service.EventPublisher;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lightweight Prometheus text exposition endpoint compatible with offline Maven builds
 * (no extra micrometer-registry-prometheus dependency required).
 */
@RestController
public class PrometheusMetricsController {

    private static final String PROMETHEUS_CONTENT_TYPE = "text/plain; version=0.0.4; charset=utf-8";

    private final RateLimitFilter rateLimitFilter;
    private final EventPublisher eventPublisher;

    public PrometheusMetricsController(RateLimitFilter rateLimitFilter, EventPublisher eventPublisher) {
        this.rateLimitFilter = rateLimitFilter;
        this.eventPublisher = eventPublisher;
    }

    @GetMapping(value = "/actuator/prometheus", produces = PROMETHEUS_CONTENT_TYPE)
    public String scrapeMetrics() {
        StringBuilder sb = new StringBuilder(512);

        appendMetric(sb, "agentforge_http_requests_total", "counter",
                "Total HTTP requests observed by AgentForge control plane.",
                rateLimitFilter.getTotalRequests());
        appendMetric(sb, "agentforge_http_errors_total", "counter",
                "Total HTTP 4xx/5xx responses observed by AgentForge control plane.",
                rateLimitFilter.getErrorCount());
        appendMetric(sb, "agentforge_rate_limit_rejected_total", "counter",
                "Total HTTP requests rejected with 429 Too Many Requests.",
                rateLimitFilter.getRejectedCount());
        appendMetric(sb, "agentforge_http_p95_latency_ms", "gauge",
                "Rolling p95 HTTP request latency in milliseconds.",
                rateLimitFilter.getP95LatencyMs());

        Map<String, Long> publishedCounts = eventPublisher.getPublishedCounts();
        sb.append("# HELP agentforge_kafka_events_published_total Total events published per Kafka topic.\n");
        sb.append("# TYPE agentforge_kafka_events_published_total counter\n");
        if (publishedCounts != null && !publishedCounts.isEmpty()) {
            publishedCounts.forEach((topic, count) -> sb
                    .append("agentforge_kafka_events_published_total{topic=\"")
                    .append(escapeLabel(topic))
                    .append("\"} ")
                    .append(count)
                    .append('\n'));
        }

        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        MemoryUsage nonHeap = ManagementFactory.getMemoryMXBean().getNonHeapMemoryUsage();
        sb.append("# HELP jvm_memory_used_bytes The amount of used JVM memory in bytes.\n");
        sb.append("# TYPE jvm_memory_used_bytes gauge\n");
        sb.append("jvm_memory_used_bytes{area=\"heap\"} ").append(Math.max(0L, heap.getUsed())).append('\n');
        sb.append("jvm_memory_used_bytes{area=\"nonheap\"} ").append(Math.max(0L, nonHeap.getUsed())).append('\n');

        return sb.toString();
    }

    private static void appendMetric(StringBuilder sb, String name, String type, String help, Number value) {
        sb.append("# HELP ").append(name).append(' ').append(help).append('\n');
        sb.append("# TYPE ").append(name).append(' ').append(type).append('\n');
        sb.append(name).append(' ').append(value).append('\n');
    }

    private static String escapeLabel(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }
}
