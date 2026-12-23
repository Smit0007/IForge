"""Zero-Redis 3-tier intelligent caching package (L1 memory, L2 pgvector, L3 artifact)."""

from app.cache.base import (
    CacheBackend,
    CacheEntry,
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
from app.cache.manager import CacheManager, SingleFlight, estimate_cost_usd, get_cache_manager

__all__ = [
    "CacheBackend",
    "CacheEntry",
    "CacheLookupResult",
    "CacheManager",
    "CacheTierStats",
    "L1MemoryCache",
    "L2SemanticCache",
    "L3ArtifactCache",
    "SingleFlight",
    "TierCode",
    "compose_cache_key",
    "estimate_cost_usd",
    "get_cache_manager",
    "normalize_project_id",
    "normalize_user_id",
]
