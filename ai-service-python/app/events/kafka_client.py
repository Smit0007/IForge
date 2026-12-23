"""Kafka event producer with graceful in-memory ring buffer fallback.

Lazy-imports ``kafka`` (kafka-python) only when ``KAFKA_BOOTSTRAP_SERVERS`` is
configured. If the package is missing or the broker is unreachable, events are
recorded in a bounded in-memory ring buffer and logged as structured JSON so
offline development and test runs never fail.
"""

from __future__ import annotations

import json
import logging
import threading
from collections import deque
from datetime import datetime, timezone
from functools import lru_cache
from typing import Any

logger = logging.getLogger(__name__)

TOPIC_DOCUMENT_INGESTION = "document.ingestion"
TOPIC_FINETUNING_JOBS = "finetuning.jobs"
TOPIC_ANALYTICS_EVENTS = "analytics.events"

DEFAULT_TOPICS: tuple[str, ...] = (
    TOPIC_DOCUMENT_INGESTION,
    TOPIC_FINETUNING_JOBS,
    TOPIC_ANALYTICS_EVENTS,
)


def _utc_now_iso() -> str:
    return datetime.now(timezone.utc).isoformat()


class EventProducer:
    """Thread-safe event publisher targeting Kafka with offline fallback."""

    def __init__(
        self,
        bootstrap_servers: str | None = None,
        *,
        client_id: str = "ai-service-python",
        connect_timeout_ms: int = 1500,
        buffer_size: int = 500,
        topics: tuple[str, ...] = DEFAULT_TOPICS,
    ) -> None:
        self._bootstrap_servers = (bootstrap_servers or "").strip() or None
        self._client_id = client_id
        self._connect_timeout_ms = connect_timeout_ms
        self._buffer: deque[dict[str, Any]] = deque(maxlen=max(1, buffer_size))
        self._lock = threading.Lock()
        self._published_counts: dict[str, int] = {topic: 0 for topic in topics}
        self._last_published_at: dict[str, str | None] = {topic: None for topic in topics}
        self._producer: Any | None = None
        self._connected: bool = False
        self._connect_attempted: bool = False
        self._last_error: str | None = None

    @property
    def connected(self) -> bool:
        with self._lock:
            return self._connected

    @property
    def mode(self) -> str:
        with self._lock:
            return "kafka" if self._connected and self._producer is not None else "in-memory"

    @property
    def last_error(self) -> str | None:
        with self._lock:
            return self._last_error

    def _ensure_producer(self) -> Any | None:
        """Lazily initialize kafka-python producer when bootstrap servers are set."""
        if not self._bootstrap_servers:
            return None

        with self._lock:
            if self._producer is not None and self._connected:
                return self._producer
            if self._connect_attempted:
                return None
            self._connect_attempted = True

        try:
            from kafka import KafkaProducer  # type: ignore[import-not-found]
        except Exception as exc:  # pragma: no cover - depends on installed extras
            msg = f"kafka-python unavailable ({type(exc).__name__}); using in-memory fallback"
            logger.warning(msg)
            with self._lock:
                self._connected = False
                self._last_error = msg
            return None

        servers = [s.strip() for s in self._bootstrap_servers.split(",") if s.strip()]
        try:
            producer = KafkaProducer(
                bootstrap_servers=servers,
                client_id=self._client_id,
                value_serializer=lambda value: json.dumps(value, default=str).encode("utf-8"),
                key_serializer=lambda key: str(key).encode("utf-8") if key is not None else None,
                request_timeout_ms=self._connect_timeout_ms,
                api_version_auto_timeout_ms=self._connect_timeout_ms,
                max_block_ms=self._connect_timeout_ms,
            )
            with self._lock:
                self._producer = producer
                self._connected = True
                self._last_error = None
            logger.info("Connected Kafka EventProducer to %s", servers)
            return producer
        except Exception as exc:
            msg = f"Kafka unreachable at {servers} ({type(exc).__name__}: {exc}); using in-memory fallback"
            logger.warning(msg)
            with self._lock:
                self._producer = None
                self._connected = False
                self._last_error = msg
            return None

    def publish(
        self,
        topic: str,
        payload: dict[str, Any],
        key: str | None = None,
    ) -> dict[str, Any]:
        """Publish an event to Kafka, or buffer locally when offline."""
        timestamp = _utc_now_iso()
        delivery = "in-memory"
        producer = self._ensure_producer()

        if producer is not None:
            try:
                future = producer.send(topic, key=key, value=payload)
                future.get(timeout=max(0.5, self._connect_timeout_ms / 1000.0))
                delivery = "kafka"
            except Exception as exc:
                msg = f"Kafka publish failed for topic={topic} ({type(exc).__name__}: {exc})"
                logger.warning(msg)
                with self._lock:
                    self._connected = False
                    self._last_error = msg
                delivery = "in-memory"

        envelope: dict[str, Any] = {
            "topic": topic,
            "key": key,
            "timestamp": timestamp,
            "delivery": delivery,
            "payload": payload,
        }

        with self._lock:
            self._published_counts[topic] = self._published_counts.get(topic, 0) + 1
            self._last_published_at[topic] = timestamp
            if delivery == "in-memory":
                self._buffer.append(envelope)

        logger.info(
            "event_published topic=%s delivery=%s key=%s",
            topic,
            delivery,
            key or "-",
        )
        return envelope

    def get_topic_metrics(self) -> list[dict[str, Any]]:
        """Return per-topic published counts and last publish timestamp."""
        with self._lock:
            return [
                {
                    "topic": topic,
                    "publishedCount": count,
                    "lastPublishedAt": self._last_published_at.get(topic),
                }
                for topic, count in self._published_counts.items()
            ]

    def get_recent_events(
        self,
        topic: str | None = None,
        limit: int = 50,
    ) -> list[dict[str, Any]]:
        """Return recent buffered events (newest last)."""
        with self._lock:
            items = list(self._buffer)
        if topic is not None:
            items = [item for item in items if item["topic"] == topic]
        return items[-max(1, limit) :]

    def status(self) -> dict[str, Any]:
        """Return broker connectivity status and per-topic counters."""
        with self._lock:
            connected = self._connected
            mode = "kafka" if connected and self._producer is not None else "in-memory"
            last_error = self._last_error
        return {
            "connected": connected,
            "mode": mode,
            "bootstrapServers": self._bootstrap_servers,
            "lastError": last_error,
            "topics": self.get_topic_metrics(),
        }

    def close(self) -> None:
        """Close the underlying Kafka producer if active."""
        with self._lock:
            producer = self._producer
            self._producer = None
            self._connected = False
        if producer is not None:
            try:
                producer.flush(timeout=1.0)
                producer.close(timeout=1.0)
            except Exception as exc:  # pragma: no cover - best-effort shutdown
                logger.debug("Ignoring Kafka producer close error: %s", exc)


@lru_cache
def get_event_producer() -> EventProducer:
    """Return the process-wide EventProducer configured from Settings."""
    from app.config import get_settings

    settings = get_settings()
    return EventProducer(
        bootstrap_servers=settings.kafka_bootstrap_servers,
        client_id=settings.kafka_client_id,
        connect_timeout_ms=settings.kafka_connect_timeout_ms,
        topics=(
            settings.kafka_topic_ingestion,
            settings.kafka_topic_finetuning,
            settings.kafka_topic_analytics,
        ),
    )
