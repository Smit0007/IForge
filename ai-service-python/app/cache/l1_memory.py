"""L1 thread-safe in-memory LRU + TTL cache (RCache-ready backend)."""

from __future__ import annotations

import threading
import time
from collections import OrderedDict
from datetime import datetime, timedelta, timezone
from typing import Any

from app.cache.base import (
    TIER_LABELS,
    CacheBackend,
    CacheEntry,
    CacheLookupResult,
    CacheTierStats,
    TierCode,
    normalize_project_id,
    normalize_user_id,
)


class L1MemoryCache(CacheBackend):
    """In-process LRU + TTL cache with per-project scoping and thread safety."""

    tier: TierCode = "L1"

    def __init__(self, max_entries: int = 1024, default_ttl_seconds: int = 900) -> None:
        self._max_entries = max(16, max_entries)
        self._default_ttl = max(1, default_ttl_seconds)
        self._lock = threading.RLock()
        self._entries: OrderedDict[str, tuple[CacheEntry, float]] = OrderedDict()
        self._hits_by_project: dict[str, int] = {}
        self._misses_by_project: dict[str, int] = {}
        self._tokens_by_project: dict[str, int] = {}
        self._cost_by_project: dict[str, float] = {}

    @staticmethod
    def _compose_key(
        key: str,
        project_id: str,
        *,
        user_id: str | None = None,
        agent_name: str | None = None,
        data_version: str | int = "1",
        model_version: str | None = None,
    ) -> str:
        uid = normalize_user_id(user_id)
        agent = (agent_name or "").strip().lower()
        dv = str(data_version if data_version is not None else "1").strip() or "1"
        mv = (model_version or "").strip().lower()
        return f"{project_id}::u={uid}::a={agent}::dv={dv}::mv={mv}::{key}"

    @staticmethod
    def _bucket(project_id: str) -> str:
        return project_id

    def _evict_expired(self, now: float) -> None:
        expired = [k for k, (_, expires_mono) in self._entries.items() if expires_mono <= now]
        for k in expired:
            self._entries.pop(k, None)

    def get(
        self,
        key: str,
        *,
        project_id: str | None = None,
        user_id: str | None = None,
        agent_name: str | None = None,
        data_version: str | int = "1",
        model_version: str | None = None,
        **kwargs: Any,
    ) -> CacheLookupResult:
        started = time.perf_counter()
        pid = normalize_project_id(project_id)
        if pid is None:
            # Fail closed: never read across tenants when project_id is absent/blank.
            return CacheLookupResult(
                hit=False,
                tier=self.tier,
                latency_ms=max(0, int((time.perf_counter() - started) * 1000)),
            )
        composed = self._compose_key(
            key,
            pid,
            user_id=user_id,
            agent_name=agent_name,
            data_version=data_version,
            model_version=model_version,
        )
        bucket = self._bucket(pid)
        now = time.monotonic()

        with self._lock:
            item = self._entries.get(composed)
            if item is None:
                self._misses_by_project[bucket] = self._misses_by_project.get(bucket, 0) + 1
                return CacheLookupResult(
                    hit=False,
                    tier=self.tier,
                    latency_ms=max(0, int((time.perf_counter() - started) * 1000)),
                )
            entry, expires_mono = item
            if expires_mono <= now:
                self._entries.pop(composed, None)
                self._misses_by_project[bucket] = self._misses_by_project.get(bucket, 0) + 1
                return CacheLookupResult(
                    hit=False,
                    tier=self.tier,
                    latency_ms=max(0, int((time.perf_counter() - started) * 1000)),
                )

            self._entries.move_to_end(composed)
            entry.hit_count += 1
            self._hits_by_project[bucket] = self._hits_by_project.get(bucket, 0) + 1
            self._tokens_by_project[bucket] = self._tokens_by_project.get(bucket, 0) + entry.tokens_saved
            self._cost_by_project[bucket] = self._cost_by_project.get(bucket, 0.0) + entry.cost_saved_usd
            return CacheLookupResult(
                hit=True,
                tier=self.tier,
                entry=entry,
                similarity=1.0,
                latency_ms=max(0, int((time.perf_counter() - started) * 1000)),
                tokens_saved=entry.tokens_saved,
                cost_saved_usd=entry.cost_saved_usd,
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
        agent_name: str | None = None,
        user_id: str | None = None,
        data_version: str | int = "1",
        model_version: str | None = None,
        **kwargs: Any,
    ) -> CacheEntry | None:
        pid = normalize_project_id(project_id)
        if pid is None:
            # Fail closed: refuse to store unscoped entries.
            return None
        ttl = max(1, ttl_seconds if ttl_seconds is not None else self._default_ttl)
        now_mono = time.monotonic()
        now_utc = datetime.now(timezone.utc)
        composed = self._compose_key(
            key,
            pid,
            user_id=user_id,
            agent_name=agent_name,
            data_version=data_version,
            model_version=model_version,
        )

        entry = CacheEntry(
            key=key,
            value=value,
            tier=self.tier,
            project_id=pid,
            agent_name=agent_name,
            tokens_saved=max(0, int(tokens_saved)),
            cost_saved_usd=max(0.0, float(cost_saved_usd)),
            metadata={
                **(dict(metadata) if metadata else {}),
                "user_id": normalize_user_id(user_id),
                "data_version": str(data_version if data_version is not None else "1"),
                "model_version": (model_version or "").strip(),
            },
            created_at=now_utc,
            expires_at=now_utc + timedelta(seconds=ttl),
        )

        with self._lock:
            self._evict_expired(now_mono)
            self._entries[composed] = (entry, now_mono + ttl)
            self._entries.move_to_end(composed)
            while len(self._entries) > self._max_entries:
                self._entries.popitem(last=False)

        return entry

    def delete(
        self,
        key: str,
        *,
        project_id: str | None = None,
        user_id: str | None = None,
        agent_name: str | None = None,
        data_version: str | int = "1",
        model_version: str | None = None,
    ) -> bool:
        pid = normalize_project_id(project_id)
        if pid is None:
            return False
        composed = self._compose_key(
            key,
            pid,
            user_id=user_id,
            agent_name=agent_name,
            data_version=data_version,
            model_version=model_version,
        )
        with self._lock:
            return self._entries.pop(composed, None) is not None

    def clear(self, *, project_id: str | None = None) -> int:
        with self._lock:
            if project_id is None:
                removed = len(self._entries)
                self._entries.clear()
                self._hits_by_project.clear()
                self._misses_by_project.clear()
                self._tokens_by_project.clear()
                self._cost_by_project.clear()
                return removed

            prefix = f"{project_id}::"
            keys = [k for k in self._entries if k.startswith(prefix)]
            for k in keys:
                self._entries.pop(k, None)
            self._hits_by_project.pop(project_id, None)
            self._misses_by_project.pop(project_id, None)
            self._tokens_by_project.pop(project_id, None)
            self._cost_by_project.pop(project_id, None)
            return len(keys)

    def stats(self, *, project_id: str | None = None) -> CacheTierStats:
        now = time.monotonic()
        with self._lock:
            self._evict_expired(now)
            if project_id is None:
                hits = sum(self._hits_by_project.values())
                misses = sum(self._misses_by_project.values())
                tokens = sum(self._tokens_by_project.values())
                cost = sum(self._cost_by_project.values())
                entries = len(self._entries)
            else:
                hits = self._hits_by_project.get(project_id, 0)
                misses = self._misses_by_project.get(project_id, 0)
                tokens = self._tokens_by_project.get(project_id, 0)
                cost = self._cost_by_project.get(project_id, 0.0)
                prefix = f"{project_id}::"
                entries = sum(1 for k in self._entries if k.startswith(prefix))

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
