"""Zero-Redis 3-tier intelligent cache abstraction (RCache-ready)."""

from __future__ import annotations

from abc import ABC, abstractmethod
from dataclasses import dataclass, field
from datetime import datetime, timezone
import hashlib
from typing import Any, Literal

TierCode = Literal["L1", "L2", "L3"]

TIER_LABELS: dict[str, str] = {
    "L1": "L1 In-Memory (Exact LRU/TTL)",
    "L2": "L2 Semantic (pgvector Cosine)",
    "L3": "L3 Artifact (SHA-256 Content-Addressed)",
}


def normalize_project_id(project_id: str | None) -> str | None:
    """Return stripped project_id or None when missing/blank (fail-closed helper)."""
    if project_id is None:
        return None
    cleaned = str(project_id).strip()
    return cleaned if cleaned else None


def normalize_user_id(user_id: str | None) -> str:
    """Return stripped user_id or 'anon' scoped inside a project."""
    if user_id is None:
        return "anon"
    cleaned = str(user_id).strip()
    return cleaned if cleaned else "anon"


def compose_cache_key(
    base_key: str,
    *,
    project_id: str,
    user_id: str | None = None,
    agent_name: str | None = None,
    data_version: str | int = "1",
    model_version: str | None = None,
) -> str:
    """Build a tenant- and version-isolated cache key incorporating all scope dimensions."""
    pid = normalize_project_id(project_id)
    if pid is None:
        raise ValueError("project_id is required to compose a cache key")
    uid = normalize_user_id(user_id)
    agent = (agent_name or "default").strip().lower()
    dv = str(data_version if data_version is not None else "1").strip() or "1"
    mv = (model_version or "default").strip().lower()
    raw = f"p={pid}|u={uid}|a={agent}|dv={dv}|mv={mv}|k={base_key}"
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()


@dataclass(slots=True)
class CacheEntry:
    """Normalized entry stored across any CacheBackend implementation."""

    key: str
    value: Any
    tier: TierCode
    project_id: str | None = None
    agent_name: str | None = None
    tokens_saved: int = 0
    cost_saved_usd: float = 0.0
    hit_count: int = 0
    metadata: dict[str, Any] = field(default_factory=dict)
    created_at: datetime = field(default_factory=lambda: datetime.now(timezone.utc))
    expires_at: datetime | None = None


@dataclass(slots=True)
class CacheLookupResult:
    """Outcome of a cache lookup against a single tier or the full hierarchy."""

    hit: bool
    tier: TierCode | None = None
    entry: CacheEntry | None = None
    similarity: float | None = None
    latency_ms: int = 0
    tokens_saved: int = 0
    cost_saved_usd: float = 0.0


@dataclass(slots=True)
class CacheTierStats:
    """Per-tier operational metrics matching the Phase 3 stats API contract."""

    tier: TierCode
    label: str
    hits: int = 0
    misses: int = 0
    hit_rate: float = 0.0
    entries: int = 0
    tokens_saved: int = 0
    cost_saved_usd: float = 0.0

    def to_dict(self) -> dict[str, Any]:
        return {
            "tier": self.tier,
            "label": self.label,
            "hits": self.hits,
            "misses": self.misses,
            "hit_rate": round(self.hit_rate, 4),
            "entries": self.entries,
            "tokens_saved": self.tokens_saved,
            "cost_saved_usd": round(self.cost_saved_usd, 6),
        }


class CacheBackend(ABC):
    """Abstract cache backend interface designed to swap L1 for RCache seamlessly."""

    tier: TierCode

    @abstractmethod
    def get(self, key: str, *, project_id: str | None = None, **kwargs: Any) -> CacheLookupResult:
        """Look up an entry by key (and optional context such as embedding vector)."""

    @abstractmethod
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
        **kwargs: Any,
    ) -> CacheEntry | None:
        """Store an entry in this tier."""

    @abstractmethod
    def delete(self, key: str, *, project_id: str | None = None) -> bool:
        """Remove a single entry if present; return True if deleted."""

    @abstractmethod
    def clear(self, *, project_id: str | None = None) -> int:
        """Clear all entries (or those scoped to project_id); return count removed."""

    @abstractmethod
    def stats(self, *, project_id: str | None = None) -> CacheTierStats:
        """Return current hit/miss, entry count, and cost-savings stats for this tier."""
