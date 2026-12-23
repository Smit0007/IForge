package com.agentforge.dto;

import com.agentforge.entity.finetuning.FtDataset;
import com.agentforge.entity.finetuning.FtDatasetVersion;
import com.agentforge.entity.finetuning.FtDomain;
import com.agentforge.entity.finetuning.FtModelAdapter;
import com.agentforge.entity.finetuning.FtModelEvaluation;
import com.agentforge.entity.finetuning.FtTrainingJob;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class FineTuningDtos {

    private FineTuningDtos() {
    }

    public record CreateDomainRequest(
            @NotBlank @Size(max = 64) String slug,
            @NotBlank @Size(max = 128) String name,
            String description,
            @Size(max = 255) String baseModel,
            Map<String, Object> config
    ) {}

    public record DomainResponse(
            UUID id,
            UUID tenantId,
            String slug,
            String name,
            String description,
            String baseModel,
            String status,
            boolean isSystem,
            UUID activeAdapterId,
            Map<String, Object> config,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static DomainResponse from(FtDomain d) {
            return new DomainResponse(
                    d.getId(), d.getTenantId(), d.getSlug(), d.getName(), d.getDescription(),
                    d.getBaseModel(), d.getStatus(), d.isSystem(), d.getActiveAdapterId(),
                    d.getConfig(), d.getCreatedAt(), d.getUpdatedAt()
            );
        }
    }

    public record CreateDatasetRequest(
            @NotNull UUID domainId,
            @NotBlank @Size(max = 128) String name,
            String description,
            @Size(max = 32) String format
    ) {}

    public record DatasetResponse(
            UUID id,
            UUID tenantId,
            UUID domainId,
            String name,
            String description,
            String format,
            String status,
            int recordCount,
            Map<String, Object> validationSummary,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static DatasetResponse from(FtDataset d) {
            return new DatasetResponse(
                    d.getId(), d.getTenantId(), d.getDomainId(), d.getName(), d.getDescription(),
                    d.getFormat(), d.getStatus(), d.getRecordCount(), d.getValidationSummary(),
                    d.getCreatedAt(), d.getUpdatedAt()
            );
        }
    }

    public record CreateDatasetVersionRequest(
            @NotBlank String storageUri,
            @Size(max = 64) String checksumSha256,
            @Min(0) int recordCount,
            @Min(0) long tokenCount,
            Map<String, Object> stats
    ) {}

    public record DatasetVersionResponse(
            UUID id,
            UUID tenantId,
            UUID datasetId,
            int versionNumber,
            String storageUri,
            String checksumSha256,
            int recordCount,
            long tokenCount,
            String validationStatus,
            Map<String, Object> stats,
            Instant createdAt
    ) {
        public static DatasetVersionResponse from(FtDatasetVersion v) {
            return new DatasetVersionResponse(
                    v.getId(), v.getTenantId(), v.getDatasetId(), v.getVersionNumber(),
                    v.getStorageUri(), v.getChecksumSha256(), v.getRecordCount(), v.getTokenCount(),
                    v.getValidationStatus(), v.getStats(), v.getCreatedAt()
            );
        }
    }

    public record DatasetStatsResponse(
            UUID datasetId,
            int totalVersions,
            int latestRecordCount,
            long latestTokenCount,
            String status
    ) {}

    public record SubmitTrainingJobRequest(
            @NotNull UUID domainId,
            @NotNull UUID datasetVersionId,
            @NotBlank @Size(max = 128) String name,
            @Size(max = 255) String baseModel,
            @Size(max = 32) String executionMode,
            Map<String, Object> hyperparameters,
            String colabNotebookUrl
    ) {}

    public record CheckpointReportRequest(
            @NotBlank String checkpointUri,
            @Min(0) @Max(100) int progressPercent,
            Integer step,
            BigDecimal epoch,
            String metricName,
            BigDecimal metricValue
    ) {}

    public record FailTrainingJobRequest(
            @NotBlank String errorMessage
    ) {}

    public record TrainingJobResponse(
            UUID id,
            UUID tenantId,
            UUID domainId,
            UUID datasetVersionId,
            String name,
            String baseModel,
            String executionMode,
            String status,
            Map<String, Object> hyperparameters,
            String colabNotebookUrl,
            String checkpointUri,
            String errorMessage,
            int progressPercent,
            Instant startedAt,
            Instant completedAt,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static TrainingJobResponse from(FtTrainingJob j) {
            return new TrainingJobResponse(
                    j.getId(), j.getTenantId(), j.getDomainId(), j.getDatasetVersionId(),
                    j.getName(), j.getBaseModel(), j.getExecutionMode(), j.getStatus(),
                    j.getHyperparameters(), j.getColabNotebookUrl(), j.getCheckpointUri(),
                    j.getErrorMessage(), j.getProgressPercent(), j.getStartedAt(),
                    j.getCompletedAt(), j.getCreatedAt(), j.getUpdatedAt()
            );
        }
    }

    public record ColabInstructionsResponse(
            UUID jobId,
            String executionMode,
            String baseModel,
            String datasetStorageUri,
            String notebookUrl,
            Map<String, Object> hyperparameters,
            List<String> steps
    ) {}

    public record RegisterAdapterRequest(
            @NotNull UUID domainId,
            UUID trainingJobId,
            @NotBlank @Size(max = 128) String name,
            @NotBlank @Size(max = 64) String version,
            @NotBlank @Size(max = 255) String baseModel,
            @Size(max = 32) String adapterType,
            @NotBlank String artifactUri,
            @Size(max = 64) String artifactChecksum,
            Map<String, Object> loraConfig
    ) {}

    public record AdapterResponse(
            UUID id,
            UUID tenantId,
            UUID domainId,
            UUID trainingJobId,
            String name,
            String version,
            String baseModel,
            String adapterType,
            String artifactUri,
            String artifactChecksum,
            String status,
            Map<String, Object> loraConfig,
            Instant promotedAt,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static AdapterResponse from(FtModelAdapter a) {
            return new AdapterResponse(
                    a.getId(), a.getTenantId(), a.getDomainId(), a.getTrainingJobId(),
                    a.getName(), a.getVersion(), a.getBaseModel(), a.getAdapterType(),
                    a.getArtifactUri(), a.getArtifactChecksum(), a.getStatus(),
                    a.getLoraConfig(), a.getPromotedAt(), a.getCreatedAt(), a.getUpdatedAt()
            );
        }
    }

    public record RegisterEvaluationRequest(
            @NotNull UUID adapterId,
            UUID datasetVersionId,
            @NotBlank @Size(max = 255) String baseModel,
            BigDecimal baseScore,
            BigDecimal adapterScore,
            @NotBlank @Size(max = 32) String status,
            boolean approved,
            Map<String, Object> metrics,
            String notes
    ) {}

    public record EvaluationResponse(
            UUID id,
            UUID tenantId,
            UUID adapterId,
            UUID datasetVersionId,
            String baseModel,
            BigDecimal baseScore,
            BigDecimal adapterScore,
            BigDecimal deltaScore,
            String status,
            boolean approved,
            Map<String, Object> metrics,
            String notes,
            Instant createdAt
    ) {
        public static EvaluationResponse from(FtModelEvaluation e) {
            return new EvaluationResponse(
                    e.getId(), e.getTenantId(), e.getAdapterId(), e.getDatasetVersionId(),
                    e.getBaseModel(), e.getBaseScore(), e.getAdapterScore(), e.getDeltaScore(),
                    e.getStatus(), e.isApproved(), e.getMetrics(), e.getNotes(), e.getCreatedAt()
            );
        }
    }

    public record PromoteOrRollbackRequest(
            String reason
    ) {}
}
