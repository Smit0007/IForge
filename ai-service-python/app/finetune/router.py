"""LLMRouter querying model_registry (with in-memory default fallback)."""

from __future__ import annotations

import json
import logging
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import datetime, timezone
from functools import lru_cache
from threading import RLock
from typing import Any
from uuid import UUID, uuid4

from app import db
from app.config import get_settings
from app.finetune.gemini_client import GeminiClient
from app.finetune.vllm_client import VLLMClient
from app.routing.domain_classifier import (
    SUPPORTED_DOMAINS,
    DomainClassification,
    classify_domain,
    normalize_domain,
)
from app.routing.routing_log import (
    RoutingDecisionLog,
    RoutingDecisionLogger,
    get_routing_logger,
)

logger = logging.getLogger(__name__)

_DEFAULT_MODEL_ID = UUID("00000000-0000-4000-8000-000000000001")


@dataclass
class ResolvedModel:
    id: UUID
    name: str
    version: str
    provider: str
    endpoint_url: str | None
    base_model: str
    target_agent: str
    status: str
    is_default: bool
    eval_score: float | None = None
    lora_config: dict[str, Any] = field(default_factory=dict)
    routing_source: str = "default"

    def to_routing_meta(self) -> dict[str, Any]:
        return {
            "model_name": self.name,
            "model_version": self.version,
            "provider": self.provider,
            "routing_source": self.routing_source,
            "base_model": self.base_model,
        }


def _baseline_critic_row() -> dict[str, Any]:
    now = datetime.now(timezone.utc)
    return {
        "id": _DEFAULT_MODEL_ID,
        "name": "critic-base",
        "version": "1.0.0",
        "provider": "LOCAL",
        "endpoint_url": None,
        "base_model": "meta-llama/Llama-3.1-8B-Instruct",
        "target_agent": "Critic",
        "status": "ACTIVE",
        "is_default": True,
        "eval_score": None,
        "lora_config": {},
        "created_at": now,
        "updated_at": now,
    }


def _normalize_row(row: dict[str, Any]) -> dict[str, Any]:
    raw_id = row.get("id")
    model_id = raw_id if isinstance(raw_id, UUID) else UUID(str(raw_id))
    lora_cfg = row.get("lora_config")
    if isinstance(lora_cfg, str):
        try:
            lora_cfg = json.loads(lora_cfg)
        except json.JSONDecodeError:
            lora_cfg = {}
    elif not isinstance(lora_cfg, dict):
        lora_cfg = {}
    eval_raw = row.get("eval_score")
    eval_score = float(eval_raw) if eval_raw is not None else None
    now = datetime.now(timezone.utc)
    return {
        "id": model_id,
        "name": str(row.get("name") or ""),
        "version": str(row.get("version") or "1.0.0"),
        "provider": str(row.get("provider") or "LOCAL").upper(),
        "endpoint_url": row.get("endpoint_url"),
        "base_model": str(row.get("base_model") or ""),
        "target_agent": str(row.get("target_agent") or "Critic"),
        "status": str(row.get("status") or "STAGING").upper(),
        "is_default": bool(row.get("is_default", False)),
        "eval_score": eval_score,
        "lora_config": lora_cfg,
        "created_at": row.get("created_at") or now,
        "updated_at": row.get("updated_at") or now,
    }


def validate_adapter_compatibility(
    *,
    target_base_model: str,
    adapter_base_model: str | None = None,
    adapter_base_revision: str | None = None,
    expected_base_revision: str | None = None,
    adapter_lora_rank: int | None = None,
    max_lora_rank: int | None = None,
    adapter_path: str | None = None,
) -> tuple[bool, str | None]:
    """Validate that an adapter is compatible with the target serving base model and config."""
    if adapter_base_model is not None and adapter_base_model.strip():
        if adapter_base_model.strip() != target_base_model.strip():
            return (
                False,
                f"base_model_mismatch: adapter={adapter_base_model.strip()} target={target_base_model.strip()}",
            )
    if expected_base_revision and adapter_base_revision:
        if adapter_base_revision.strip() != expected_base_revision.strip():
            return (
                False,
                f"base_revision_mismatch: adapter={adapter_base_revision.strip()} expected={expected_base_revision.strip()}",
            )
    if adapter_lora_rank is not None and max_lora_rank is not None:
        if int(adapter_lora_rank) > int(max_lora_rank):
            return (
                False,
                f"lora_rank_exceeded: adapter={int(adapter_lora_rank)} max={int(max_lora_rank)}",
            )
    if adapter_path:
        from pathlib import Path

        cfg_path = Path(adapter_path) / "adapter_config.json"
        if not cfg_path.is_file():
            return (False, f"adapter_artifact_missing: {cfg_path.name} not found")
        try:
            data = json.loads(cfg_path.read_text(encoding="utf-8"))
            if not isinstance(data, dict):
                return (False, "adapter_config_invalid: expected JSON object")
        except Exception as exc:
            return (False, f"adapter_config_unreadable: {type(exc).__name__}")
    return (True, None)


def resolve_serving_model_id(
    *,
    base_model: str,
    selected_adapter_id: str | None,
    served_model_name: str | None = None,
    model_lora_config: dict[str, Any] | None = None,
) -> str:
    """Map a registered adapter identifier to the actual vLLM-served model name."""
    if not selected_adapter_id:
        return base_model
    if served_model_name and served_model_name.strip():
        return served_model_name.strip()
    if model_lora_config:
        mapped = model_lora_config.get("served_model_name") or model_lora_config.get("adapter_model_id")
        if isinstance(mapped, str) and mapped.strip():
            return mapped.strip()
        aliases = model_lora_config.get("adapter_aliases")
        if isinstance(aliases, dict):
            alias = aliases.get(selected_adapter_id)
            if isinstance(alias, str) and alias.strip():
                return alias.strip()
    return selected_adapter_id


class LLMRouter:
    """Routes agent LLM calls to the active model_registry entry with graceful fallbacks."""

    def __init__(
        self,
        vllm_client: VLLMClient | None = None,
        gemini_client: GeminiClient | None = None,
        routing_logger: RoutingDecisionLogger | None = None,
    ) -> None:
        settings = get_settings()
        self._vllm = vllm_client or VLLMClient(timeout_seconds=settings.vllm_timeout_seconds)
        self._gemini = gemini_client or GeminiClient(
            api_key=settings.gemini_api_key,
            model=settings.gemini_chat_model,
            timeout_seconds=settings.vllm_timeout_seconds,
        )
        self._routing_logger = routing_logger or get_routing_logger()
        self._lock = RLock()
        self._memory_models: list[dict[str, Any]] = [_baseline_critic_row()]

    def list_models(self) -> list[dict[str, Any]]:
        try:
            with db.get_conn() as conn:
                with conn.cursor() as cur:
                    cur.execute(
                        """
                        SELECT
                            id, name, version, provider, endpoint_url, base_model,
                            target_agent, status, is_default, eval_score, lora_config,
                            created_at, updated_at
                        FROM model_registry
                        ORDER BY is_default DESC, updated_at DESC
                        """
                    )
                    rows = list(cur.fetchall())
            if rows:
                return [_normalize_row(r) for r in rows]
        except Exception as exc:
            logger.debug("model_registry list query unavailable; using in-memory store: %s", exc)
        with self._lock:
            return [dict(m) for m in self._memory_models]

    def create_model(self, payload: dict[str, Any]) -> dict[str, Any]:
        now = datetime.now(timezone.utc)
        model_id = uuid4()
        entry = {
            "id": model_id,
            "name": str(payload["name"]).strip(),
            "version": str(payload["version"]).strip(),
            "provider": str(payload["provider"]).upper().strip(),
            "endpoint_url": payload.get("endpoint_url"),
            "base_model": str(payload["base_model"]).strip(),
            "target_agent": str(payload.get("target_agent") or "Critic").strip(),
            "status": str(payload.get("status") or "STAGING").upper().strip(),
            "is_default": bool(payload.get("is_default", False)),
            "eval_score": payload.get("eval_score"),
            "lora_config": payload.get("lora_config") or {},
            "created_at": now,
            "updated_at": now,
        }

        try:
            with db.get_conn() as conn:
                with conn.cursor() as cur:
                    if entry["is_default"]:
                        cur.execute(
                            """
                            UPDATE model_registry
                            SET is_default = FALSE, updated_at = NOW()
                            WHERE target_agent = %s AND is_default = TRUE
                            """,
                            (entry["target_agent"],),
                        )
                    cur.execute(
                        """
                        INSERT INTO model_registry (
                            id, name, version, provider, endpoint_url, base_model,
                            target_agent, status, is_default, eval_score, lora_config,
                            created_at, updated_at
                        )
                        VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s::jsonb, %s, %s)
                        RETURNING
                            id, name, version, provider, endpoint_url, base_model,
                            target_agent, status, is_default, eval_score, lora_config,
                            created_at, updated_at
                        """,
                        (
                            str(entry["id"]),
                            entry["name"],
                            entry["version"],
                            entry["provider"],
                            entry["endpoint_url"],
                            entry["base_model"],
                            entry["target_agent"],
                            entry["status"],
                            entry["is_default"],
                            entry["eval_score"],
                            json.dumps(entry["lora_config"]),
                            entry["created_at"],
                            entry["updated_at"],
                        ),
                    )
                    row = cur.fetchone()
                conn.commit()
            if row is not None:
                return _normalize_row(row)
        except Exception as exc:
            logger.debug("model_registry insert unavailable; storing in memory: %s", exc)

        with self._lock:
            if entry["is_default"]:
                for m in self._memory_models:
                    if m["target_agent"] == entry["target_agent"]:
                        m["is_default"] = False
            self._memory_models.insert(0, entry)
        return dict(entry)

    def activate_model(self, model_id: UUID) -> dict[str, Any] | None:
        try:
            with db.get_conn() as conn:
                with conn.cursor() as cur:
                    cur.execute("SELECT target_agent FROM model_registry WHERE id = %s", (str(model_id),))
                    target = cur.fetchone()
                    if target is None:
                        return None
                    target_agent = str(target["target_agent"])
                    cur.execute(
                        """
                        UPDATE model_registry
                        SET is_default = FALSE, updated_at = NOW()
                        WHERE target_agent = %s AND is_default = TRUE
                        """,
                        (target_agent,),
                    )
                    cur.execute(
                        """
                        UPDATE model_registry
                        SET status = 'ACTIVE', is_default = TRUE, updated_at = NOW()
                        WHERE id = %s
                        RETURNING
                            id, name, version, provider, endpoint_url, base_model,
                            target_agent, status, is_default, eval_score, lora_config,
                            created_at, updated_at
                        """,
                        (str(model_id),),
                    )
                    row = cur.fetchone()
                conn.commit()
            if row is not None:
                return _normalize_row(row)
        except Exception as exc:
            logger.debug("model_registry activate unavailable; updating in-memory store: %s", exc)

        now = datetime.now(timezone.utc)
        with self._lock:
            found = next((m for m in self._memory_models if m["id"] == model_id), None)
            if found is None:
                return None
            target_agent = found["target_agent"]
            for m in self._memory_models:
                if m["target_agent"] == target_agent:
                    m["is_default"] = False
            found["status"] = "ACTIVE"
            found["is_default"] = True
            found["updated_at"] = now
            return dict(found)

    def resolve(self, agent_name: str) -> ResolvedModel:
        try:
            with db.get_conn() as conn:
                with conn.cursor() as cur:
                    cur.execute(
                        """
                        SELECT
                            id, name, version, provider, endpoint_url, base_model,
                            target_agent, status, is_default, eval_score, lora_config
                        FROM model_registry
                        WHERE target_agent = %s AND status = 'ACTIVE'
                        ORDER BY is_default DESC, updated_at DESC
                        LIMIT 1
                        """,
                        (agent_name,),
                    )
                    row = cur.fetchone()
            if row is not None:
                norm = _normalize_row(row)
                return ResolvedModel(
                    id=norm["id"],
                    name=norm["name"],
                    version=norm["version"],
                    provider=norm["provider"],
                    endpoint_url=norm["endpoint_url"],
                    base_model=norm["base_model"],
                    target_agent=norm["target_agent"],
                    status=norm["status"],
                    is_default=norm["is_default"],
                    eval_score=norm["eval_score"],
                    lora_config=norm["lora_config"],
                    routing_source="model_registry",
                )
        except Exception as exc:
            logger.debug("model_registry lookup skipped for %s: %s", agent_name, exc)

        with self._lock:
            active = [
                m
                for m in self._memory_models
                if m["target_agent"] == agent_name and m["status"] == "ACTIVE"
            ]
            if active:
                active.sort(key=lambda x: (not x["is_default"],), reverse=False)
                chosen = active[0]
                return ResolvedModel(
                    id=chosen["id"],
                    name=chosen["name"],
                    version=chosen["version"],
                    provider=chosen["provider"],
                    endpoint_url=chosen["endpoint_url"],
                    base_model=chosen["base_model"],
                    target_agent=chosen["target_agent"],
                    status=chosen["status"],
                    is_default=chosen["is_default"],
                    eval_score=chosen["eval_score"],
                    lora_config=chosen["lora_config"],
                    routing_source="in_memory",
                )

        base = _baseline_critic_row()
        return ResolvedModel(
            id=base["id"],
            name=base["name"],
            version=base["version"],
            provider=base["provider"],
            endpoint_url=base["endpoint_url"],
            base_model=base["base_model"],
            target_agent=agent_name,
            status=base["status"],
            is_default=True,
            eval_score=base["eval_score"],
            lora_config=base["lora_config"],
            routing_source="default_fallback",
        )

    def generate(
        self,
        *,
        agent_name: str,
        system_prompt: str,
        user_prompt: str,
        fallback: str,
        domain: str | None = None,
        adapter_id: str | None = None,
        adapter_version: str | None = None,
        served_model_name: str | None = None,
        adapter_base_model: str | None = None,
        adapter_base_revision: str | None = None,
        expected_base_revision: str | None = None,
        adapter_lora_rank: int | None = None,
        max_lora_rank: int | None = None,
        adapter_path: str | None = None,
        deployment_status: str | None = None,
        explicit_domain: str | None = None,
        confidence: float | None = None,
        confidence_threshold: float = 0.6,
        adapter_loader: Callable[[str, str | None, str], Any] | None = None,
    ) -> tuple[str, int, dict[str, Any]]:
        """Invoke the routed model provider for an agent with clean fallback.

        Supports optional domain-aware adapter routing:
        - High-confidence supported domain with APPROVED/ACTIVE adapter -> select adapter.
        - High-confidence without adapter, low-confidence, unsupported domain, or adapter
          load failure -> fallback to base model chain (vLLM/TGI -> OpenAI -> Gemini -> offline).
        """
        model = self.resolve(agent_name)
        meta = model.to_routing_meta()

        # Resolve domain classification when caller supplies domain hints or requests routing.
        classification: DomainClassification
        if explicit_domain is not None and explicit_domain.strip():
            classification = classify_domain(user_prompt, explicit_domain=explicit_domain)
        elif domain is not None and domain.strip():
            norm_domain = normalize_domain(domain)
            inferred = classify_domain(user_prompt)
            classification = DomainClassification(
                primary_domain=norm_domain,
                secondary_domain=inferred.secondary_domain if inferred.is_multi_domain else None,
                confidence=float(confidence) if confidence is not None else 1.0,
                task_type=inferred.task_type,
                is_multi_domain=inferred.is_multi_domain,
                source="caller",
            )
        else:
            classification = classify_domain(user_prompt)
            if confidence is not None:
                classification = DomainClassification(
                    primary_domain=classification.primary_domain,
                    secondary_domain=classification.secondary_domain,
                    confidence=float(confidence),
                    task_type=classification.task_type,
                    is_multi_domain=classification.is_multi_domain,
                    source=classification.source,
                )

        domain_meta: dict[str, Any] = {
            "domain": classification.primary_domain,
            "secondary_domain": classification.secondary_domain,
            "confidence": classification.confidence,
            "task_type": classification.task_type,
            "is_multi_domain": classification.is_multi_domain,
            "adapter_id": None,
            "adapter_version": None,
            "fallback_reason": None,
        }
        meta = {**meta, **domain_meta}

        fallback_reason: str | None = None
        selected_adapter_id: str | None = None
        selected_adapter_version: str | None = None

        status_upper = (deployment_status or "").strip().upper()
        is_supported = classification.primary_domain in SUPPORTED_DOMAINS
        is_high_confidence = classification.confidence >= confidence_threshold
        is_adapter_active = status_upper in {"APPROVED", "ACTIVE"}

        if not is_supported:
            fallback_reason = "unsupported_domain"
        elif not is_high_confidence:
            fallback_reason = "low_confidence"
        elif not adapter_id:
            fallback_reason = "no_adapter_available"
        elif not is_adapter_active:
            fallback_reason = "adapter_not_active"
        else:
            compatible, compat_reason = validate_adapter_compatibility(
                target_base_model=model.base_model,
                adapter_base_model=adapter_base_model,
                adapter_base_revision=adapter_base_revision,
                expected_base_revision=expected_base_revision,
                adapter_lora_rank=adapter_lora_rank,
                max_lora_rank=max_lora_rank,
                adapter_path=adapter_path,
            )
            if not compatible:
                fallback_reason = compat_reason
            else:
                try:
                    if adapter_loader is not None:
                        adapter_loader(adapter_id, adapter_version, classification.primary_domain)
                    selected_adapter_id = adapter_id
                    selected_adapter_version = adapter_version
                    meta = {
                        **meta,
                        "adapter_id": selected_adapter_id,
                        "adapter_version": selected_adapter_version,
                        "routing_source": "adapter",
                        "fallback_reason": None,
                    }
                except Exception as exc:
                    logger.warning(
                        "Adapter load failed for %s (domain=%s, adapter=%s): %s",
                        agent_name,
                        classification.primary_domain,
                        adapter_id,
                        exc,
                    )
                    fallback_reason = f"adapter_load_failure: {exc}"

        if fallback_reason is not None:
            meta = {**meta, "fallback_reason": fallback_reason}

        def _log_and_return(text: str, tokens: int, final_meta: dict[str, Any]) -> tuple[str, int, dict[str, Any]]:
            self._routing_logger.record(
                RoutingDecisionLog(
                    base_model=model.base_model,
                    adapter_id=selected_adapter_id,
                    adapter_version=selected_adapter_version,
                    domain=classification.primary_domain,
                    confidence=classification.confidence,
                    fallback_reason=fallback_reason,
                    provider=final_meta.get("provider"),
                    routing_source=final_meta.get("routing_source"),
                    is_multi_domain=classification.is_multi_domain,
                    secondary_domain=classification.secondary_domain,
                    explicit_domain=explicit_domain,
                )
            )
            return text, tokens, final_meta

        # If an adapter was selected and a remote endpoint is configured, invoke it with the mapped vLLM model ID.
        if model.provider in {"VLLM", "TGI"} and model.endpoint_url:
            vllm_model_id = resolve_serving_model_id(
                base_model=model.base_model,
                selected_adapter_id=selected_adapter_id,
                served_model_name=served_model_name,
                model_lora_config=model.lora_config,
            )
            result = self._vllm.chat_completion(
                endpoint_url=model.endpoint_url,
                provider=model.provider,
                model=vllm_model_id,
                system_prompt=system_prompt,
                user_prompt=user_prompt,
            )
            if result is not None:
                return _log_and_return(result[0], result[1], {**meta, "serving_model_id": vllm_model_id})
            vllm_err = getattr(self._vllm, "last_error", None)
            if vllm_err:
                fallback_reason = vllm_err
            meta = {
                **meta,
                "routing_source": f"{model.routing_source}_fallback",
                "serving_model_id": vllm_model_id,
                "fallback_reason": fallback_reason or "vllm_call_failed",
            }

        settings = get_settings()
        if settings.openai_api_key and (
            model.provider == "OPENAI" or model.provider in {"VLLM", "TGI"}
        ):
            try:
                from openai import OpenAI

                client = OpenAI(api_key=settings.openai_api_key)
                openai_model = (
                    model.base_model
                    if model.provider == "OPENAI" and model.base_model
                    else settings.openai_chat_model
                )
                resp = client.chat.completions.create(
                    model=openai_model,
                    messages=[
                        {"role": "system", "content": system_prompt},
                        {"role": "user", "content": user_prompt},
                    ],
                    temperature=0.2,
                    max_tokens=500,
                )
                content = (resp.choices[0].message.content or "").strip()
                tokens = resp.usage.total_tokens if resp.usage else max(1, len(content) // 4)
                if content:
                    openai_meta = {
                        **meta,
                        "provider": "OPENAI",
                        "model_name": openai_model,
                        "routing_source": meta["routing_source"]
                        if model.provider == "OPENAI" or selected_adapter_id
                        else "openai_fallback",
                    }
                    return _log_and_return(content, tokens, openai_meta)
            except Exception as exc:
                logger.warning("OpenAI routed call failed for %s: %s", agent_name, exc)
                meta = {**meta, "routing_source": f"{model.routing_source}_fallback"}

        gemini_key = self._gemini.api_key or (settings.gemini_api_key or "").strip() or None
        if gemini_key:
            gemini_client = (
                self._gemini
                if self._gemini.is_available
                else GeminiClient(
                    api_key=gemini_key,
                    model=settings.gemini_chat_model,
                    timeout_seconds=settings.vllm_timeout_seconds,
                )
            )
            gemini_result = gemini_client.generate_content(
                system_prompt=system_prompt,
                user_prompt=user_prompt,
            )
            if gemini_result is not None:
                gemini_meta = {
                    **meta,
                    "provider": "GEMINI",
                    "model_name": gemini_client.model,
                    "routing_source": meta["routing_source"]
                    if model.provider == "GEMINI" or selected_adapter_id
                    else "gemini_fallback",
                }
                return _log_and_return(gemini_result[0], gemini_result[1], gemini_meta)
            meta = {**meta, "routing_source": f"{model.routing_source}_fallback"}

        return _log_and_return(fallback, max(1, len(fallback) // 4), meta)


@lru_cache
def get_llm_router() -> LLMRouter:
    return LLMRouter()
