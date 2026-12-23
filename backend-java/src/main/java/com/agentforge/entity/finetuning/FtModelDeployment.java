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
@Table(name = "ft_model_deployments")
public class FtModelDeployment {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "domain_id", nullable = false)
    private UUID domainId;

    @Column(name = "adapter_id", nullable = false)
    private UUID adapterId;

    @Column(name = "previous_adapter_id")
    private UUID previousAdapterId;

    @Column(nullable = false, length = 32)
    private String status = "ACTIVE";

    @Column(name = "deployed_by")
    private UUID deployedBy;

    @Column(columnDefinition = "TEXT")
    private String reason;

    @Column(name = "deployed_at", nullable = false, updatable = false)
    private Instant deployedAt;

    @Column(name = "rolled_back_at")
    private Instant rolledBackAt;

    public FtModelDeployment() {
    }

    public FtModelDeployment(UUID tenantId, UUID domainId, UUID adapterId, UUID previousAdapterId, UUID deployedBy, String reason) {
        this.tenantId = tenantId;
        this.domainId = domainId;
        this.adapterId = adapterId;
        this.previousAdapterId = previousAdapterId;
        this.status = "ACTIVE";
        this.deployedBy = deployedBy;
        this.reason = reason;
    }

    @PrePersist
    void onCreate() {
        this.deployedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getDomainId() { return domainId; }
    public UUID getAdapterId() { return adapterId; }
    public UUID getPreviousAdapterId() { return previousAdapterId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public UUID getDeployedBy() { return deployedBy; }
    public String getReason() { return reason; }
    public Instant getDeployedAt() { return deployedAt; }
    public Instant getRolledBackAt() { return rolledBackAt; }
    public void setRolledBackAt(Instant rolledBackAt) { this.rolledBackAt = rolledBackAt; }
}
