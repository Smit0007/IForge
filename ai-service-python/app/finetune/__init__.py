"""AgentForge Phase 4 — Fine-Tuning, Dataset Export & LLM Routing."""

from __future__ import annotations

from typing import Any

__all__ = [
    "LLMRouter",
    "ResolvedModel",
    "VLLMClient",
    "export_dataset",
    "get_llm_router",
]


def __getattr__(name: str) -> Any:
    if name == "export_dataset":
        from app.finetune.exporter import export_dataset

        return export_dataset
    if name in {"LLMRouter", "ResolvedModel", "get_llm_router"}:
        from app.finetune import router

        return getattr(router, name)
    if name == "VLLMClient":
        from app.finetune.vllm_client import VLLMClient

        return VLLMClient
    raise AttributeError(f"module {__name__!r} has no attribute {name!r}")
