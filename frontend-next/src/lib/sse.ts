import { API_ENDPOINTS, type TaskStreamEvent } from "@/types/api";
import { API_BASE_URL, createCorrelationId } from "./api";
import { getAccessToken, setDemoMode } from "./auth";
import { buildSimulatedStreamEvents } from "./mock-data";

export interface StreamHandlers {
  onEvent: (event: TaskStreamEvent) => void;
  onStatusChange?: (status: "connecting" | "open" | "closed" | "error") => void;
  onError?: (error: Error) => void;
}

/**
 * Connects to `/api/v1/tasks/{taskId}/stream` via fetch ReadableStream so
 * Bearer JWT authentication headers are sent cleanly. Falls back to a
 * simulated preview sequence only when the backend is unreachable.
 */
export function connectTaskStream(
  taskId: string,
  handlers: StreamHandlers,
): () => void {
  const controller = new AbortController();
  let simulationTimers: number[] = [];
  let closed = false;

  const stopSimulation = () => {
    simulationTimers.forEach((id) => window.clearTimeout(id));
    simulationTimers = [];
  };

  const runSimulation = () => {
    if (closed) return;
    setDemoMode(true);
    handlers.onStatusChange?.("open");
    const events = buildSimulatedStreamEvents(taskId);
    events.forEach((evt, index) => {
      const id = window.setTimeout(() => {
        if (closed) return;
        handlers.onEvent(evt);
        if (index === events.length - 1) {
          handlers.onStatusChange?.("closed");
        }
      }, index * 650);
      simulationTimers.push(id);
    });
  };

  const start = async () => {
    handlers.onStatusChange?.("connecting");
    const headers: Record<string, string> = {
      Accept: "text/event-stream",
      "X-Correlation-Id": createCorrelationId(),
    };
    const token = getAccessToken();
    if (token) {
      headers.Authorization = `Bearer ${token}`;
    }

    try {
      const response = await fetch(
        `${API_BASE_URL}${API_ENDPOINTS.tasks.stream(taskId)}`,
        {
          method: "GET",
          headers,
          credentials: "include",
          signal: controller.signal,
        },
      );

      if (!response.ok || !response.body) {
        handlers.onStatusChange?.("error");
        handlers.onError?.(
          new Error(`Stream failed with status ${response.status}`),
        );
        return;
      }

      setDemoMode(false);
      handlers.onStatusChange?.("open");

      const reader = response.body.getReader();
      const decoder = new TextDecoder();
      let buffer = "";

      while (!closed) {
        const { value, done } = await reader.read();
        if (done) break;
        buffer += decoder.decode(value, { stream: true });

        const frames = buffer.split(/\r?\n\r?\n/);
        buffer = frames.pop() ?? "";

        for (const frame of frames) {
          const lines = frame.split(/\r?\n/);
          const dataLines: string[] = [];
          for (const line of lines) {
            if (line.startsWith("data:")) {
              dataLines.push(line.slice(5).trim());
            }
          }
          if (dataLines.length === 0) continue;
          try {
            const payload = JSON.parse(dataLines.join("\n")) as TaskStreamEvent;
            const rawType = String(payload.eventType ?? "").toUpperCase();
            const metaCode =
              typeof payload.metadata?.code === "string"
                ? payload.metadata.code.toUpperCase()
                : "";
            handlers.onEvent(payload);
            if (
              rawType === "FAILED" ||
              rawType === "ERROR" ||
              metaCode === "STREAM_UPSTREAM_FAILED"
            ) {
              handlers.onStatusChange?.("error");
              handlers.onError?.(
                new Error(
                  payload.message ||
                    "Upstream execution stream failed. Please retry.",
                ),
              );
              return;
            }
            if (rawType === "COMPLETED") {
              handlers.onStatusChange?.("closed");
              return;
            }
          } catch {
            // Skip malformed SSE frames
          }
        }
      }

      if (!closed) {
        handlers.onStatusChange?.("closed");
      }
    } catch (err) {
      if (closed || (err instanceof DOMException && err.name === "AbortError")) {
        return;
      }
      if (err instanceof TypeError) {
        runSimulation();
        return;
      }
      handlers.onStatusChange?.("error");
      handlers.onError?.(
        err instanceof Error ? err : new Error("SSE stream interrupted."),
      );
    }
  };

  void start();

  return () => {
    closed = true;
    controller.abort();
    stopSimulation();
  };
}
