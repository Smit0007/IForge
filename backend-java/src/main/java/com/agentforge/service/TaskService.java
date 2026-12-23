package com.agentforge.service;

import com.agentforge.dto.TaskDtos.AgentExecutionResponse;
import com.agentforge.dto.TaskDtos.CreateTaskRequest;
import com.agentforge.dto.TaskDtos.TaskAnalyticsResponse;
import com.agentforge.dto.TaskDtos.TaskResponse;
import com.agentforge.dto.TaskDtos.UpdateTaskRequest;
import com.agentforge.entity.AgentExecution;
import com.agentforge.entity.CacheTier;
import com.agentforge.entity.Project;
import com.agentforge.entity.Task;
import com.agentforge.entity.TaskStatus;
import com.agentforge.exception.ResourceNotFoundException;
import com.agentforge.repository.AgentExecutionRepository;
import com.agentforge.repository.TaskRepository;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TaskService {

    private final TaskRepository taskRepository;
    private final AgentExecutionRepository executionRepository;
    private final ProjectService projectService;

    public TaskService(
            TaskRepository taskRepository,
            AgentExecutionRepository executionRepository,
            ProjectService projectService
    ) {
        this.taskRepository = taskRepository;
        this.executionRepository = executionRepository;
        this.projectService = projectService;
    }

    @Transactional(readOnly = true)
    public List<TaskResponse> listByProject(UUID projectId, UUID userId) {
        projectService.findOwnedProject(projectId, userId);
        return taskRepository.findAllByProjectIdOrderByCreatedAtDesc(projectId).stream()
                .map(task -> TaskResponse.from(task, loadExecutions(task.getId())))
                .toList();
    }

    @Transactional
    public TaskResponse create(UUID projectId, UUID userId, CreateTaskRequest request) {
        Project project = projectService.findOwnedProject(projectId, userId);
        Task task = new Task(project, request.objective().trim());
        task = taskRepository.save(task);
        return TaskResponse.from(task, List.of());
    }

    @Transactional(readOnly = true)
    public TaskResponse getById(UUID taskId, UUID userId) {
        Task task = findOwnedTask(taskId, userId);
        return TaskResponse.from(task, loadExecutions(task.getId()));
    }

    @Transactional
    public TaskResponse update(UUID taskId, UUID userId, UpdateTaskRequest request) {
        Task task = findOwnedTask(taskId, userId);
        if (request.objective() != null && !request.objective().isBlank()) {
            task.setObjective(request.objective().trim());
        }
        if (request.status() != null) {
            task.setStatus(request.status());
            if (request.status() == TaskStatus.COMPLETED || request.status() == TaskStatus.FAILED) {
                task.setCompletedAt(Instant.now());
            }
        }
        task = taskRepository.save(task);
        return TaskResponse.from(task, loadExecutions(task.getId()));
    }

    @Transactional
    public void delete(UUID taskId, UUID userId) {
        Task task = findOwnedTask(taskId, userId);
        taskRepository.delete(task);
    }

    @Transactional(readOnly = true)
    public TaskAnalyticsResponse getAnalytics(UUID taskId, UUID userId) {
        Task task = findOwnedTask(taskId, userId);
        List<AgentExecution> executions = executionRepository.findAllByTaskIdOrderByStepIndexAsc(task.getId());

        int totalSteps = executions.size();
        int totalLatencyMs = executions.stream().mapToInt(AgentExecution::getLatencyMs).sum();
        int totalTokens = executions.stream().mapToInt(AgentExecution::getTokensUsed).sum();
        if (totalTokens == 0) {
            totalTokens = task.getTotalTokens();
        }

        Map<CacheTier, Long> breakdown = new EnumMap<>(CacheTier.class);
        for (CacheTier tier : CacheTier.values()) {
            breakdown.put(tier, 0L);
        }
        for (AgentExecution exec : executions) {
            breakdown.merge(exec.getCacheTier(), 1L, Long::sum);
        }

        long hitsFromSteps = executions.stream()
                .filter(e -> e.getCacheTier() != CacheTier.NONE)
                .count();
        int cacheHits = Math.max(task.getCacheHits(), (int) hitsFromSteps);
        double hitRate = totalSteps > 0 ? (double) hitsFromSteps / totalSteps : 0.0;

        return new TaskAnalyticsResponse(
                task.getId(),
                task.getStatus(),
                totalSteps,
                totalTokens,
                totalLatencyMs,
                cacheHits,
                hitRate,
                breakdown
        );
    }

    @Transactional(readOnly = true)
    public Task findOwnedTask(UUID taskId, UUID userId) {
        return taskRepository.findByIdAndProjectUserId(taskId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Task not found: " + taskId));
    }

    private List<AgentExecutionResponse> loadExecutions(UUID taskId) {
        return executionRepository.findAllByTaskIdOrderByStepIndexAsc(taskId).stream()
                .map(AgentExecutionResponse::from)
                .toList();
    }
}
