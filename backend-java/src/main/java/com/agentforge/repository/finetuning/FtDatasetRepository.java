package com.agentforge.repository.finetuning;

import com.agentforge.entity.finetuning.FtDataset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FtDatasetRepository extends JpaRepository<FtDataset, UUID> {
    List<FtDataset> findAllByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    List<FtDataset> findAllByTenantIdAndDomainIdOrderByCreatedAtDesc(UUID tenantId, UUID domainId);
    Optional<FtDataset> findByIdAndTenantId(UUID id, UUID tenantId);
    Optional<FtDataset> findByTenantIdAndDomainIdAndName(UUID tenantId, UUID domainId, String name);
}
