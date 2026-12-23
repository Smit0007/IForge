"""Document ingestion pipeline: parse -> chunk -> embed -> store in pgvector."""

from __future__ import annotations

import logging
from datetime import datetime, timezone
from pathlib import Path
from uuid import UUID

from app import db
from app.config import get_settings
from app.ingestion.embedder import embed_texts
from app.ingestion.parser import chunk_text, parse_bytes, parse_file
from app.schemas import IngestResponse

logger = logging.getLogger(__name__)


def _resolve_file_path(file_path: str) -> Path:
    candidate = Path(file_path)
    if candidate.is_file():
        return candidate
    upload_dir = Path(get_settings().upload_dir)
    fallback = upload_dir / candidate.name
    if fallback.is_file():
        return fallback
    return candidate


def ingest_file_path(
    *,
    project_id: UUID,
    file_id: UUID,
    file_path: str,
    filename: str,
    content_type: str = "application/octet-stream",
) -> IngestResponse:
    """Parse a file from disk, embed chunks, and persist them in PostgreSQL."""
    resolved = _resolve_file_path(file_path)
    try:
        text = parse_file(resolved, content_type=content_type, filename=filename)
        return _index_text(
            project_id=project_id,
            file_id=file_id,
            filename=filename,
            content_type=content_type,
            text=text,
        )
    except Exception:
        logger.exception("Ingestion failed for file_id=%s path=%s", file_id, resolved)
        _safe_update_status(file_id, "FAILED", 0)
        raise


def ingest_bytes(
    *,
    project_id: UUID,
    file_id: UUID,
    filename: str,
    content_type: str,
    data: bytes,
) -> IngestResponse:
    """Parse raw uploaded bytes, embed chunks, and persist them in PostgreSQL."""
    try:
        text = parse_bytes(data, filename=filename, content_type=content_type)
        return _index_text(
            project_id=project_id,
            file_id=file_id,
            filename=filename,
            content_type=content_type,
            text=text,
        )
    except Exception:
        logger.exception("Ingestion failed for uploaded file_id=%s filename=%s", file_id, filename)
        _safe_update_status(file_id, "FAILED", 0)
        raise


def _index_text(
    *,
    project_id: UUID,
    file_id: UUID,
    filename: str,
    content_type: str,
    text: str,
) -> IngestResponse:
    settings = get_settings()
    chunks = chunk_text(
        text,
        chunk_size=settings.chunk_size,
        overlap=settings.chunk_overlap,
        base_metadata={"filename": filename, "content_type": content_type},
    )

    embeddings = embed_texts([c["content"] for c in chunks])
    for chunk, emb in zip(chunks, embeddings):
        chunk["embedding"] = emb

    chunk_count = db.replace_document_chunks(project_id, file_id, chunks)
    _safe_update_status(file_id, "INDEXED", chunk_count)

    return IngestResponse(
        status="INDEXED",
        file_id=file_id,
        chunk_count=chunk_count,
        indexed_at=datetime.now(timezone.utc),
    )


def _safe_update_status(file_id: UUID, status: str, chunk_count: int) -> None:
    try:
        db.update_file_status(file_id, status, chunk_count)
    except Exception as exc:
        logger.warning("Could not update files.status for %s: %s", file_id, exc)
