package com.agentforge.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "agent_executions")
public class AgentExecution {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "task_id", nullable = false)
    private Task task;

    @Column(name = "agent_name", nullable = false, length = 64)
    private String agentName;

    @Column(name = "step_index", nullable = false)
    private int stepIndex;

    @Column(name = "input_summary", columnDefinition = "TEXT")
    private String inputSummary;

    @Column(name = "output_summary", columnDefinition = "TEXT")
    private String outputSummary;

    @Column(name = "model_used", length = 128)
    private String modelUsed;

    @Enumerated(EnumType.STRING)
    @Column(name = "cache_tier", nullable = false, length = 32)
    private CacheTier cacheTier = CacheTier.NONE;

    @Column(name = "latency_ms", nullable = false)
    private int latencyMs = 0;

    @Column(name = "tokens_used", nullable = false)
    private int tokensUsed = 0;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ExecutionStatus status = ExecutionStatus.STARTED;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public AgentExecution() {
    }

    public AgentExecution(
            Task task,
            String agentName,
            int stepIndex,
            String inputSummary,
            String outputSummary,
            String modelUsed,
            CacheTier cacheTier,
            int latencyMs,
            int tokensUsed,
            ExecutionStatus status
    ) {
        this.task = task;
        this.agentName = agentName;
        this.stepIndex = stepIndex;
        this.inputSummary = inputSummary;
        this.outputSummary = outputSummary;
        this.modelUsed = modelUsed;
        this.cacheTier = cacheTier != null ? cacheTier : CacheTier.NONE;
        this.latencyMs = latencyMs;
        this.tokensUsed = tokensUsed;
        this.status = status != null ? status : ExecutionStatus.STARTED;
    }

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public Task getTask() {
        return task;
    }

    public String getAgentName() {
        return agentName;
    }

    public int getStepIndex() {
        return stepIndex;
    }

    public String getInputSummary() {
        return inputSummary;
    }

    public String getOutputSummary() {
        return outputSummary;
    }

    public void setOutputSummary(String outputSummary) {
        this.outputSummary = outputSummary;
    }

    public String getModelUsed() {
        return modelUsed;
    }

    public CacheTier getCacheTier() {
        return cacheTier;
    }

    public void setCacheTier(CacheTier cacheTier) {
        this.cacheTier = cacheTier;
    }

    public int getLatencyMs() {
        return latencyMs;
    }

    public void setLatencyMs(int latencyMs) {
        this.latencyMs = latencyMs;
    }

    public int getTokensUsed() {
        return tokensUsed;
    }

    public void setTokensUsed(int tokensUsed) {
        this.tokensUsed = tokensUsed;
    }

    public ExecutionStatus getStatus() {
        return status;
    }

    public void setStatus(ExecutionStatus status) {
        this.status = status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
