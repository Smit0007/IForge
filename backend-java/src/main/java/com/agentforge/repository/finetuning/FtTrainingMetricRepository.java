package com.agentforge.repository.finetuning;

import com.agentforge.entity.finetuning.FtTrainingMetric;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FtTrainingMetricRepository extends JpaRepository<FtTrainingMetric, UUID> {
    List<FtTrainingMetric> findAllByTrainingJobIdAndTenantIdOrderByStepAsc(UUID trainingJobId, UUID tenantId);
}
