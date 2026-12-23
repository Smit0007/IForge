package com.agentforge.entity.finetuning;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ft_model_routing_logs")
public class FtModelRoutingLog {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "domain_id")
    private UUID domainId;

    @Column(name = "adapter_id")
    private UUID adapterId;

    @Column(name = "request_id", length = 128)
    private String requestId;

    @Column(name = "selected_model", nullable = false, length = 255)
    private String selectedModel;

    @Column(name = "routing_reason", length = 128)
    private String routingReason;

    @Column(name = "latency_ms")
    private Integer latencyMs;

    @Column(name = "fallback_used", nullable = false)
    private boolean fallbackUsed = false;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public FtModelRoutingLog() {
    }

    public FtModelRoutingLog(UUID tenantId, UUID domainId, UUID adapterId, String requestId,
                             String selectedModel, String routingReason, Integer latencyMs, boolean fallbackUsed) {
        this.tenantId = tenantId;
        this.domainId = domainId;
        this.adapterId = adapterId;
        this.requestId = requestId;
        this.selectedModel = selectedModel;
        this.routingReason = routingReason;
        this.latencyMs = latencyMs;
        this.fallbackUsed = fallbackUsed;
    }

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getDomainId() { return domainId; }
    public UUID getAdapterId() { return adapterId; }
    public String getRequestId() { return requestId; }
    public String getSelectedModel() { return selectedModel; }
    public String getRoutingReason() { return routingReason; }
    public Integer getLatencyMs() { return latencyMs; }
    public boolean isFallbackUsed() { return fallbackUsed; }
    public Instant getCreatedAt() { return createdAt; }
}
