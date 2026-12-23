package com.agentforge.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class CacheDtos {

    private CacheDtos() {
    }

    public record CacheTierStats(
            String tier,
            long hits,
            long misses,
            double hitRate,
            long tokensSaved,
            double costSavedUsd,
            double avgLatencyMs,
            long entryCount
    ) {
    }

    public record CacheAnalyticsResponse(
            UUID projectId,
            long totalRequests,
            long totalHits,
            long totalMisses,
            double overallHitRate,
            long totalTokensSaved,
            double totalCostSavedUsd,
            double avgLatencyMs,
            List<CacheTierStats> tiers,
            String source,
            Instant generatedAt
    ) {
    }

    public record CacheClearResponse(
            UUID projectId,
            String tier,
            long clearedEntries,
            List<String> tiersCleared,
            String message,
            Instant clearedAt
    ) {
    }
}
