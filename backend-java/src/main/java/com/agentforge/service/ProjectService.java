package com.agentforge.service;

import com.agentforge.dto.ProjectDtos.CreateProjectRequest;
import com.agentforge.dto.ProjectDtos.ProjectResponse;
import com.agentforge.dto.ProjectDtos.UpdateProjectRequest;
import com.agentforge.entity.Project;
import com.agentforge.entity.User;
import com.agentforge.exception.ResourceNotFoundException;
import com.agentforge.repository.ProjectFileRepository;
import com.agentforge.repository.ProjectRepository;
import com.agentforge.repository.TaskRepository;
import com.agentforge.repository.UserRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProjectService {

    private final ProjectRepository projectRepository;
    private final UserRepository userRepository;
    private final TaskRepository taskRepository;
    private final ProjectFileRepository fileRepository;

    public ProjectService(
            ProjectRepository projectRepository,
            UserRepository userRepository,
            TaskRepository taskRepository,
            ProjectFileRepository fileRepository
    ) {
        this.projectRepository = projectRepository;
        this.userRepository = userRepository;
        this.taskRepository = taskRepository;
        this.fileRepository = fileRepository;
    }

    @Transactional(readOnly = true)
    public List<ProjectResponse> listByUser(UUID userId) {
        return projectRepository.findAllByUserIdOrderByCreatedAtDesc(userId).stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public ProjectResponse getById(UUID projectId, UUID userId) {
        Project project = findOwnedProject(projectId, userId);
        return toResponse(project);
    }

    @Transactional
    public ProjectResponse create(UUID userId, CreateProjectRequest request) {
        User owner = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        Project project = new Project(
                owner,
                request.name().trim(),
                request.description() != null ? request.description().trim() : null
        );
        project = projectRepository.save(project);
        return ProjectResponse.from(project, 0L, 0L);
    }

    @Transactional
    public ProjectResponse update(UUID projectId, UUID userId, UpdateProjectRequest request) {
        Project project = findOwnedProject(projectId, userId);
        project.setName(request.name().trim());
        project.setDescription(request.description() != null ? request.description().trim() : null);
        project = projectRepository.save(project);
        return toResponse(project);
    }

    @Transactional
    public void delete(UUID projectId, UUID userId) {
        Project project = findOwnedProject(projectId, userId);
        projectRepository.delete(project);
    }

    @Transactional(readOnly = true)
    public Project findOwnedProject(UUID projectId, UUID userId) {
        return projectRepository.findByIdAndUserId(projectId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Project not found: " + projectId));
    }

    private ProjectResponse toResponse(Project project) {
        long taskCount = taskRepository.countByProjectId(project.getId());
        long fileCount = fileRepository.countByProjectId(project.getId());
        return ProjectResponse.from(project, taskCount, fileCount);
    }
}
