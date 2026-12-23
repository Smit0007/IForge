"""Kafka event publishing package for AgentForge AI Service."""

from app.events.kafka_client import (
    DEFAULT_TOPICS,
    TOPIC_ANALYTICS_EVENTS,
    TOPIC_DOCUMENT_INGESTION,
    TOPIC_FINETUNING_JOBS,
    EventProducer,
    get_event_producer,
)

__all__ = [
    "DEFAULT_TOPICS",
    "TOPIC_ANALYTICS_EVENTS",
    "TOPIC_DOCUMENT_INGESTION",
    "TOPIC_FINETUNING_JOBS",
    "EventProducer",
    "get_event_producer",
]
