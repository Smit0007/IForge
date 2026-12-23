"""LangGraph StateGraph assembly and SSE streaming executor."""

from __future__ import annotations

import logging
import time
from collections.abc import Iterator
from uuid import UUID

from app.graph.nodes import NODE_FUNCTIONS
from app.graph.state import AgentState, PIPELINE_ORDER
from app.schemas import CacheTier, SseEventType, TaskStreamEvent

logger = logging.getLogger(__name__)


def build_workflow():
    """Compile the 6-agent LangGraph StateGraph (or return None if langgraph is unavailable)."""
    try:
        from langgraph.graph import END, StateGraph
    except ImportError:
        logger.warning("langgraph not installed; using sequential node runner")
        return None

    graph = StateGraph(AgentState)
    for name in PIPELINE_ORDER:
        graph.add_node(name, NODE_FUNCTIONS[name])

    graph.set_entry_point(PIPELINE_ORDER[0])
    for current, nxt in zip(PIPELINE_ORDER, PIPELINE_ORDER[1:]):
        graph.add_edge(current, nxt)
    graph.add_edge(PIPELINE_ORDER[-1], END)

    return graph.compile()


_COMPILED_GRAPH = build_workflow()


_TIER_TO_ENUM: dict[str, CacheTier] = {
    "L1": CacheTier.L1_EXACT,
    "L2": CacheTier.L2_SEMANTIC,
    "L3": CacheTier.L3_ARTIFACT,
    "NONE": CacheTier.NONE,
}


def _node_cache_info(delta: dict[str, object], node_name: str) -> tuple[str, CacheTier, int, float, bool]:
    cache_map = delta.get("node_cache_meta")
    meta = cache_map.get(node_name) if isinstance(cache_map, dict) else None
    if not isinstance(meta, dict):
        return "NONE", CacheTier.NONE, 0, 0.0, False
    short_tier = str(meta.get("cacheTier") or "NONE").upper()
    if short_tier not in _TIER_TO_ENUM:
        short_tier = "NONE"
    return (
        short_tier,
        _TIER_TO_ENUM[short_tier],
        int(meta.get("tokens_saved") or 0),
        round(float(meta.get("cost_saved_usd") or 0.0), 6),
        bool(meta.get("cacheHit", False)),
    )


def stream_task_execution(
    *,
    task_id: UUID,
    project_id: UUID,
    prompt: str,
    title: str | None = None,
) -> Iterator[TaskStreamEvent]:
    """Run the 6-agent pipeline and yield TaskStreamEvent frames in real time."""
    initial_state: AgentState = {
        "task_id": str(task_id),
        "project_id": str(project_id),
        "prompt": prompt,
        "title": title,
        "retrieved_chunks": [],
        "plan": [],
        "step_index": 0,
        "total_tokens": 0,
        "cache_hits": 0,
        "total_tokens_saved": 0,
        "total_cost_saved_usd": 0.0,
        "node_cache_meta": {},
        "node_outputs": {},
        "error": None,
    }

    yield TaskStreamEvent(
        taskId=task_id,
        eventType=SseEventType.CONNECTED,
        agentName="Supervisor",
        stepIndex=0,
        cacheTier=CacheTier.NONE,
        latencyMs=0,
        status="RUNNING",
        message="Connected to AgentForge LangGraph runtime.",
        metadata={"pipeline": PIPELINE_ORDER, "engine": "langgraph" if _COMPILED_GRAPH else "sequential"},
    )

    state: AgentState = dict(initial_state)
    total_start = time.perf_counter()

    try:
        if _COMPILED_GRAPH is not None:
            for step_idx, event in enumerate(_COMPILED_GRAPH.stream(initial_state, stream_mode="updates"), start=1):
                for node_name, delta in event.items():
                    if node_name not in NODE_FUNCTIONS:
                        continue
                    yield from _emit_node_events(task_id, node_name, step_idx, delta, state)
                    if isinstance(delta, dict):
                        state.update(delta)
        else:
            for step_idx, node_name in enumerate(PIPELINE_ORDER, start=1):
                started = time.perf_counter()
                yield TaskStreamEvent(
                    taskId=task_id,
                    eventType=SseEventType.NODE_STARTED,
                    agentName=node_name,
                    stepIndex=step_idx,
                    cacheTier=CacheTier.NONE,
                    latencyMs=0,
                    status="RUNNING",
                    message=f"{node_name} agent started.",
                    metadata={"stage": step_idx, "totalStages": len(PIPELINE_ORDER)},
                )
                delta = NODE_FUNCTIONS[node_name](state)
                latency_ms = max(1, int((time.perf_counter() - started) * 1000))
                state.update(delta)
                yield from _emit_node_completion(task_id, node_name, step_idx, delta, latency_ms)

        total_latency = max(1, int((time.perf_counter() - total_start) * 1000))
        tokens_saved = int(state.get("total_tokens_saved", 0))
        cost_saved = round(float(state.get("total_cost_saved_usd", 0.0)), 6)
        yield TaskStreamEvent(
            taskId=task_id,
            eventType=SseEventType.COMPLETED,
            agentName="Resolution",
            stepIndex=len(PIPELINE_ORDER),
            cacheTier=CacheTier.NONE,
            latencyMs=total_latency,
            status="COMPLETED",
            message=state.get("final_answer", "Task execution completed."),
            metadata={
                "totalTokens": state.get("total_tokens", 0),
                "cacheHits": state.get("cache_hits", 0),
                "cacheTier": "NONE",
                "tokens_saved": tokens_saved,
                "cost_saved_usd": cost_saved,
                "chunkCount": len(state.get("retrieved_chunks") or []),
                "finalResult": state.get("final_answer", ""),
            },
        )
    except Exception as exc:
        logger.exception("Task execution failed for task_id=%s", task_id)
        yield TaskStreamEvent(
            taskId=task_id,
            eventType=SseEventType.FAILED,
            agentName="Supervisor",
            stepIndex=state.get("step_index", 0),
            cacheTier=CacheTier.NONE,
            latencyMs=max(1, int((time.perf_counter() - total_start) * 1000)),
            status="FAILED",
            message=f"Execution failed: {exc}",
            metadata={"error": str(exc)},
        )


def _emit_node_events(
    task_id: UUID,
    node_name: str,
    step_idx: int,
    delta: dict[str, object],
    prev_state: AgentState,
) -> Iterator[TaskStreamEvent]:
    yield TaskStreamEvent(
        taskId=task_id,
        eventType=SseEventType.NODE_STARTED,
        agentName=node_name,
        stepIndex=step_idx,
        cacheTier=CacheTier.NONE,
        latencyMs=0,
        status="RUNNING",
        message=f"{node_name} agent processing.",
        metadata={"stage": step_idx, "totalStages": len(PIPELINE_ORDER)},
    )
    yield from _emit_node_completion(task_id, node_name, step_idx, delta, latency_ms=12)


def _emit_node_completion(
    task_id: UUID,
    node_name: str,
    step_idx: int,
    delta: dict[str, object],
    latency_ms: int,
) -> Iterator[TaskStreamEvent]:
    node_outputs = delta.get("node_outputs")
    summary = (
        node_outputs.get(node_name, f"{node_name} completed.")
        if isinstance(node_outputs, dict)
        else f"{node_name} completed."
    )
    short_tier, tier_enum, tokens_saved, cost_saved_usd, cache_hit = _node_cache_info(delta, node_name)
    cache_metadata = {
        "stage": step_idx,
        "totalStages": len(PIPELINE_ORDER),
        "cacheTier": short_tier,
        "tokens_saved": tokens_saved,
        "cost_saved_usd": cost_saved_usd,
    }

    if cache_hit:
        yield TaskStreamEvent(
            taskId=task_id,
            eventType=SseEventType.CACHE_HIT,
            agentName=node_name,
            stepIndex=step_idx,
            cacheTier=tier_enum,
            latencyMs=latency_ms,
            status="RUNNING",
            message=f"{short_tier} cache hit — saved {tokens_saved} tokens (${cost_saved_usd:.6f}).",
            metadata=cache_metadata,
        )

    if node_name == "Research":
        chunks = delta.get("retrieved_chunks")
        count = len(chunks) if isinstance(chunks, list) else 0
        yield TaskStreamEvent(
            taskId=task_id,
            eventType=SseEventType.TOOL_CALLED,
            agentName=node_name,
            stepIndex=step_idx,
            cacheTier=tier_enum if short_tier == "L3" else CacheTier.NONE,
            latencyMs=latency_ms,
            status="RUNNING",
            message=f"pgvector similarity search returned {count} chunk(s).",
            metadata={"tool": "pgvector_search", "chunkCount": count, "cacheTier": short_tier},
        )
    elif node_name == "Critic":
        routing = delta.get("critic_routing_meta")
        routing_meta = routing if isinstance(routing, dict) else {}
        critic_meta = {**cache_metadata, **routing_meta}
        yield TaskStreamEvent(
            taskId=task_id,
            eventType=SseEventType.CRITIC_FEEDBACK,
            agentName=node_name,
            stepIndex=step_idx,
            cacheTier=tier_enum,
            latencyMs=latency_ms,
            status="RUNNING",
            message=str(delta.get("critic_feedback") or summary),
            metadata={"approved": bool(delta.get("critic_approved", True)), **critic_meta},
        )
        cache_metadata = critic_meta

    yield TaskStreamEvent(
        taskId=task_id,
        eventType=SseEventType.NODE_COMPLETED,
        agentName=node_name,
        stepIndex=step_idx,
        cacheTier=tier_enum,
        latencyMs=latency_ms,
        status="COMPLETED" if node_name == "Resolution" else "RUNNING",
        message=str(summary),
        metadata=cache_metadata,
    )
