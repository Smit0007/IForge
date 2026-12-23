"use client";

import { useCallback, useEffect, useState } from "react";
import { RotateCcw, Trash2 } from "lucide-react";
import type { CacheAnalyticsResponse, CacheTierCode } from "@/types/api";
import { clearCache, getCacheStats } from "@/lib/api";
import { ErrorPanel } from "./ErrorPanel";
import { cn, formatLatency } from "@/lib/utils";

interface CacheAnalyticsPanelProps {
  projectId?: string;
  compact?: boolean;
  className?: string;
}

const TIER_LABELS: Record<string, string> = {
  L1: "In-memory LRU",
  L2: "pgvector semantic",
  L3: "Content-addressed artifact",
};

function formatUsd(value: number): string {
  if (!Number.isFinite(value) || value === 0) return "$0.00";
  if (value < 0.01) return `$${value.toFixed(4)}`;
  return `$${value.toFixed(2)}`;
}

function formatTokens(count: number): string {
  if (!Number.isFinite(count) || count === 0) return "0";
  if (count >= 1000) return `${(count / 1000).toFixed(1)}k`;
  return String(count);
}

function formatPercent(ratio: number): string {
  if (!Number.isFinite(ratio)) return "0%";
  const pct = ratio <= 1 ? ratio * 100 : ratio;
  return `${Math.round(Math.max(0, Math.min(100, pct)))}%`;
}

function ratioToScale(ratio: number): number {
  if (!Number.isFinite(ratio)) return 0;
  const normalized = ratio <= 1 ? ratio : ratio / 100;
  return Math.max(0, Math.min(1, normalized));
}

export function CacheAnalyticsPanel({
  projectId,
  compact = false,
  className,
}: CacheAnalyticsPanelProps) {
  const [stats, setStats] = useState<CacheAnalyticsResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [clearing, setClearing] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const loadStats = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await getCacheStats(projectId);
      setStats(data);
    } catch (err) {
      setError(
        err instanceof Error ? err.message : "Could not load cache analytics.",
      );
    } finally {
      setLoading(false);
    }
  }, [projectId]);

  useEffect(() => {
    void loadStats();
  }, [loadStats]);

  const handleClear = async (tier?: CacheTierCode) => {
    if (!stats) return;
    const key = tier ?? "ALL";
    const snapshot = stats;
    setClearing(key);
    setError(null);

    // Optimistic reset
    const nextTiers = stats.tiers.map((t) =>
      !tier || t.tier === tier
        ? {
            ...t,
            hits: 0,
            misses: 0,
            hitRate: 0,
            tokensSaved: 0,
            costSavedUsd: 0,
            entryCount: 0,
          }
        : t,
    );
    const totalHits = nextTiers.reduce((acc, t) => acc + t.hits, 0);
    const totalMisses = nextTiers.reduce((acc, t) => acc + t.misses, 0);
    const totalRequests = totalHits + totalMisses;
    setStats({
      ...stats,
      totalRequests,
      totalHits,
      totalMisses,
      overallHitRate: totalRequests > 0 ? totalHits / totalRequests : 0,
      totalTokensSaved: nextTiers.reduce((acc, t) => acc + t.tokensSaved, 0),
      totalCostSavedUsd: nextTiers.reduce((acc, t) => acc + t.costSavedUsd, 0),
      tiers: nextTiers,
    });

    try {
      await clearCache(projectId, tier);
    } catch (err) {
      setStats(snapshot);
      setError(
        err instanceof Error ? err.message : "Could not clear cache.",
      );
    } finally {
      setClearing(null);
    }
  };

  if (loading) {
    return (
      <section
        aria-busy="true"
        aria-label="Loading cache analytics"
        className={cn("hairline-box bg-surface p-4 space-y-3", className)}
      >
        <div className="skeleton-block h-4 w-36 rounded-xs" />
        <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
          {Array.from({ length: 4 }).map((_, i) => (
            <div key={i} className="skeleton-block h-12 rounded-xs" />
          ))}
        </div>
      </section>
    );
  }

  return (
    <section
      aria-label="Cache analytics"
      className={cn("hairline-box bg-canvas motion-fade-in", className)}
    >
      {/* Header */}
      <div className="flex flex-wrap items-center justify-between gap-2 px-4 py-3 hairline-b bg-surface">
        <div className="flex items-center gap-2">
          <span className="status-dot-active" aria-hidden="true" />
          <h2 className="text-xs font-medium text-ink-primary">
            Zero-Redis cache
          </h2>
          {stats?.source && (
            <span className="text-[11px] font-mono text-ink-muted">
              {stats.source}
            </span>
          )}
        </div>

        <div className="flex items-center gap-1.5">
          <button
            type="button"
            onClick={() => void loadStats()}
            className="btn-ghost px-2 py-1 text-xs"
            aria-label="Refresh cache metrics"
            disabled={Boolean(clearing)}
          >
            <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
          </button>
          <button
            type="button"
            onClick={() => void handleClear(undefined)}
            className="btn-secondary px-2.5 py-1 text-xs"
            disabled={Boolean(clearing) || !stats || stats.totalRequests === 0}
          >
            <Trash2 className="h-3 w-3" aria-hidden="true" />
            <span>{clearing === "ALL" ? "Clearing..." : "Clear all"}</span>
          </button>
        </div>
      </div>

      {error && (
        <div className="p-3 hairline-b">
          <ErrorPanel
            title="Cache action failed"
            message={error}
            onDismiss={() => setError(null)}
          />
        </div>
      )}

      {stats && (
        <div className="p-4 space-y-4">
          {/* Summary metrics strip */}
          <dl
            className={cn(
              "grid gap-3 hairline-b pb-4",
              compact ? "grid-cols-2" : "grid-cols-2 sm:grid-cols-4",
            )}
          >
            <div>
              <dt className="text-[11px] text-ink-muted">Hit rate</dt>
              <dd className="mt-0.5 text-lg font-medium tracking-tight text-ink-primary tabular-nums-ui">
                {formatPercent(stats.overallHitRate)}
              </dd>
            </div>
            <div>
              <dt className="text-[11px] text-ink-muted">Cost saved</dt>
              <dd className="mt-0.5 text-lg font-medium tracking-tight text-ink-primary tabular-nums-ui">
                {formatUsd(stats.totalCostSavedUsd)}
              </dd>
            </div>
            <div>
              <dt className="text-[11px] text-ink-muted">Tokens saved</dt>
              <dd className="mt-0.5 text-lg font-medium tracking-tight text-ink-primary tabular-nums-ui">
                {formatTokens(stats.totalTokensSaved)}
              </dd>
            </div>
            <div>
              <dt className="text-[11px] text-ink-muted">Avg latency</dt>
              <dd className="mt-0.5 text-lg font-medium tracking-tight text-ink-primary tabular-nums-ui">
                {formatLatency(stats.avgLatencyMs)}
              </dd>
            </div>
          </dl>

          {/* Per-tier breakdown with scaleX bars */}
          <ul className="space-y-3">
            {stats.tiers.map((tier) => {
              const tierCode = (
                tier.tier === "L1" || tier.tier === "L2" || tier.tier === "L3"
                  ? tier.tier
                  : undefined
              ) as CacheTierCode | undefined;
              const scale = ratioToScale(tier.hitRate);
              return (
                <li key={tier.tier} className="space-y-1.5">
                  <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
                    <div className="flex items-center gap-2 min-w-0">
                      <span className="font-mono font-semibold text-ink-primary">
                        {tier.tier}
                      </span>
                      <span className="truncate text-ink-secondary">
                        {TIER_LABELS[tier.tier] ?? "Cache tier"}
                      </span>
                    </div>
                    <div className="flex items-center gap-3 tabular-nums-ui">
                      <span className="text-ink-muted">
                        {tier.hits} hits / {tier.misses} miss
                      </span>
                      <span className="font-medium text-ink-primary">
                        {formatPercent(tier.hitRate)}
                      </span>
                      {tierCode && (
                        <button
                          type="button"
                          onClick={() => void handleClear(tierCode)}
                          disabled={
                            Boolean(clearing) ||
                            (tier.hits === 0 &&
                              tier.misses === 0 &&
                              tier.entryCount === 0)
                          }
                          className="btn-ghost p-1 text-ink-muted hover:text-danger disabled:opacity-35"
                          aria-label={`Clear ${tier.tier} cache`}
                        >
                          <Trash2 className="h-3 w-3" aria-hidden="true" />
                        </button>
                      )}
                    </div>
                  </div>
                  <div className="h-1.5 w-full overflow-hidden bg-subtle hairline-box">
                    <div
                      className="h-full origin-left bg-accent transition-transform duration-slow ease-out-expo"
                      style={{ transform: `scaleX(${scale})` }}
                    />
                  </div>
                </li>
              );
            })}
          </ul>
        </div>
      )}
    </section>
  );
}
