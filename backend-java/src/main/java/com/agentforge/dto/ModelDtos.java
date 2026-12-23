package com.agentforge.dto;

import com.agentforge.entity.DatasetExport;
import com.agentforge.entity.ModelProvider;
import com.agentforge.entity.ModelRegistryEntry;
import com.agentforge.entity.ModelStatus;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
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

public final class ModelDtos {

    private ModelDtos() {
    }

    public record ModelRegistryEntryResponse(
            UUID id,
            String name,
            String version,
            ModelProvider provider,
            String endpointUrl,
            String baseModel,
            String targetAgent,
            ModelStatus status,
            boolean isDefault,
            Double evalScore,
            Map<String, Object> loraConfig,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static ModelRegistryEntryResponse from(ModelRegistryEntry entry) {
            return new ModelRegistryEntryResponse(
                    entry.getId(),
                    entry.getName(),
                    entry.getVersion(),
                    entry.getProvider(),
                    entry.getEndpointUrl(),
                    entry.getBaseModel(),
                    entry.getTargetAgent(),
                    entry.getStatus(),
                    entry.isDefault(),
                    entry.getEvalScore() != null ? entry.getEvalScore().doubleValue() : null,
                    entry.getLoraConfig() != null ? entry.getLoraConfig() : Map.of(),
                    entry.getCreatedAt(),
                    entry.getUpdatedAt()
            );
        }
    }

    public record CreateModelRequest(
            @NotBlank(message = "Model name is required")
            @Size(min = 2, max = 128, message = "Model name must be between 2 and 128 characters")
            String name,

            @NotBlank(message = "Model version is required")
            @Size(min = 1, max = 64, message = "Model version must be between 1 and 64 characters")
            String version,

            @NotNull(message = "Model provider is required")
            ModelProvider provider,

            @Size(max = 2048, message = "Endpoint URL must be at most 2048 characters")
            String endpointUrl,

            @NotBlank(message = "Base model is required")
            @Size(min = 2, max = 255, message = "Base model must be between 2 and 255 characters")
            String baseModel,

            @Size(max = 64, message = "Target agent must be at most 64 characters")
            String targetAgent,

            ModelStatus status,

            Boolean isDefault,

            @DecimalMin(value = "0.0", message = "Evaluation score must be >= 0.0")
            @DecimalMax(value = "1.0", message = "Evaluation score must be <= 1.0")
            BigDecimal evalScore,

            Map<String, Object> loraConfig
    ) {
    }

    public record DatasetExportRequest(
            UUID projectId,

            @Size(max = 64, message = "Agent name must be at most 64 characters")
            String agentName,

            @Min(value = 1, message = "Limit must be at least 1")
            @Max(value = 10000, message = "Limit must be at most 10000")
            Integer limit,

            @Size(max = 32, message = "Format must be at most 32 characters")
            String format
    ) {
    }

    public record DatasetExportResponse(
            UUID id,
            UUID projectId,
            String agentName,
            String format,
            int recordCount,
            String filePath,
            UUID createdBy,
            Instant createdAt,
            List<String> previewLines,
            String source
    ) {
        public static DatasetExportResponse from(DatasetExport export, List<String> previewLines, String source) {
            return new DatasetExportResponse(
                    export.getId(),
                    export.getProjectId(),
                    export.getAgentName(),
                    export.getFormat(),
                    export.getRecordCount(),
                    export.getFilePath(),
                    export.getCreatedBy(),
                    export.getCreatedAt(),
                    previewLines != null ? previewLines : List.of(),
                    source
            );
        }
    }
}
