package com.agentforge.repository;

import com.agentforge.entity.ProjectFile;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProjectFileRepository extends JpaRepository<ProjectFile, UUID> {
    List<ProjectFile> findAllByProjectIdOrderByCreatedAtDesc(UUID projectId);
    Optional<ProjectFile> findByIdAndProjectUserId(UUID id, UUID userId);
    Optional<ProjectFile> findByIdAndProjectIdAndProjectUserId(UUID id, UUID projectId, UUID userId);
    long countByProjectId(UUID projectId);
}
