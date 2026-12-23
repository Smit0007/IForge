package com.agentforge.repository.finetuning;

import com.agentforge.entity.finetuning.FtTrainingJob;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FtTrainingJobRepository extends JpaRepository<FtTrainingJob, UUID> {
    List<FtTrainingJob> findAllByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    List<FtTrainingJob> findAllByTenantIdAndDomainIdOrderByCreatedAtDesc(UUID tenantId, UUID domainId);
    Optional<FtTrainingJob> findByIdAndTenantId(UUID id, UUID tenantId);
}
