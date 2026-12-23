"""CacheManager orchestrating L1 (memory) -> L2 (pgvector) -> L3 (artifact) caching."""

from __future__ import annotations

import logging
import threading
import time
from typing import Any, Callable, TypeVar

try:
    from app import db
except ModuleNotFoundError:  # pragma: no cover - optional DB drivers in unit tests
    db = None  # type: ignore[assignment]
from app.cache.base import (
    CacheLookupResult,
    CacheTierStats,
    TierCode,
    compose_cache_key,
    normalize_project_id,
    normalize_user_id,
)
from app.cache.l1_memory import L1MemoryCache
from app.cache.l2_semantic import L2SemanticCache
from app.cache.l3_artifact import L3ArtifactCache

logger = logging.getLogger(__name__)
T = TypeVar("T")

# Blended estimated savings per cached token (USD), aligned with small/medium frontier models
DEFAULT_COST_PER_TOKEN_USD = 0.0000006


class SingleFlight:
    """Per-key single-flight coordinator so concurrent cache misses compute only once."""

    def __init__(self) -> None:
        self._guard = threading.Lock()
        self._inflight: dict[str, _Flight] = {}

    def do(self, key: str, fn: Callable[[], T]) -> tuple[T, bool]:
        """Run ``fn`` for ``key`` once across concurrent callers.

        Returns ``(result, shared)`` where ``shared`` is True for callers that
        waited on an already in-flight execution.
        """
        with self._guard:
            existing = self._inflight.get(key)
            if existing is not None:
                flight = existing
                owner = False
            else:
                flight = _Flight()
                self._inflight[key] = flight
                owner = True

        if not owner:
            flight.done.wait()
            if flight.error is not None:
                raise flight.error
            return flight.value, True

        try:
            flight.value = fn()
            return flight.value, False
        except BaseException as exc:
            flight.error = exc
            raise
        finally:
            with self._guard:
                self._inflight.pop(key, None)
            flight.done.set()


class _Flight:
    __slots__ = ("done", "value", "error")

    def __init__(self) -> None:
        self.done = threading.Event()
        self.value: Any = None
        self.error: BaseException | None = None


def estimate_cost_usd(tokens: int, cost_per_token: float = DEFAULT_COST_PER_TOKEN_USD) -> float:
    return round(max(0, int(tokens)) * cost_per_token, 6)


class CacheManager:
    """Unified 3-tier Zero-Redis cache coordinator with metrics & cost-savings tracking."""

    def __init__(
        self,
        l1: L1MemoryCache | None = None,
        l2: L2SemanticCache | None = None,
        l3: L3ArtifactCache | None = None,
    ) -> None:
        self.l1 = l1 or L1MemoryCache()
        self.l2 = l2 or L2SemanticCache()
        self.l3 = l3 or L3ArtifactCache()
        self.single_flight = SingleFlight()
        self._lock = threading.RLock()
        self._latencies_by_project: dict[str, list[int]] = {}
        self._total_misses_by_project: dict[str, int] = {}
        self._data_versions: dict[str, int] = {}

    def get_data_version(self, project_id: str | None) -> str:
        pid = normalize_project_id(project_id)
        if pid is None:
            return "1"
        with self._lock:
            return str(self._data_versions.get(pid, 1))

    @staticmethod
    def _bucket(project_id: str | None) -> str:
        return normalize_project_id(project_id) or "__global__"

    def record_metric(
        self,
        *,
        project_id: str | None,
        tier: TierCode | str,
        hit: bool,
        tokens_saved: int = 0,
        cost_saved_usd: float = 0.0,
        latency_ms: int = 0,
    ) -> None:
        bucket = self._bucket(project_id)
        with self._lock:
            samples = self._latencies_by_project.setdefault(bucket, [])
            samples.append(max(0, int(latency_ms)))
            if len(samples) > 500:
                del samples[:-500]
            if not hit and tier in ("NONE", "L1", "L2", "L3"):
                self._total_misses_by_project[bucket] = self._total_misses_by_project.get(bucket, 0) + 1

        if db is None:
            return
        try:
            with db.get_conn() as conn:
                with conn.cursor() as cur:
                    cur.execute(
                        """
                        INSERT INTO cache_metrics (
                            project_id, tier, hit, tokens_saved, cost_saved_usd, latency_ms
                        )
                        VALUES (%s, %s, %s, %s, %s, %s)
                        """,
                        (
                            project_id,
                            str(tier)[:8],
                            bool(hit),
                            max(0, int(tokens_saved)),
                            round(max(0.0, float(cost_saved_usd)), 6),
                            max(0, int(latency_ms)),
                        ),
                    )
                conn.commit()
        except Exception as exc:
            logger.debug("cache_metrics insert skipped (DB unavailable): %s", exc)

    def lookup_prompt(
        self,
        *,
        prompt: str,
        agent_name: str,
        project_id: str | None = None,
        user_id: str | None = None,
        data_version: str | int | None = None,
        model_version: str | None = None,
        embedding: list[float] | None = None,
        threshold: float | None = None,
    ) -> CacheLookupResult:
        """Check L1 exact memory, then L2 pgvector semantic cache; promote L2 hits to L1.

        Fails closed when ``project_id`` is missing or blank.
        """
        started = time.perf_counter()
        pid = normalize_project_id(project_id)
        if pid is None:
            return CacheLookupResult(hit=False, tier=None, latency_ms=0)

        uid = normalize_user_id(user_id)
        dv = str(data_version) if data_version is not None else self.get_data_version(pid)
        mv = (model_version or "default").strip()
        prompt_hash = L2SemanticCache.hash_prompt(
            prompt,
            agent_name,
            project_id=pid,
            user_id=uid,
            data_version=dv,
            model_version=mv,
        )

        # Tier 1: Exact in-memory LRU/TTL
        l1_res = self.l1.get(
            prompt_hash,
            project_id=pid,
            user_id=uid,
            agent_name=agent_name,
            data_version=dv,
            model_version=mv,
        )
        if l1_res.hit and l1_res.entry is not None:
            self.record_metric(
                project_id=pid,
                tier="L1",
                hit=True,
                tokens_saved=l1_res.tokens_saved,
                cost_saved_usd=l1_res.cost_saved_usd,
                latency_ms=l1_res.latency_ms,
            )
            return l1_res

        # Tier 2: pgvector cosine similarity semantic cache
        l2_res = self.l2.get(
            prompt_hash,
            project_id=pid,
            embedding=embedding,
            agent_name=agent_name,
            threshold=threshold,
            user_id=uid,
            data_version=dv,
            model_version=mv,
        )
        if l2_res.hit and l2_res.entry is not None:
            # Write-through promotion into L1 for subsequent instant exact hits
            self.l1.set(
                prompt_hash,
                l2_res.entry.value,
                project_id=pid,
                user_id=uid,
                data_version=dv,
                model_version=mv,
                tokens_saved=l2_res.tokens_saved,
                cost_saved_usd=l2_res.cost_saved_usd,
                agent_name=agent_name,
                metadata={"promoted_from": "L2", "similarity": l2_res.similarity},
            )
            self.record_metric(
                project_id=pid,
                tier="L2",
                hit=True,
                tokens_saved=l2_res.tokens_saved,
                cost_saved_usd=l2_res.cost_saved_usd,
                latency_ms=l2_res.latency_ms,
            )
            return l2_res

        total_ms = max(0, int((time.perf_counter() - started) * 1000))
        self.record_metric(
            project_id=pid,
            tier="L2",
            hit=False,
            tokens_saved=0,
            cost_saved_usd=0.0,
            latency_ms=total_ms,
        )
        return CacheLookupResult(hit=False, tier=None, latency_ms=total_ms)

    def store_prompt(
        self,
        *,
        prompt: str,
        agent_name: str,
        response_payload: Any,
        project_id: str | None = None,
        user_id: str | None = None,
        data_version: str | int | None = None,
        model_version: str | None = None,
        embedding: list[float] | None = None,
        tokens_saved: int = 0,
        cost_saved_usd: float | None = None,
        ttl_seconds: int | None = None,
    ) -> None:
        """Write-through store into both L1 memory and L2 semantic cache (fail-closed)."""
        pid = normalize_project_id(project_id)
        if pid is None:
            return
        uid = normalize_user_id(user_id)
        dv = str(data_version) if data_version is not None else self.get_data_version(pid)
        mv = (model_version or "default").strip()
        prompt_hash = L2SemanticCache.hash_prompt(
            prompt,
            agent_name,
            project_id=pid,
            user_id=uid,
            data_version=dv,
            model_version=mv,
        )
        cost = cost_saved_usd if cost_saved_usd is not None else estimate_cost_usd(tokens_saved)

        self.l1.set(
            prompt_hash,
            response_payload,
            project_id=pid,
            user_id=uid,
            data_version=dv,
            model_version=mv,
            ttl_seconds=ttl_seconds,
            tokens_saved=tokens_saved,
            cost_saved_usd=cost,
            agent_name=agent_name,
        )
        self.l2.set(
            prompt_hash,
            response_payload,
            project_id=pid,
            user_id=uid,
            data_version=dv,
            model_version=mv,
            ttl_seconds=ttl_seconds,
            tokens_saved=tokens_saved,
            cost_saved_usd=cost,
            prompt_text=prompt,
            embedding=embedding,
            agent_name=agent_name,
        )

    def lookup_artifact(
        self,
        *,
        key_payload: Any,
        artifact_type: str,
        project_id: str | None = None,
        data_version: str | int | None = None,
    ) -> CacheLookupResult:
        """Check L3 content-addressed artifact cache (fail-closed without project_id)."""
        pid = normalize_project_id(project_id)
        if pid is None:
            return CacheLookupResult(hit=False, tier="L3", latency_ms=0)
        dv = str(data_version) if data_version is not None else self.get_data_version(pid)
        base_hash = L3ArtifactCache.hash_content(key_payload, artifact_type=artifact_type)
        content_hash = compose_cache_key(base_hash, project_id=pid, agent_name=artifact_type, data_version=dv)
        l3_res = self.l3.get(content_hash, project_id=pid)
        if l3_res.hit and l3_res.entry is not None:
            self.record_metric(
                project_id=pid,
                tier="L3",
                hit=True,
                tokens_saved=l3_res.tokens_saved,
                cost_saved_usd=l3_res.cost_saved_usd,
                latency_ms=l3_res.latency_ms,
            )
            return l3_res

        self.record_metric(
            project_id=pid,
            tier="L3",
            hit=False,
            tokens_saved=0,
            cost_saved_usd=0.0,
            latency_ms=l3_res.latency_ms,
        )
        return l3_res

    def store_artifact(
        self,
        *,
        key_payload: Any,
        artifact_type: str,
        value: Any,
        project_id: str | None = None,
        data_version: str | int | None = None,
        tokens_saved: int = 0,
        cost_saved_usd: float | None = None,
    ) -> str | None:
        """Store tool/retrieval output in L3 content-addressed cache and return SHA-256 hash."""
        pid = normalize_project_id(project_id)
        if pid is None:
            return None
        dv = str(data_version) if data_version is not None else self.get_data_version(pid)
        base_hash = L3ArtifactCache.hash_content(key_payload, artifact_type=artifact_type)
        content_hash = compose_cache_key(base_hash, project_id=pid, agent_name=artifact_type, data_version=dv)
        cost = cost_saved_usd if cost_saved_usd is not None else estimate_cost_usd(tokens_saved)
        self.l3.set(
            content_hash,
            value,
            project_id=pid,
            artifact_type=artifact_type,
            tokens_saved=tokens_saved,
            cost_saved_usd=cost,
        )
        return content_hash

    def invalidate_project(self, project_id: str | None) -> dict[str, Any]:
        """Clear L1/L2/L3 cache entries for a project and bump its data_version."""
        pid = normalize_project_id(project_id)
        if pid is None:
            return {"cleared_entries": 0, "project_id": None, "data_version": None}
        with self._lock:
            new_version = self._data_versions.get(pid, 1) + 1
            self._data_versions[pid] = new_version
        result = self.clear(project_id=pid)
        result["data_version"] = str(new_version)
        return result

    def get_stats(self, *, project_id: str | None = None) -> dict[str, Any]:
        """Aggregate stats across L1, L2, and L3 in the exact Phase 3 API contract shape."""
        tier_stats: list[CacheTierStats] = [
            self.l1.stats(project_id=project_id),
            self.l2.stats(project_id=project_id),
            self.l3.stats(project_id=project_id),
        ]

        # Compute avg latency from in-memory ring buffer first
        with self._lock:
            if project_id is None:
                all_lat = [v for vals in self._latencies_by_project.values() for v in vals]
            else:
                all_lat = list(self._latencies_by_project.get(project_id, []))
        avg_latency_ms = round(sum(all_lat) / len(all_lat), 2) if all_lat else 0.0

        # Enrich with persisted cache_metrics when PostgreSQL is reachable
        db_avg_latency = self._load_db_metrics(project_id=project_id, tier_stats=tier_stats)
        if db_avg_latency is not None:
            avg_latency_ms = db_avg_latency

        total_hits = sum(t.hits for t in tier_stats)
        total_misses = sum(t.misses for t in tier_stats)
        total_requests = total_hits + total_misses
        total_tokens_saved = sum(t.tokens_saved for t in tier_stats)
        total_cost_saved = sum(t.cost_saved_usd for t in tier_stats)

        return {
            "project_id": project_id,
            "total_requests": total_requests,
            "total_hits": total_hits,
            "total_misses": total_misses,
            "hit_rate": round((total_hits / total_requests) if total_requests > 0 else 0.0, 4),
            "tokens_saved": total_tokens_saved,
            "cost_saved_usd": round(total_cost_saved, 6),
            "avg_latency_ms": round(avg_latency_ms, 2),
            "tiers": [t.to_dict() for t in tier_stats],
        }

    def _load_db_metrics(
        self,
        *,
        project_id: str | None,
        tier_stats: list[CacheTierStats],
    ) -> float | None:
        """Overlay persisted cache_metrics counts when available."""
        if db is None:
            return None
        try:
            with db.get_conn() as conn:
                with conn.cursor() as cur:
                    if project_id:
                        cur.execute(
                            """
                            SELECT
                                tier,
                                SUM(CASE WHEN hit THEN 1 ELSE 0 END) AS hits,
                                SUM(CASE WHEN NOT hit THEN 1 ELSE 0 END) AS misses,
                                COALESCE(SUM(tokens_saved), 0) AS tokens_saved,
                                COALESCE(SUM(cost_saved_usd), 0) AS cost_saved_usd,
                                COALESCE(AVG(latency_ms), 0) AS avg_latency_ms
                            FROM cache_metrics
                            WHERE project_id = %s
                            GROUP BY tier
                            """,
                            (project_id,),
                        )
                    else:
                        cur.execute(
                            """
                            SELECT
                                tier,
                                SUM(CASE WHEN hit THEN 1 ELSE 0 END) AS hits,
                                SUM(CASE WHEN NOT hit THEN 1 ELSE 0 END) AS misses,
                                COALESCE(SUM(tokens_saved), 0) AS tokens_saved,
                                COALESCE(SUM(cost_saved_usd), 0) AS cost_saved_usd,
                                COALESCE(AVG(latency_ms), 0) AS avg_latency_ms
                            FROM cache_metrics
                            GROUP BY tier
                            """
                        )
                    rows = list(cur.fetchall())
            if not rows:
                return None

            by_tier = {str(r["tier"]): r for r in rows}
            lat_weighted = 0.0
            lat_count = 0
            for ts in tier_stats:
                row = by_tier.get(ts.tier)
                if not row:
                    continue
                hits = int(row.get("hits") or 0)
                misses = int(row.get("misses") or 0)
                # Use max of DB vs in-memory so offline warm hits are never lost
                ts.hits = max(ts.hits, hits)
                ts.misses = max(ts.misses, misses)
                total = ts.hits + ts.misses
                ts.hit_rate = (ts.hits / total) if total > 0 else 0.0
                ts.tokens_saved = max(ts.tokens_saved, int(row.get("tokens_saved") or 0))
                ts.cost_saved_usd = max(ts.cost_saved_usd, float(row.get("cost_saved_usd") or 0.0))
                cnt = hits + misses
                if cnt > 0:
                    lat_weighted += float(row.get("avg_latency_ms") or 0.0) * cnt
                    lat_count += cnt
            return (lat_weighted / lat_count) if lat_count > 0 else None
        except Exception as exc:
            logger.debug("cache_metrics read skipped (DB unavailable): %s", exc)
            return None

    def clear(self, *, project_id: str | None = None, tier: str | None = None) -> dict[str, Any]:
        """Clear one tier (L1/L2/L3) or all tiers, optionally scoped to project_id."""
        normalized_tier = tier.upper().strip() if tier else None
        cleared = 0
        if normalized_tier == "L1":
            cleared = self.l1.clear(project_id=project_id)
        elif normalized_tier == "L2":
            cleared = self.l2.clear(project_id=project_id)
        elif normalized_tier == "L3":
            cleared = self.l3.clear(project_id=project_id)
        else:
            cleared += self.l1.clear(project_id=project_id)
            cleared += self.l2.clear(project_id=project_id)
            cleared += self.l3.clear(project_id=project_id)

        with self._lock:
            if project_id is None:
                self._latencies_by_project.clear()
                self._total_misses_by_project.clear()
            else:
                self._latencies_by_project.pop(project_id, None)
                self._total_misses_by_project.pop(project_id, None)

        return {
            "cleared_entries": cleared,
            "tier": normalized_tier,
            "project_id": project_id,
        }


_cache_manager: CacheManager | None = None
_manager_lock = threading.Lock()


def get_cache_manager() -> CacheManager:
    """Return the process-wide singleton CacheManager."""
    global _cache_manager
    if _cache_manager is None:
        with _manager_lock:
            if _cache_manager is None:
                _cache_manager = CacheManager()
    return _cache_manager
