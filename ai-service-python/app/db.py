"""PostgreSQL + pgvector connection pool and repository helpers."""

from __future__ import annotations

import json
import logging
from contextlib import contextmanager
from typing import Any, Iterator
from uuid import UUID

import psycopg
from pgvector.psycopg import register_vector
from psycopg.rows import dict_row
from psycopg_pool import ConnectionPool

from app.config import get_settings

logger = logging.getLogger(__name__)

_pool: ConnectionPool | None = None


def _configure_connection(conn: psycopg.Connection[Any]) -> None:
    try:
        register_vector(conn)
    except Exception as exc:  # pragma: no cover - extension may be absent during bootstrap
        logger.debug("pgvector type registration skipped: %s", exc)


def init_pool() -> ConnectionPool | None:
    """Lazily initialize the psycopg connection pool."""
    global _pool
    if _pool is not None:
        return _pool
    settings = get_settings()
    try:
        _pool = ConnectionPool(
            conninfo=settings.database_url,
            min_size=settings.db_pool_min,
            max_size=settings.db_pool_max,
            open=True,
            configure=_configure_connection,
            kwargs={"row_factory": dict_row, "autocommit": False},
        )
        logger.info("PostgreSQL pool initialized")
    except Exception as exc:
        logger.warning("PostgreSQL pool unavailable (running degraded): %s", exc)
        _pool = None
    return _pool


def close_pool() -> None:
    """Close the global connection pool on shutdown."""
    global _pool
    if _pool is not None:
        _pool.close()
        _pool = None


@contextmanager
def get_conn() -> Iterator[psycopg.Connection[Any]]:
    pool = _pool or init_pool()
    if pool is None:
        raise RuntimeError("Database connection pool is not available")
    with pool.connection() as conn:
        yield conn


def replace_document_chunks(
    project_id: UUID,
    file_id: UUID,
    chunks: list[dict[str, Any]],
) -> int:
    """Replace all chunks for a given file inside a single transaction."""
    with get_conn() as conn:
        with conn.cursor() as cur:
            cur.execute("DELETE FROM document_chunks WHERE file_id = %s", (str(file_id),))
            for chunk in chunks:
                cur.execute(
                    """
                    INSERT INTO document_chunks (
                        project_id, file_id, chunk_index, content, embedding, token_count, metadata
                    )
                    VALUES (%s, %s, %s, %s, %s::vector, %s, %s::jsonb)
                    """,
                    (
                        str(project_id),
                        str(file_id),
                        chunk["chunk_index"],
                        chunk["content"],
                        _format_vector(chunk["embedding"]),
                        chunk["token_count"],
                        json.dumps(chunk.get("metadata", {})),
                    ),
                )
        conn.commit()
    return len(chunks)


def update_file_status(file_id: UUID, status: str, chunk_count: int | None = None) -> None:
    """Update files.status (and chunk_count when the column exists)."""
    with get_conn() as conn:
        with conn.cursor() as cur:
            if chunk_count is not None:
                try:
                    cur.execute(
                        "UPDATE files SET status = %s, chunk_count = %s WHERE id = %s",
                        (status, chunk_count, str(file_id)),
                    )
                    conn.commit()
                    return
                except psycopg.errors.UndefinedColumn:
                    conn.rollback()
            cur.execute(
                "UPDATE files SET status = %s WHERE id = %s",
                (status, str(file_id)),
            )
        conn.commit()


def search_document_chunks(
    project_id: UUID,
    query_embedding: list[float],
    limit: int = 5,
) -> list[dict[str, Any]]:
    """Run cosine-similarity search across document_chunks for a project."""
    vec_literal = _format_vector(query_embedding)
    with get_conn() as conn:
        with conn.cursor() as cur:
            cur.execute(
                """
                SELECT
                    dc.id,
                    dc.file_id,
                    COALESCE(f.original_filename, f.filename, 'unknown') AS filename,
                    dc.chunk_index,
                    dc.content,
                    GREATEST(0.0, LEAST(1.0, 1.0 - (dc.embedding <=> %s::vector))) AS score,
                    COALESCE(dc.metadata, '{}'::jsonb) AS metadata
                FROM document_chunks dc
                LEFT JOIN files f ON f.id = dc.file_id
                WHERE dc.project_id = %s
                ORDER BY dc.embedding <=> %s::vector ASC
                LIMIT %s
                """,
                (vec_literal, str(project_id), vec_literal, max(1, min(limit, 50))),
            )
            return list(cur.fetchall())


def _format_vector(values: list[float]) -> str:
    return "[" + ",".join(f"{v:.6f}" for v in values) + "]"
