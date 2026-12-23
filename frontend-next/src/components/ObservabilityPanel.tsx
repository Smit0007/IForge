"use client";

import { useCallback, useEffect, useState } from "react";
import { Check, RotateCcw, ShieldCheck } from "lucide-react";
import type { ObservabilitySummaryResponse } from "@/types/api";
import { getObservabilitySummary } from "@/lib/api";
import { ErrorPanel } from "./ErrorPanel";
import { cn, formatLatency } from "@/lib/utils";

function formatUptime(seconds: number): string {
  if (!Number.isFinite(seconds) || seconds <= 0) return "0s";
  const hrs = Math.floor(seconds / 3600);
  const mins = Math.floor((seconds % 3600) / 60);
  if (hrs >= 24) {
    const days = Math.floor(hrs / 24);
    return `${days}d ${hrs % 24}h`;
  }
  if (hrs > 0) return `${hrs}h ${mins}m`;
  if (mins > 0) return `${mins}m`;
  return `${Math.round(seconds)}s`;
}

function formatErrorRate(rate: number): string {
  if (!Number.isFinite(rate) || rate <= 0) return "0.00%";
  const pct = rate <= 1 ? rate * 100 : rate;
  return `${pct.toFixed(2)}%`;
}

export function ObservabilityPanel() {
  const [summary, setSummary] = useState<ObservabilitySummaryResponse | null>(
    null,
  );
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const loadSummary = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await getObservabilitySummary();
      setSummary(data);
    } catch (err) {
      setError(
        err instanceof Error
          ? err.message
          : "Could not load observability summary.",
      );
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadSummary();
  }, [loadSummary]);

  return (
    <main className="mx-auto max-w-editorial px-4 py-10 sm:px-6 lg:px-8 space-y-8">
      {/* Header */}
      <div className="flex flex-col gap-5 sm:flex-row sm:items-end sm:justify-between motion-fade-up">
        <div>
          <h1 className="editorial-headline text-h1">
            System <span className="editorial-accent">observability</span>
          </h1>
          <p className="mt-2 editorial-body">
            Service health, Kafka event throughput, request latency, and active
            security hardening controls across the AgentForge stack.
          </p>
        </div>

        <button
          type="button"
          onClick={() => void loadSummary()}
          disabled={loading}
          className="btn-secondary self-start sm:self-auto"
        >
          <RotateCcw className="h-4 w-4" aria-hidden="true" />
          <span>Refresh</span>
        </button>
      </div>

      {error && (
        <ErrorPanel
          title="Telemetry unavailable"
          message={error}
          onRetry={() => void loadSummary()}
          onDismiss={() => setError(null)}
        />
      )}

      {loading && (
        <div className="space-y-6" aria-busy="true">
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
            {Array.from({ length: 4 }).map((_, i) => (
              <div key={i} className="skeleton-block h-20 rounded-xs" />
            ))}
          </div>
          <div className="skeleton-block h-28 w-full rounded-xs" />
          <div className="skeleton-block h-44 w-full rounded-xs" />
        </div>
      )}

      {!loading && summary && (
        <>
          {/* Service health strip */}
          <section
            aria-labelledby="services-heading"
            className="space-y-3 motion-fade-up"
          >
            <h2
              id="services-heading"
              className="text-sm font-medium text-ink-primary"
            >
              Service health
            </h2>
            <ul className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
              {summary.services.map((svc) => {
                const isUp = svc.status === "UP";
                const isDown = svc.status === "DOWN";
                return (
                  <li
                    key={svc.service}
                    className={cn(
                      "hairline-box bg-canvas p-4 space-y-1.5",
                      isDown && "border-danger-border bg-danger-tint",
                    )}
                  >
                    <div className="flex items-center justify-between gap-2">
                      <span className="font-mono text-xs font-medium text-ink-primary truncate">
                        {svc.service}
                      </span>
                      <span className="inline-flex items-center gap-1.5 text-[11px] text-ink-secondary">
                        <span
                          className={cn(
                            isUp ? "status-dot-active" : "status-dot",
                            isDown && "bg-danger",
                          )}
                          aria-hidden="true"
                        />
                        {svc.status}
                      </span>
                    </div>
                    <p className="text-xs text-ink-muted truncate">
                      {svc.details}
                    </p>
                    {svc.latencyMs > 0 && (
                      <p className="text-[11px] font-mono text-ink-secondary tabular-nums-ui">
                        {formatLatency(svc.latencyMs)}
                      </p>
                    )}
                  </li>
                );
              })}
            </ul>
          </section>

          {/* Core telemetry strip */}
          <section
            aria-labelledby="telemetry-heading"
            className="hairline-box bg-canvas motion-fade-up motion-stagger-1"
          >
            <div className="flex flex-wrap items-center justify-between gap-2 px-5 py-3 hairline-b bg-surface">
              <h2
                id="telemetry-heading"
                className="text-xs font-medium text-ink-primary"
              >
                Core telemetry
              </h2>
              <span className="text-[11px] font-mono text-ink-muted">
                {summary.kafkaBrokerStatus}
              </span>
            </div>
            <dl className="grid grid-cols-2 gap-4 p-5 sm:grid-cols-3 lg:grid-cols-5">
              <div>
                <dt className="text-xs text-ink-muted">Uptime</dt>
                <dd className="mt-1 text-xl font-medium tracking-tight text-ink-primary tabular-nums-ui">
                  {formatUptime(summary.uptimeSeconds)}
                </dd>
              </div>
              <div>
                <dt className="text-xs text-ink-muted">Requests</dt>
                <dd className="mt-1 text-xl font-medium tracking-tight text-ink-primary tabular-nums-ui">
                  {summary.totalRequests.toLocaleString()}
                </dd>
              </div>
              <div>
                <dt className="text-xs text-ink-muted">Error rate</dt>
                <dd className="mt-1 text-xl font-medium tracking-tight text-ink-primary tabular-nums-ui">
                  {formatErrorRate(summary.errorRate)}
                </dd>
              </div>
              <div>
                <dt className="text-xs text-ink-muted">p95 latency</dt>
                <dd className="mt-1 text-xl font-medium tracking-tight text-ink-primary tabular-nums-ui">
                  {formatLatency(summary.p95LatencyMs)}
                </dd>
              </div>
              <div>
                <dt className="text-xs text-ink-muted">Rate-limit blocks</dt>
                <dd className="mt-1 text-xl font-medium tracking-tight text-ink-primary tabular-nums-ui">
                  {summary.rateLimitBlocks}
                </dd>
              </div>
            </dl>
          </section>

          <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
            {/* Kafka async topic counters */}
            <section
              aria-labelledby="kafka-heading"
              className="lg:col-span-6 hairline-box bg-canvas motion-fade-up motion-stagger-2"
            >
              <div className="px-5 py-3 hairline-b bg-surface flex items-center justify-between">
                <h2
                  id="kafka-heading"
                  className="text-xs font-medium text-ink-primary"
                >
                  Kafka event topics
                </h2>
                <span className="badge-status font-mono text-[11px]">
                  {summary.kafkaConnected ? "connected" : "fallback"}
                </span>
              </div>
              <ul className="divide-y divide-hairline">
                {summary.kafkaTopics.map((topic) => (
                  <li
                    key={topic.topic}
                    className="flex items-center justify-between gap-3 px-5 py-3.5 text-xs"
                  >
                    <div className="min-w-0">
                      <p className="font-mono font-medium text-ink-primary truncate">
                        {topic.topic}
                      </p>
                      <p className="text-[11px] text-ink-muted">
                        status: {topic.status}
                      </p>
                    </div>
                    <div className="text-right font-mono tabular-nums-ui shrink-0">
                      <p className="text-ink-primary">
                        {topic.publishedCount.toLocaleString()} sent
                      </p>
                      <p className="text-[11px] text-ink-muted">
                        {topic.failedCount} failed
                      </p>
                    </div>
                  </li>
                ))}
              </ul>
            </section>

            {/* Security hardening checklist */}
            <section
              aria-labelledby="security-heading"
              className="lg:col-span-6 hairline-box bg-canvas motion-fade-up motion-stagger-3"
            >
              <div className="px-5 py-3 hairline-b bg-surface flex items-center gap-2">
                <ShieldCheck
                  className="h-3.5 w-3.5 text-accent"
                  aria-hidden="true"
                />
                <h2
                  id="security-heading"
                  className="text-xs font-medium text-ink-primary"
                >
                  Security posture
                </h2>
              </div>
              <ul className="divide-y divide-hairline text-xs">
                {[
                  {
                    label: "JWT stateless authentication",
                    enabled: summary.securityPosture.jwtStatelessAuth,
                    meta: "Bearer token filter",
                  },
                  {
                    label: "Per-IP rate limiting",
                    enabled: summary.securityPosture.rateLimitingEnabled,
                    meta: `${summary.securityPosture.rateLimitRequestsPerMinute}/min · burst ${summary.securityPosture.rateLimitBurstCapacity}`,
                  },
                  {
                    label: "Security response headers",
                    enabled: summary.securityPosture.securityHeadersEnabled,
                    meta: "nosniff, DENY, Referrer, Permissions",
                  },
                  {
                    label: "Project-scoped file access",
                    enabled: summary.securityPosture.projectScopedFileAccess,
                    meta: "Owner & projectId verified",
                  },
                  {
                    label: "Zero-Redis cache architecture",
                    enabled: summary.securityPosture.zeroRedisCache,
                    meta: "L1 LRU + L2 pgvector + L3 SHA-256",
                  },
                ].map((item) => (
                  <li
                    key={item.label}
                    className="flex items-center justify-between gap-3 px-5 py-3"
                  >
                    <div className="flex items-center gap-2.5 min-w-0">
                      <Check
                        className={cn(
                          "h-3.5 w-3.5 shrink-0",
                          item.enabled ? "text-accent" : "text-ink-muted",
                        )}
                        aria-hidden="true"
                      />
                      <span className="text-ink-primary font-medium truncate">
                        {item.label}
                      </span>
                    </div>
                    <span className="text-[11px] font-mono text-ink-muted shrink-0">
                      {item.meta}
                    </span>
                  </li>
                ))}
              </ul>
            </section>
          </div>
        </>
      )}
    </main>
  );
}
