package com.agentforge.repository.finetuning;

import com.agentforge.entity.finetuning.FtModelDeployment;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FtModelDeploymentRepository extends JpaRepository<FtModelDeployment, UUID> {
    List<FtModelDeployment> findAllByTenantIdAndDomainIdOrderByDeployedAtDesc(UUID tenantId, UUID domainId);
    Optional<FtModelDeployment> findTopByTenantIdAndDomainIdAndStatusOrderByDeployedAtDesc(UUID tenantId, UUID domainId, String status);
}
