package com.agentforge.repository.finetuning;

import com.agentforge.entity.finetuning.FtDatasetVersion;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FtDatasetVersionRepository extends JpaRepository<FtDatasetVersion, UUID> {
    List<FtDatasetVersion> findAllByDatasetIdAndTenantIdOrderByVersionNumberDesc(UUID datasetId, UUID tenantId);
    Optional<FtDatasetVersion> findByIdAndTenantId(UUID id, UUID tenantId);
    Optional<FtDatasetVersion> findTopByDatasetIdAndTenantIdOrderByVersionNumberDesc(UUID datasetId, UUID tenantId);
}
