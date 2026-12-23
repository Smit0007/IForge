"""Dataset export pipeline from agent_executions (joined with tasks) to JSONL SFT format."""

from __future__ import annotations

import hashlib
import json
import logging
import re
from datetime import datetime, timezone
from pathlib import Path
from typing import Any
from uuid import UUID, uuid4

try:
    from app import db
except ModuleNotFoundError:  # pragma: no cover - optional DB drivers in unit tests
    db = None  # type: ignore[assignment]
try:
    from app.config import get_settings
except ModuleNotFoundError:  # pragma: no cover - optional pydantic_settings in unit tests
    get_settings = None  # type: ignore[assignment]

logger = logging.getLogger(__name__)

_PII_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("[REDACTED_EMAIL]", re.compile(r"\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b")),
    ("[REDACTED_BEARER]", re.compile(r"\bBearer\s+[A-Za-z0-9\-._~+/]+=*", re.IGNORECASE)),
    ("[REDACTED_API_KEY]", re.compile(r"\bsk-[A-Za-z0-9_-]{16,}\b")),
    ("[REDACTED_API_KEY]", re.compile(r"\bAIza[0-9A-Za-z_-]{20,}\b")),
    ("[REDACTED_SSN]", re.compile(r"\b\d{3}-\d{2}-\d{4}\b")),
    (
        "[REDACTED_PHONE]",
        re.compile(r"(?<!\w)(?:\+?\d{1,3}[\s.-]?)?(?:\(\d{3}\)|\d{3})[\s.-]?\d{3}[\s.-]?\d{4}(?!\w)"),
    ),
)


def redact_pii(text: str) -> str:
    """Scrub common PII and secret patterns from text before exporting fine-tuning JSONL."""
    if not text:
        return ""
    scrubbed = text
    for replacement, pattern in _PII_PATTERNS:
        scrubbed = pattern.sub(replacement, scrubbed)
    return scrubbed

_SYSTEM_PROMPTS: dict[str, str] = {
    "Supervisor": "You are the Supervisor agent coordinating a multi-agent workflow.",
    "Research": "You are the Research agent distilling grounded findings from retrieved chunks.",
    "Data Analysis": "You are the Data Analysis agent extracting quantitative signals and risks.",
    "Strategy": "You are the Strategy agent proposing a prioritized, measurable action plan.",
    "Critic": "You are the Critic agent validating soundness, evidence coverage, and key risks.",
    "Resolution": "You are the Resolution agent synthesizing an executive-ready final answer.",
}


def _row_to_sft_record(row: dict[str, Any]) -> dict[str, Any]:
    agent = str(row.get("agent_name") or "Critic")
    system_prompt = _SYSTEM_PROMPTS.get(agent, f"You are the {agent} agent in AgentForge.")
    objective = str(row.get("objective") or "").strip()
    input_summary = str(row.get("input_summary") or "").strip()
    user_content = (
        f"Objective: {objective}\nContext: {input_summary}"
        if objective and input_summary
        else (input_summary or objective or "Evaluate the task execution step.")
    )
    output_content = str(row.get("output_summary") or "").strip()

    created_at = row.get("created_at")
    created_iso = created_at.isoformat() if isinstance(created_at, datetime) else str(created_at or "")

    return {
        "messages": [
            {"role": "system", "content": redact_pii(system_prompt)},
            {"role": "user", "content": redact_pii(user_content)},
            {"role": "assistant", "content": redact_pii(output_content)},
        ],
        "metadata": {
            "execution_id": str(row.get("id") or ""),
            "task_id": str(row.get("task_id") or ""),
            "project_id": str(row.get("project_id") or "") or None,
            "agent_name": agent,
            "step_index": int(row.get("step_index") or 0),
            "model_used": row.get("model_used"),
            "cache_tier": row.get("cache_tier") or "NONE",
            "latency_ms": int(row.get("latency_ms") or 0),
            "tokens_used": int(row.get("tokens_used") or 0),
            "status": row.get("status") or "COMPLETED",
            "created_at": created_iso,
        },
    }


def _sample_records(agent_name: str | None, project_id: UUID | None, limit: int) -> list[dict[str, Any]]:
    """Deterministic fallback records used when PostgreSQL is unreachable."""
    target_agent = agent_name or "Critic"
    now_iso = datetime.now(timezone.utc).isoformat()
    proj_str = str(project_id) if project_id else None
    templates = [
        {
            "id": "00000000-0000-4000-8000-000000000101",
            "task_id": "00000000-0000-4000-8000-000000000201",
            "project_id": proj_str,
            "agent_name": target_agent,
            "step_index": 5,
            "objective": "Reduce Q3 cloud inference latency while preserving validation quality.",
            "input_summary": "Strategy proposes routing Critic validation to a 4-bit QLoRA Llama-3.1-8B served on vLLM.",
            "output_summary": (
                "Approved with note: routing Critic to a dedicated vLLM LoRA adapter lowers p95 latency "
                "and cost; verify fallback to baseline model if eval_score dips below 0.85."
            ),
            "model_used": "critic-base",
            "cache_tier": "NONE",
            "latency_ms": 148,
            "tokens_used": 182,
            "status": "COMPLETED",
            "created_at": now_iso,
        },
        {
            "id": "00000000-0000-4000-8000-000000000102",
            "task_id": "00000000-0000-4000-8000-000000000202",
            "project_id": proj_str,
            "agent_name": target_agent,
            "step_index": 5,
            "objective": "Audit enterprise onboarding SOP against grounded PDF excerpts.",
            "input_summary": "3 pgvector chunks matched; Strategy omits SOC2 retention window verification.",
            "output_summary": (
                "Needs tightening: strategy covers SSO and RBAC milestones well, but lacks explicit "
                "SOC2 evidence retention check against chunk #2."
            ),
            "model_used": "critic-base",
            "cache_tier": "L2_SEMANTIC",
            "latency_ms": 94,
            "tokens_used": 144,
            "status": "COMPLETED",
            "created_at": now_iso,
        },
        {
            "id": "00000000-0000-4000-8000-000000000103",
            "task_id": "00000000-0000-4000-8000-000000000203",
            "project_id": proj_str,
            "agent_name": target_agent,
            "step_index": 5,
            "objective": "Prioritize Q4 retention initiatives from support ticket analytics.",
            "input_summary": "Data Analysis highlights 28% churn spike among workspaces without document uploads.",
            "output_summary": (
                "Approved: onboarding nudge targeting zero-upload workspaces directly addresses the "
                "primary churn driver; add a 14-day activation KPI before rollout."
            ),
            "model_used": "critic-base",
            "cache_tier": "NONE",
            "latency_ms": 131,
            "tokens_used": 165,
            "status": "COMPLETED",
            "created_at": now_iso,
        },
    ]
    return [_row_to_sft_record(row) for row in templates[: max(1, limit)]]


def _query_executions(
    *,
    project_id: UUID | None,
    agent_name: str | None,
    status: str | None,
    limit: int,
) -> list[dict[str, Any]]:
    clauses: list[str] = ["ae.output_summary IS NOT NULL", "LENGTH(TRIM(ae.output_summary)) > 0"]
    params: list[Any] = []

    if project_id is not None:
        clauses.append("t.project_id = %s")
        params.append(str(project_id))
    if agent_name:
        clauses.append("ae.agent_name = %s")
        params.append(agent_name)
    if status:
        clauses.append("ae.status = %s")
        params.append(status.upper())

    where_sql = " AND ".join(clauses)
    params.append(max(1, min(limit, 10000)))

    sql = f"""
        SELECT
            ae.id,
            ae.task_id,
            t.project_id,
            t.objective,
            ae.agent_name,
            ae.step_index,
            ae.input_summary,
            ae.output_summary,
            ae.model_used,
            ae.cache_tier,
            ae.latency_ms,
            ae.tokens_used,
            ae.status,
            ae.created_at
        FROM agent_executions ae
        JOIN tasks t ON t.id = ae.task_id
        WHERE {where_sql}
        ORDER BY ae.created_at DESC
        LIMIT %s
    """
    if db is None:
        raise RuntimeError("Database connection is not available")
    with db.get_conn() as conn:
        with conn.cursor() as cur:
            cur.execute(sql, tuple(params))
            return list(cur.fetchall())


def _record_export_metadata(
    *,
    export_id: UUID,
    project_id: UUID | None,
    agent_name: str | None,
    fmt: str,
    record_count: int,
    file_path: str,
    created_by: UUID | None,
    created_at: datetime,
) -> None:
    if db is None:
        return
    try:
        with db.get_conn() as conn:
            with conn.cursor() as cur:
                cur.execute(
                    """
                    INSERT INTO dataset_exports (
                        id, project_id, agent_name, format, record_count, file_path, created_by, created_at
                    )
                    VALUES (%s, %s, %s, %s, %s, %s, %s, %s)
                    """,
                    (
                        str(export_id),
                        str(project_id) if project_id else None,
                        agent_name,
                        fmt,
                        record_count,
                        file_path,
                        str(created_by) if created_by else None,
                        created_at,
                    ),
                )
            conn.commit()
    except Exception as exc:
        logger.debug("dataset_exports DB insert skipped (offline/degraded): %s", exc)


def export_dataset(
    *,
    project_id: UUID | None = None,
    agent_name: str | None = None,
    status: str | None = "COMPLETED",
    limit: int = 500,
    fmt: str = "jsonl",
    created_by: UUID | None = None,
    exports_dir: str | Path | None = None,
) -> dict[str, Any]:
    """Export agent_executions to a JSONL SFT file under exports/ and log in dataset_exports."""
    export_id = uuid4()
    created_at = datetime.now(timezone.utc)
    normalized_fmt = (fmt or "jsonl").lower().strip()
    if normalized_fmt != "jsonl":
        normalized_fmt = "jsonl"

    records: list[dict[str, Any]]
    try:
        rows = _query_executions(
            project_id=project_id,
            agent_name=agent_name,
            status=status,
            limit=limit,
        )
        records = [_row_to_sft_record(r) for r in rows]
    except Exception as exc:
        logger.warning("Database unavailable during dataset export; using deterministic samples: %s", exc)
        records = _sample_records(agent_name=agent_name, project_id=project_id, limit=limit)

    default_exports_dir = get_settings().exports_dir if get_settings is not None else "exports"
    out_dir = Path(exports_dir or default_exports_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    agent_slug = (agent_name or "all").lower().replace(" ", "_")
    stamp = created_at.strftime("%Y%m%dT%H%M%SZ")
    file_path = out_dir / f"sft_{agent_slug}_{stamp}_{str(export_id)[:8]}.{normalized_fmt}"

    hasher = hashlib.sha256()
    with file_path.open("w", encoding="utf-8", newline="\n") as handle:
        for rec in records:
            line = json.dumps(rec, ensure_ascii=False) + "\n"
            handle.write(line)
            hasher.update(line.encode("utf-8"))
    dataset_sha256 = hasher.hexdigest()

    relative_or_str = file_path.as_posix()
    _record_export_metadata(
        export_id=export_id,
        project_id=project_id,
        agent_name=agent_name,
        fmt=normalized_fmt,
        record_count=len(records),
        file_path=relative_or_str,
        created_by=created_by,
        created_at=created_at,
    )

    return {
        "id": export_id,
        "project_id": project_id,
        "agent_name": agent_name,
        "format": normalized_fmt,
        "record_count": len(records),
        "file_path": relative_or_str,
        "sha256": dataset_sha256,
        "created_at": created_at,
        "preview": records[:5],
    }
