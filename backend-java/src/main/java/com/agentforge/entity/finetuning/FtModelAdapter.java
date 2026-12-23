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
@Table(name = "ft_model_adapters")
public class FtModelAdapter {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "domain_id", nullable = false)
    private UUID domainId;

    @Column(name = "training_job_id")
    private UUID trainingJobId;

    @Column(nullable = false, length = 128)
    private String name;

    @Column(nullable = false, length = 64)
    private String version;

    @Column(name = "base_model", nullable = false, length = 255)
    private String baseModel;

    @Column(name = "adapter_type", nullable = false, length = 32)
    private String adapterType = "LORA";

    @Column(name = "artifact_uri", nullable = false, columnDefinition = "TEXT")
    private String artifactUri;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "artifact_checksum", length = 64)
    private String artifactChecksum;

    @Column(nullable = false, length = 32)
    private String status = "CANDIDATE";

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "lora_config", nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> loraConfig = new LinkedHashMap<>();

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "promoted_at")
    private Instant promotedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public FtModelAdapter() {
    }

    public FtModelAdapter(UUID tenantId, UUID domainId, UUID trainingJobId, String name, String version,
                          String baseModel, String adapterType, String artifactUri, String artifactChecksum,
                          Map<String, Object> loraConfig, UUID createdBy) {
        this.tenantId = tenantId;
        this.domainId = domainId;
        this.trainingJobId = trainingJobId;
        this.name = name;
        this.version = version;
        this.baseModel = baseModel;
        this.adapterType = (adapterType == null || adapterType.isBlank()) ? "LORA" : adapterType;
        this.artifactUri = artifactUri;
        this.artifactChecksum = artifactChecksum;
        this.status = "CANDIDATE";
        this.loraConfig = loraConfig != null ? new LinkedHashMap<>(loraConfig) : new LinkedHashMap<>();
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
    public UUID getTrainingJobId() { return trainingJobId; }
    public void setTrainingJobId(UUID trainingJobId) { this.trainingJobId = trainingJobId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
    public String getBaseModel() { return baseModel; }
    public void setBaseModel(String baseModel) { this.baseModel = baseModel; }
    public String getAdapterType() { return adapterType; }
    public void setAdapterType(String adapterType) { this.adapterType = adapterType; }
    public String getArtifactUri() { return artifactUri; }
    public void setArtifactUri(String artifactUri) { this.artifactUri = artifactUri; }
    public String getArtifactChecksum() { return artifactChecksum; }
    public void setArtifactChecksum(String artifactChecksum) { this.artifactChecksum = artifactChecksum; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Map<String, Object> getLoraConfig() { return loraConfig; }
    public void setLoraConfig(Map<String, Object> loraConfig) { this.loraConfig = loraConfig != null ? new LinkedHashMap<>(loraConfig) : new LinkedHashMap<>(); }
    public UUID getCreatedBy() { return createdBy; }
    public void setCreatedBy(UUID createdBy) { this.createdBy = createdBy; }
    public Instant getPromotedAt() { return promotedAt; }
    public void setPromotedAt(Instant promotedAt) { this.promotedAt = promotedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
