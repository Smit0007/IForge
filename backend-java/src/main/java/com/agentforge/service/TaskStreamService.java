package com.agentforge.service;

import com.agentforge.config.AiServiceProperties;
import com.agentforge.dto.SseEventPayload.SseEventType;
import com.agentforge.dto.SseEventPayload.TaskStreamEvent;
import com.agentforge.entity.AgentExecution;
import com.agentforge.entity.CacheTier;
import com.agentforge.entity.ExecutionStatus;
import com.agentforge.entity.ProjectFile;
import com.agentforge.entity.Task;
import com.agentforge.repository.AgentExecutionRepository;
import com.agentforge.repository.ProjectFileRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
public class TaskStreamService {

    private static final Logger log = LoggerFactory.getLogger(TaskStreamService.class);

    public static final List<String> LANGGRAPH_PIPELINE = List.of(
            "Supervisor",
            "Research",
            "Data Analysis",
            "Strategy",
            "Critic",
            "Resolution"
    );

    private final AiServiceProperties aiServiceProperties;
    private final AiServiceClient aiServiceClient;
    private final TaskService taskService;
    private final AgentExecutionRepository executionRepository;
    private final ProjectFileRepository fileRepository;
    private final ObjectMapper objectMapper;
    private final ScheduledExecutorService heartbeatScheduler;
    private final ExecutorService streamExecutor;

    public TaskStreamService(
            AiServiceProperties aiServiceProperties,
            AiServiceClient aiServiceClient,
            TaskService taskService,
            AgentExecutionRepository executionRepository,
            ProjectFileRepository fileRepository,
            ObjectMapper objectMapper
    ) {
        this.aiServiceProperties = aiServiceProperties;
        this.aiServiceClient = aiServiceClient;
        this.taskService = taskService;
        this.executionRepository = executionRepository;
        this.fileRepository = fileRepository;
        this.objectMapper = objectMapper;
        this.heartbeatScheduler = Executors.newScheduledThreadPool(2);
        this.streamExecutor = Executors.newVirtualThreadPerTaskExecutor();
    }

    public SseEmitter streamTask(UUID taskId, UUID userId) {
        Task task = taskService.findOwnedTask(taskId, userId);
        SseEmitter emitter = new SseEmitter(aiServiceProperties.emitterTimeoutMs());
        AtomicBoolean closed = new AtomicBoolean(false);

        ScheduledFuture<?> heartbeat = heartbeatScheduler.scheduleAtFixedRate(() -> {
            if (closed.get()) {
                return;
            }
            sendEvent(emitter, closed, TaskStreamEvent.of(
                    taskId,
                    SseEventType.HEARTBEAT,
                    "control_plane",
                    null,
                    CacheTier.NONE,
                    0,
                    "keepalive",
                    Map.of("status", task.getStatus().name())
            ));
        }, aiServiceProperties.heartbeatIntervalMs(), aiServiceProperties.heartbeatIntervalMs(), TimeUnit.MILLISECONDS);

        Runnable cleanup = () -> {
            closed.set(true);
            heartbeat.cancel(false);
        };
        emitter.onCompletion(cleanup);
        emitter.onTimeout(() -> {
            cleanup.run();
            emitter.complete();
        });
        emitter.onError(ex -> cleanup.run());

        // Emit initial connection event
        sendEvent(emitter, closed, TaskStreamEvent.of(
                taskId,
                SseEventType.CONNECTED,
                "control_plane",
                0,
                CacheTier.NONE,
                0,
                "Connected to AgentForge SSE proxy",
                Map.of(
                        "taskStatus", task.getStatus().name(),
                        "aiProxyEnabled", aiServiceProperties.streamEnabled(),
                        "agents", LANGGRAPH_PIPELINE
                )
        ));

        if (aiServiceProperties.streamEnabled()) {
            streamExecutor.execute(() -> proxyFromAiService(task, emitter, closed, cleanup));
        } else if (aiServiceProperties.allowSimulatedFallback()) {
            streamExecutor.execute(() -> emitSimulatedPipelineStream(task, emitter, closed, cleanup, "phase1_stub"));
        } else {
            streamExecutor.execute(() -> emitUpstreamErrorAndComplete(
                    task,
                    emitter,
                    closed,
                    cleanup,
                    "AI service streaming is disabled and simulated fallback is not allowed"
            ));
        }

        return emitter;
    }

    private void proxyFromAiService(
            Task task,
            SseEmitter emitter,
            AtomicBoolean closed,
            Runnable cleanup
    ) {
        try {
            List<String> fileIds = fileRepository.findAllByProjectIdOrderByCreatedAtDesc(task.getProject().getId())
                    .stream()
                    .map(ProjectFile::getId)
                    .map(UUID::toString)
                    .toList();

            HttpResponse<InputStream> response = aiServiceClient.openTaskExecuteStream(
                    task.getId(),
                    task.getProject().getId(),
                    task.getObjective(),
                    fileIds
            );

            if (response.statusCode() >= 400) {
                if (aiServiceProperties.allowSimulatedFallback()) {
                    log.warn("AI service SSE returned HTTP {} for task {}; falling back to simulated stream",
                            response.statusCode(), task.getId());
                    emitSimulatedPipelineStream(task, emitter, closed, cleanup, "fallback_http_" + response.statusCode());
                } else {
                    log.error("AI service SSE returned HTTP {} for task {}; simulated fallback disabled",
                            response.statusCode(), task.getId());
                    emitUpstreamErrorAndComplete(
                            task,
                            emitter,
                            closed,
                            cleanup,
                            "AI service returned HTTP " + response.statusCode()
                    );
                }
                return;
            }

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                String currentEvent = "node_started";
                String line;
                while (!closed.get() && (line = reader.readLine()) != null) {
                    if (line.startsWith("event:")) {
                        currentEvent = line.substring(6).trim();
                    } else if (line.startsWith("data:")) {
                        String data = line.substring(5).trim();
                        if (data.isEmpty()) {
                            continue;
                        }
                        persistExecutionIfApplicable(task, currentEvent, data);
                        emitter.send(SseEmitter.event()
                                .name(currentEvent)
                                .data(data, MediaType.APPLICATION_JSON));
                    }
                }
            }
            cleanup.run();
            emitter.complete();
        } catch (Exception ex) {
            if (aiServiceProperties.allowSimulatedFallback()) {
                log.warn("AI service SSE proxy unavailable for task {} ({}); falling back to simulated stream",
                        task.getId(), ex.getMessage());
                emitSimulatedPipelineStream(task, emitter, closed, cleanup, "fallback_offline");
            } else {
                log.error("AI service SSE proxy unavailable for task {} ({}); simulated fallback disabled",
                        task.getId(), ex.getMessage());
                emitUpstreamErrorAndComplete(
                        task,
                        emitter,
                        closed,
                        cleanup,
                        "AI service stream unavailable: " + ex.getMessage()
                );
            }
        }
    }

    private void persistExecutionIfApplicable(Task task, String eventName, String rawJson) {
        String normalized = eventName == null ? "" : eventName.toUpperCase(Locale.ROOT);
        if (!"NODE_COMPLETED".equals(normalized) && !"FAILED".equals(normalized)) {
            return;
        }
        try {
            JsonNode node = objectMapper.readTree(rawJson);
            String agentName = node.hasNonNull("agentName")
                    ? node.get("agentName").asText()
                    : (node.hasNonNull("agent_name") ? node.get("agent_name").asText() : "Supervisor");
            int stepIndex = node.hasNonNull("stepIndex")
                    ? node.get("stepIndex").asInt(0)
                    : (node.hasNonNull("step_index") ? node.get("step_index").asInt(0) : 0);
            int latencyMs = node.hasNonNull("latencyMs")
                    ? node.get("latencyMs").asInt(0)
                    : (node.hasNonNull("latency_ms") ? node.get("latency_ms").asInt(0) : 0);
            int tokensUsed = node.hasNonNull("tokensUsed")
                    ? node.get("tokensUsed").asInt(0)
                    : (node.hasNonNull("tokens_used") ? node.get("tokens_used").asInt(0) : 0);
            String message = node.hasNonNull("message") ? node.get("message").asText() : null;
            String modelUsed = node.hasNonNull("modelUsed")
                    ? node.get("modelUsed").asText()
                    : (node.hasNonNull("model_used") ? node.get("model_used").asText() : null);

            String tierRaw = node.hasNonNull("cacheTier")
                    ? node.get("cacheTier").asText()
                    : (node.hasNonNull("cache_tier") ? node.get("cache_tier").asText() : "NONE");
            CacheTier cacheTier = parseCacheTier(tierRaw);
            ExecutionStatus status = "FAILED".equals(normalized) ? ExecutionStatus.FAILED : ExecutionStatus.COMPLETED;

            AgentExecution execution = new AgentExecution(
                    task,
                    agentName,
                    stepIndex,
                    task.getObjective(),
                    message,
                    modelUsed,
                    cacheTier,
                    latencyMs,
                    tokensUsed,
                    status
            );
            executionRepository.save(execution);
        } catch (Exception ex) {
            log.debug("Skipping agent_executions persistence for event {}: {}", eventName, ex.getMessage());
        }
    }

    private CacheTier parseCacheTier(String raw) {
        if (raw == null || raw.isBlank()) {
            return CacheTier.NONE;
        }
        try {
            return CacheTier.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return CacheTier.NONE;
        }
    }

    private void emitSimulatedPipelineStream(
            Task task,
            SseEmitter emitter,
            AtomicBoolean closed,
            Runnable cleanup,
            String mode
    ) {
        try {
            int step = 1;
            for (String agent : LANGGRAPH_PIPELINE) {
                if (closed.get()) {
                    return;
                }
                sendEvent(emitter, closed, TaskStreamEvent.of(
                        task.getId(),
                        SseEventType.NODE_STARTED,
                        agent,
                        step,
                        CacheTier.NONE,
                        0,
                        "Simulated stream: " + agent + " node started",
                        Map.of("mode", mode)
                ));
                TimeUnit.MILLISECONDS.sleep(250);
                if (closed.get()) {
                    return;
                }
                sendEvent(emitter, closed, TaskStreamEvent.of(
                        task.getId(),
                        SseEventType.NODE_COMPLETED,
                        agent,
                        step,
                        CacheTier.NONE,
                        250,
                        "Simulated stream: " + agent + " node ready",
                        Map.of("mode", mode)
                ));
                step++;
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } finally {
            if (closed.get()) {
                cleanup.run();
            }
        }
    }

    private void emitUpstreamErrorAndComplete(
            Task task,
            SseEmitter emitter,
            AtomicBoolean closed,
            Runnable cleanup,
            String detail
    ) {
        sendEvent(emitter, closed, TaskStreamEvent.of(
                task.getId(),
                SseEventType.FAILED,
                "control_plane",
                null,
                CacheTier.NONE,
                0,
                "STREAM_UPSTREAM_FAILED: " + detail,
                Map.of("code", "STREAM_UPSTREAM_FAILED")
        ));
        cleanup.run();
        try {
            emitter.complete();
        } catch (IllegalStateException ignored) {
            // Already completed
        }
    }

    private void sendEvent(SseEmitter emitter, AtomicBoolean closed, TaskStreamEvent event) {
        if (closed.get()) {
            return;
        }
        try {
            emitter.send(SseEmitter.event()
                    .name(event.sseEventName())
                    .data(event, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException ex) {
            closed.set(true);
        }
    }

    @PreDestroy
    void shutdown() {
        heartbeatScheduler.shutdownNow();
        streamExecutor.shutdownNow();
    }
}
