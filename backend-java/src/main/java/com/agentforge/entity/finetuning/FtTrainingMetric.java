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
import java.util.UUID;

@Entity
@Table(name = "ft_training_metrics")
public class FtTrainingMetric {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "training_job_id", nullable = false)
    private UUID trainingJobId;

    @Column(nullable = false)
    private int step;

    @Column(precision = 6, scale = 3)
    private BigDecimal epoch;

    @Column(name = "metric_name", nullable = false, length = 64)
    private String metricName;

    @Column(name = "metric_value", nullable = false, precision = 12, scale = 6)
    private BigDecimal metricValue;

    @Column(name = "recorded_at", nullable = false, updatable = false)
    private Instant recordedAt;

    public FtTrainingMetric() {
    }

    public FtTrainingMetric(UUID tenantId, UUID trainingJobId, int step, BigDecimal epoch, String metricName, BigDecimal metricValue) {
        this.tenantId = tenantId;
        this.trainingJobId = trainingJobId;
        this.step = step;
        this.epoch = epoch;
        this.metricName = metricName;
        this.metricValue = metricValue;
    }

    @PrePersist
    void onCreate() {
        this.recordedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getTrainingJobId() { return trainingJobId; }
    public int getStep() { return step; }
    public BigDecimal getEpoch() { return epoch; }
    public String getMetricName() { return metricName; }
    public BigDecimal getMetricValue() { return metricValue; }
    public Instant getRecordedAt() { return recordedAt; }
}
