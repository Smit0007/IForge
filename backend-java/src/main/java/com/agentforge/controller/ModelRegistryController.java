package com.agentforge.controller;

import com.agentforge.dto.ModelDtos.CreateModelRequest;
import com.agentforge.dto.ModelDtos.DatasetExportRequest;
import com.agentforge.dto.ModelDtos.DatasetExportResponse;
import com.agentforge.dto.ModelDtos.ModelRegistryEntryResponse;
import com.agentforge.entity.DatasetExport;
import com.agentforge.entity.ModelRegistryEntry;
import com.agentforge.entity.ModelStatus;
import com.agentforge.exception.ConflictException;
import com.agentforge.exception.ResourceNotFoundException;
import com.agentforge.repository.DatasetExportRepository;
import com.agentforge.repository.ModelRegistryRepository;
import com.agentforge.security.UserPrincipal;
import com.agentforge.service.AiServiceClient;
import com.agentforge.service.AuditLogService;
import com.agentforge.service.ProjectService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class ModelRegistryController {

    private final ModelRegistryRepository modelRegistryRepository;
    private final DatasetExportRepository datasetExportRepository;
    private final AiServiceClient aiServiceClient;
    private final ProjectService projectService;
    private final AuditLogService auditLogService;

    public ModelRegistryController(
            ModelRegistryRepository modelRegistryRepository,
            DatasetExportRepository datasetExportRepository,
            AiServiceClient aiServiceClient,
            ProjectService projectService,
            AuditLogService auditLogService
    ) {
        this.modelRegistryRepository = modelRegistryRepository;
        this.datasetExportRepository = datasetExportRepository;
        this.aiServiceClient = aiServiceClient;
        this.projectService = projectService;
        this.auditLogService = auditLogService;
    }

    @GetMapping("/models")
    public ResponseEntity<List<ModelRegistryEntryResponse>> listModels(
            @RequestParam(name = "targetAgent", required = false) String targetAgent
    ) {
        List<ModelRegistryEntry> entries = (targetAgent != null && !targetAgent.isBlank())
                ? modelRegistryRepository.findAllByTargetAgentIgnoreCaseOrderByIsDefaultDescUpdatedAtDesc(targetAgent.trim())
                : modelRegistryRepository.findAllByOrderByIsDefaultDescUpdatedAtDesc();

        if (!entries.isEmpty()) {
            return ResponseEntity.ok(entries.stream().map(ModelRegistryEntryResponse::from).toList());
        }

        List<ModelRegistryEntryResponse> proxied = aiServiceClient.listModels(targetAgent).orElse(List.of());
        return ResponseEntity.ok(proxied);
    }

    @PostMapping("/models")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public ResponseEntity<ModelRegistryEntryResponse> createModel(
            @Valid @RequestBody CreateModelRequest request,
            @AuthenticationPrincipal UserPrincipal principal,
            HttpServletRequest httpRequest
    ) {
        String name = request.name().trim();
        String version = request.version().trim();
        if (modelRegistryRepository.findByNameAndVersion(name, version).isPresent()) {
            throw new ConflictException("Model '" + name + "' version '" + version + "' already exists");
        }

        String targetAgent = (request.targetAgent() == null || request.targetAgent().isBlank())
                ? "Critic"
                : request.targetAgent().trim();
        boolean isDefault = Boolean.TRUE.equals(request.isDefault());
        ModelStatus status = request.status() != null
                ? request.status()
                : (isDefault ? ModelStatus.ACTIVE : ModelStatus.STAGING);

        ModelRegistryEntry entry = new ModelRegistryEntry(
                name,
                version,
                request.provider(),
                request.endpointUrl() != null && !request.endpointUrl().isBlank()
                        ? request.endpointUrl().trim()
                        : null,
                request.baseModel().trim(),
                targetAgent,
                status,
                isDefault,
                request.evalScore(),
                request.loraConfig()
        );

        ModelRegistryEntry saved = modelRegistryRepository.save(entry);
        if (saved.isDefault()) {
            modelRegistryRepository.clearDefaultForTargetAgent(saved.getTargetAgent(), saved.getId(), Instant.now());
        }

        auditLogService.record(
                principal != null ? principal.getId() : null,
                AuditLogService.ACTION_MODEL_CREATE,
                "MODEL",
                saved.getId().toString(),
                httpRequest.getRemoteAddr(),
                "SUCCESS",
                Map.of("name", saved.getName(), "version", saved.getVersion(), "targetAgent", saved.getTargetAgent())
        );

        return ResponseEntity.status(HttpStatus.CREATED).body(ModelRegistryEntryResponse.from(saved));
    }

    @PatchMapping("/models/{modelId}/activate")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public ResponseEntity<ModelRegistryEntryResponse> activateModel(
            @PathVariable UUID modelId,
            @AuthenticationPrincipal UserPrincipal principal,
            HttpServletRequest httpRequest
    ) {
        ModelRegistryEntry entry = modelRegistryRepository.findById(modelId)
                .orElseThrow(() -> new ResourceNotFoundException("Model not found: " + modelId));

        Instant now = Instant.now();
        modelRegistryRepository.clearDefaultForTargetAgent(entry.getTargetAgent(), entry.getId(), now);

        entry.setStatus(ModelStatus.ACTIVE);
        entry.setDefault(true);
        entry.setUpdatedAt(now);
        ModelRegistryEntry saved = modelRegistryRepository.save(entry);

        // Best-effort notify AI service router to refresh active model cache
        aiServiceClient.activateModel(saved.getId());

        auditLogService.record(
                principal != null ? principal.getId() : null,
                AuditLogService.ACTION_MODEL_ACTIVATE,
                "MODEL",
                saved.getId().toString(),
                httpRequest.getRemoteAddr(),
                "SUCCESS",
                Map.of("name", saved.getName(), "version", saved.getVersion(), "targetAgent", saved.getTargetAgent())
        );

        return ResponseEntity.ok(ModelRegistryEntryResponse.from(saved));
    }

    @PostMapping("/datasets/export")
    public ResponseEntity<DatasetExportResponse> exportDataset(
            @Valid @RequestBody DatasetExportRequest request,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        UUID userId = principal.getId();
        if (request.projectId() != null) {
            projectService.findOwnedProject(request.projectId(), userId);
        }

        Optional<DatasetExportResponse> remote = aiServiceClient.exportDataset(request, userId);
        if (remote.isPresent()) {
            return ResponseEntity.ok(remote.get());
        }

        // DB fallback: return most recent matching export record, or record a placeholder export
        List<DatasetExport> recent = request.projectId() != null
                ? datasetExportRepository.findAllByProjectIdOrderByCreatedAtDesc(request.projectId())
                : datasetExportRepository.findAllByOrderByCreatedAtDesc();

        if (!recent.isEmpty()) {
            DatasetExport latest = recent.get(0);
            return ResponseEntity.ok(DatasetExportResponse.from(latest, List.of(), "fallback-db"));
        }

        String format = (request.format() == null || request.format().isBlank()) ? "jsonl" : request.format().trim();
        DatasetExport fallback = datasetExportRepository.save(new DatasetExport(
                request.projectId(),
                request.agentName() != null && !request.agentName().isBlank() ? request.agentName().trim() : null,
                format,
                0,
                null,
                userId
        ));
        return ResponseEntity.ok(DatasetExportResponse.from(fallback, List.of(), "fallback-db"));
    }

    @GetMapping("/datasets/exports")
    public ResponseEntity<List<DatasetExportResponse>> listDatasetExports(
            @RequestParam(name = "projectId", required = false) UUID projectId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        if (projectId != null) {
            projectService.findOwnedProject(projectId, principal.getId());
        }

        List<DatasetExport> exports = projectId != null
                ? datasetExportRepository.findAllByProjectIdOrderByCreatedAtDesc(projectId)
                : datasetExportRepository.findAllByOrderByCreatedAtDesc();

        List<DatasetExportResponse> responses = exports.stream()
                .map(export -> DatasetExportResponse.from(export, List.of(), "db"))
                .toList();
        return ResponseEntity.ok(responses);
    }
}
