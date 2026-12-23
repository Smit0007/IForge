"""Pydantic schemas aligned with backend-java DTOs and SSE contracts."""

from __future__ import annotations

from datetime import datetime, timezone
from enum import Enum
from typing import Any
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field


class SseEventType(str, Enum):
    CONNECTED = "CONNECTED"
    HEARTBEAT = "HEARTBEAT"
    NODE_STARTED = "NODE_STARTED"
    TOOL_CALLED = "TOOL_CALLED"
    CACHE_HIT = "CACHE_HIT"
    CRITIC_FEEDBACK = "CRITIC_FEEDBACK"
    NODE_COMPLETED = "NODE_COMPLETED"
    COMPLETED = "COMPLETED"
    FAILED = "FAILED"


class CacheTier(str, Enum):
    NONE = "NONE"
    L1_EXACT = "L1_EXACT"
    L2_SEMANTIC = "L2_SEMANTIC"
    L3_ARTIFACT = "L3_ARTIFACT"


class HealthResponse(BaseModel):
    status: str = "ok"
    service: str = "ai-service-python"


class KafkaTopicMetric(BaseModel):
    topic: str
    publishedCount: int = 0
    lastPublishedAt: str | None = None


class ObservabilitySummaryResponse(BaseModel):
    service: str = "ai-service-python"
    status: str = "ok"
    uptimeSeconds: int = 0
    requestsTotal: int = 0
    errorsTotal: int = 0
    errorRate: float = 0.0
    p95LatencyMs: float = 0.0
    rateLimitHits: int = 0
    ingestionCount: int = 0
    activeAgentRuns: int = 0
    cacheHits: int = 0
    cacheMisses: int = 0
    cacheHitsByTier: dict[str, int] = Field(default_factory=dict)
    cacheMissesByTier: dict[str, int] = Field(default_factory=dict)
    kafkaConnected: bool = False
    topics: list[KafkaTopicMetric] = Field(default_factory=list)
    otelEnabled: bool = False


class IngestRequest(BaseModel):
    project_id: UUID
    file_id: UUID
    file_path: str
    filename: str
    content_type: str = "application/octet-stream"


class IngestResponse(BaseModel):
    status: str
    file_id: UUID
    chunk_count: int
    indexed_at: datetime


class DocumentChunkResult(BaseModel):
    id: UUID
    file_id: UUID
    filename: str
    chunk_index: int
    content: str
    score: float
    metadata: dict[str, Any] = Field(default_factory=dict)


class TaskExecuteRequest(BaseModel):
    task_id: UUID
    project_id: UUID
    prompt: str
    title: str | None = None


class CacheTierStatsResponse(BaseModel):
    tier: str
    label: str
    hits: int = 0
    misses: int = 0
    hit_rate: float = 0.0
    entries: int = 0
    tokens_saved: int = 0
    cost_saved_usd: float = 0.0


class CacheStatsResponse(BaseModel):
    project_id: UUID | None = None
    total_requests: int = 0
    total_hits: int = 0
    total_misses: int = 0
    hit_rate: float = 0.0
    tokens_saved: int = 0
    cost_saved_usd: float = 0.0
    avg_latency_ms: float = 0.0
    tiers: list[CacheTierStatsResponse] = Field(default_factory=list)


class CacheClearResponse(BaseModel):
    cleared_entries: int = 0
    tier: str | None = None
    project_id: UUID | None = None


class ModelProvider(str, Enum):
    VLLM = "VLLM"
    TGI = "TGI"
    OPENAI = "OPENAI"
    LOCAL = "LOCAL"


class ModelStatus(str, Enum):
    TRAINING = "TRAINING"
    STAGING = "STAGING"
    ACTIVE = "ACTIVE"
    ARCHIVED = "ARCHIVED"
    FAILED = "FAILED"


class ModelRegistryEntry(BaseModel):
    id: UUID
    name: str
    version: str
    provider: ModelProvider
    endpoint_url: str | None = None
    base_model: str
    target_agent: str = "Critic"
    status: ModelStatus
    is_default: bool = False
    eval_score: float | None = None
    lora_config: dict[str, Any] = Field(default_factory=dict)
    created_at: datetime
    updated_at: datetime


class CreateModelRequest(BaseModel):
    name: str = Field(..., min_length=1, max_length=128)
    version: str = Field(..., min_length=1, max_length=64)
    provider: ModelProvider
    endpoint_url: str | None = None
    base_model: str = Field(..., min_length=1, max_length=255)
    target_agent: str = Field(default="Critic", min_length=1, max_length=64)
    status: ModelStatus = ModelStatus.STAGING
    is_default: bool = False
    eval_score: float | None = Field(default=None, ge=0.0, le=1.0)
    lora_config: dict[str, Any] = Field(default_factory=dict)


class DatasetExportRequest(BaseModel):
    project_id: UUID | None = None
    agent_name: str | None = None
    status: str | None = "COMPLETED"
    limit: int = Field(default=500, ge=1, le=10000)
    format: str = Field(default="jsonl")
    created_by: UUID | None = None


class DatasetExportResponse(BaseModel):
    id: UUID
    project_id: UUID | None = None
    agent_name: str | None = None
    format: str = "jsonl"
    record_count: int = 0
    file_path: str
    sha256: str | None = None
    created_at: datetime
    preview: list[dict[str, Any]] = Field(default_factory=list)


class TaskStreamEvent(BaseModel):
    """Matches Java SseEventPayload.TaskStreamEvent (camelCase JSON)."""

    model_config = ConfigDict(populate_by_name=True)

    taskId: UUID
    eventType: SseEventType
    agentName: str
    stepIndex: int
    cacheTier: CacheTier = CacheTier.NONE
    latencyMs: int = 0
    status: str = "RUNNING"
    message: str
    metadata: dict[str, Any] = Field(default_factory=dict)
    timestamp: datetime = Field(default_factory=lambda: datetime.now(timezone.utc))

    def to_sse_frame(self) -> str:
        event_name = self.eventType.value.lower()
        payload = self.model_dump_json()
        return f"event: {event_name}\ndata: {payload}\n\n"
