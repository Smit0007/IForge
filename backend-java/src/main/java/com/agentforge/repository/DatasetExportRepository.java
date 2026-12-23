package com.agentforge.repository;

import com.agentforge.entity.DatasetExport;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DatasetExportRepository extends JpaRepository<DatasetExport, UUID> {

    List<DatasetExport> findAllByOrderByCreatedAtDesc();

    List<DatasetExport> findAllByProjectIdOrderByCreatedAtDesc(UUID projectId);
}
