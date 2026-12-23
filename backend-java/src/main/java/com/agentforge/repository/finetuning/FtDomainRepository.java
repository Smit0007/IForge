package com.agentforge.repository.finetuning;

import com.agentforge.entity.finetuning.FtDomain;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FtDomainRepository extends JpaRepository<FtDomain, UUID> {
    List<FtDomain> findAllByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    Optional<FtDomain> findByIdAndTenantId(UUID id, UUID tenantId);
    Optional<FtDomain> findByTenantIdAndSlug(UUID tenantId, String slug);
}
