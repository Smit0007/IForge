package com.agentforge.repository.finetuning;

import com.agentforge.entity.finetuning.FtModelRoutingLog;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FtModelRoutingLogRepository extends JpaRepository<FtModelRoutingLog, UUID> {
    List<FtModelRoutingLog> findAllByTenantIdOrderByCreatedAtDesc(UUID tenantId);
}
