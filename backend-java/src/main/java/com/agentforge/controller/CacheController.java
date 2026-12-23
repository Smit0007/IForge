package com.agentforge.controller;

import com.agentforge.dto.CacheDtos.CacheAnalyticsResponse;
import com.agentforge.dto.CacheDtos.CacheClearResponse;
import com.agentforge.dto.CacheDtos.CacheTierStats;
import com.agentforge.entity.AgentExecution;
import com.agentforge.entity.CacheTier;
import com.agentforge.exception.BadRequestException;
import com.agentforge.repository.AgentExecutionRepository;
import com.agentforge.security.UserPrincipal;
import com.agentforge.service.AiServiceClient;
import com.agentforge.service.ProjectService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/cache")
public class CacheController {

    private static final Set<String> VALID_TIERS = Set.of("L1", "L2", "L3");
    private static final double ESTIMATED_COST_PER_1K_TOKENS_USD = 0.005;

    private final AiServiceClient aiServiceClient;
    private final ProjectService projectService;
    private final AgentExecutionRepository executionRepository;

    public CacheController(
            AiServiceClient aiServiceClient,
            ProjectService projectService,
            AgentExecutionRepository executionRepository
    ) {
        this.aiServiceClient = aiServiceClient;
        this.projectService = projectService;
        this.executionRepository = executionRepository;
    }

    @GetMapping("/stats")
    public ResponseEntity<CacheAnalyticsResponse> getStats(
            @RequestParam(name = "projectId", required = false) UUID projectId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        if (projectId != null) {
            projectService.findOwnedProject(projectId, principal.getId());
        }

        CacheAnalyticsResponse response = aiServiceClient.getCacheStats(projectId)
                .orElseGet(() -> fallbackStatsFromExecutions(projectId, principal.getId()));
        return ResponseEntity.ok(response);
    }

    @DeleteMapping
    public ResponseEntity<CacheClearResponse> clear(
            @RequestParam(name = "projectId", required = false) UUID projectId,
            @RequestParam(name = "tier", required = false) String tier,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        if (projectId != null) {
            projectService.findOwnedProject(projectId, principal.getId());
        }

        String normalizedTier = null;
        if (tier != null && !tier.isBlank()) {
            normalizedTier = tier.trim().toUpperCase(Locale.ROOT);
            if (!VALID_TIERS.contains(normalizedTier)) {
                throw new BadRequestException("Invalid cache tier '" + tier + "'. Expected one of: L1, L2, L3");
            }
        }

        final String targetTier = normalizedTier;
        CacheClearResponse response = aiServiceClient.clearCache(projectId, targetTier)
                .orElseGet(() -> new CacheClearResponse(
                        projectId,
                        targetTier,
                        0L,
                        List.of(),
                        "AI service cache endpoint is currently unavailable; no entries were cleared.",
                        Instant.now()
                ));
        return ResponseEntity.ok(response);
    }

    private CacheAnalyticsResponse fallbackStatsFromExecutions(UUID projectId, UUID userId) {
        List<AgentExecution> executions = projectId != null
                ? executionRepository.findAllByTaskProjectIdAndTaskProjectUserId(projectId, userId)
                : executionRepository.findAllByTaskProjectUserId(userId);

        long totalRequests = executions.size();
        long totalHits = 0;
        long totalTokensSaved = 0;
        long totalLatencyMs = 0;

        Map<CacheTier, Long> hitsByTier = new EnumMap<>(CacheTier.class);
        Map<CacheTier, Long> tokensByTier = new EnumMap<>(CacheTier.class);
        Map<CacheTier, Long> latencyByTier = new EnumMap<>(CacheTier.class);

        for (AgentExecution execution : executions) {
            totalLatencyMs += execution.getLatencyMs();
            CacheTier tier = execution.getCacheTier() != null ? execution.getCacheTier() : CacheTier.NONE;
            if (tier != CacheTier.NONE) {
                totalHits++;
                totalTokensSaved += execution.getTokensUsed();
                hitsByTier.merge(tier, 1L, Long::sum);
                tokensByTier.merge(tier, (long) execution.getTokensUsed(), Long::sum);
                latencyByTier.merge(tier, (long) execution.getLatencyMs(), Long::sum);
            }
        }

        long totalMisses = Math.max(0L, totalRequests - totalHits);
        double overallHitRate = totalRequests == 0 ? 0.0 : (double) totalHits / totalRequests;
        double avgLatencyMs = totalRequests == 0 ? 0.0 : (double) totalLatencyMs / totalRequests;
        double totalCostSavedUsd = roundCost((totalTokensSaved / 1000.0) * ESTIMATED_COST_PER_1K_TOKENS_USD);

        List<CacheTierStats> tiers = new ArrayList<>();
        tiers.add(buildTierStats("L1", CacheTier.L1_EXACT, totalRequests, hitsByTier, tokensByTier, latencyByTier));
        tiers.add(buildTierStats("L2", CacheTier.L2_SEMANTIC, totalRequests, hitsByTier, tokensByTier, latencyByTier));
        tiers.add(buildTierStats("L3", CacheTier.L3_ARTIFACT, totalRequests, hitsByTier, tokensByTier, latencyByTier));

        return new CacheAnalyticsResponse(
                projectId,
                totalRequests,
                totalHits,
                totalMisses,
                overallHitRate,
                totalTokensSaved,
                totalCostSavedUsd,
                avgLatencyMs,
                tiers,
                "fallback-executions",
                Instant.now()
        );
    }

    private static CacheTierStats buildTierStats(
            String label,
            CacheTier enumTier,
            long totalRequests,
            Map<CacheTier, Long> hitsByTier,
            Map<CacheTier, Long> tokensByTier,
            Map<CacheTier, Long> latencyByTier
    ) {
        long hits = hitsByTier.getOrDefault(enumTier, 0L);
        long misses = Math.max(0L, totalRequests - hits);
        long tokens = tokensByTier.getOrDefault(enumTier, 0L);
        long latencySum = latencyByTier.getOrDefault(enumTier, 0L);
        double hitRate = totalRequests == 0 ? 0.0 : (double) hits / totalRequests;
        double avgLatency = hits == 0 ? 0.0 : (double) latencySum / hits;
        double costSaved = roundCost((tokens / 1000.0) * ESTIMATED_COST_PER_1K_TOKENS_USD);
        return new CacheTierStats(label, hits, misses, hitRate, tokens, costSaved, avgLatency, hits);
    }

    private static double roundCost(double value) {
        return Math.round(value * 1_000_000.0) / 1_000_000.0;
    }
}
