"use client";

import { useEffect, useRef, useState } from "react";
import { Play, Radio, Square, Terminal } from "lucide-react";
import {
  AGENT_PIPELINE_ORDER,
  type AgentNodeName,
  type CacheTier,
  type TaskResponse,
  type TaskStreamEvent,
} from "@/types/api";
import { connectTaskStream } from "@/lib/sse";
import { ErrorPanel } from "./ErrorPanel";
import { CacheTierBadge } from "./StatusBadge";
import { cn, formatLatency, formatTimeShort } from "@/lib/utils";

interface TaskStreamPreviewProps {
  task: TaskResponse | null;
}

const EVENT_LABELS: Record<TaskStreamEvent["eventType"], string> = {
  CONNECTED: "Connected",
  HEARTBEAT: "Heartbeat",
  NODE_STARTED: "Node started",
  TOOL_CALLED: "Tool called",
  CACHE_HIT: "Cache hit",
  CRITIC_FEEDBACK: "Critic feedback",
  NODE_COMPLETED: "Node completed",
  COMPLETED: "Completed",
  FAILED: "Failed",
};

interface PipelineNodeState {
  status: "pending" | "active" | "completed" | "failed";
  latencyMs: number | null;
  cacheTier: CacheTier | null;
}

function derivePipelineState(
  events: TaskStreamEvent[],
  executions: TaskResponse["executions"],
): Record<AgentNodeName, PipelineNodeState> {
  const state = {} as Record<AgentNodeName, PipelineNodeState>;
  for (const name of AGENT_PIPELINE_ORDER) {
    state[name] = { status: "pending", latencyMs: null, cacheTier: null };
  }

  for (const exec of executions) {
    if (exec.agentName in state) {
      const node = state[exec.agentName as AgentNodeName];
      node.status =
        exec.status === "FAILED"
          ? "failed"
          : exec.status === "COMPLETED"
            ? "completed"
            : "active";
      node.latencyMs = exec.latencyMs;
      node.cacheTier = exec.cacheTier;
    }
  }

  for (const evt of events) {
    if (!evt.agentName || !(evt.agentName in state)) continue;
    const node = state[evt.agentName as AgentNodeName];
    if (evt.eventType === "NODE_STARTED" || evt.eventType === "TOOL_CALLED") {
      if (node.status === "pending") node.status = "active";
    } else if (evt.eventType === "CACHE_HIT") {
      if (evt.cacheTier) node.cacheTier = evt.cacheTier;
      if (evt.latencyMs !== null) node.latencyMs = evt.latencyMs;
    } else if (
      evt.eventType === "NODE_COMPLETED" ||
      evt.eventType === "COMPLETED"
    ) {
      node.status = "completed";
      if (evt.latencyMs !== null) node.latencyMs = evt.latencyMs;
      if (evt.cacheTier && evt.cacheTier !== "NONE") {
        node.cacheTier = evt.cacheTier;
      }
    } else if (evt.eventType === "FAILED") {
      node.status = "failed";
      if (evt.latencyMs !== null) node.latencyMs = evt.latencyMs;
    }
  }

  return state;
}

export function TaskStreamPreview({ task }: TaskStreamPreviewProps) {
  const [events, setEvents] = useState<TaskStreamEvent[]>([]);
  const [status, setStatus] = useState<
    "idle" | "connecting" | "open" | "closed" | "error"
  >("idle");
  const [streamError, setStreamError] = useState<string | null>(null);
  const cleanupRef = useRef<(() => void) | null>(null);

  const stopStream = () => {
    cleanupRef.current?.();
    cleanupRef.current = null;
    setStatus((prev) => (prev === "open" || prev === "connecting" ? "closed" : prev));
  };

  const startStream = (taskId: string) => {
    stopStream();
    if (!taskId || taskId.startsWith("temp-")) {
      setStatus("connecting");
      return;
    }
    setEvents([]);
    setStreamError(null);
    cleanupRef.current = connectTaskStream(taskId, {
      onEvent: (evt) => {
        if (evt.eventType === "HEARTBEAT") return;
        const rawType = String(evt.eventType ?? "").toUpperCase();
        const metaCode =
          typeof evt.metadata?.code === "string"
            ? evt.metadata.code.toUpperCase()
            : "";
        if (
          rawType === "FAILED" ||
          rawType === "ERROR" ||
          metaCode === "STREAM_UPSTREAM_FAILED"
        ) {
          setStreamError(
            evt.message ||
              "Upstream execution stream failed. Retry to reconnect.",
          );
        }
        setEvents((prev) => [...prev, evt]);
      },
      onStatusChange: (next) => setStatus(next),
      onError: (err) => setStreamError(err.message),
    });
  };

  useEffect(() => {
    stopStream();
    setEvents([]);
    setStreamError(null);
    setStatus("idle");
    if (!task) return;
    if (task.status === "RUNNING" || task.status === "PENDING") {
      startStream(task.id);
    }
    return () => {
      cleanupRef.current?.();
      cleanupRef.current = null;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [task?.id]);

  if (!task) {
    return (
      <div className="hairline-box bg-surface p-6 text-center">
        <Terminal
          className="mx-auto h-5 w-5 text-ink-muted"
          aria-hidden="true"
        />
        <p className="mt-2.5 text-sm font-medium text-ink-primary">
          Live execution stream
        </p>
        <p className="mt-1 text-xs text-ink-secondary">
          Select a task to inspect agent transitions and SSE events.
        </p>
      </div>
    );
  }

  const isStreaming = status === "open" || status === "connecting";
  const pipeline = derivePipelineState(events, task.executions);

  return (
    <section
      aria-label="Task execution stream"
      className="hairline-box bg-canvas flex flex-col"
    >
      {/* Stream header */}
      <div className="flex items-center justify-between gap-3 px-4 py-3 hairline-b bg-surface">
        <div className="flex items-center gap-2 min-w-0">
          <Radio
            className={cn(
              "h-4 w-4 shrink-0",
              isStreaming ? "text-accent animate-pulse" : "text-ink-muted",
            )}
            aria-hidden="true"
          />
          <span className="truncate text-xs font-medium text-ink-primary">
            {status === "connecting" && "Connecting stream..."}
            {status === "open" && "Live stream active"}
            {status === "closed" && "Stream closed"}
            {status === "error" && "Stream error"}
            {status === "idle" && "Execution trace"}
          </span>
        </div>

        <div className="flex shrink-0 items-center gap-2">
          {isStreaming ? (
            <button
              type="button"
              onClick={stopStream}
              className="btn-secondary px-2.5 py-1.5 text-xs"
            >
              <Square className="h-3 w-3" aria-hidden="true" />
              Stop
            </button>
          ) : (
            <button
              type="button"
              onClick={() => startStream(task.id)}
              className="btn-secondary px-2.5 py-1.5 text-xs"
            >
              <Play className="h-3 w-3" aria-hidden="true" />
              {events.length > 0 ? "Replay stream" : "Connect stream"}
            </button>
          )}
        </div>
      </div>

      {/* Selected task summary */}
      <div className="px-4 py-3 hairline-b">
        <p className="text-xs text-ink-muted">Objective</p>
        <p className="mt-1 text-sm leading-snug text-ink-primary">
          {task.objective}
        </p>
      </div>

      {/* 6-agent LangGraph pipeline visualizer */}
      <div
        aria-label="Agent pipeline progress"
        className="px-4 py-3 hairline-b bg-surface/60"
      >
        <div className="mb-2 flex items-center justify-between text-[11px] text-ink-muted">
          <span className="font-medium text-ink-secondary">
            LangGraph pipeline
          </span>
          <span className="tabular-nums-ui">
            {
              AGENT_PIPELINE_ORDER.filter(
                (n) => pipeline[n].status === "completed",
              ).length
            }
            /{AGENT_PIPELINE_ORDER.length} complete
          </span>
        </div>
        <ol className="grid grid-cols-2 sm:grid-cols-3 gap-1.5">
          {AGENT_PIPELINE_ORDER.map((name, idx) => {
            const node = pipeline[name];
            const isActive = node.status === "active";
            const isDone = node.status === "completed";
            const isFail = node.status === "failed";
            return (
              <li
                key={name}
                className={cn(
                  "hairline-box bg-canvas px-2.5 py-2 transition-opacity duration-base ease-out-expo",
                  node.status === "pending" && "opacity-60",
                  (isActive || isDone) && "border-accent-border bg-accent-tint/40",
                  isFail && "border-danger-border bg-danger-tint",
                )}
              >
                <div className="flex items-center gap-1.5 min-w-0">
                  <span
                    className={cn(
                      isActive || isDone ? "status-dot-active" : "status-dot",
                      isActive && "animate-pulse",
                      isFail && "bg-danger",
                    )}
                    aria-hidden="true"
                  />
                  <span className="truncate text-[11px] font-medium text-ink-primary">
                    {idx + 1}. {name}
                  </span>
                </div>
                <div className="mt-1 flex items-center justify-between gap-1 text-[10px] font-mono text-ink-muted tabular-nums-ui">
                  <span>{formatLatency(node.latencyMs)}</span>
                  {node.cacheTier && node.cacheTier !== "NONE" && (
                    <span className="text-ink-primary font-semibold">
                      {node.cacheTier.split("_")[0]}
                    </span>
                  )}
                </div>
              </li>
            );
          })}
        </ol>
      </div>

      {/* Events timeline */}
      <div className="max-h-[420px] overflow-y-auto px-4 py-4 space-y-3">
        {streamError && (
          <ErrorPanel
            title="Stream interrupted"
            message={streamError}
            onRetry={() => startStream(task.id)}
          />
        )}

        {events.length === 0 && !isStreaming && task.executions.length > 0 && (
          <ol className="space-y-3">
            {task.executions.map((exec) => (
              <li
                key={exec.id}
                className="hairline-box bg-surface p-3 space-y-1.5"
              >
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <span className="status-dot-active" aria-hidden="true" />
                    <span className="text-xs font-medium text-ink-primary">
                      {exec.agentName}
                    </span>
                    <span className="text-[11px] font-mono text-ink-muted">
                      step {exec.stepIndex}
                    </span>
                  </div>
                  <div className="flex items-center gap-2">
                    {exec.cacheTier !== "NONE" && (
                      <CacheTierBadge tier={exec.cacheTier} />
                    )}
                    <span className="text-[11px] font-mono text-ink-muted tabular-nums-ui">
                      {formatLatency(exec.latencyMs)}
                    </span>
                  </div>
                </div>
                {exec.outputSummary && (
                  <p className="text-xs leading-relaxed text-ink-secondary">
                    {exec.outputSummary}
                  </p>
                )}
              </li>
            ))}
          </ol>
        )}

        {events.length === 0 && !isStreaming && task.executions.length === 0 && (
          <p className="py-6 text-center text-xs text-ink-muted">
            No execution events yet. Click &ldquo;Connect stream&rdquo; to
            listen for agent transitions.
          </p>
        )}

        {events.length > 0 && (
          <ol className="space-y-2.5" aria-live="polite">
            {events.map((evt, index) => {
              const rawType = String(evt.eventType ?? "").toUpperCase();
              const metaCode =
                typeof evt.metadata?.code === "string"
                  ? evt.metadata.code.toUpperCase()
                  : "";
              const isHighlight =
                evt.eventType === "CACHE_HIT" ||
                evt.eventType === "COMPLETED";
              const isFail =
                rawType === "FAILED" ||
                rawType === "ERROR" ||
                metaCode === "STREAM_UPSTREAM_FAILED";
              return (
                <li
                  key={`${evt.timestamp}-${index}`}
                  className={cn(
                    "hairline-box p-3 space-y-1.5 motion-fade-up",
                    isHighlight && "border-accent-border bg-accent-tint/50",
                    isFail && "border-danger-border bg-danger-tint",
                  )}
                >
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="flex items-center gap-2">
                      <span
                        className={cn(
                          isHighlight ? "status-dot-active" : "status-dot",
                          isFail && "bg-danger",
                        )}
                        aria-hidden="true"
                      />
                      <span className="text-xs font-medium text-ink-primary">
                        {EVENT_LABELS[evt.eventType] ??
                          (isFail ? "Error" : String(evt.eventType))}
                      </span>
                      {evt.agentName && (
                        <span className="text-[11px] font-mono text-ink-muted">
                          {evt.agentName}
                        </span>
                      )}
                    </div>
                    <div className="flex items-center gap-2">
                      {evt.cacheTier && evt.cacheTier !== "NONE" && (
                        <CacheTierBadge tier={evt.cacheTier} />
                      )}
                      {evt.latencyMs !== null && (
                        <span className="text-[11px] font-mono text-ink-muted tabular-nums-ui">
                          {formatLatency(evt.latencyMs)}
                        </span>
                      )}
                      <span className="text-[11px] font-mono text-ink-muted tabular-nums-ui">
                        {formatTimeShort(evt.timestamp)}
                      </span>
                    </div>
                  </div>
                  {evt.message && (
                    <p className="text-xs leading-relaxed text-ink-secondary">
                      {evt.message}
                    </p>
                  )}
                </li>
              );
            })}
          </ol>
        )}

        {isStreaming && events.length === 0 && (
          <div className="space-y-2.5" aria-busy="true">
            <div className="skeleton-block h-14 w-full rounded-xs" />
            <div className="skeleton-block h-14 w-full rounded-xs" />
          </div>
        )}
      </div>

      {/* Footer summary */}
      {task.finalResult && (
        <div className="hairline-t bg-surface px-4 py-3">
          <p className="text-xs font-medium text-ink-primary">Final result</p>
          <p className="mt-1 text-xs leading-relaxed text-ink-secondary">
            {task.finalResult}
          </p>
        </div>
      )}
    </section>
  );
}
