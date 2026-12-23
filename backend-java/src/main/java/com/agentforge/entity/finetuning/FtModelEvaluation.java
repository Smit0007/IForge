package com.agentforge.entity.finetuning;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "ft_model_evaluations")
public class FtModelEvaluation {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "adapter_id", nullable = false)
    private UUID adapterId;

    @Column(name = "dataset_version_id")
    private UUID datasetVersionId;

    @Column(name = "base_model", nullable = false, length = 255)
    private String baseModel;

    @Column(name = "base_score", precision = 6, scale = 4)
    private BigDecimal baseScore;

    @Column(name = "adapter_score", precision = 6, scale = 4)
    private BigDecimal adapterScore;

    @Column(name = "delta_score", precision = 6, scale = 4)
    private BigDecimal deltaScore;

    @Column(nullable = false, length = 32)
    private String status = "PASSED";

    @Column(nullable = false)
    private boolean approved = false;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> metrics = new LinkedHashMap<>();

    @Column(columnDefinition = "TEXT")
    private String notes;

    @Column(name = "evaluated_by")
    private UUID evaluatedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public FtModelEvaluation() {
    }

    public FtModelEvaluation(UUID tenantId, UUID adapterId, UUID datasetVersionId, String baseModel,
                             BigDecimal baseScore, BigDecimal adapterScore, BigDecimal deltaScore,
                             String status, boolean approved, Map<String, Object> metrics,
                             String notes, UUID evaluatedBy) {
        this.tenantId = tenantId;
        this.adapterId = adapterId;
        this.datasetVersionId = datasetVersionId;
        this.baseModel = baseModel;
        this.baseScore = baseScore;
        this.adapterScore = adapterScore;
        this.deltaScore = deltaScore;
        this.status = (status == null || status.isBlank()) ? "PASSED" : status;
        this.approved = approved;
        this.metrics = metrics != null ? new LinkedHashMap<>(metrics) : new LinkedHashMap<>();
        this.notes = notes;
        this.evaluatedBy = evaluatedBy;
    }

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getAdapterId() { return adapterId; }
    public UUID getDatasetVersionId() { return datasetVersionId; }
    public String getBaseModel() { return baseModel; }
    public BigDecimal getBaseScore() { return baseScore; }
    public BigDecimal getAdapterScore() { return adapterScore; }
    public BigDecimal getDeltaScore() { return deltaScore; }
    public String getStatus() { return status; }
    public boolean isApproved() { return approved; }
    public Map<String, Object> getMetrics() { return metrics; }
    public String getNotes() { return notes; }
    public UUID getEvaluatedBy() { return evaluatedBy; }
    public Instant getCreatedAt() { return createdAt; }
}
