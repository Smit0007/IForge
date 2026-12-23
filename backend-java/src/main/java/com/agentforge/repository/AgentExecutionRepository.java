package com.agentforge.repository;

import com.agentforge.entity.AgentExecution;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AgentExecutionRepository extends JpaRepository<AgentExecution, UUID> {
    List<AgentExecution> findAllByTaskIdOrderByStepIndexAsc(UUID taskId);

    List<AgentExecution> findAllByTaskProjectUserId(UUID userId);

    List<AgentExecution> findAllByTaskProjectIdAndTaskProjectUserId(UUID projectId, UUID userId);
}
