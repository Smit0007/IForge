"""Routing decision audit schema and in-process logger."""

from __future__ import annotations

import logging
from collections import deque
from dataclasses import asdict, dataclass, field
from datetime import datetime, timezone
from functools import lru_cache
from threading import RLock
from typing import Any

logger = logging.getLogger(__name__)


@dataclass(frozen=True)
class RoutingDecisionLog:
    """Audit record emitted for each domain-aware LLM routing decision."""

    base_model: str
    adapter_id: str | None
    adapter_version: str | None
    domain: str
    confidence: float
    fallback_reason: str | None
    timestamp: str = field(default_factory=lambda: datetime.now(timezone.utc).isoformat())
    provider: str | None = None
    routing_source: str | None = None
    is_multi_domain: bool = False
    secondary_domain: str | None = None
    explicit_domain: str | None = None

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


class RoutingDecisionLogger:
    """Thread-safe in-memory routing decision audit logger (no Redis/K8s)."""

    def __init__(self, max_entries: int = 1000) -> None:
        self._lock = RLock()
        self._entries: deque[RoutingDecisionLog] = deque(maxlen=max_entries)

    def record(self, decision: RoutingDecisionLog) -> RoutingDecisionLog:
        with self._lock:
            self._entries.append(decision)
        logger.info("routing_decision=%s", decision.to_dict())
        return decision

    def recent(self, limit: int = 50) -> list[RoutingDecisionLog]:
        with self._lock:
            if limit <= 0:
                return []
            return list(self._entries)[-limit:]

    def clear(self) -> None:
        with self._lock:
            self._entries.clear()


@lru_cache
def get_routing_logger() -> RoutingDecisionLogger:
    return RoutingDecisionLogger()
