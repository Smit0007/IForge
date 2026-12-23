"""L2 semantic cache backed by PostgreSQL + pgvector cosine similarity."""

from __future__ import annotations

import hashlib
import json
import logging
import math
import threading
import time
from datetime import datetime, timedelta, timezone
from typing import Any

try:
    from app import db
except ModuleNotFoundError:  # pragma: no cover - optional DB drivers in unit tests
    db = None  # type: ignore[assignment]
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

logger = logging.getLogger(__name__)


def _cosine_similarity(a: list[float], b: list[float]) -> float:
    if not a or not b or len(a) != len(b):
        return 0.0
    dot = sum(x * y for x, y in zip(a, b))
    norm_a = math.sqrt(sum(x * x for x in a))
    norm_b = math.sqrt(sum(y * y for y in b))
    if norm_a == 0.0 or norm_b == 0.0:
        return 0.0
    return max(0.0, min(1.0, dot / (norm_a * norm_b)))


def _format_vector(values: list[float]) -> str:
    return "[" + ",".join(f"{v:.6f}" for v in values) + "]"


class L2SemanticCache(CacheBackend):
    """pgvector-backed semantic cache with graceful in-memory fallback when DB is unavailable."""

    tier: TierCode = "L2"

    def __init__(self, similarity_threshold: float = 0.92, default_ttl_seconds: int = 86400) -> None:
        self.similarity_threshold = similarity_threshold
        self._default_ttl = max(60, default_ttl_seconds)
        self._lock = threading.RLock()
        # In-memory fallback entries keyed by (project_id, agent_name, prompt_hash)
        self._fallback: dict[str, tuple[CacheEntry, list[float], float]] = {}
        self._hits_by_project: dict[str, int] = {}
        self._misses_by_project: dict[str, int] = {}
        self._tokens_by_project: dict[str, int] = {}
        self._cost_by_project: dict[str, float] = {}

    @staticmethod
    def hash_prompt(
        prompt: str,
        agent_name: str = "",
        *,
        project_id: str | None = None,
        user_id: str | None = None,
        data_version: str | int = "1",
        model_version: str | None = None,
    ) -> str:
        parts = [
            f"a={agent_name.strip().lower()}",
            f"p={prompt.strip().lower()}",
        ]
        if project_id is not None or user_id is not None or model_version is not None or str(data_version) != "1":
            parts.extend(
                [
                    f"pid={normalize_project_id(project_id) or ''}",
                    f"uid={normalize_user_id(user_id)}",
                    f"dv={str(data_version if data_version is not None else '1').strip() or '1'}",
                    f"mv={(model_version or 'default').strip().lower()}",
                ]
            )
        raw = "::".join(parts)
        return hashlib.sha256(raw.encode("utf-8")).hexdigest()

    @staticmethod
    def _bucket(project_id: str) -> str:
        return project_id

    def _record_hit(self, project_id: str | None, tokens: int, cost: float) -> None:
        bucket = self._bucket(project_id)
        with self._lock:
            self._hits_by_project[bucket] = self._hits_by_project.get(bucket, 0) + 1
            self._tokens_by_project[bucket] = self._tokens_by_project.get(bucket, 0) + max(0, tokens)
            self._cost_by_project[bucket] = self._cost_by_project.get(bucket, 0.0) + max(0.0, cost)

    def _record_miss(self, project_id: str | None) -> None:
        bucket = self._bucket(project_id)
        with self._lock:
            self._misses_by_project[bucket] = self._misses_by_project.get(bucket, 0) + 1

    def get(
        self,
        key: str,
        *,
        project_id: str | None = None,
        embedding: list[float] | None = None,
        agent_name: str | None = None,
        threshold: float | None = None,
        user_id: str | None = None,
        data_version: str | int = "1",
        model_version: str | None = None,
        **kwargs: Any,
    ) -> CacheLookupResult:
        started = time.perf_counter()
        pid = normalize_project_id(project_id)
        if pid is None:
            # Fail closed: never execute semantic lookup without a project scope.
            return CacheLookupResult(
                hit=False,
                tier=self.tier,
                latency_ms=max(0, int((time.perf_counter() - started) * 1000)),
            )
        min_sim = threshold if threshold is not None else self.similarity_threshold
        prompt_hash = key

        # 1. Try PostgreSQL + pgvector
        if embedding and db is not None:
            try:
                vec_literal = _format_vector(embedding)
                params: list[Any] = [vec_literal, pid]
                clauses = ["(expires_at IS NULL OR expires_at > now())", "project_id = %s"]
                if agent_name:
                    clauses.append("agent_name = %s")
                    params.append(agent_name)
                params.extend([vec_literal, min_sim])
                where_sql = " AND ".join(clauses)

                with db.get_conn() as conn:
                    with conn.cursor() as cur:
                        cur.execute(
                            f"""
                            SELECT
                                id,
                                project_id,
                                prompt_hash,
                                agent_name,
                                response_payload,
                                tokens_saved,
                                cost_saved_usd,
                                hit_count,
                                expires_at,
                                created_at,
                                GREATEST(0.0, LEAST(1.0, 1.0 - (embedding <=> %s::vector))) AS similarity
                            FROM semantic_cache
                            WHERE {where_sql}
                              AND (1.0 - (embedding <=> %s::vector)) >= %s
                            ORDER BY similarity DESC
                            LIMIT 1
                            """,
                            tuple(params),
                        )
                        row = cur.fetchone()
                        if row:
                            cur.execute(
                                "UPDATE semantic_cache SET hit_count = hit_count + 1 WHERE id = %s",
                                (str(row["id"]),),
                            )
                            conn.commit()
                            tokens = int(row.get("tokens_saved") or 0)
                            cost = float(row.get("cost_saved_usd") or 0.0)
                            entry = CacheEntry(
                                key=str(row["prompt_hash"]),
                                value=row["response_payload"],
                                tier=self.tier,
                                project_id=str(row["project_id"]) if row.get("project_id") else None,
                                agent_name=str(row.get("agent_name") or ""),
                                tokens_saved=tokens,
                                cost_saved_usd=cost,
                                hit_count=int(row.get("hit_count") or 0) + 1,
                                created_at=row.get("created_at") or datetime.now(timezone.utc),
                                expires_at=row.get("expires_at"),
                            )
                            self._record_hit(pid, tokens, cost)
                            return CacheLookupResult(
                                hit=True,
                                tier=self.tier,
                                entry=entry,
                                similarity=round(float(row["similarity"]), 4),
                                latency_ms=max(1, int((time.perf_counter() - started) * 1000)),
                                tokens_saved=tokens,
                                cost_saved_usd=cost,
                            )
                        self._record_miss(pid)
                        return CacheLookupResult(
                            hit=False,
                            tier=self.tier,
                            latency_ms=max(1, int((time.perf_counter() - started) * 1000)),
                        )
            except Exception as exc:
                logger.debug("L2 pgvector lookup unavailable; falling back to in-memory: %s", exc)

        # 2. Graceful in-memory fallback (strictly project-scoped exact hash or cosine similarity)
        now = time.monotonic()
        expected_uid = normalize_user_id(user_id)
        expected_dv = str(data_version if data_version is not None else "1").strip() or "1"
        expected_mv = (model_version or "").strip().lower()
        best_match: tuple[CacheEntry, float] | None = None
        with self._lock:
            expired = [k for k, (_, _, exp) in self._fallback.items() if exp <= now]
            for k in expired:
                self._fallback.pop(k, None)

            for entry, vec, _ in self._fallback.values():
                if entry.project_id != pid:
                    continue
                if agent_name and entry.agent_name != agent_name:
                    continue
                meta = entry.metadata or {}
                if meta.get("user_id", "anon") != expected_uid:
                    continue
                if str(meta.get("data_version", "1")) != expected_dv:
                    continue
                if str(meta.get("model_version", "")).strip().lower() != expected_mv:
                    continue
                if entry.key == prompt_hash:
                    sim = 1.0
                elif embedding and vec:
                    sim = _cosine_similarity(embedding, vec)
                else:
                    continue
                if sim >= min_sim and (best_match is None or sim > best_match[1]):
                    best_match = (entry, sim)

            if best_match is not None:
                entry, sim = best_match
                entry.hit_count += 1
                self._record_hit(pid, entry.tokens_saved, entry.cost_saved_usd)
                return CacheLookupResult(
                    hit=True,
                    tier=self.tier,
                    entry=entry,
                    similarity=round(sim, 4),
                    latency_ms=max(0, int((time.perf_counter() - started) * 1000)),
                    tokens_saved=entry.tokens_saved,
                    cost_saved_usd=entry.cost_saved_usd,
                )

        self._record_miss(pid)
        return CacheLookupResult(
            hit=False,
            tier=self.tier,
            latency_ms=max(0, int((time.perf_counter() - started) * 1000)),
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
        prompt_text: str = "",
        embedding: list[float] | None = None,
        agent_name: str = "Supervisor",
        user_id: str | None = None,
        data_version: str | int = "1",
        model_version: str | None = None,
        **kwargs: Any,
    ) -> CacheEntry | None:
        pid = normalize_project_id(project_id)
        if pid is None:
            # Fail closed: refuse unscoped semantic cache writes.
            return None
        ttl = max(60, ttl_seconds if ttl_seconds is not None else self._default_ttl)
        now_utc = datetime.now(timezone.utc)
        expires_at = now_utc + timedelta(seconds=ttl)
        uid = normalize_user_id(user_id)
        dv = str(data_version if data_version is not None else "1").strip() or "1"
        mv = (model_version or "").strip()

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
                "user_id": uid,
                "data_version": dv,
                "model_version": mv,
            },
            created_at=now_utc,
            expires_at=expires_at,
        )

        # Persist to pgvector table when available
        if embedding and db is not None:
            try:
                payload_json = json.dumps(value)
                vec_literal = _format_vector(embedding)
                with db.get_conn() as conn:
                    with conn.cursor() as cur:
                        cur.execute(
                            """
                            INSERT INTO semantic_cache (
                                project_id, prompt_hash, prompt_text, embedding, agent_name,
                                response_payload, tokens_saved, cost_saved_usd, hit_count, expires_at
                            )
                            VALUES (%s, %s, %s, %s::vector, %s, %s::jsonb, %s, %s, 0, %s)
                            """,
                            (
                                pid,
                                key,
                                prompt_text or key,
                                vec_literal,
                                agent_name,
                                payload_json,
                                entry.tokens_saved,
                                entry.cost_saved_usd,
                                expires_at,
                            ),
                        )
                    conn.commit()
            except Exception as exc:
                logger.debug("L2 pgvector write unavailable; storing in fallback memory: %s", exc)

        # Keep in-memory fallback synchronized
        fallback_key = f"{pid}::u={uid}::a={agent_name}::dv={dv}::mv={mv.lower()}::{key}"
        with self._lock:
            self._fallback[fallback_key] = (entry, list(embedding) if embedding else [], time.monotonic() + ttl)
            if len(self._fallback) > 512:
                oldest = next(iter(self._fallback))
                self._fallback.pop(oldest, None)

        return entry

    def delete(self, key: str, *, project_id: str | None = None) -> bool:
        pid = normalize_project_id(project_id)
        if pid is None:
            return False
        deleted = False
        if db is not None:
            try:
                with db.get_conn() as conn:
                    with conn.cursor() as cur:
                        cur.execute(
                            "DELETE FROM semantic_cache WHERE prompt_hash = %s AND project_id = %s",
                            (key, pid),
                        )
                        deleted = (cur.rowcount or 0) > 0
                    conn.commit()
            except Exception as exc:
                logger.debug("L2 delete skipped (DB unavailable): %s", exc)

        with self._lock:
            matches = [
                k for k, (entry, _, _) in self._fallback.items()
                if entry.key == key and entry.project_id == pid
            ]
            for k in matches:
                self._fallback.pop(k, None)
                deleted = True
        return deleted

    def clear(self, *, project_id: str | None = None) -> int:
        removed_db = 0
        if db is not None:
            try:
                with db.get_conn() as conn:
                    with conn.cursor() as cur:
                        if project_id:
                            cur.execute("DELETE FROM semantic_cache WHERE project_id = %s", (project_id,))
                        else:
                            cur.execute("DELETE FROM semantic_cache")
                        removed_db = max(0, cur.rowcount or 0)
                    conn.commit()
            except Exception as exc:
                logger.debug("L2 clear skipped (DB unavailable): %s", exc)

        with self._lock:
            if project_id is None:
                removed_mem = len(self._fallback)
                self._fallback.clear()
                self._hits_by_project.clear()
                self._misses_by_project.clear()
                self._tokens_by_project.clear()
                self._cost_by_project.clear()
            else:
                matches = [k for k, (entry, _, _) in self._fallback.items() if entry.project_id == project_id]
                removed_mem = len(matches)
                for k in matches:
                    self._fallback.pop(k, None)
                self._hits_by_project.pop(project_id, None)
                self._misses_by_project.pop(project_id, None)
                self._tokens_by_project.pop(project_id, None)
                self._cost_by_project.pop(project_id, None)

        return max(removed_db, removed_mem)

    def stats(self, *, project_id: str | None = None) -> CacheTierStats:
        entries = 0
        db_loaded = False
        if db is not None:
            try:
                with db.get_conn() as conn:
                    with conn.cursor() as cur:
                        if project_id:
                            cur.execute(
                                "SELECT COUNT(*) AS cnt FROM semantic_cache WHERE project_id = %s AND (expires_at IS NULL OR expires_at > now())",
                                (project_id,),
                            )
                        else:
                            cur.execute(
                                "SELECT COUNT(*) AS cnt FROM semantic_cache WHERE expires_at IS NULL OR expires_at > now()"
                            )
                        row = cur.fetchone()
                        entries = int(row["cnt"]) if row else 0
                        db_loaded = True
            except Exception:
                db_loaded = False
        if not db_loaded:
            with self._lock:
                if project_id:
                    entries = sum(1 for entry, _, _ in self._fallback.values() if entry.project_id == project_id)
                else:
                    entries = len(self._fallback)

        with self._lock:
            if project_id is None:
                hits = sum(self._hits_by_project.values())
                misses = sum(self._misses_by_project.values())
                tokens = sum(self._tokens_by_project.values())
                cost = sum(self._cost_by_project.values())
            else:
                hits = self._hits_by_project.get(project_id, 0)
                misses = self._misses_by_project.get(project_id, 0)
                tokens = self._tokens_by_project.get(project_id, 0)
                cost = self._cost_by_project.get(project_id, 0.0)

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
