"""Shared LangGraph state definitions for the 6-agent pipeline."""

from __future__ import annotations

from typing import Any, TypedDict


PIPELINE_ORDER: list[str] = [
    "Supervisor",
    "Research",
    "Data Analysis",
    "Strategy",
    "Critic",
    "Resolution",
]


class AgentState(TypedDict, total=False):
    task_id: str
    project_id: str
    prompt: str
    title: str | None

    retrieved_chunks: list[dict[str, Any]]
    plan: list[str]
    research_notes: str
    data_insights: str
    strategy: str
    critic_feedback: str
    critic_approved: bool
    critic_routing_meta: dict[str, Any]
    final_answer: str

    step_index: int
    total_tokens: int
    cache_hits: int
    total_tokens_saved: int
    total_cost_saved_usd: float
    node_cache_meta: dict[str, dict[str, Any]]
    node_outputs: dict[str, str]
    error: str | None
