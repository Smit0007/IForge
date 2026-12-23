package com.agentforge.repository;

import com.agentforge.entity.ModelRegistryEntry;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ModelRegistryRepository extends JpaRepository<ModelRegistryEntry, UUID> {

    List<ModelRegistryEntry> findAllByOrderByIsDefaultDescUpdatedAtDesc();

    List<ModelRegistryEntry> findAllByTargetAgentIgnoreCaseOrderByIsDefaultDescUpdatedAtDesc(String targetAgent);

    Optional<ModelRegistryEntry> findByNameAndVersion(String name, String version);

    @Modifying
    @Query("""
            UPDATE ModelRegistryEntry m
               SET m.isDefault = false,
                   m.updatedAt = :now
             WHERE lower(m.targetAgent) = lower(:targetAgent)
               AND m.id <> :modelId
               AND m.isDefault = true
            """)
    int clearDefaultForTargetAgent(
            @Param("targetAgent") String targetAgent,
            @Param("modelId") UUID modelId,
            @Param("now") Instant now
    );
}
