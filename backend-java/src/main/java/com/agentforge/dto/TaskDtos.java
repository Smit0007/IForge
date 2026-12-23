package com.agentforge.dto;

import com.agentforge.entity.AgentExecution;
import com.agentforge.entity.CacheTier;
import com.agentforge.entity.ExecutionStatus;
import com.agentforge.entity.Task;
import com.agentforge.entity.TaskStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class TaskDtos {

    private TaskDtos() {
    }

    public record CreateTaskRequest(
            @NotBlank(message = "Task objective is required")
            @Size(min = 5, max = 5000, message = "Objective must be between 5 and 5000 characters")
            String objective
    ) {
    }

    public record UpdateTaskRequest(
            @Size(min = 5, max = 5000, message = "Objective must be between 5 and 5000 characters")
            String objective,
            TaskStatus status
    ) {
    }

    public record AgentExecutionResponse(
            UUID id,
            UUID taskId,
            String agentName,
            int stepIndex,
            String inputSummary,
            String outputSummary,
            String modelUsed,
            CacheTier cacheTier,
            int latencyMs,
            int tokensUsed,
            ExecutionStatus status,
            Instant createdAt
    ) {
        public static AgentExecutionResponse from(AgentExecution execution) {
            return new AgentExecutionResponse(
                    execution.getId(),
                    execution.getTask().getId(),
                    execution.getAgentName(),
                    execution.getStepIndex(),
                    execution.getInputSummary(),
                    execution.getOutputSummary(),
                    execution.getModelUsed(),
                    execution.getCacheTier(),
                    execution.getLatencyMs(),
                    execution.getTokensUsed(),
                    execution.getStatus(),
                    execution.getCreatedAt()
            );
        }
    }

    public record TaskResponse(
            UUID id,
            UUID projectId,
            String objective,
            TaskStatus status,
            String finalResult,
            int totalTokens,
            int cacheHits,
            List<AgentExecutionResponse> executions,
            Instant createdAt,
            Instant updatedAt,
            Instant completedAt
    ) {
        public static TaskResponse from(Task task, List<AgentExecutionResponse> executions) {
            return new TaskResponse(
                    task.getId(),
                    task.getProject().getId(),
                    task.getObjective(),
                    task.getStatus(),
                    task.getFinalResult(),
                    task.getTotalTokens(),
                    task.getCacheHits(),
                    executions,
                    task.getCreatedAt(),
                    task.getUpdatedAt(),
                    task.getCompletedAt()
            );
        }
    }

    public record TaskAnalyticsResponse(
            UUID taskId,
            TaskStatus status,
            int totalSteps,
            int totalTokens,
            int totalLatencyMs,
            int cacheHits,
            double cacheHitRate,
            Map<CacheTier, Long> cacheTierBreakdown
    ) {
    }
}
