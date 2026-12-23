package com.agentforge.repository.finetuning;

import com.agentforge.entity.finetuning.FtModelEvaluation;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FtModelEvaluationRepository extends JpaRepository<FtModelEvaluation, UUID> {
    List<FtModelEvaluation> findAllByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    List<FtModelEvaluation> findAllByAdapterIdAndTenantIdOrderByCreatedAtDesc(UUID adapterId, UUID tenantId);
    Optional<FtModelEvaluation> findTopByAdapterIdAndTenantIdOrderByCreatedAtDesc(UUID adapterId, UUID tenantId);
}
