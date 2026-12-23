package com.agentforge.controller;

import com.agentforge.dto.FineTuningDtos.AdapterResponse;
import com.agentforge.dto.FineTuningDtos.CheckpointReportRequest;
import com.agentforge.dto.FineTuningDtos.ColabInstructionsResponse;
import com.agentforge.dto.FineTuningDtos.CreateDatasetRequest;
import com.agentforge.dto.FineTuningDtos.CreateDatasetVersionRequest;
import com.agentforge.dto.FineTuningDtos.CreateDomainRequest;
import com.agentforge.dto.FineTuningDtos.DatasetResponse;
import com.agentforge.dto.FineTuningDtos.DatasetStatsResponse;
import com.agentforge.dto.FineTuningDtos.DatasetVersionResponse;
import com.agentforge.dto.FineTuningDtos.DomainResponse;
import com.agentforge.dto.FineTuningDtos.EvaluationResponse;
import com.agentforge.dto.FineTuningDtos.FailTrainingJobRequest;
import com.agentforge.dto.FineTuningDtos.PromoteOrRollbackRequest;
import com.agentforge.dto.FineTuningDtos.RegisterAdapterRequest;
import com.agentforge.dto.FineTuningDtos.RegisterEvaluationRequest;
import com.agentforge.dto.FineTuningDtos.SubmitTrainingJobRequest;
import com.agentforge.dto.FineTuningDtos.TrainingJobResponse;
import com.agentforge.security.UserPrincipal;
import com.agentforge.service.FineTuningService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/finetuning")
public class FineTuningController {

    private final FineTuningService fineTuningService;

    public FineTuningController(FineTuningService fineTuningService) {
        this.fineTuningService = fineTuningService;
    }

    // --- Domains ---

    @GetMapping("/domains")
    public ResponseEntity<List<DomainResponse>> listDomains(@AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(fineTuningService.listDomains(tenantId(principal)));
    }

    @PostMapping("/domains")
    public ResponseEntity<DomainResponse> createDomain(
            @Valid @RequestBody CreateDomainRequest request,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        UUID userId = principal.getId();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(fineTuningService.createDomain(userId, userId, request));
    }

    @GetMapping("/domains/{domainId}")
    public ResponseEntity<DomainResponse> getDomain(
            @PathVariable UUID domainId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(fineTuningService.getDomain(tenantId(principal), domainId));
    }

    @GetMapping("/domains/{domainId}/active-adapter")
    public ResponseEntity<AdapterResponse> getActiveAdapter(
            @PathVariable UUID domainId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return fineTuningService.getActiveAdapter(tenantId(principal), domainId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    // --- Datasets ---

    @GetMapping("/datasets")
    public ResponseEntity<List<DatasetResponse>> listDatasets(
            @RequestParam(name = "domainId", required = false) UUID domainId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(fineTuningService.listDatasets(tenantId(principal), domainId));
    }

    @PostMapping("/datasets")
    public ResponseEntity<DatasetResponse> createDataset(
            @Valid @RequestBody CreateDatasetRequest request,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        UUID userId = principal.getId();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(fineTuningService.createDataset(userId, userId, request));
    }

    @GetMapping("/datasets/{datasetId}")
    public ResponseEntity<DatasetResponse> getDataset(
            @PathVariable UUID datasetId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(fineTuningService.getDataset(tenantId(principal), datasetId));
    }

    @PostMapping("/datasets/{datasetId}/versions")
    public ResponseEntity<DatasetVersionResponse> createDatasetVersion(
            @PathVariable UUID datasetId,
            @Valid @RequestBody CreateDatasetVersionRequest request,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        UUID userId = principal.getId();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(fineTuningService.createDatasetVersion(userId, userId, datasetId, request));
    }

    @GetMapping("/datasets/{datasetId}/versions")
    public ResponseEntity<List<DatasetVersionResponse>> listDatasetVersions(
            @PathVariable UUID datasetId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(fineTuningService.listDatasetVersions(tenantId(principal), datasetId));
    }

    @PostMapping("/datasets/{datasetId}/validate")
    public ResponseEntity<DatasetResponse> validateDataset(
            @PathVariable UUID datasetId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(fineTuningService.triggerValidation(tenantId(principal), datasetId));
    }

    @GetMapping("/datasets/{datasetId}/stats")
    public ResponseEntity<DatasetStatsResponse> getDatasetStats(
            @PathVariable UUID datasetId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(fineTuningService.getDatasetStats(tenantId(principal), datasetId));
    }

    // --- Training Jobs ---

    @PostMapping("/jobs")
    public ResponseEntity<TrainingJobResponse> submitJob(
            @Valid @RequestBody SubmitTrainingJobRequest request,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        UUID userId = principal.getId();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(fineTuningService.submitTrainingJob(userId, userId, request));
    }

    @GetMapping("/jobs")
    public ResponseEntity<List<TrainingJobResponse>> listJobs(
            @RequestParam(name = "domainId", required = false) UUID domainId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(fineTuningService.listTrainingJobs(tenantId(principal), domainId));
    }

    @GetMapping("/jobs/{jobId}")
    public ResponseEntity<TrainingJobResponse> getJob(
            @PathVariable UUID jobId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(fineTuningService.getTrainingJob(tenantId(principal), jobId));
    }

    @PostMapping("/jobs/{jobId}/start")
    public ResponseEntity<TrainingJobResponse> startJob(
            @PathVariable UUID jobId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(fineTuningService.startJob(tenantId(principal), jobId));
    }

    @PostMapping("/jobs/{jobId}/checkpoint")
    public ResponseEntity<TrainingJobResponse> reportCheckpoint(
            @PathVariable UUID jobId,
            @Valid @RequestBody CheckpointReportRequest request,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(fineTuningService.reportCheckpoint(tenantId(principal), jobId, request));
    }

    @PostMapping("/jobs/{jobId}/complete")
    public ResponseEntity<TrainingJobResponse> completeJob(
            @PathVariable UUID jobId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(fineTuningService.completeJob(tenantId(principal), jobId));
    }

    @PostMapping("/jobs/{jobId}/fail")
    public ResponseEntity<TrainingJobResponse> failJob(
            @PathVariable UUID jobId,
            @Valid @RequestBody FailTrainingJobRequest request,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(fineTuningService.failJob(tenantId(principal), jobId, request));
    }

    @PostMapping("/jobs/{jobId}/cancel")
    public ResponseEntity<TrainingJobResponse> cancelJob(
            @PathVariable UUID jobId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(fineTuningService.cancelJob(tenantId(principal), jobId));
    }

    @GetMapping("/jobs/{jobId}/colab-instructions")
    public ResponseEntity<ColabInstructionsResponse> getColabInstructions(
            @PathVariable UUID jobId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(fineTuningService.getColabInstructions(tenantId(principal), jobId));
    }

    // --- Adapters & Evaluations ---

    @PostMapping("/adapters")
    public ResponseEntity<AdapterResponse> registerAdapter(
            @Valid @RequestBody RegisterAdapterRequest request,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        UUID userId = principal.getId();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(fineTuningService.registerAdapter(userId, userId, request));
    }

    @GetMapping("/adapters")
    public ResponseEntity<List<AdapterResponse>> listAdapters(
            @RequestParam(name = "domainId", required = false) UUID domainId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(fineTuningService.listAdapters(tenantId(principal), domainId));
    }

    @PostMapping("/evaluations")
    public ResponseEntity<EvaluationResponse> registerEvaluation(
            @Valid @RequestBody RegisterEvaluationRequest request,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        UUID userId = principal.getId();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(fineTuningService.registerEvaluation(userId, userId, request));
    }

    @GetMapping("/evaluations")
    public ResponseEntity<List<EvaluationResponse>> listEvaluations(
            @RequestParam(name = "adapterId", required = false) UUID adapterId,
            @AuthenticationPrincipal UserPrincipal principal
    ) {
        return ResponseEntity.ok(fineTuningService.listEvaluations(tenantId(principal), adapterId));
    }

    @PostMapping("/adapters/{adapterId}/promote")
    public ResponseEntity<AdapterResponse> promoteAdapter(
            @PathVariable UUID adapterId,
            @RequestBody(required = false) PromoteOrRollbackRequest request,
            @AuthenticationPrincipal UserPrincipal principal,
            HttpServletRequest httpRequest
    ) {
        String reason = request != null ? request.reason() : null;
        return ResponseEntity.ok(fineTuningService.promoteAdapter(
                tenantId(principal), principal.getId(), adapterId, reason, httpRequest.getRemoteAddr()
        ));
    }

    @PostMapping("/adapters/{adapterId}/rollback")
    public ResponseEntity<AdapterResponse> rollbackAdapter(
            @PathVariable UUID adapterId,
            @RequestBody(required = false) PromoteOrRollbackRequest request,
            @AuthenticationPrincipal UserPrincipal principal,
            HttpServletRequest httpRequest
    ) {
        String reason = request != null ? request.reason() : null;
        return ResponseEntity.ok(fineTuningService.rollbackAdapter(
                tenantId(principal), principal.getId(), adapterId, reason, httpRequest.getRemoteAddr()
        ));
    }

    private UUID tenantId(UserPrincipal principal) {
        return principal.getId();
    }
}
