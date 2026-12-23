package com.agentforge.controller;

import com.agentforge.dto.TaskDtos.CreateTaskRequest;
import com.agentforge.dto.TaskDtos.TaskAnalyticsResponse;
import com.agentforge.dto.TaskDtos.TaskResponse;
import com.agentforge.dto.TaskDtos.UpdateTaskRequest;
import com.agentforge.security.UserPrincipal;
import com.agentforge.service.IdempotencyService;
import com.agentforge.service.TaskService;
import com.agentforge.service.TaskStreamService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1")
public class TaskController {

    private final TaskService taskService;
    private final TaskStreamService taskStreamService;
    private final IdempotencyService idempotencyService;

    public TaskController(
            TaskService taskService,
            TaskStreamService taskStreamService,
            IdempotencyService idempotencyService
    ) {
        this.taskService = taskService;
        this.taskStreamService = taskStreamService;
        this.idempotencyService = idempotencyService;
    }

    @GetMapping("/projects/{projectId}/tasks")
    public ResponseEntity<List<TaskResponse>> listByProject(
            @PathVariable UUID projectId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(taskService.listByProject(projectId, principal.getId()));
    }

    @PostMapping("/projects/{projectId}/tasks")
    public ResponseEntity<TaskResponse> create(
            @PathVariable UUID projectId,
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreateTaskRequest req
    ) {
        String endpoint = "POST /api/v1/projects/" + projectId + "/tasks";
        Optional<IdempotencyService.StoredResponse<TaskResponse>> replay =
                idempotencyService.find(idempotencyKey, principal.getId(), endpoint, TaskResponse.class);
        if (replay.isPresent()) {
            return ResponseEntity.status(replay.get().status()).body(replay.get().body());
        }

        TaskResponse created = taskService.create(projectId, principal.getId(), req);
        idempotencyService.store(idempotencyKey, principal.getId(), endpoint, HttpStatus.CREATED.value(), created);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/tasks/{taskId}")
    public ResponseEntity<TaskResponse> get(
            @PathVariable UUID taskId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(taskService.getById(taskId, principal.getId()));
    }

    @PatchMapping("/tasks/{taskId}")
    public ResponseEntity<TaskResponse> update(
            @PathVariable UUID taskId,
            @AuthenticationPrincipal UserPrincipal principal,
            @Valid @RequestBody UpdateTaskRequest req
    ) {
        return ResponseEntity.ok(taskService.update(taskId, principal.getId(), req));
    }

    @DeleteMapping("/tasks/{taskId}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID taskId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        taskService.delete(taskId, principal.getId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/tasks/{taskId}/analytics")
    public ResponseEntity<TaskAnalyticsResponse> analytics(
            @PathVariable UUID taskId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(taskService.getAnalytics(taskId, principal.getId()));
    }

    @GetMapping(value = "/tasks/{taskId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(
            @PathVariable UUID taskId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return taskStreamService.streamTask(taskId, principal.getId());
    }
}
