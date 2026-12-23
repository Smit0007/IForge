"""Lightweight Prometheus metrics, sliding-window rate limiting, and OTel tracing helper."""

from __future__ import annotations

import logging
import math
import threading
import time
from collections import deque
from contextlib import contextmanager
from functools import lru_cache
from typing import Any, Iterator

logger = logging.getLogger(__name__)


def _prom_escape(value: str) -> str:
    return value.replace("\\", "\\\\").replace("\n", "\\n").replace('"', '\\"')


class _NoOpSpan:
    """Fallback span used when OpenTelemetry SDK is not installed."""

    def set_attribute(self, _key: str, _value: Any) -> None:
        return None

    def record_exception(self, _exception: BaseException) -> None:
        return None

    def set_status(self, _status: Any) -> None:
        return None


def is_otel_enabled() -> bool:
    """Return True if opentelemetry-api is importable."""
    try:
        import opentelemetry.trace  # type: ignore[import-not-found]  # noqa: F401
        return True
    except Exception:
        return False


@contextmanager
def start_span(
    name: str,
    attributes: dict[str, Any] | None = None,
    tracer_name: str = "ai-service-python",
) -> Iterator[Any]:
    """Create an OpenTelemetry span when installed, otherwise yield a no-op span."""
    try:
        from opentelemetry import trace  # type: ignore[import-not-found]
    except Exception:
        yield _NoOpSpan()
        return

    tracer = trace.get_tracer(tracer_name)
    with tracer.start_as_current_span(name) as span:
        if attributes:
            for key, value in attributes.items():
                try:
                    span.set_attribute(key, value)
                except Exception:
                    pass
        yield span


class SlidingWindowRateLimiter:
    """Thread-safe in-memory sliding-window rate limiter keyed by client IP."""

    def __init__(self, max_requests: int = 120, window_seconds: int = 60) -> None:
        self.max_requests = max(1, int(max_requests))
        self.window_seconds = max(1, int(window_seconds))
        self._lock = threading.Lock()
        self._buckets: dict[str, deque[float]] = {}

    def allow(self, key: str, now: float | None = None) -> tuple[bool, int, int]:
        """Return ``(allowed, remaining, retry_after_seconds)`` for the given key."""
        current = time.monotonic() if now is None else float(now)
        cutoff = current - self.window_seconds

        with self._lock:
            bucket = self._buckets.get(key)
            if bucket is None:
                bucket = deque()
                self._buckets[key] = bucket

            while bucket and bucket[0] <= cutoff:
                bucket.popleft()

            if len(bucket) >= self.max_requests:
                retry_after = max(1, int(math.ceil(bucket[0] + self.window_seconds - current)))
                return False, 0, retry_after

            bucket.append(current)
            remaining = max(0, self.max_requests - len(bucket))
            return True, remaining, 0

    def reset(self) -> None:
        with self._lock:
            self._buckets.clear()


class ObservabilityMetrics:
    """Thread-safe in-process telemetry collector with Prometheus text exposition."""

    def __init__(self, max_latency_samples: int = 2048) -> None:
        self._lock = threading.Lock()
        self._started_monotonic = time.monotonic()
        self._requests_total = 0
        self._errors_total = 0
        self._rate_limit_hits = 0
        self._ingestion_count = 0
        self._active_agent_runs = 0
        self._latency_samples_ms: deque[float] = deque(maxlen=max(64, max_latency_samples))
        self._cache_hits: dict[str, int] = {
            "L1_EXACT": 0,
            "L2_SEMANTIC": 0,
            "L3_ARTIFACT": 0,
        }
        self._cache_misses: dict[str, int] = {
            "L1_EXACT": 0,
            "L2_SEMANTIC": 0,
            "L3_ARTIFACT": 0,
        }

    def record_request(self, method: str, path: str, status_code: int, latency_ms: float) -> None:
        _ = method, path  # Reserved for future cardinality-bounded labels
        with self._lock:
            self._requests_total += 1
            if status_code >= 500:
                self._errors_total += 1
            self._latency_samples_ms.append(max(0.0, float(latency_ms)))

    def record_rate_limit_hit(self) -> None:
        with self._lock:
            self._rate_limit_hits += 1

    def record_ingestion(self, count: int = 1) -> None:
        with self._lock:
            self._ingestion_count += max(1, int(count))

    def inc_active_agent_runs(self) -> None:
        with self._lock:
            self._active_agent_runs += 1

    def dec_active_agent_runs(self) -> None:
        with self._lock:
            self._active_agent_runs = max(0, self._active_agent_runs - 1)

    def record_cache_hit(self, tier: str) -> None:
        normalized = str(tier or "UNKNOWN").upper()
        with self._lock:
            self._cache_hits[normalized] = self._cache_hits.get(normalized, 0) + 1

    def record_cache_miss(self, tier: str) -> None:
        normalized = str(tier or "UNKNOWN").upper()
        with self._lock:
            self._cache_misses[normalized] = self._cache_misses.get(normalized, 0) + 1

    def uptime_seconds(self) -> int:
        return int(max(0.0, time.monotonic() - self._started_monotonic))

    def _p95_locked(self) -> float:
        if not self._latency_samples_ms:
            return 0.0
        ordered = sorted(self._latency_samples_ms)
        idx = min(len(ordered) - 1, max(0, int(math.ceil(0.95 * len(ordered))) - 1))
        return round(ordered[idx], 2)

    def _error_rate_locked(self) -> float:
        if self._requests_total == 0:
            return 0.0
        return round(self._errors_total / self._requests_total, 4)

    def summary(
        self,
        service: str = "ai-service-python",
        kafka_status: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        """Return structured observability summary JSON for /api/v1/observability/summary."""
        kafka_info = kafka_status or {"connected": False, "topics": []}
        with self._lock:
            requests_total = self._requests_total
            errors_total = self._errors_total
            error_rate = self._error_rate_locked()
            p95_ms = self._p95_locked()
            rate_limit_hits = self._rate_limit_hits
            ingestion_count = self._ingestion_count
            active_agent_runs = self._active_agent_runs
            cache_hits = dict(self._cache_hits)
            cache_misses = dict(self._cache_misses)

        return {
            "service": service,
            "status": "ok",
            "uptimeSeconds": self.uptime_seconds(),
            "requestsTotal": requests_total,
            "errorsTotal": errors_total,
            "errorRate": error_rate,
            "p95LatencyMs": p95_ms,
            "rateLimitHits": rate_limit_hits,
            "ingestionCount": ingestion_count,
            "activeAgentRuns": active_agent_runs,
            "cacheHits": sum(cache_hits.values()),
            "cacheMisses": sum(cache_misses.values()),
            "cacheHitsByTier": cache_hits,
            "cacheMissesByTier": cache_misses,
            "kafkaConnected": bool(kafka_info.get("connected", False)),
            "topics": list(kafka_info.get("topics", [])),
            "otelEnabled": is_otel_enabled(),
        }

    def render_prometheus(
        self,
        kafka_status: dict[str, Any] | None = None,
    ) -> str:
        """Render metrics in Prometheus text exposition format (version 0.0.4)."""
        kafka_info = kafka_status or {"connected": False, "topics": []}
        with self._lock:
            requests_total = self._requests_total
            errors_total = self._errors_total
            error_rate = self._error_rate_locked()
            p95_ms = self._p95_locked()
            rate_limit_hits = self._rate_limit_hits
            ingestion_count = self._ingestion_count
            active_agent_runs = self._active_agent_runs
            cache_hits = dict(self._cache_hits)
            cache_misses = dict(self._cache_misses)

        lines: list[str] = [
            "# HELP agentforge_http_requests_total Total HTTP requests handled by ai-service-python.",
            "# TYPE agentforge_http_requests_total counter",
            f"agentforge_http_requests_total {requests_total}",
            "# HELP agentforge_http_errors_total Total HTTP 5xx responses returned by ai-service-python.",
            "# TYPE agentforge_http_errors_total counter",
            f"agentforge_http_errors_total {errors_total}",
            "# HELP agentforge_http_error_rate Ratio of HTTP 5xx responses to total requests.",
            "# TYPE agentforge_http_error_rate gauge",
            f"agentforge_http_error_rate {error_rate}",
            "# HELP agentforge_http_request_duration_ms_p95 95th percentile HTTP request latency in ms.",
            "# TYPE agentforge_http_request_duration_ms_p95 gauge",
            f"agentforge_http_request_duration_ms_p95 {p95_ms}",
            "# HELP agentforge_rate_limit_hits_total Total requests rejected by rate limiting.",
            "# TYPE agentforge_rate_limit_hits_total counter",
            f"agentforge_rate_limit_hits_total {rate_limit_hits}",
            "# HELP agentforge_ingestion_documents_total Total documents ingested.",
            "# TYPE agentforge_ingestion_documents_total counter",
            f"agentforge_ingestion_documents_total {ingestion_count}",
            "# HELP agentforge_active_agent_runs Current number of active LangGraph SSE runs.",
            "# TYPE agentforge_active_agent_runs gauge",
            f"agentforge_active_agent_runs {active_agent_runs}",
            "# HELP agentforge_cache_hits_total Cache hits segmented by tier.",
            "# TYPE agentforge_cache_hits_total counter",
        ]
        for tier, count in sorted(cache_hits.items()):
            lines.append(f'agentforge_cache_hits_total{{tier="{_prom_escape(tier)}"}} {count}')

        lines.extend([
            "# HELP agentforge_cache_misses_total Cache misses segmented by tier.",
            "# TYPE agentforge_cache_misses_total counter",
        ])
        for tier, count in sorted(cache_misses.items()):
            lines.append(f'agentforge_cache_misses_total{{tier="{_prom_escape(tier)}"}} {count}')

        kafka_connected_val = 1 if kafka_info.get("connected") else 0
        lines.extend([
            "# HELP agentforge_kafka_connected Whether Kafka EventProducer is connected (1=yes, 0=fallback).",
            "# TYPE agentforge_kafka_connected gauge",
            f"agentforge_kafka_connected {kafka_connected_val}",
            "# HELP agentforge_kafka_events_published_total Total events published by topic.",
            "# TYPE agentforge_kafka_events_published_total counter",
        ])
        for topic_info in kafka_info.get("topics", []):
            topic_name = _prom_escape(str(topic_info.get("topic", "unknown")))
            published = int(topic_info.get("publishedCount", 0))
            lines.append(f'agentforge_kafka_events_published_total{{topic="{topic_name}"}} {published}')

        return "\n".join(lines) + "\n"


@lru_cache
def get_metrics() -> ObservabilityMetrics:
    """Return the process-wide ObservabilityMetrics collector."""
    return ObservabilityMetrics()
