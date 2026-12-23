"""L3 SHA-256 content-addressed tool/artifact cache backed by PostgreSQL artifact_cache."""

from __future__ import annotations

import hashlib
import json
import logging
import threading
import time
from datetime import datetime, timezone
from typing import Any

try:
    from app import db
except ModuleNotFoundError:  # pragma: no cover - optional DB drivers in unit tests
    db = None  # type: ignore[assignment]
from app.cache.base import (
    TIER_LABELS,
    CacheBackend,
    CacheEntry,
    CacheLookupResult,
    CacheTierStats,
    TierCode,
    normalize_project_id,
)

logger = logging.getLogger(__name__)


class L3ArtifactCache(CacheBackend):
    """Content-addressed artifact & tool output cache with in-memory fallback."""

    tier: TierCode = "L3"

    def __init__(self, max_fallback_entries: int = 512) -> None:
        self._max_fallback_entries = max(16, max_fallback_entries)
        self._lock = threading.RLock()
        self._fallback: dict[str, CacheEntry] = {}
        self._hits_by_project: dict[str, int] = {}
        self._misses_by_project: dict[str, int] = {}
        self._tokens_by_project: dict[str, int] = {}
        self._cost_by_project: dict[str, float] = {}

    @staticmethod
    def hash_content(payload: Any, artifact_type: str = "artifact") -> str:
        serialized = json.dumps({"type": artifact_type, "payload": payload}, sort_keys=True, default=str)
        return hashlib.sha256(serialized.encode("utf-8")).hexdigest()

    @staticmethod
    def _bucket(project_id: str) -> str:
        return project_id

    @staticmethod
    def _scoped_fallback_key(project_id: str, key: str) -> str:
        return f"{project_id}::{key}"

    def _record_hit(self, project_id: str | None, tokens: int, cost: float) -> None:
        bucket = self._bucket(project_id)
        with self._lock:
            self._hits_by_project[bucket] = self._hits_by_project.get(bucket, 0) + 1
            self._tokens_by_project[bucket] = self._tokens_by_project.get(bucket, 0) + max(0, tokens)
            self._cost_by_project[bucket] = self._cost_by_project.get(bucket, 0.0) + max(0.0, cost)

    def _record_miss(self, project_id: str | None) -> None:
        bucket = self._bucket(project_id)
        with self._lock:
            self._misses_by_project[bucket] = self._misses_by_project.get(bucket, 0) + 1

    def get(self, key: str, *, project_id: str | None = None, **kwargs: Any) -> CacheLookupResult:
        started = time.perf_counter()
        pid = normalize_project_id(project_id)
        if pid is None:
            # Fail closed: never read artifacts without an explicit project scope.
            return CacheLookupResult(
                hit=False,
                tier=self.tier,
                latency_ms=max(0, int((time.perf_counter() - started) * 1000)),
            )

        # 1. Try PostgreSQL artifact_cache (strictly project_id = %s, never OR project_id IS NULL)
        if db is not None:
            try:
                with db.get_conn() as conn:
                    with conn.cursor() as cur:
                        cur.execute(
                            """
                            SELECT content_hash, project_id, artifact_type, payload, size_bytes, hit_count, created_at
                            FROM artifact_cache
                            WHERE content_hash = %s AND project_id = %s
                            LIMIT 1
                            """,
                            (key, pid),
                        )
                        row = cur.fetchone()
                        if row:
                            cur.execute(
                                """
                                UPDATE artifact_cache
                                SET hit_count = hit_count + 1, last_accessed_at = now()
                                WHERE content_hash = %s AND project_id = %s
                                """,
                                (key, pid),
                            )
                            conn.commit()
                            size_bytes = int(row.get("size_bytes") or 0)
                            est_tokens = max(0, size_bytes // 4)
                            est_cost = est_tokens * 0.00000015
                            entry = CacheEntry(
                                key=str(row["content_hash"]),
                                value=row["payload"],
                                tier=self.tier,
                                project_id=str(row["project_id"]) if row.get("project_id") else None,
                                tokens_saved=est_tokens,
                                cost_saved_usd=est_cost,
                                hit_count=int(row.get("hit_count") or 0) + 1,
                                metadata={"artifact_type": row.get("artifact_type"), "size_bytes": size_bytes},
                                created_at=row.get("created_at") or datetime.now(timezone.utc),
                            )
                            self._record_hit(pid, est_tokens, est_cost)
                            return CacheLookupResult(
                                hit=True,
                                tier=self.tier,
                                entry=entry,
                                similarity=1.0,
                                latency_ms=max(1, int((time.perf_counter() - started) * 1000)),
                                tokens_saved=est_tokens,
                                cost_saved_usd=est_cost,
                            )
                        self._record_miss(pid)
                        return CacheLookupResult(
                            hit=False,
                            tier=self.tier,
                            latency_ms=max(1, int((time.perf_counter() - started) * 1000)),
                        )
            except Exception as exc:
                logger.debug("L3 DB lookup unavailable; checking in-memory fallback: %s", exc)

        # 2. Graceful in-memory fallback (strictly project-scoped)
        scoped_key = self._scoped_fallback_key(pid, key)
        with self._lock:
            entry = self._fallback.get(scoped_key)
            if entry is not None and entry.project_id == pid:
                entry.hit_count += 1
                self._record_hit(pid, entry.tokens_saved, entry.cost_saved_usd)
                return CacheLookupResult(
                    hit=True,
                    tier=self.tier,
                    entry=entry,
                    similarity=1.0,
                    latency_ms=max(0, int((time.perf_counter() - started) * 1000)),
                    tokens_saved=entry.tokens_saved,
                    cost_saved_usd=entry.cost_saved_usd,
                )

        self._record_miss(pid)
        return CacheLookupResult(
            hit=False,
            tier=self.tier,
            latency_ms=max(0, int((time.perf_counter() - started) * 1000)),
        )

    def set(
        self,
        key: str,
        value: Any,
        *,
        project_id: str | None = None,
        ttl_seconds: int | None = None,
        tokens_saved: int = 0,
        cost_saved_usd: float = 0.0,
        metadata: dict[str, Any] | None = None,
        artifact_type: str = "tool_output",
        **kwargs: Any,
    ) -> CacheEntry | None:
        pid = normalize_project_id(project_id)
        if pid is None:
            # Fail closed: refuse unscoped artifact cache writes.
            return None
        payload_json = json.dumps(value, default=str)
        size_bytes = len(payload_json.encode("utf-8"))
        est_tokens = tokens_saved if tokens_saved > 0 else max(0, size_bytes // 4)
        est_cost = cost_saved_usd if cost_saved_usd > 0 else est_tokens * 0.00000015

        entry = CacheEntry(
            key=key,
            value=value,
            tier=self.tier,
            project_id=pid,
            tokens_saved=est_tokens,
            cost_saved_usd=est_cost,
            metadata={"artifact_type": artifact_type, "size_bytes": size_bytes, **(metadata or {})},
            created_at=datetime.now(timezone.utc),
        )

        if db is not None:
            try:
                with db.get_conn() as conn:
                    with conn.cursor() as cur:
                        cur.execute(
                            """
                            INSERT INTO artifact_cache (
                                content_hash, project_id, artifact_type, payload, size_bytes, hit_count, last_accessed_at
                            )
                            VALUES (%s, %s, %s, %s::jsonb, %s, 0, now())
                            ON CONFLICT (content_hash) DO UPDATE SET
                                payload = EXCLUDED.payload,
                                size_bytes = EXCLUDED.size_bytes,
                                last_accessed_at = now()
                            WHERE artifact_cache.project_id = EXCLUDED.project_id
                            """,
                            (key, pid, artifact_type, payload_json, size_bytes),
                        )
                    conn.commit()
            except Exception as exc:
                logger.debug("L3 DB write unavailable; caching in memory: %s", exc)

        scoped_key = self._scoped_fallback_key(pid, key)
        with self._lock:
            self._fallback[scoped_key] = entry
            if len(self._fallback) > self._max_fallback_entries:
                oldest = next(iter(self._fallback))
                self._fallback.pop(oldest, None)

        return entry

    def delete(self, key: str, *, project_id: str | None = None) -> bool:
        pid = normalize_project_id(project_id)
        if pid is None:
            return False
        deleted = False
        if db is not None:
            try:
                with db.get_conn() as conn:
                    with conn.cursor() as cur:
                        cur.execute(
                            "DELETE FROM artifact_cache WHERE content_hash = %s AND project_id = %s",
                            (key, pid),
                        )
                        deleted = (cur.rowcount or 0) > 0
                    conn.commit()
            except Exception as exc:
                logger.debug("L3 delete skipped (DB unavailable): %s", exc)

        scoped_key = self._scoped_fallback_key(pid, key)
        with self._lock:
            if scoped_key in self._fallback and self._fallback[scoped_key].project_id == pid:
                self._fallback.pop(scoped_key, None)
                deleted = True
        return deleted

    def clear(self, *, project_id: str | None = None) -> int:
        removed_db = 0
        if db is not None:
            try:
                with db.get_conn() as conn:
                    with conn.cursor() as cur:
                        if project_id:
                            cur.execute("DELETE FROM artifact_cache WHERE project_id = %s", (project_id,))
                        else:
                            cur.execute("DELETE FROM artifact_cache")
                        removed_db = max(0, cur.rowcount or 0)
                    conn.commit()
            except Exception as exc:
                logger.debug("L3 clear skipped (DB unavailable): %s", exc)

        with self._lock:
            if project_id is None:
                removed_mem = len(self._fallback)
                self._fallback.clear()
                self._hits_by_project.clear()
                self._misses_by_project.clear()
                self._tokens_by_project.clear()
                self._cost_by_project.clear()
            else:
                matches = [k for k, entry in self._fallback.items() if entry.project_id == project_id]
                removed_mem = len(matches)
                for k in matches:
                    self._fallback.pop(k, None)
                self._hits_by_project.pop(project_id, None)
                self._misses_by_project.pop(project_id, None)
                self._tokens_by_project.pop(project_id, None)
                self._cost_by_project.pop(project_id, None)

        return max(removed_db, removed_mem)

    def stats(self, *, project_id: str | None = None) -> CacheTierStats:
        entries = 0
        db_loaded = False
        if db is not None:
            try:
                with db.get_conn() as conn:
                    with conn.cursor() as cur:
                        if project_id:
                            cur.execute("SELECT COUNT(*) AS cnt FROM artifact_cache WHERE project_id = %s", (project_id,))
                        else:
                            cur.execute("SELECT COUNT(*) AS cnt FROM artifact_cache")
                        row = cur.fetchone()
                        entries = int(row["cnt"]) if row else 0
                        db_loaded = True
            except Exception:
                db_loaded = False
        if not db_loaded:
            with self._lock:
                if project_id:
                    entries = sum(1 for entry in self._fallback.values() if entry.project_id == project_id)
                else:
                    entries = len(self._fallback)

        with self._lock:
            if project_id is None:
                hits = sum(self._hits_by_project.values())
                misses = sum(self._misses_by_project.values())
                tokens = sum(self._tokens_by_project.values())
                cost = sum(self._cost_by_project.values())
            else:
                hits = self._hits_by_project.get(project_id, 0)
                misses = self._misses_by_project.get(project_id, 0)
                tokens = self._tokens_by_project.get(project_id, 0)
                cost = self._cost_by_project.get(project_id, 0.0)

        total = hits + misses
        return CacheTierStats(
            tier=self.tier,
            label=TIER_LABELS[self.tier],
            hits=hits,
            misses=misses,
            hit_rate=(hits / total) if total > 0 else 0.0,
            entries=entries,
            tokens_saved=tokens,
            cost_saved_usd=cost,
        )
