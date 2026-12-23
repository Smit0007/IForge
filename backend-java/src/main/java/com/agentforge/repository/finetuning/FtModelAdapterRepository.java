package com.agentforge.repository.finetuning;

import com.agentforge.entity.finetuning.FtModelAdapter;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FtModelAdapterRepository extends JpaRepository<FtModelAdapter, UUID> {
    List<FtModelAdapter> findAllByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    List<FtModelAdapter> findAllByTenantIdAndDomainIdOrderByCreatedAtDesc(UUID tenantId, UUID domainId);
    Optional<FtModelAdapter> findByIdAndTenantId(UUID id, UUID tenantId);
    Optional<FtModelAdapter> findByTenantIdAndDomainIdAndNameAndVersion(UUID tenantId, UUID domainId, String name, String version);
}
