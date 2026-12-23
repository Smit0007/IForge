package com.agentforge.entity.finetuning;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "ft_training_jobs")
public class FtTrainingJob {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "domain_id", nullable = false)
    private UUID domainId;

    @Column(name = "dataset_version_id", nullable = false)
    private UUID datasetVersionId;

    @Column(nullable = false, length = 128)
    private String name;

    @Column(name = "base_model", nullable = false, length = 255)
    private String baseModel;

    @Column(name = "execution_mode", nullable = false, length = 32)
    private String executionMode = "COLAB_MODE_A";

    @Column(nullable = false, length = 32)
    private String status = "SUBMITTED";

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> hyperparameters = new LinkedHashMap<>();

    @Column(name = "colab_notebook_url", columnDefinition = "TEXT")
    private String colabNotebookUrl;

    @Column(name = "checkpoint_uri", columnDefinition = "TEXT")
    private String checkpointUri;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    @Column(name = "progress_percent", nullable = false)
    private int progressPercent = 0;

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public FtTrainingJob() {
    }

    public FtTrainingJob(UUID tenantId, UUID domainId, UUID datasetVersionId, String name, String baseModel,
                         String executionMode, Map<String, Object> hyperparameters, String colabNotebookUrl, UUID createdBy) {
        this.tenantId = tenantId;
        this.domainId = domainId;
        this.datasetVersionId = datasetVersionId;
        this.name = name;
        this.baseModel = baseModel;
        this.executionMode = (executionMode == null || executionMode.isBlank()) ? "COLAB_MODE_A" : executionMode;
        this.status = "SUBMITTED";
        this.hyperparameters = hyperparameters != null ? new LinkedHashMap<>(hyperparameters) : new LinkedHashMap<>();
        this.colabNotebookUrl = colabNotebookUrl;
        this.createdBy = createdBy;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getTenantId() { return tenantId; }
    public void setTenantId(UUID tenantId) { this.tenantId = tenantId; }
    public UUID getDomainId() { return domainId; }
    public void setDomainId(UUID domainId) { this.domainId = domainId; }
    public UUID getDatasetVersionId() { return datasetVersionId; }
    public void setDatasetVersionId(UUID datasetVersionId) { this.datasetVersionId = datasetVersionId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getBaseModel() { return baseModel; }
    public void setBaseModel(String baseModel) { this.baseModel = baseModel; }
    public String getExecutionMode() { return executionMode; }
    public void setExecutionMode(String executionMode) { this.executionMode = executionMode; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Map<String, Object> getHyperparameters() { return hyperparameters; }
    public void setHyperparameters(Map<String, Object> hyperparameters) { this.hyperparameters = hyperparameters != null ? new LinkedHashMap<>(hyperparameters) : new LinkedHashMap<>(); }
    public String getColabNotebookUrl() { return colabNotebookUrl; }
    public void setColabNotebookUrl(String colabNotebookUrl) { this.colabNotebookUrl = colabNotebookUrl; }
    public String getCheckpointUri() { return checkpointUri; }
    public void setCheckpointUri(String checkpointUri) { this.checkpointUri = checkpointUri; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public int getProgressPercent() { return progressPercent; }
    public void setProgressPercent(int progressPercent) { this.progressPercent = progressPercent; }
    public UUID getCreatedBy() { return createdBy; }
    public void setCreatedBy(UUID createdBy) { this.createdBy = createdBy; }
    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant startedAt) { this.startedAt = startedAt; }
    public Instant getCompletedAt() { return completedAt; }
    public void setCompletedAt(Instant completedAt) { this.completedAt = completedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
