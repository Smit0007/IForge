package com.agentforge.service;

import com.agentforge.config.AiServiceProperties;
import com.agentforge.dto.CacheDtos.CacheAnalyticsResponse;
import com.agentforge.dto.CacheDtos.CacheClearResponse;
import com.agentforge.dto.CacheDtos.CacheTierStats;
import com.agentforge.dto.FileDtos.DocumentChunkResponse;
import com.agentforge.dto.FileDtos.IngestResponse;
import com.agentforge.dto.ModelDtos.CreateModelRequest;
import com.agentforge.dto.ModelDtos.DatasetExportRequest;
import com.agentforge.dto.ModelDtos.DatasetExportResponse;
import com.agentforge.dto.ModelDtos.ModelRegistryEntryResponse;
import com.agentforge.entity.ModelProvider;
import com.agentforge.entity.ModelStatus;
import com.agentforge.security.CorrelationIdFilter;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

@Component
public class AiServiceClient {

    private static final Logger log = LoggerFactory.getLogger(AiServiceClient.class);

    private final AiServiceProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public AiServiceClient(AiServiceProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    public Optional<IngestResponse> triggerIngest(
            UUID projectId,
            UUID fileId,
            String storagePath,
            String originalFilename,
            String mimeType
    ) {
        try {
            HttpRequest.Builder reqBuilder = applyInternalAuth(HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl() + "/api/v1/ingest"))
                    .timeout(Duration.ofSeconds(60)));

            java.nio.file.Path localPath = storagePath != null ? java.nio.file.Path.of(storagePath) : null;
            if (localPath != null && java.nio.file.Files.isReadable(localPath)) {
                String boundary = "----IForgeBoundary" + UUID.randomUUID().toString().replace("-", "");
                byte[] fileBytes = java.nio.file.Files.readAllBytes(localPath);
                byte[] multipartBody = buildMultipartIngestBody(
                        boundary,
                        projectId.toString(),
                        fileId.toString(),
                        originalFilename == null ? "document.bin" : originalFilename,
                        mimeType == null ? "application/octet-stream" : mimeType,
                        fileBytes
                );
                reqBuilder.header("Content-Type", "multipart/form-data; boundary=" + boundary)
                        .POST(HttpRequest.BodyPublishers.ofByteArray(multipartBody));
            } else {
                String payload = objectMapper.writeValueAsString(Map.of(
                        "project_id", projectId.toString(),
                        "file_id", fileId.toString(),
                        "file_path", storagePath,
                        "filename", originalFilename,
                        "content_type", mimeType
                ));
                reqBuilder.header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8));
            }

            HttpRequest request = reqBuilder.build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                log.warn("AI service ingest returned HTTP {} for file {}", response.statusCode(), fileId);
                return Optional.empty();
            }

            JsonNode root = objectMapper.readTree(response.body());
            String status = textOrDefault(root, "status", "INDEXED");
            int chunkCount = intOrDefault(root, "chunk_count", intOrDefault(root, "chunkCount", 0));
            String message = textOrDefault(root, "message", "Ingestion complete");
            return Optional.of(new IngestResponse(fileId, projectId, status, chunkCount, message));
        } catch (Exception ex) {
            log.warn("AI service ingest unavailable for file {}: {}", fileId, ex.getMessage());
            return Optional.empty();
        }
    }

    private static byte[] buildMultipartIngestBody(
            String boundary,
            String projectId,
            String fileId,
            String filename,
            String contentType,
            byte[] fileBytes
    ) throws java.io.IOException {
        String safeFilename = filename.replace("\"", "_").replace("\r", "").replace("\n", "");
        String safeContentType = contentType.replace("\r", "").replace("\n", "");
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(fileBytes.length + 1024);
        String[][] fields = {
                {"project_id", projectId},
                {"file_id", fileId},
                {"filename", safeFilename},
                {"content_type", safeContentType}
        };
        for (String[] field : fields) {
            String part = "--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"" + field[0] + "\"\r\n\r\n"
                    + field[1] + "\r\n";
            out.write(part.getBytes(StandardCharsets.UTF_8));
        }
        String fileHeader = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"" + safeFilename + "\"\r\n"
                + "Content-Type: " + safeContentType + "\r\n\r\n";
        out.write(fileHeader.getBytes(StandardCharsets.UTF_8));
        out.write(fileBytes);
        out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    public List<DocumentChunkResponse> searchChunks(UUID projectId, String query, int limit) {
        try {
            int safeLimit = Math.max(1, Math.min(limit, 50));
            String encodedQuery = URLEncoder.encode(query == null ? "" : query, StandardCharsets.UTF_8);
            String url = baseUrl() + "/api/v1/projects/" + projectId + "/chunks?q=" + encodedQuery + "&limit=" + safeLimit;

            HttpRequest request = applyInternalAuth(HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("Accept", "application/json")
                    .timeout(Duration.ofSeconds(10)))
                    .GET()
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                log.warn("AI service chunk search returned HTTP {} for project {}", response.statusCode(), projectId);
                return List.of();
            }

            JsonNode root = objectMapper.readTree(response.body());
            JsonNode items = root.isArray() ? root : root.path("chunks");
            if (!items.isArray()) {
                items = root.path("items");
            }
            if (!items.isArray()) {
                return List.of();
            }

            List<DocumentChunkResponse> results = new ArrayList<>();
            for (JsonNode node : items) {
                results.add(parseChunk(node, projectId));
            }
            return results;
        } catch (Exception ex) {
            log.warn("AI service chunk search unavailable for project {}: {}", projectId, ex.getMessage());
            return List.of();
        }
    }

    public Optional<CacheAnalyticsResponse> getCacheStats(UUID projectId) {
        try {
            String url = baseUrl() + "/api/v1/cache/stats";
            if (projectId != null) {
                url += "?project_id=" + URLEncoder.encode(projectId.toString(), StandardCharsets.UTF_8);
            }

            HttpRequest request = applyInternalAuth(HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("Accept", "application/json")
                    .timeout(Duration.ofSeconds(10)))
                    .GET()
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                log.warn("AI service cache stats returned HTTP {} for project {}", response.statusCode(), projectId);
                return Optional.empty();
            }

            JsonNode root = objectMapper.readTree(response.body());
            return Optional.of(parseCacheAnalytics(root, projectId));
        } catch (Exception ex) {
            log.warn("AI service cache stats unavailable for project {}: {}", projectId, ex.getMessage());
            return Optional.empty();
        }
    }

    public Optional<CacheClearResponse> clearCache(UUID projectId, String tier) {
        try {
            StringBuilder url = new StringBuilder(baseUrl()).append("/api/v1/cache");
            List<String> queryParams = new ArrayList<>();
            if (projectId != null) {
                queryParams.add("project_id=" + URLEncoder.encode(projectId.toString(), StandardCharsets.UTF_8));
            }
            if (tier != null && !tier.isBlank()) {
                queryParams.add("tier=" + URLEncoder.encode(tier, StandardCharsets.UTF_8));
            }
            if (!queryParams.isEmpty()) {
                url.append("?").append(String.join("&", queryParams));
            }

            HttpRequest request = applyInternalAuth(HttpRequest.newBuilder()
                    .uri(URI.create(url.toString()))
                    .header("Accept", "application/json")
                    .timeout(Duration.ofSeconds(10)))
                    .DELETE()
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                log.warn("AI service cache clear returned HTTP {} for project {} tier {}", response.statusCode(), projectId, tier);
                return Optional.empty();
            }

            JsonNode root = objectMapper.readTree(response.body());
            long clearedEntries = longOrDefault(
                    root,
                    "cleared_entries",
                    longOrDefault(root, "clearedEntries", longOrDefault(root, "deleted_count", 0L))
            );
            List<String> tiersCleared = new ArrayList<>();
            JsonNode tiersNode = root.has("tiers_cleared") ? root.get("tiers_cleared") : root.get("tiersCleared");
            if (tiersNode != null && tiersNode.isArray()) {
                for (JsonNode item : tiersNode) {
                    if (item.isTextual()) {
                        tiersCleared.add(item.asText());
                    }
                }
            } else if (tier != null && !tier.isBlank()) {
                tiersCleared.add(tier);
            }
            String message = textOrDefault(root, "message", "Cache cleared");
            Instant clearedAt = parseInstant(root, "cleared_at", "clearedAt").orElseGet(Instant::now);

            return Optional.of(new CacheClearResponse(projectId, tier, clearedEntries, tiersCleared, message, clearedAt));
        } catch (Exception ex) {
            log.warn("AI service cache clear unavailable for project {} tier {}: {}", projectId, tier, ex.getMessage());
            return Optional.empty();
        }
    }

    public Optional<List<ModelRegistryEntryResponse>> listModels(String targetAgent) {
        try {
            String url = baseUrl() + "/api/v1/models";
            if (targetAgent != null && !targetAgent.isBlank()) {
                url += "?target_agent=" + URLEncoder.encode(targetAgent.trim(), StandardCharsets.UTF_8);
            }

            HttpRequest request = applyInternalAuth(HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("Accept", "application/json")
                    .timeout(Duration.ofSeconds(10)))
                    .GET()
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                log.warn("AI service listModels returned HTTP {}", response.statusCode());
                return Optional.empty();
            }

            JsonNode root = objectMapper.readTree(response.body());
            JsonNode items = root.isArray() ? root : root.path("models");
            if (!items.isArray()) {
                items = root.path("items");
            }
            if (!items.isArray()) {
                return Optional.of(List.of());
            }

            List<ModelRegistryEntryResponse> models = new ArrayList<>();
            for (JsonNode node : items) {
                models.add(parseModelEntry(node));
            }
            return Optional.of(models);
        } catch (Exception ex) {
            log.warn("AI service listModels unavailable: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    public Optional<ModelRegistryEntryResponse> createModel(CreateModelRequest req) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("name", req.name());
            body.put("version", req.version());
            body.put("provider", req.provider().name());
            if (req.endpointUrl() != null) {
                body.put("endpoint_url", req.endpointUrl());
            }
            body.put("base_model", req.baseModel());
            body.put("target_agent", (req.targetAgent() == null || req.targetAgent().isBlank()) ? "Critic" : req.targetAgent());
            body.put("status", req.status() != null ? req.status().name() : ModelStatus.STAGING.name());
            body.put("is_default", Boolean.TRUE.equals(req.isDefault()));
            if (req.evalScore() != null) {
                body.put("eval_score", req.evalScore());
            }
            body.put("lora_config", req.loraConfig() != null ? req.loraConfig() : Map.of());

            String payload = objectMapper.writeValueAsString(body);
            HttpRequest request = applyInternalAuth(HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl() + "/api/v1/models"))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .timeout(Duration.ofSeconds(10)))
                    .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                log.warn("AI service createModel returned HTTP {}", response.statusCode());
                return Optional.empty();
            }

            JsonNode root = objectMapper.readTree(response.body());
            return Optional.of(parseModelEntry(root));
        } catch (Exception ex) {
            log.warn("AI service createModel unavailable: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    public Optional<ModelRegistryEntryResponse> activateModel(UUID modelId) {
        try {
            HttpRequest request = applyInternalAuth(HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl() + "/api/v1/models/" + modelId + "/activate"))
                    .header("Accept", "application/json")
                    .timeout(Duration.ofSeconds(10)))
                    .method("PATCH", HttpRequest.BodyPublishers.noBody())
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                log.warn("AI service activateModel returned HTTP {} for model {}", response.statusCode(), modelId);
                return Optional.empty();
            }

            JsonNode root = objectMapper.readTree(response.body());
            return Optional.of(parseModelEntry(root));
        } catch (Exception ex) {
            log.warn("AI service activateModel unavailable for model {}: {}", modelId, ex.getMessage());
            return Optional.empty();
        }
    }

    public Optional<DatasetExportResponse> exportDataset(DatasetExportRequest req, UUID createdBy) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            if (req.projectId() != null) {
                body.put("project_id", req.projectId().toString());
            }
            if (req.agentName() != null && !req.agentName().isBlank()) {
                body.put("agent_name", req.agentName().trim());
            }
            if (req.limit() != null) {
                body.put("limit", req.limit());
            }
            body.put("format", (req.format() == null || req.format().isBlank()) ? "jsonl" : req.format().trim());
            if (createdBy != null) {
                body.put("created_by", createdBy.toString());
            }

            String payload = objectMapper.writeValueAsString(body);
            HttpRequest request = applyInternalAuth(HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl() + "/api/v1/datasets/export"))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .timeout(Duration.ofSeconds(30)))
                    .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                log.warn("AI service exportDataset returned HTTP {}", response.statusCode());
                return Optional.empty();
            }

            JsonNode root = objectMapper.readTree(response.body());
            return Optional.of(parseDatasetExport(root, req, createdBy));
        } catch (Exception ex) {
            log.warn("AI service exportDataset unavailable: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    public HttpResponse<InputStream> openTaskExecuteStream(
            UUID taskId,
            UUID projectId,
            String objective,
            List<String> fileIds
    ) throws IOException, InterruptedException {
        String payload = objectMapper.writeValueAsString(Map.of(
                "task_id", taskId.toString(),
                "project_id", projectId.toString(),
                "prompt", objective
        ));

        HttpRequest request = applyInternalAuth(HttpRequest.newBuilder()
                .uri(URI.create(baseUrl() + "/api/v1/tasks/" + taskId + "/execute"))
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .timeout(Duration.ofMillis(Math.max(30_000L, properties.emitterTimeoutMs()))))
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                .build();

        return httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
    }

    private DocumentChunkResponse parseChunk(JsonNode node, UUID fallbackProjectId) {
        UUID id = parseUuid(node, "id").orElseGet(UUID::randomUUID);
        UUID projectId = parseUuid(node, "project_id")
                .or(() -> parseUuid(node, "projectId"))
                .orElse(fallbackProjectId);
        UUID fileId = parseUuid(node, "file_id")
                .or(() -> parseUuid(node, "fileId"))
                .orElse(null);
        int chunkIndex = intOrDefault(node, "chunk_index", intOrDefault(node, "chunkIndex", 0));
        String content = textOrDefault(node, "content", "");
        int tokenCount = intOrDefault(node, "token_count", intOrDefault(node, "tokenCount", 0));
        Double score = null;
        if (node.hasNonNull("score")) {
            score = node.get("score").asDouble();
        } else if (node.hasNonNull("similarity")) {
            score = node.get("similarity").asDouble();
        }

        Map<String, Object> metadata = new LinkedHashMap<>();
        if (node.has("metadata") && node.get("metadata").isObject()) {
            metadata.putAll(objectMapper.convertValue(node.get("metadata"), new TypeReference<Map<String, Object>>() {
            }));
        }
        String topLevelFilename = textOrDefault(node, "filename", null);
        if (topLevelFilename != null && !topLevelFilename.isBlank() && !metadata.containsKey("filename")) {
            metadata.put("filename", topLevelFilename);
        }

        Instant createdAt = null;
        String createdRaw = textOrDefault(node, "created_at", textOrDefault(node, "createdAt", null));
        if (createdRaw != null && !createdRaw.isBlank()) {
            try {
                createdAt = Instant.parse(createdRaw);
            } catch (Exception ignored) {
                createdAt = null;
            }
        }

        return new DocumentChunkResponse(
                id,
                projectId,
                fileId,
                chunkIndex,
                content,
                tokenCount,
                score,
                metadata,
                createdAt
        );
    }

    private HttpRequest.Builder applyInternalAuth(HttpRequest.Builder builder) {
        String apiKey = properties.internalApiKey();
        if (apiKey != null && !apiKey.isBlank()) {
            builder.header("X-Internal-Api-Key", apiKey.trim());
        }
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        if (correlationId != null && !correlationId.isBlank()) {
            builder.header(CorrelationIdFilter.HEADER_NAME, correlationId.trim());
        }
        return builder;
    }

    private String baseUrl() {
        String raw = properties.baseUrl() == null ? "http://localhost:8000" : properties.baseUrl().trim();
        return raw.endsWith("/") ? raw.substring(0, raw.length() - 1) : raw;
    }

    private static Optional<UUID> parseUuid(JsonNode node, String field) {
        if (!node.hasNonNull(field)) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(node.get(field).asText()));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    private static String textOrDefault(JsonNode node, String field, String fallback) {
        return node.hasNonNull(field) ? node.get(field).asText() : fallback;
    }

    private CacheAnalyticsResponse parseCacheAnalytics(JsonNode root, UUID fallbackProjectId) {
        UUID projectId = parseUuid(root, "project_id")
                .or(() -> parseUuid(root, "projectId"))
                .orElse(fallbackProjectId);
        long totalRequests = longOrDefault(root, "total_requests", longOrDefault(root, "totalRequests", 0L));
        long totalHits = longOrDefault(root, "total_hits", longOrDefault(root, "totalHits", 0L));
        long totalMisses = longOrDefault(
                root,
                "total_misses",
                longOrDefault(root, "totalMisses", Math.max(0L, totalRequests - totalHits))
        );
        double overallHitRate = doubleOrDefault(
                root,
                "overall_hit_rate",
                doubleOrDefault(root, "overallHitRate", doubleOrDefault(root, "hit_rate", 0.0))
        );
        long totalTokensSaved = longOrDefault(
                root,
                "total_tokens_saved",
                longOrDefault(root, "totalTokensSaved", longOrDefault(root, "tokens_saved", 0L))
        );
        double totalCostSavedUsd = doubleOrDefault(
                root,
                "total_cost_saved_usd",
                doubleOrDefault(root, "totalCostSavedUsd", doubleOrDefault(root, "cost_saved_usd", 0.0))
        );
        double avgLatencyMs = doubleOrDefault(
                root,
                "avg_latency_ms",
                doubleOrDefault(root, "avgLatencyMs", 0.0)
        );
        Instant generatedAt = parseInstant(root, "generated_at", "generatedAt").orElseGet(Instant::now);

        List<CacheTierStats> tiers = new ArrayList<>();
        JsonNode tiersNode = root.has("tiers") ? root.get("tiers") : root.get("tier_breakdown");
        if (tiersNode != null && tiersNode.isArray()) {
            for (JsonNode item : tiersNode) {
                tiers.add(parseTierStats(item, textOrDefault(item, "tier", "UNKNOWN")));
            }
        } else if (tiersNode != null && tiersNode.isObject()) {
            tiersNode.fields().forEachRemaining(entry ->
                    tiers.add(parseTierStats(entry.getValue(), entry.getKey()))
            );
        }

        return new CacheAnalyticsResponse(
                projectId,
                totalRequests,
                totalHits,
                totalMisses,
                overallHitRate,
                totalTokensSaved,
                totalCostSavedUsd,
                avgLatencyMs,
                tiers,
                "ai-service",
                generatedAt
        );
    }

    private static CacheTierStats parseTierStats(JsonNode node, String defaultTier) {
        String tier = textOrDefault(node, "tier", defaultTier);
        long hits = longOrDefault(node, "hits", 0L);
        long misses = longOrDefault(node, "misses", 0L);
        double hitRate = doubleOrDefault(node, "hit_rate", doubleOrDefault(node, "hitRate", 0.0));
        long tokensSaved = longOrDefault(node, "tokens_saved", longOrDefault(node, "tokensSaved", 0L));
        double costSavedUsd = doubleOrDefault(node, "cost_saved_usd", doubleOrDefault(node, "costSavedUsd", 0.0));
        double avgLatencyMs = doubleOrDefault(node, "avg_latency_ms", doubleOrDefault(node, "avgLatencyMs", 0.0));
        long entryCount = longOrDefault(
                node,
                "entries",
                longOrDefault(node, "entry_count", longOrDefault(node, "entryCount", 0L))
        );
        return new CacheTierStats(tier, hits, misses, hitRate, tokensSaved, costSavedUsd, avgLatencyMs, entryCount);
    }

    private static Optional<Instant> parseInstant(JsonNode node, String snakeField, String camelField) {
        String raw = textOrDefault(node, snakeField, textOrDefault(node, camelField, null));
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Instant.parse(raw));
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    private ModelRegistryEntryResponse parseModelEntry(JsonNode node) {
        UUID id = parseUuid(node, "id").orElseGet(UUID::randomUUID);
        String name = textOrDefault(node, "name", "unnamed-model");
        String version = textOrDefault(node, "version", "0.0.0");
        String providerRaw = textOrDefault(node, "provider", "LOCAL");
        ModelProvider provider = parseEnum(ModelProvider.class, providerRaw, ModelProvider.LOCAL);
        String endpointUrl = textOrDefault(node, "endpoint_url", textOrDefault(node, "endpointUrl", null));
        String baseModel = textOrDefault(node, "base_model", textOrDefault(node, "baseModel", ""));
        String targetAgent = textOrDefault(node, "target_agent", textOrDefault(node, "targetAgent", "Critic"));
        String statusRaw = textOrDefault(node, "status", "STAGING");
        ModelStatus status = parseEnum(ModelStatus.class, statusRaw, ModelStatus.STAGING);
        boolean isDefault = boolOrDefault(node, "is_default", boolOrDefault(node, "isDefault", false));

        Double evalScore = null;
        if (node.hasNonNull("eval_score")) {
            evalScore = node.get("eval_score").asDouble();
        } else if (node.hasNonNull("evalScore")) {
            evalScore = node.get("evalScore").asDouble();
        }

        Map<String, Object> loraConfig = new LinkedHashMap<>();
        JsonNode loraNode = node.has("lora_config") ? node.get("lora_config") : node.get("loraConfig");
        if (loraNode != null && loraNode.isObject()) {
            loraConfig.putAll(objectMapper.convertValue(loraNode, new TypeReference<Map<String, Object>>() {
            }));
        }

        Instant createdAt = parseInstant(node, "created_at", "createdAt").orElseGet(Instant::now);
        Instant updatedAt = parseInstant(node, "updated_at", "updatedAt").orElse(createdAt);

        return new ModelRegistryEntryResponse(
                id,
                name,
                version,
                provider,
                endpointUrl,
                baseModel,
                targetAgent,
                status,
                isDefault,
                evalScore,
                loraConfig,
                createdAt,
                updatedAt
        );
    }

    private DatasetExportResponse parseDatasetExport(JsonNode node, DatasetExportRequest req, UUID fallbackCreatedBy) {
        UUID id = parseUuid(node, "id").orElseGet(UUID::randomUUID);
        UUID projectId = parseUuid(node, "project_id")
                .or(() -> parseUuid(node, "projectId"))
                .orElse(req.projectId());
        String agentName = textOrDefault(node, "agent_name", textOrDefault(node, "agentName", req.agentName()));
        String format = textOrDefault(node, "format", (req.format() == null || req.format().isBlank()) ? "jsonl" : req.format());
        int recordCount = intOrDefault(node, "record_count", intOrDefault(node, "recordCount", 0));
        String filePath = textOrDefault(node, "file_path", textOrDefault(node, "filePath", null));
        UUID createdBy = parseUuid(node, "created_by")
                .or(() -> parseUuid(node, "createdBy"))
                .orElse(fallbackCreatedBy);
        Instant createdAt = parseInstant(node, "created_at", "createdAt").orElseGet(Instant::now);

        List<String> previewLines = new ArrayList<>();
        JsonNode previewNode = node.has("preview_lines") ? node.get("preview_lines") : node.get("previewLines");
        if (previewNode != null && previewNode.isArray()) {
            for (JsonNode item : previewNode) {
                previewLines.add(item.isTextual() ? item.asText() : item.toString());
            }
        }

        return new DatasetExportResponse(
                id,
                projectId,
                agentName,
                format,
                recordCount,
                filePath,
                createdBy,
                createdAt,
                previewLines,
                "ai-service"
        );
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> enumType, String raw, E fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Enum.valueOf(enumType, raw.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    private static boolean boolOrDefault(JsonNode node, String field, boolean fallback) {
        return node.hasNonNull(field) ? node.get(field).asBoolean(fallback) : fallback;
    }

    private static long longOrDefault(JsonNode node, String field, long fallback) {
        return node.hasNonNull(field) ? node.get(field).asLong(fallback) : fallback;
    }

    private static double doubleOrDefault(JsonNode node, String field, double fallback) {
        return node.hasNonNull(field) ? node.get(field).asDouble(fallback) : fallback;
    }

    private static int intOrDefault(JsonNode node, String field, int fallback) {
        return node.hasNonNull(field) ? node.get(field).asInt(fallback) : fallback;
    }
}
