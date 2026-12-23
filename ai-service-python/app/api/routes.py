"""FastAPI routes for health, document ingestion, semantic search, and SSE execution."""

from __future__ import annotations

import logging
import time
from uuid import UUID

from fastapi import APIRouter, HTTPException, Query, Request
from fastapi.responses import PlainTextResponse, StreamingResponse

from app import db
from app.cache import get_cache_manager
from app.config import get_settings
from app.events import get_event_producer
from app.finetune.exporter import export_dataset
from app.finetune.router import get_llm_router
from app.graph.workflow import stream_task_execution
from app.ingestion.embedder import embed_query
from app.ingestion.indexer import ingest_bytes, ingest_file_path
from app.observability import get_metrics, start_span
from app.security import is_path_within_dir
from app.schemas import (
    CacheClearResponse,
    CacheStatsResponse,
    CacheTier,
    CreateModelRequest,
    DatasetExportRequest,
    DatasetExportResponse,
    DocumentChunkResult,
    HealthResponse,
    IngestRequest,
    IngestResponse,
    ModelRegistryEntry,
    ObservabilitySummaryResponse,
    SseEventType,
    TaskExecuteRequest,
)

logger = logging.getLogger(__name__)

router = APIRouter()


@router.get("/health", response_model=HealthResponse, tags=["health"])
def health_check() -> HealthResponse:
    return HealthResponse(status="ok", service="ai-service-python")


@router.get("/metrics", tags=["observability"])
def prometheus_metrics() -> PlainTextResponse:
    """Expose Prometheus text/plain (version=0.0.4) metrics."""
    kafka_status = get_event_producer().status()
    payload = get_metrics().render_prometheus(kafka_status=kafka_status)
    return PlainTextResponse(
        content=payload,
        media_type="text/plain; version=0.0.4; charset=utf-8",
    )


@router.get(
    "/api/v1/observability/summary",
    response_model=ObservabilitySummaryResponse,
    tags=["observability"],
)
def observability_summary() -> ObservabilitySummaryResponse:
    """Return structured service telemetry, rate-limit counters, and Kafka status."""
    settings = get_settings()
    kafka_status = get_event_producer().status()
    data = get_metrics().summary(service=settings.service_name, kafka_status=kafka_status)
    return ObservabilitySummaryResponse.model_validate(data)


@router.post("/api/v1/ingest", response_model=IngestResponse, tags=["ingestion"])
async def ingest_document(request: Request) -> IngestResponse:
    """Ingest a document from JSON file path payload or multipart file upload."""
    content_type = request.headers.get("content-type", "").lower()
    settings = get_settings()
    producer = get_event_producer()
    metrics = get_metrics()

    if "multipart/form-data" in content_type:
        form = await request.form()
        upload = form.get("file")
        project_id_raw = form.get("project_id")
        file_id_raw = form.get("file_id")
        if upload is None or project_id_raw is None or file_id_raw is None:
            raise HTTPException(status_code=400, detail="multipart ingest requires file, project_id, and file_id")
        data = await upload.read()
        filename = str(form.get("filename") or getattr(upload, "filename", "document.txt"))
        mime = str(form.get("content_type") or getattr(upload, "content_type", "application/octet-stream"))
        try:
            with start_span("document.ingest.multipart", {"filename": filename, "content_type": mime}):
                result = ingest_bytes(
                    project_id=UUID(str(project_id_raw)),
                    file_id=UUID(str(file_id_raw)),
                    filename=filename,
                    content_type=mime,
                    data=data,
                )
            metrics.record_ingestion(1)
            get_cache_manager().invalidate_project(str(project_id_raw))
            producer.publish(
                settings.kafka_topic_ingestion,
                {
                    "projectId": str(project_id_raw),
                    "fileId": str(result.file_id),
                    "filename": filename,
                    "contentType": mime,
                    "chunkCount": result.chunk_count,
                    "status": result.status,
                },
                key=str(result.file_id),
            )
            return result
        except Exception as exc:
            raise HTTPException(status_code=500, detail=f"Document ingestion failed: {exc}") from exc

    try:
        payload = IngestRequest.model_validate(await request.json())
    except Exception as exc:
        raise HTTPException(status_code=422, detail=f"Invalid ingest payload: {exc}") from exc

    if not is_path_within_dir(payload.file_path, settings.upload_dir):
        raise HTTPException(
            status_code=403,
            detail="Access denied: file_path must reside strictly within the configured upload directory",
        )

    try:
        with start_span("document.ingest.path", {"filename": payload.filename, "content_type": payload.content_type}):
            result = ingest_file_path(
                project_id=payload.project_id,
                file_id=payload.file_id,
                file_path=payload.file_path,
                filename=payload.filename,
                content_type=payload.content_type,
            )
        metrics.record_ingestion(1)
        get_cache_manager().invalidate_project(str(payload.project_id))
        producer.publish(
            settings.kafka_topic_ingestion,
            {
                "projectId": str(payload.project_id),
                "fileId": str(result.file_id),
                "filename": payload.filename,
                "contentType": payload.content_type,
                "chunkCount": result.chunk_count,
                "status": result.status,
            },
            key=str(result.file_id),
        )
        return result
    except FileNotFoundError as exc:
        raise HTTPException(status_code=404, detail=f"File not found: {payload.file_path}") from exc
    except Exception as exc:
        raise HTTPException(status_code=500, detail=f"Document ingestion failed: {exc}") from exc


@router.get(
    "/api/v1/projects/{project_id}/chunks",
    response_model=list[DocumentChunkResult],
    tags=["ingestion"],
)
def search_project_chunks(
    project_id: UUID,
    q: str = Query(..., min_length=1, description="Semantic search query"),
    limit: int = Query(5, ge=1, le=50),
) -> list[DocumentChunkResult]:
    """Return top semantic similarity chunks for a project from pgvector."""
    try:
        query_embedding = embed_query(q)
        rows = db.search_document_chunks(project_id, query_embedding, limit=limit)
    except Exception as exc:
        logger.warning("Chunk search unavailable for project_id=%s: %s", project_id, exc)
        return []

    return [
        DocumentChunkResult(
            id=row["id"],
            file_id=row["file_id"],
            filename=row["filename"],
            chunk_index=row["chunk_index"],
            content=row["content"],
            score=round(float(row["score"]), 4),
            metadata=row["metadata"] if isinstance(row["metadata"], dict) else {},
        )
        for row in rows
    ]


@router.post("/api/v1/tasks/{task_id}/execute", tags=["agents"])
def execute_task_stream(task_id: UUID, payload: TaskExecuteRequest) -> StreamingResponse:
    """Execute the 6-agent LangGraph pipeline and stream SSE events."""
    settings = get_settings()
    metrics = get_metrics()
    producer = get_event_producer()

    def event_generator():
        started = time.monotonic()
        event_count = 0
        cache_hits = 0
        final_status = "COMPLETED"
        metrics.inc_active_agent_runs()
        try:
            with start_span("langgraph.execute", {"task_id": str(task_id), "project_id": str(payload.project_id)}):
                for event in stream_task_execution(
                    task_id=task_id,
                    project_id=payload.project_id,
                    prompt=payload.prompt,
                    title=payload.title,
                ):
                    event_count += 1
                    if event.eventType == SseEventType.CACHE_HIT and event.cacheTier != CacheTier.NONE:
                        cache_hits += 1
                        metrics.record_cache_hit(event.cacheTier.value)
                    elif event.eventType == SseEventType.FAILED:
                        final_status = "FAILED"
                    yield event.to_sse_frame()
        except Exception:
            final_status = "FAILED"
            raise
        finally:
            metrics.dec_active_agent_runs()
            duration_ms = round((time.monotonic() - started) * 1000.0, 2)
            producer.publish(
                settings.kafka_topic_analytics,
                {
                    "event": "task.execution.finished",
                    "taskId": str(task_id),
                    "projectId": str(payload.project_id),
                    "status": final_status,
                    "eventCount": event_count,
                    "cacheHits": cache_hits,
                    "durationMs": duration_ms,
                },
                key=str(task_id),
            )

    return StreamingResponse(
        event_generator(),
        media_type="text/event-stream",
        headers={
            "Cache-Control": "no-cache",
            "Connection": "keep-alive",
            "X-Accel-Buffering": "no",
        },
    )


@router.get("/api/v1/cache/stats", response_model=CacheStatsResponse, tags=["cache"])
def get_cache_stats(
    project_id: UUID | None = Query(default=None, description="Optional project scope"),
) -> CacheStatsResponse:
    """Return aggregated L1/L2/L3 cache hit/miss and cost-savings analytics."""
    manager = get_cache_manager()
    stats = manager.get_stats(project_id=str(project_id) if project_id else None)
    return CacheStatsResponse.model_validate(stats)


@router.delete("/api/v1/cache", response_model=CacheClearResponse, tags=["cache"])
def clear_cache(
    project_id: UUID | None = Query(default=None, description="Optional project scope"),
    tier: str | None = Query(default=None, description="Optional tier: L1, L2, or L3"),
) -> CacheClearResponse:
    """Clear cache entries for a specific tier/project or across the full hierarchy."""
    normalized_tier: str | None = None
    if tier is not None:
        normalized_tier = tier.upper().strip()
        if normalized_tier not in {"L1", "L2", "L3"}:
            raise HTTPException(status_code=400, detail="tier must be one of L1, L2, L3")

    manager = get_cache_manager()
    result = manager.clear(
        project_id=str(project_id) if project_id else None,
        tier=normalized_tier,
    )
    return CacheClearResponse.model_validate(result)


@router.post("/api/v1/datasets/export", response_model=DatasetExportResponse, tags=["finetune"])
def export_sft_dataset(payload: DatasetExportRequest) -> DatasetExportResponse:
    """Export agent_executions joined with tasks to JSONL SFT format."""
    settings = get_settings()
    with start_span("finetune.dataset.export", {"format": payload.format, "limit": payload.limit}):
        result = export_dataset(
            project_id=payload.project_id,
            agent_name=payload.agent_name,
            status=payload.status,
            limit=payload.limit,
            fmt=payload.format,
            created_by=payload.created_by,
        )
    response = DatasetExportResponse.model_validate(result)
    get_event_producer().publish(
        settings.kafka_topic_finetuning,
        {
            "event": "dataset.exported",
            "exportId": str(response.id),
            "projectId": str(response.project_id) if response.project_id else None,
            "agentName": response.agent_name,
            "format": response.format,
            "recordCount": response.record_count,
            "filePath": response.file_path,
        },
        key=str(response.id),
    )
    return response


@router.get("/api/v1/models", response_model=list[ModelRegistryEntry], tags=["models"])
def list_models() -> list[ModelRegistryEntry]:
    """List registered models from model_registry (with in-memory default fallback)."""
    rows = get_llm_router().list_models()
    return [ModelRegistryEntry.model_validate(r) for r in rows]


@router.post("/api/v1/models", response_model=ModelRegistryEntry, status_code=201, tags=["models"])
def create_model(payload: CreateModelRequest) -> ModelRegistryEntry:
    """Register a new fine-tuned or external model version."""
    created = get_llm_router().create_model(payload.model_dump())
    return ModelRegistryEntry.model_validate(created)


@router.patch("/api/v1/models/{model_id}/activate", response_model=ModelRegistryEntry, tags=["models"])
def activate_model(model_id: UUID) -> ModelRegistryEntry:
    """Promote a model to ACTIVE and mark it default for its target_agent."""
    updated = get_llm_router().activate_model(model_id)
    if updated is None:
        raise HTTPException(status_code=404, detail=f"Model not found: {model_id}")
    return ModelRegistryEntry.model_validate(updated)
