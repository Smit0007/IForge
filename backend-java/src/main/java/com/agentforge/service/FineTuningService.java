package com.agentforge.service;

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
import com.agentforge.dto.FineTuningDtos.RegisterAdapterRequest;
import com.agentforge.dto.FineTuningDtos.RegisterEvaluationRequest;
import com.agentforge.dto.FineTuningDtos.SubmitTrainingJobRequest;
import com.agentforge.dto.FineTuningDtos.TrainingJobResponse;
import com.agentforge.entity.finetuning.FtDataset;
import com.agentforge.entity.finetuning.FtDatasetVersion;
import com.agentforge.entity.finetuning.FtDomain;
import com.agentforge.entity.finetuning.FtModelAdapter;
import com.agentforge.entity.finetuning.FtModelDeployment;
import com.agentforge.entity.finetuning.FtModelEvaluation;
import com.agentforge.entity.finetuning.FtTrainingJob;
import com.agentforge.entity.finetuning.FtTrainingMetric;
import com.agentforge.exception.BadRequestException;
import com.agentforge.exception.ConflictException;
import com.agentforge.exception.ResourceNotFoundException;
import com.agentforge.repository.finetuning.FtDatasetRepository;
import com.agentforge.repository.finetuning.FtDatasetVersionRepository;
import com.agentforge.repository.finetuning.FtDomainRepository;
import com.agentforge.repository.finetuning.FtModelAdapterRepository;
import com.agentforge.repository.finetuning.FtModelDeploymentRepository;
import com.agentforge.repository.finetuning.FtModelEvaluationRepository;
import com.agentforge.repository.finetuning.FtTrainingJobRepository;
import com.agentforge.repository.finetuning.FtTrainingMetricRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FineTuningService {

    public static final String TOPIC_DATASET_CREATED = "finetuning.dataset.created";
    public static final String TOPIC_JOB_SUBMITTED = "finetuning.job.submitted";
    public static final String TOPIC_JOB_STARTED = "finetuning.job.started";
    public static final String TOPIC_JOB_COMPLETED = "finetuning.job.completed";
    public static final String TOPIC_JOB_FAILED = "finetuning.job.failed";
    public static final String TOPIC_EVALUATION_COMPLETED = "finetuning.evaluation.completed";
    public static final String TOPIC_MODEL_PROMOTED = "finetuning.model.promoted";
    public static final String TOPIC_MODEL_ROLLBACK = "finetuning.model.rollback";

    private final FtDomainRepository domainRepository;
    private final FtDatasetRepository datasetRepository;
    private final FtDatasetVersionRepository datasetVersionRepository;
    private final FtTrainingJobRepository trainingJobRepository;
    private final FtTrainingMetricRepository trainingMetricRepository;
    private final FtModelAdapterRepository adapterRepository;
    private final FtModelEvaluationRepository evaluationRepository;
    private final FtModelDeploymentRepository deploymentRepository;
    private final EventPublisher eventPublisher;
    private final AuditLogService auditLogService;

    public FineTuningService(
            FtDomainRepository domainRepository,
            FtDatasetRepository datasetRepository,
            FtDatasetVersionRepository datasetVersionRepository,
            FtTrainingJobRepository trainingJobRepository,
            FtTrainingMetricRepository trainingMetricRepository,
            FtModelAdapterRepository adapterRepository,
            FtModelEvaluationRepository evaluationRepository,
            FtModelDeploymentRepository deploymentRepository,
            EventPublisher eventPublisher,
            AuditLogService auditLogService
    ) {
        this.domainRepository = domainRepository;
        this.datasetRepository = datasetRepository;
        this.datasetVersionRepository = datasetVersionRepository;
        this.trainingJobRepository = trainingJobRepository;
        this.trainingMetricRepository = trainingMetricRepository;
        this.adapterRepository = adapterRepository;
        this.evaluationRepository = evaluationRepository;
        this.deploymentRepository = deploymentRepository;
        this.eventPublisher = eventPublisher;
        this.auditLogService = auditLogService;
    }

    // --- Domains ---

    @Transactional(readOnly = true)
    public List<DomainResponse> listDomains(UUID tenantId) {
        return domainRepository.findAllByTenantIdOrderByCreatedAtDesc(tenantId).stream()
                .map(DomainResponse::from)
                .toList();
    }

    @Transactional
    public DomainResponse createDomain(UUID tenantId, UUID userId, CreateDomainRequest req) {
        String slug = req.slug().trim().toLowerCase();
        if (domainRepository.findByTenantIdAndSlug(tenantId, slug).isPresent()) {
            throw new ConflictException("Domain with slug '" + slug + "' already exists");
        }
        FtDomain domain = new FtDomain(
                tenantId, slug, req.name().trim(), req.description(),
                req.baseModel(), req.config(), userId
        );
        return DomainResponse.from(domainRepository.save(domain));
    }

    @Transactional(readOnly = true)
    public DomainResponse getDomain(UUID tenantId, UUID domainId) {
        return DomainResponse.from(requireDomain(tenantId, domainId));
    }

    @Transactional(readOnly = true)
    public Optional<AdapterResponse> getActiveAdapter(UUID tenantId, UUID domainId) {
        FtDomain domain = requireDomain(tenantId, domainId);
        if (domain.getActiveAdapterId() == null) {
            return Optional.empty();
        }
        return adapterRepository.findByIdAndTenantId(domain.getActiveAdapterId(), tenantId)
                .map(AdapterResponse::from);
    }

    // --- Datasets & Versions ---

    @Transactional(readOnly = true)
    public List<DatasetResponse> listDatasets(UUID tenantId, UUID domainId) {
        List<FtDataset> datasets = domainId != null
                ? datasetRepository.findAllByTenantIdAndDomainIdOrderByCreatedAtDesc(tenantId, domainId)
                : datasetRepository.findAllByTenantIdOrderByCreatedAtDesc(tenantId);
        return datasets.stream().map(DatasetResponse::from).toList();
    }

    @Transactional
    public DatasetResponse createDataset(UUID tenantId, UUID userId, CreateDatasetRequest req) {
        requireDomain(tenantId, req.domainId());
        String name = req.name().trim();
        if (datasetRepository.findByTenantIdAndDomainIdAndName(tenantId, req.domainId(), name).isPresent()) {
            throw new ConflictException("Dataset '" + name + "' already exists in this domain");
        }
        FtDataset saved = datasetRepository.save(new FtDataset(
                tenantId, req.domainId(), name, req.description(), req.format(), userId
        ));
        eventPublisher.publish(TOPIC_DATASET_CREATED, saved.getId().toString(), Map.of(
                "datasetId", saved.getId().toString(),
                "tenantId", tenantId.toString(),
                "domainId", saved.getDomainId().toString(),
                "name", saved.getName(),
                "format", saved.getFormat()
        ));
        return DatasetResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public DatasetResponse getDataset(UUID tenantId, UUID datasetId) {
        return DatasetResponse.from(requireDataset(tenantId, datasetId));
    }

    @Transactional
    public DatasetVersionResponse createDatasetVersion(UUID tenantId, UUID userId, UUID datasetId, CreateDatasetVersionRequest req) {
        FtDataset dataset = requireDataset(tenantId, datasetId);
        int nextVersion = datasetVersionRepository
                .findTopByDatasetIdAndTenantIdOrderByVersionNumberDesc(datasetId, tenantId)
                .map(v -> v.getVersionNumber() + 1)
                .orElse(1);

        FtDatasetVersion saved = datasetVersionRepository.save(new FtDatasetVersion(
                tenantId, datasetId, nextVersion, req.storageUri().trim(),
                req.checksumSha256(), req.recordCount(), req.tokenCount(), req.stats(), userId
        ));
        dataset.setRecordCount(req.recordCount());
        datasetRepository.save(dataset);
        return DatasetVersionResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<DatasetVersionResponse> listDatasetVersions(UUID tenantId, UUID datasetId) {
        requireDataset(tenantId, datasetId);
        return datasetVersionRepository.findAllByDatasetIdAndTenantIdOrderByVersionNumberDesc(datasetId, tenantId)
                .stream().map(DatasetVersionResponse::from).toList();
    }

    @Transactional
    public DatasetResponse triggerValidation(UUID tenantId, UUID datasetId) {
        FtDataset dataset = requireDataset(tenantId, datasetId);
        List<FtDatasetVersion> versions = datasetVersionRepository
                .findAllByDatasetIdAndTenantIdOrderByVersionNumberDesc(datasetId, tenantId);
        if (versions.isEmpty()) {
            throw new BadRequestException("Cannot validate dataset with no versions");
        }
        FtDatasetVersion latest = versions.get(0);
        boolean valid = latest.getRecordCount() > 0;
        latest.setValidationStatus(valid ? "VALID" : "INVALID");
        datasetVersionRepository.save(latest);

        dataset.setStatus(valid ? "READY" : "INVALID");
        dataset.setValidationSummary(Map.of(
                "latestVersion", latest.getVersionNumber(),
                "recordCount", latest.getRecordCount(),
                "tokenCount", latest.getTokenCount(),
                "valid", valid
        ));
        return DatasetResponse.from(datasetRepository.save(dataset));
    }

    @Transactional(readOnly = true)
    public DatasetStatsResponse getDatasetStats(UUID tenantId, UUID datasetId) {
        FtDataset dataset = requireDataset(tenantId, datasetId);
        List<FtDatasetVersion> versions = datasetVersionRepository
                .findAllByDatasetIdAndTenantIdOrderByVersionNumberDesc(datasetId, tenantId);
        int latestRecords = versions.isEmpty() ? 0 : versions.get(0).getRecordCount();
        long latestTokens = versions.isEmpty() ? 0L : versions.get(0).getTokenCount();
        return new DatasetStatsResponse(datasetId, versions.size(), latestRecords, latestTokens, dataset.getStatus());
    }

    // --- Training Jobs ---

    @Transactional
    public TrainingJobResponse submitTrainingJob(UUID tenantId, UUID userId, SubmitTrainingJobRequest req) {
        FtDomain domain = requireDomain(tenantId, req.domainId());
        datasetVersionRepository.findByIdAndTenantId(req.datasetVersionId(), tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Dataset version not found: " + req.datasetVersionId()));

        String baseModel = (req.baseModel() == null || req.baseModel().isBlank())
                ? domain.getBaseModel()
                : req.baseModel().trim();
        FtTrainingJob saved = trainingJobRepository.save(new FtTrainingJob(
                tenantId, domain.getId(), req.datasetVersionId(), req.name().trim(),
                baseModel, req.executionMode(), req.hyperparameters(), req.colabNotebookUrl(), userId
        ));
        eventPublisher.publish(TOPIC_JOB_SUBMITTED, saved.getId().toString(), Map.of(
                "jobId", saved.getId().toString(),
                "tenantId", tenantId.toString(),
                "domainId", domain.getId().toString(),
                "executionMode", saved.getExecutionMode(),
                "baseModel", saved.getBaseModel()
        ));
        return TrainingJobResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<TrainingJobResponse> listTrainingJobs(UUID tenantId, UUID domainId) {
        List<FtTrainingJob> jobs = domainId != null
                ? trainingJobRepository.findAllByTenantIdAndDomainIdOrderByCreatedAtDesc(tenantId, domainId)
                : trainingJobRepository.findAllByTenantIdOrderByCreatedAtDesc(tenantId);
        return jobs.stream().map(TrainingJobResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public TrainingJobResponse getTrainingJob(UUID tenantId, UUID jobId) {
        return TrainingJobResponse.from(requireJob(tenantId, jobId));
    }

    @Transactional
    public TrainingJobResponse startJob(UUID tenantId, UUID jobId) {
        FtTrainingJob job = requireJob(tenantId, jobId);
        job.setStatus("RUNNING");
        job.setStartedAt(Instant.now());
        FtTrainingJob saved = trainingJobRepository.save(job);
        eventPublisher.publish(TOPIC_JOB_STARTED, saved.getId().toString(), Map.of(
                "jobId", saved.getId().toString(),
                "tenantId", tenantId.toString(),
                "domainId", saved.getDomainId().toString()
        ));
        return TrainingJobResponse.from(saved);
    }

    @Transactional
    public TrainingJobResponse reportCheckpoint(UUID tenantId, UUID jobId, CheckpointReportRequest req) {
        FtTrainingJob job = requireJob(tenantId, jobId);
        job.setCheckpointUri(req.checkpointUri().trim());
        job.setProgressPercent(req.progressPercent());
        if ("SUBMITTED".equals(job.getStatus()) || "QUEUED".equals(job.getStatus())) {
            job.setStatus("RUNNING");
            job.setStartedAt(Instant.now());
        }
        FtTrainingJob saved = trainingJobRepository.save(job);
        if (req.step() != null && req.metricName() != null && req.metricValue() != null) {
            trainingMetricRepository.save(new FtTrainingMetric(
                    tenantId, jobId, req.step(), req.epoch(), req.metricName().trim(), req.metricValue()
            ));
        }
        return TrainingJobResponse.from(saved);
    }

    @Transactional
    public TrainingJobResponse completeJob(UUID tenantId, UUID jobId) {
        FtTrainingJob job = requireJob(tenantId, jobId);
        job.setStatus("COMPLETED");
        job.setProgressPercent(100);
        job.setCompletedAt(Instant.now());
        FtTrainingJob saved = trainingJobRepository.save(job);
        eventPublisher.publish(TOPIC_JOB_COMPLETED, saved.getId().toString(), Map.of(
                "jobId", saved.getId().toString(),
                "tenantId", tenantId.toString(),
                "domainId", saved.getDomainId().toString(),
                "checkpointUri", saved.getCheckpointUri() != null ? saved.getCheckpointUri() : ""
        ));
        return TrainingJobResponse.from(saved);
    }

    @Transactional
    public TrainingJobResponse failJob(UUID tenantId, UUID jobId, FailTrainingJobRequest req) {
        FtTrainingJob job = requireJob(tenantId, jobId);
        job.setStatus("FAILED");
        job.setErrorMessage(req.errorMessage());
        job.setCompletedAt(Instant.now());
        FtTrainingJob saved = trainingJobRepository.save(job);
        eventPublisher.publish(TOPIC_JOB_FAILED, saved.getId().toString(), Map.of(
                "jobId", saved.getId().toString(),
                "tenantId", tenantId.toString(),
                "domainId", saved.getDomainId().toString(),
                "errorMessage", req.errorMessage()
        ));
        return TrainingJobResponse.from(saved);
    }

    @Transactional
    public TrainingJobResponse cancelJob(UUID tenantId, UUID jobId) {
        FtTrainingJob job = requireJob(tenantId, jobId);
        if ("COMPLETED".equals(job.getStatus()) || "FAILED".equals(job.getStatus())) {
            throw new ConflictException("Cannot cancel job in terminal status: " + job.getStatus());
        }
        job.setStatus("CANCELLED");
        job.setCompletedAt(Instant.now());
        return TrainingJobResponse.from(trainingJobRepository.save(job));
    }

    @Transactional(readOnly = true)
    public ColabInstructionsResponse getColabInstructions(UUID tenantId, UUID jobId) {
        FtTrainingJob job = requireJob(tenantId, jobId);
        FtDatasetVersion dv = datasetVersionRepository.findByIdAndTenantId(job.getDatasetVersionId(), tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Dataset version not found: " + job.getDatasetVersionId()));
        String notebookUrl = job.getColabNotebookUrl() != null && !job.getColabNotebookUrl().isBlank()
                ? job.getColabNotebookUrl()
                : "https://colab.research.google.com/#agentforge-dsft";
        return new ColabInstructionsResponse(
                job.getId(),
                job.getExecutionMode(),
                job.getBaseModel(),
                dv.getStorageUri(),
                notebookUrl,
                job.getHyperparameters(),
                List.of(
                        "1. Open the Colab notebook URL with a T4/A100 GPU runtime.",
                        "2. Download dataset version from storageUri: " + dv.getStorageUri(),
                        "3. Train LoRA/QLoRA adapter on base model: " + job.getBaseModel(),
                        "4. Upload adapter artifact to object storage (never to PostgreSQL).",
                        "5. Report checkpoints via POST /api/v1/finetuning/jobs/" + job.getId() + "/checkpoint",
                        "6. Register the finished adapter and run base-vs-adapter evaluation before promotion."
                )
        );
    }

    // --- Adapters & Evaluations ---

    @Transactional
    public AdapterResponse registerAdapter(UUID tenantId, UUID userId, RegisterAdapterRequest req) {
        requireDomain(tenantId, req.domainId());
        String name = req.name().trim();
        String version = req.version().trim();
        if (adapterRepository.findByTenantIdAndDomainIdAndNameAndVersion(tenantId, req.domainId(), name, version).isPresent()) {
            throw new ConflictException("Adapter '" + name + "' version '" + version + "' already exists in domain");
        }
        FtModelAdapter saved = adapterRepository.save(new FtModelAdapter(
                tenantId, req.domainId(), req.trainingJobId(), name, version,
                req.baseModel().trim(), req.adapterType(), req.artifactUri().trim(),
                req.artifactChecksum(), req.loraConfig(), userId
        ));
        return AdapterResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<AdapterResponse> listAdapters(UUID tenantId, UUID domainId) {
        List<FtModelAdapter> adapters = domainId != null
                ? adapterRepository.findAllByTenantIdAndDomainIdOrderByCreatedAtDesc(tenantId, domainId)
                : adapterRepository.findAllByTenantIdOrderByCreatedAtDesc(tenantId);
        return adapters.stream().map(AdapterResponse::from).toList();
    }

    @Transactional
    public EvaluationResponse registerEvaluation(UUID tenantId, UUID userId, RegisterEvaluationRequest req) {
        FtModelAdapter adapter = requireAdapter(tenantId, req.adapterId());
        BigDecimal delta = (req.baseScore() != null && req.adapterScore() != null)
                ? req.adapterScore().subtract(req.baseScore())
                : null;
        FtModelEvaluation saved = evaluationRepository.save(new FtModelEvaluation(
                tenantId, adapter.getId(), req.datasetVersionId(), req.baseModel().trim(),
                req.baseScore(), req.adapterScore(), delta, req.status().trim().toUpperCase(),
                req.approved(), req.metrics(), req.notes(), userId
        ));

        if ("PASSED".equals(saved.getStatus()) && saved.isApproved()) {
            adapter.setStatus("APPROVED");
        } else if ("FAILED".equals(saved.getStatus())) {
            adapter.setStatus("REJECTED");
        }
        adapterRepository.save(adapter);

        eventPublisher.publish(TOPIC_EVALUATION_COMPLETED, saved.getId().toString(), Map.of(
                "evaluationId", saved.getId().toString(),
                "adapterId", adapter.getId().toString(),
                "tenantId", tenantId.toString(),
                "status", saved.getStatus(),
                "approved", saved.isApproved()
        ));
        return EvaluationResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<EvaluationResponse> listEvaluations(UUID tenantId, UUID adapterId) {
        List<FtModelEvaluation> evals = adapterId != null
                ? evaluationRepository.findAllByAdapterIdAndTenantIdOrderByCreatedAtDesc(adapterId, tenantId)
                : evaluationRepository.findAllByTenantIdOrderByCreatedAtDesc(tenantId);
        return evals.stream().map(EvaluationResponse::from).toList();
    }

    @Transactional
    public AdapterResponse promoteAdapter(UUID tenantId, UUID userId, UUID adapterId, String reason, String ipAddress) {
        FtModelAdapter adapter = requireAdapter(tenantId, adapterId);
        FtModelEvaluation latestEval = evaluationRepository
                .findTopByAdapterIdAndTenantIdOrderByCreatedAtDesc(adapterId, tenantId)
                .orElseThrow(() -> new BadRequestException("Promotion rejected: no evaluation found for adapter " + adapterId));

        if (!"PASSED".equalsIgnoreCase(latestEval.getStatus()) || !latestEval.isApproved()) {
            throw new BadRequestException("Promotion rejected: latest evaluation must be PASSED and approved");
        }

        FtDomain domain = requireDomain(tenantId, adapter.getDomainId());
        UUID previousAdapterId = domain.getActiveAdapterId();

        if (previousAdapterId != null && !previousAdapterId.equals(adapter.getId())) {
            adapterRepository.findByIdAndTenantId(previousAdapterId, tenantId).ifPresent(prev -> {
                prev.setStatus("ARCHIVED");
                adapterRepository.save(prev);
            });
        }

        adapter.setStatus("ACTIVE");
        adapter.setPromotedAt(Instant.now());
        FtModelAdapter saved = adapterRepository.save(adapter);

        domain.setActiveAdapterId(saved.getId());
        domainRepository.save(domain);

        deploymentRepository.save(new FtModelDeployment(
                tenantId, domain.getId(), saved.getId(), previousAdapterId, userId, reason
        ));

        eventPublisher.publish(TOPIC_MODEL_PROMOTED, saved.getId().toString(), Map.of(
                "adapterId", saved.getId().toString(),
                "domainId", domain.getId().toString(),
                "tenantId", tenantId.toString(),
                "previousAdapterId", previousAdapterId != null ? previousAdapterId.toString() : ""
        ));

        auditLogService.record(
                userId, "FT_MODEL_PROMOTE", "FT_MODEL_ADAPTER", saved.getId().toString(),
                ipAddress, "SUCCESS",
                Map.of("domainId", domain.getId().toString(), "version", saved.getVersion())
        );

        return AdapterResponse.from(saved);
    }

    @Transactional
    public AdapterResponse rollbackAdapter(UUID tenantId, UUID userId, UUID adapterId, String reason, String ipAddress) {
        FtModelAdapter adapter = requireAdapter(tenantId, adapterId);
        FtDomain domain = requireDomain(tenantId, adapter.getDomainId());
        UUID previousAdapterId = domain.getActiveAdapterId();

        adapter.setStatus("ACTIVE");
        adapter.setPromotedAt(Instant.now());
        FtModelAdapter saved = adapterRepository.save(adapter);

        if (previousAdapterId != null && !previousAdapterId.equals(adapter.getId())) {
            adapterRepository.findByIdAndTenantId(previousAdapterId, tenantId).ifPresent(prev -> {
                prev.setStatus("ROLLED_BACK");
                adapterRepository.save(prev);
            });
        }

        domain.setActiveAdapterId(saved.getId());
        domainRepository.save(domain);

        deploymentRepository.findTopByTenantIdAndDomainIdAndStatusOrderByDeployedAtDesc(tenantId, domain.getId(), "ACTIVE")
                .ifPresent(dep -> {
                    dep.setStatus("ROLLED_BACK");
                    dep.setRolledBackAt(Instant.now());
                    deploymentRepository.save(dep);
                });

        deploymentRepository.save(new FtModelDeployment(
                tenantId, domain.getId(), saved.getId(), previousAdapterId, userId, reason
        ));

        eventPublisher.publish(TOPIC_MODEL_ROLLBACK, saved.getId().toString(), Map.of(
                "adapterId", saved.getId().toString(),
                "domainId", domain.getId().toString(),
                "tenantId", tenantId.toString(),
                "rolledBackFromAdapterId", previousAdapterId != null ? previousAdapterId.toString() : ""
        ));

        auditLogService.record(
                userId, "FT_MODEL_ROLLBACK", "FT_MODEL_ADAPTER", saved.getId().toString(),
                ipAddress, "SUCCESS",
                Map.of("domainId", domain.getId().toString(), "version", saved.getVersion())
        );

        return AdapterResponse.from(saved);
    }

    // --- Tenant-scoped lookups ---

    private FtDomain requireDomain(UUID tenantId, UUID domainId) {
        return domainRepository.findByIdAndTenantId(domainId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Domain not found: " + domainId));
    }

    private FtDataset requireDataset(UUID tenantId, UUID datasetId) {
        return datasetRepository.findByIdAndTenantId(datasetId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Dataset not found: " + datasetId));
    }

    private FtTrainingJob requireJob(UUID tenantId, UUID jobId) {
        return trainingJobRepository.findByIdAndTenantId(jobId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Training job not found: " + jobId));
    }

    private FtModelAdapter requireAdapter(UUID tenantId, UUID adapterId) {
        return adapterRepository.findByIdAndTenantId(adapterId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Model adapter not found: " + adapterId));
    }
}
