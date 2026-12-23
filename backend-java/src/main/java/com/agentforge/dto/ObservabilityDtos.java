package com.agentforge.dto;

import java.time.Instant;
import java.util.List;

public final class ObservabilityDtos {

    private ObservabilityDtos() {
    }

    public record ServiceHealthEntry(
            String service,
            String status,
            double latencyMs,
            String details
    ) {
    }

    public record KafkaTopicMetrics(
            String topic,
            long publishedCount,
            long failedCount,
            String status
    ) {
    }

    public record SecurityPosture(
            boolean jwtStatelessAuth,
            boolean rateLimitingEnabled,
            boolean securityHeadersEnabled,
            boolean projectScopedFileAccess,
            boolean zeroRedisCache,
            int rateLimitRequestsPerMinute,
            int rateLimitBurstCapacity
    ) {
    }

    public record ObservabilitySummaryResponse(
            String service,
            String status,
            long uptimeSeconds,
            long totalRequests,
            long errorCount,
            double errorRate,
            double p95LatencyMs,
            long rateLimitBlocks,
            boolean kafkaConnected,
            String kafkaBrokerStatus,
            List<ServiceHealthEntry> services,
            List<KafkaTopicMetrics> kafkaTopics,
            SecurityPosture securityPosture,
            Instant generatedAt
    ) {
    }
}
