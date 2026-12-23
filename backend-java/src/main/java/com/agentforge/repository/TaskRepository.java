package com.agentforge.repository;

import com.agentforge.entity.Task;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TaskRepository extends JpaRepository<Task, UUID> {
    List<Task> findAllByProjectIdOrderByCreatedAtDesc(UUID projectId);
    Optional<Task> findByIdAndProjectUserId(UUID id, UUID userId);
    long countByProjectId(UUID projectId);
}
