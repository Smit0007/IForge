package com.agentforge.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "model_registry")
public class ModelRegistryEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 128)
    private String name;

    @Column(nullable = false, length = 64)
    private String version;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ModelProvider provider;

    @Column(name = "endpoint_url", columnDefinition = "TEXT")
    private String endpointUrl;

    @Column(name = "base_model", nullable = false, length = 255)
    private String baseModel;

    @Column(name = "target_agent", nullable = false, length = 64)
    private String targetAgent = "Critic";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ModelStatus status = ModelStatus.STAGING;

    @Column(name = "is_default", nullable = false)
    private boolean isDefault = false;

    @Column(name = "eval_score", precision = 5, scale = 4)
    private BigDecimal evalScore;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "lora_config", nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> loraConfig = new LinkedHashMap<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public ModelRegistryEntry() {
    }

    public ModelRegistryEntry(
            String name,
            String version,
            ModelProvider provider,
            String endpointUrl,
            String baseModel,
            String targetAgent,
            ModelStatus status,
            boolean isDefault,
            BigDecimal evalScore,
            Map<String, Object> loraConfig
    ) {
        this.name = name;
        this.version = version;
        this.provider = provider;
        this.endpointUrl = endpointUrl;
        this.baseModel = baseModel;
        this.targetAgent = (targetAgent == null || targetAgent.isBlank()) ? "Critic" : targetAgent;
        this.status = status != null ? status : ModelStatus.STAGING;
        this.isDefault = isDefault;
        this.evalScore = evalScore;
        this.loraConfig = loraConfig != null ? new LinkedHashMap<>(loraConfig) : new LinkedHashMap<>();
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

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getVersion() {
        return version;
    }

    public void setVersion(String version) {
        this.version = version;
    }

    public ModelProvider getProvider() {
        return provider;
    }

    public void setProvider(ModelProvider provider) {
        this.provider = provider;
    }

    public String getEndpointUrl() {
        return endpointUrl;
    }

    public void setEndpointUrl(String endpointUrl) {
        this.endpointUrl = endpointUrl;
    }

    public String getBaseModel() {
        return baseModel;
    }

    public void setBaseModel(String baseModel) {
        this.baseModel = baseModel;
    }

    public String getTargetAgent() {
        return targetAgent;
    }

    public void setTargetAgent(String targetAgent) {
        this.targetAgent = targetAgent;
    }

    public ModelStatus getStatus() {
        return status;
    }

    public void setStatus(ModelStatus status) {
        this.status = status;
    }

    public boolean isDefault() {
        return isDefault;
    }

    public void setDefault(boolean isDefault) {
        this.isDefault = isDefault;
    }

    public BigDecimal getEvalScore() {
        return evalScore;
    }

    public void setEvalScore(BigDecimal evalScore) {
        this.evalScore = evalScore;
    }

    public Map<String, Object> getLoraConfig() {
        return loraConfig;
    }

    public void setLoraConfig(Map<String, Object> loraConfig) {
        this.loraConfig = loraConfig != null ? new LinkedHashMap<>(loraConfig) : new LinkedHashMap<>();
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
