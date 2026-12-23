package com.agentforge.dto;

import com.agentforge.entity.CacheTier;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public final class SseEventPayload {

    private SseEventPayload() {
    }

    public enum SseEventType {
        CONNECTED,
        HEARTBEAT,
        NODE_STARTED,
        TOOL_CALLED,
        CACHE_HIT,
        CRITIC_FEEDBACK,
        NODE_COMPLETED,
        COMPLETED,
        FAILED
    }

    public record TaskStreamEvent(
            UUID taskId,
            SseEventType eventType,
            String agentName,
            Integer stepIndex,
            CacheTier cacheTier,
            Integer latencyMs,
            String message,
            Map<String, Object> metadata,
            Instant timestamp
    ) {
        public static TaskStreamEvent of(
                UUID taskId,
                SseEventType eventType,
                String agentName,
                Integer stepIndex,
                CacheTier cacheTier,
                Integer latencyMs,
                String message,
                Map<String, Object> metadata
        ) {
            return new TaskStreamEvent(
                    taskId,
                    eventType,
                    agentName,
                    stepIndex,
                    cacheTier,
                    latencyMs,
                    message,
                    metadata != null ? metadata : Map.of(),
                    Instant.now()
            );
        }

        public String sseEventName() {
            return eventType.name().toLowerCase();
        }
    }
}
