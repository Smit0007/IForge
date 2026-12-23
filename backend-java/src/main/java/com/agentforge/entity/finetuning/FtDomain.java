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
@Table(name = "ft_domains")
public class FtDomain {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(nullable = false, length = 64)
    private String slug;

    @Column(nullable = false, length = 128)
    private String name;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "base_model", nullable = false, length = 255)
    private String baseModel = "meta-llama/Llama-3.1-8B-Instruct";

    @Column(nullable = false, length = 32)
    private String status = "ACTIVE";

    @Column(name = "is_system", nullable = false)
    private boolean isSystem = false;

    @Column(name = "active_adapter_id")
    private UUID activeAdapterId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> config = new LinkedHashMap<>();

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public FtDomain() {
    }

    public FtDomain(UUID tenantId, String slug, String name, String description, String baseModel, Map<String, Object> config, UUID createdBy) {
        this.tenantId = tenantId;
        this.slug = slug;
        this.name = name;
        this.description = description;
        this.baseModel = (baseModel == null || baseModel.isBlank()) ? "meta-llama/Llama-3.1-8B-Instruct" : baseModel;
        this.status = "ACTIVE";
        this.config = config != null ? new LinkedHashMap<>(config) : new LinkedHashMap<>();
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
    public String getSlug() { return slug; }
    public void setSlug(String slug) { this.slug = slug; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getBaseModel() { return baseModel; }
    public void setBaseModel(String baseModel) { this.baseModel = baseModel; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public boolean isSystem() { return isSystem; }
    public void setSystem(boolean system) { isSystem = system; }
    public UUID getActiveAdapterId() { return activeAdapterId; }
    public void setActiveAdapterId(UUID activeAdapterId) { this.activeAdapterId = activeAdapterId; }
    public Map<String, Object> getConfig() { return config; }
    public void setConfig(Map<String, Object> config) { this.config = config != null ? new LinkedHashMap<>(config) : new LinkedHashMap<>(); }
    public UUID getCreatedBy() { return createdBy; }
    public void setCreatedBy(UUID createdBy) { this.createdBy = createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
