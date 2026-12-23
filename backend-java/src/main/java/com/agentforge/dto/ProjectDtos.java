package com.agentforge.dto;

import com.agentforge.entity.Project;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class ProjectDtos {

    private ProjectDtos() {
    }

    public record CreateProjectRequest(
            @NotBlank(message = "Project name is required")
            @Size(min = 2, max = 160, message = "Project name must be between 2 and 160 characters")
            String name,

            @Size(max = 2000, message = "Description must be at most 2000 characters")
            String description
    ) {
    }

    public record UpdateProjectRequest(
            @NotBlank(message = "Project name is required")
            @Size(min = 2, max = 160, message = "Project name must be between 2 and 160 characters")
            String name,

            @Size(max = 2000, message = "Description must be at most 2000 characters")
            String description
    ) {
    }

    public record ProjectResponse(
            UUID id,
            UUID userId,
            String name,
            String description,
            long taskCount,
            long fileCount,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static ProjectResponse from(Project project, long taskCount, long fileCount) {
            return new ProjectResponse(
                    project.getId(),
                    project.getUser().getId(),
                    project.getName(),
                    project.getDescription(),
                    taskCount,
                    fileCount,
                    project.getCreatedAt(),
                    project.getUpdatedAt()
            );
        }
    }
}
