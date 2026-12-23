/**
 * Strict TypeScript API contracts for the AgentForge Spring Boot control plane.
 * Mirrors Java DTOs, enums, ErrorResponse, and SseEventPayload verbatim.
 *
 * - UUID fields are serialized as ISO UUID strings.
 * - Instant fields are serialized as ISO-8601 UTC timestamp strings.
 */

/* -------------------------------------------------------------------------- */
/*                                   Enums                                    */
/* -------------------------------------------------------------------------- */

export type Role = "USER" | "ADMIN";

export type TaskStatus =
  | "PENDING"
  | "RUNNING"
  | "COMPLETED"
  | "FAILED"
  | "CANCELLED";

export type FileStatus = "UPLOADED" | "INDEXING" | "INDEXED" | "FAILED";

export type AgentNodeName =
  | "Supervisor"
  | "Research"
  | "Data Analysis"
  | "Strategy"
  | "Critic"
  | "Resolution";

export const AGENT_PIPELINE_ORDER: readonly AgentNodeName[] = [
  "Supervisor",
  "Research",
  "Data Analysis",
  "Strategy",
  "Critic",
  "Resolution",
] as const;

export type ExecutionStatus = "STARTED" | "COMPLETED" | "FAILED";

export type CacheTier =
  | "NONE"
  | "L1_EXACT"
  | "L2_SEMANTIC"
  | "L3_ARTIFACT";

export type CacheTierCode = "L1" | "L2" | "L3";

export type ModelProvider = "VLLM" | "TGI" | "OPENAI" | "LOCAL";

export type ModelStatus =
  | "TRAINING"
  | "STAGING"
  | "ACTIVE"
  | "ARCHIVED"
  | "FAILED";

export type SseEventType =
  | "CONNECTED"
  | "HEARTBEAT"
  | "NODE_STARTED"
  | "TOOL_CALLED"
  | "CACHE_HIT"
  | "CRITIC_FEEDBACK"
  | "NODE_COMPLETED"
  | "COMPLETED"
  | "FAILED";

/** Wire-level SSE event name returned by `TaskStreamEvent.sseEventName()`. */
export type SseEventName = Lowercase<SseEventType>;

/* -------------------------------------------------------------------------- */
/*                              Error Responses                               */
/* -------------------------------------------------------------------------- */

export type KnownErrorCode =
  | "VALIDATION_ERROR"
  | "INVALID_PARAMETER"
  | "MALFORMED_JSON"
  | "FILE_TOO_LARGE"
  | "RATE_LIMIT_EXCEEDED"
  | "UNAUTHORIZED"
  | "FORBIDDEN"
  | "INTERNAL_ERROR";

export type ErrorCode = KnownErrorCode | (string & {});

/** Mirrors `com.agentforge.exception.ErrorResponse`. */
export interface ErrorResponse {
  timestamp: string;
  status: number;
  code: ErrorCode;
  message: string;
  path: string;
  fieldErrors: Record<string, string>;
}

/* -------------------------------------------------------------------------- */
/*                                  Auth DTOs                                 */
/* -------------------------------------------------------------------------- */

/** Mirrors `AuthDtos.RegisterRequest`. */
export interface RegisterRequest {
  email: string;
  fullName: string;
  password: string;
}

/** Mirrors `AuthDtos.LoginRequest`. */
export interface LoginRequest {
  email: string;
  password: string;
}

/** Mirrors `AuthDtos.RefreshTokenRequest`. */
export interface RefreshTokenRequest {
  refreshToken: string;
}

/** Mirrors `AuthDtos.UserResponse`. */
export interface UserResponse {
  id: string;
  email: string;
  fullName: string;
  role: Role;
  emailVerified?: boolean;
  createdAt: string;
}

export interface SendOtpRequest {
  email: string;
}

export interface VerifyOtpRequest {
  email: string;
  code: string;
}

export interface OtpStatusResponse {
  email: string;
  sent: boolean;
  verified: boolean;
  expiresAt: string | null;
  channel: string | null;
}

/** Mirrors `AuthDtos.AuthResponse`. */
export interface AuthResponse {
  accessToken: string;
  refreshToken: string;
  tokenType: string;
  expiresInSeconds: number;
  user: UserResponse;
}

/* -------------------------------------------------------------------------- */
/*                                Project DTOs                                */
/* -------------------------------------------------------------------------- */

/** Mirrors `ProjectDtos.CreateProjectRequest`. */
export interface CreateProjectRequest {
  name: string;
  description?: string | null;
}

/** Mirrors `ProjectDtos.UpdateProjectRequest`. */
export interface UpdateProjectRequest {
  name: string;
  description?: string | null;
}

/** Mirrors `ProjectDtos.ProjectResponse`. */
export interface ProjectResponse {
  id: string;
  userId: string;
  name: string;
  description: string | null;
  taskCount: number;
  fileCount: number;
  createdAt: string;
  updatedAt: string;
}

/* -------------------------------------------------------------------------- */
/*                                  Task DTOs                                 */
/* -------------------------------------------------------------------------- */

/** Mirrors `TaskDtos.CreateTaskRequest`. */
export interface CreateTaskRequest {
  objective: string;
}

/** Mirrors `TaskDtos.UpdateTaskRequest`. */
export interface UpdateTaskRequest {
  objective?: string | null;
  status?: TaskStatus | null;
}

/** Mirrors `TaskDtos.AgentExecutionResponse`. */
export interface AgentExecutionResponse {
  id: string;
  taskId: string;
  agentName: string;
  stepIndex: number;
  inputSummary: string | null;
  outputSummary: string | null;
  modelUsed: string | null;
  cacheTier: CacheTier;
  latencyMs: number;
  tokensUsed: number;
  status: ExecutionStatus;
  createdAt: string;
}

/** Mirrors `TaskDtos.TaskResponse`. */
export interface TaskResponse {
  id: string;
  projectId: string;
  objective: string;
  status: TaskStatus;
  finalResult: string | null;
  totalTokens: number;
  cacheHits: number;
  executions: AgentExecutionResponse[];
  createdAt: string;
  updatedAt: string;
  completedAt: string | null;
}

/** Mirrors `TaskDtos.TaskAnalyticsResponse`. */
export interface TaskAnalyticsResponse {
  taskId: string;
  status: TaskStatus;
  totalSteps: number;
  totalTokens: number;
  totalLatencyMs: number;
  cacheHits: number;
  cacheHitRate: number;
  cacheTierBreakdown: Partial<Record<CacheTier, number>>;
}

/* -------------------------------------------------------------------------- */
/*                                  File DTOs                                 */
/* -------------------------------------------------------------------------- */

/** Mirrors `FileDtos.FileResponse`. */
export interface FileResponse {
  id: string;
  projectId: string;
  filename: string;
  originalFilename: string;
  contentHash: string;
  mimeType: string;
  sizeBytes: number;
  status: FileStatus;
  chunkCount?: number;
  createdAt: string;
}

/** Mirrors `FileDtos.IngestResponse`. */
export interface IngestResponse {
  fileId: string;
  projectId: string;
  status: string;
  chunkCount: number;
  message: string;
}

/** Mirrors `FileDtos.DocumentChunkResponse`. */
export interface DocumentChunkResponse {
  id: string;
  projectId: string;
  fileId: string | null;
  chunkIndex: number;
  content: string;
  tokenCount: number;
  score: number | null;
  metadata: Record<string, unknown>;
  createdAt: string | null;
}

/* -------------------------------------------------------------------------- */
/*                                 Cache DTOs                                 */
/* -------------------------------------------------------------------------- */

/** Mirrors `CacheDtos.CacheTierStats`. */
export interface CacheTierStats {
  tier: string;
  hits: number;
  misses: number;
  hitRate: number;
  tokensSaved: number;
  costSavedUsd: number;
  avgLatencyMs: number;
  entryCount: number;
}

/** Mirrors `CacheDtos.CacheAnalyticsResponse`. */
export interface CacheAnalyticsResponse {
  projectId: string | null;
  totalRequests: number;
  totalHits: number;
  totalMisses: number;
  overallHitRate: number;
  totalTokensSaved: number;
  totalCostSavedUsd: number;
  avgLatencyMs: number;
  tiers: CacheTierStats[];
  source: string;
  generatedAt: string;
}

/** Mirrors `CacheDtos.CacheClearResponse`. */
export interface CacheClearResponse {
  projectId: string | null;
  tier: string | null;
  clearedEntries: number;
  tiersCleared: string[];
  message: string;
  clearedAt: string;
}

/* -------------------------------------------------------------------------- */
/*                      Model Registry & Dataset DTOs                         */
/* -------------------------------------------------------------------------- */

/** Mirrors `ModelDtos.ModelRegistryEntryResponse`. */
export interface ModelRegistryEntry {
  id: string;
  name: string;
  version: string;
  provider: ModelProvider;
  endpointUrl: string | null;
  baseModel: string;
  targetAgent: string;
  status: ModelStatus;
  isDefault: boolean;
  evalScore: number | null;
  loraConfig: Record<string, unknown>;
  createdAt: string;
  updatedAt: string;
}

/** Mirrors `ModelDtos.CreateModelRequest`. */
export interface CreateModelRequest {
  name: string;
  version: string;
  provider: ModelProvider;
  endpointUrl?: string | null;
  baseModel: string;
  targetAgent?: string | null;
  status?: ModelStatus | null;
  isDefault?: boolean;
  evalScore?: number | null;
  loraConfig?: Record<string, unknown>;
}

/** Mirrors `ModelDtos.DatasetExportRequest`. */
export interface DatasetExportRequest {
  projectId?: string | null;
  agentName?: string | null;
  limit?: number | null;
  format?: string | null;
}

/** Mirrors `ModelDtos.DatasetExportResponse`. */
export interface DatasetExportResponse {
  id: string;
  projectId: string | null;
  agentName: string | null;
  format: string;
  recordCount: number;
  filePath: string | null;
  createdBy: string | null;
  createdAt: string;
  previewLines: string[];
  source: string;
}

/* -------------------------------------------------------------------------- */
/*                             SSE Stream Payloads                            */
/* -------------------------------------------------------------------------- */

/** Mirrors `SseEventPayload.TaskStreamEvent`. */
export interface TaskStreamEvent {
  taskId: string;
  eventType: SseEventType;
  agentName: string | null;
  stepIndex: number | null;
  cacheTier: CacheTier | null;
  latencyMs: number | null;
  message: string | null;
  metadata: Record<string, unknown>;
  timestamp: string;
}

/* -------------------------------------------------------------------------- */
/*                         Observability & Hardening                          */
/* -------------------------------------------------------------------------- */

/** Mirrors `ObservabilityDtos.ServiceHealthEntry`. */
export interface ServiceHealthEntry {
  service: string;
  status: "UP" | "DEGRADED" | "DOWN";
  latencyMs: number;
  details: string;
}

/** Mirrors `ObservabilityDtos.KafkaTopicMetrics`. */
export interface KafkaTopicMetrics {
  topic: string;
  publishedCount: number;
  failedCount: number;
  status: string;
}

/** Mirrors `ObservabilityDtos.SecurityPosture`. */
export interface SecurityPosture {
  jwtStatelessAuth: boolean;
  rateLimitingEnabled: boolean;
  securityHeadersEnabled: boolean;
  projectScopedFileAccess: boolean;
  zeroRedisCache: boolean;
  rateLimitRequestsPerMinute: number;
  rateLimitBurstCapacity: number;
}

/** Mirrors `ObservabilityDtos.ObservabilitySummaryResponse`. */
export interface ObservabilitySummaryResponse {
  service: string;
  status: string;
  uptimeSeconds: number;
  totalRequests: number;
  errorCount: number;
  errorRate: number;
  p95LatencyMs: number;
  rateLimitBlocks: number;
  kafkaConnected: boolean;
  kafkaBrokerStatus: string;
  services: ServiceHealthEntry[];
  kafkaTopics: KafkaTopicMetrics[];
  securityPosture: SecurityPosture;
  generatedAt: string;
}

/* -------------------------------------------------------------------------- */
/*                             Endpoint Constants                             */
/* -------------------------------------------------------------------------- */

export const API_ENDPOINTS = {
  auth: {
    register: "/api/v1/auth/register",
    login: "/api/v1/auth/login",
    refresh: "/api/v1/auth/refresh",
    logout: "/api/v1/auth/logout",
    otpSend: "/api/v1/auth/otp/send",
    otpVerify: "/api/v1/auth/otp/verify",
    me: "/api/v1/auth/me",
  },
  projects: {
    list: "/api/v1/projects",
    create: "/api/v1/projects",
    byId: (projectId: string) => `/api/v1/projects/${projectId}`,
  },
  tasks: {
    byProject: (projectId: string) => `/api/v1/projects/${projectId}/tasks`,
    byId: (taskId: string) => `/api/v1/tasks/${taskId}`,
    analytics: (taskId: string) => `/api/v1/tasks/${taskId}/analytics`,
    stream: (taskId: string) => `/api/v1/tasks/${taskId}/stream`,
  },
  files: {
    byProject: (projectId: string) => `/api/v1/projects/${projectId}/files`,
    byId: (projectId: string, fileId: string) =>
      `/api/v1/projects/${projectId}/files/${fileId}`,
    chunks: (projectId: string) => `/api/v1/projects/${projectId}/chunks`,
  },
  cache: {
    stats: (projectId?: string) =>
      projectId
        ? `/api/v1/cache/stats?projectId=${encodeURIComponent(projectId)}`
        : "/api/v1/cache/stats",
    clear: (projectId?: string, tier?: CacheTierCode) => {
      const params = new URLSearchParams();
      if (projectId) params.set("projectId", projectId);
      if (tier) params.set("tier", tier);
      const query = params.toString();
      return query ? `/api/v1/cache?${query}` : "/api/v1/cache";
    },
  },
  models: {
    list: (targetAgent?: string) =>
      targetAgent
        ? `/api/v1/models?targetAgent=${encodeURIComponent(targetAgent)}`
        : "/api/v1/models",
    create: "/api/v1/models",
    activate: (modelId: string) => `/api/v1/models/${modelId}/activate`,
  },
  datasets: {
    export: "/api/v1/datasets/export",
    exports: (projectId?: string) =>
      projectId
        ? `/api/v1/datasets/exports?projectId=${encodeURIComponent(projectId)}`
        : "/api/v1/datasets/exports",
  },
  observability: {
    summary: "/api/v1/observability/summary",
  },
  finetuning: {
    domains: "/api/v1/finetuning/domains",
    domainById: (domainId: string) => `/api/v1/finetuning/domains/${domainId}`,
    datasets: "/api/v1/finetuning/datasets",
    datasetVersions: (domainId?: string) =>
      domainId
        ? `/api/v1/finetuning/datasets/versions?domainId=${encodeURIComponent(domainId)}`
        : "/api/v1/finetuning/datasets/versions",
    uploadDataset: "/api/v1/finetuning/datasets/upload",
    jobs: "/api/v1/finetuning/jobs",
    jobById: (jobId: string) => `/api/v1/finetuning/jobs/${jobId}`,
    cancelJob: (jobId: string) => `/api/v1/finetuning/jobs/${jobId}/cancel`,
    evaluations: "/api/v1/finetuning/evaluations",
    evaluationDecision: (evaluationId: string) =>
      `/api/v1/finetuning/evaluations/${evaluationId}/decision`,
    adapters: (domainId?: string) =>
      domainId
        ? `/api/v1/finetuning/adapters?domainId=${encodeURIComponent(domainId)}`
        : "/api/v1/finetuning/adapters",
    promoteAdapter: (adapterId: string) =>
      `/api/v1/finetuning/adapters/${adapterId}/promote`,
    rollbackAdapter: (adapterId: string) =>
      `/api/v1/finetuning/adapters/${adapterId}/rollback`,
  },
} as const;

/* -------------------------------------------------------------------------- */
/*                    Domain-Specific Fine-Tuning (DSFT)                      */
/* -------------------------------------------------------------------------- */

export type FtTrainingJobStatus =
  | "PENDING"
  | "PREPARING"
  | "RUNNING"
  | "COMPLETED"
  | "FAILED"
  | "CANCELLED";

export type FtAdapterStatus =
  | "DRAFT"
  | "CANDIDATE"
  | "APPROVED"
  | "ACTIVE"
  | "REJECTED"
  | "ROLLED_BACK"
  | "ARCHIVED";

export type FtEvaluationDecision = "PENDING" | "APPROVED" | "REJECTED";

export interface FtDomainResponse {
  id: string;
  slug: string;
  name: string;
  description: string | null;
  isBuiltIn: boolean;
  activeAdapterId: string | null;
  activeAdapterVersion: string | null;
  datasetCount: number;
  createdAt: string;
}

export interface CreateFtDomainRequest {
  slug: string;
  name: string;
  description?: string | null;
}

export interface FtDatasetVersionResponse {
  id: string;
  datasetId: string;
  domainId: string;
  domainSlug: string;
  version: string;
  recordCount: number;
  validCount: number;
  rejectedCount: number;
  duplicateCount: number;
  piiRedactedCount: number;
  checksumSha256: string;
  status: "PENDING" | "VALIDATING" | "READY" | "FAILED";
  createdAt: string;
}

export interface FtLoraConfig {
  method: "LORA" | "QLORA_4BIT";
  rank: number;
  alpha: number;
  dropout: number;
  learningRate: number;
  epochs: number;
  batchSize: number;
}

export interface CreateFtTrainingJobRequest {
  domainId: string;
  datasetVersionId: string;
  baseModel: string;
  loraConfig: FtLoraConfig;
  notes?: string | null;
}

export interface FtTrainingJobResponse {
  id: string;
  domainId: string;
  domainSlug: string;
  datasetVersionId: string;
  datasetVersion: string;
  baseModel: string;
  status: FtTrainingJobStatus;
  progressPercent: number;
  lastCheckpoint: string | null;
  providerMode: "COLAB_T4_MANUAL" | "COLAB_API_STUB";
  notebookPath: string;
  loraConfig: FtLoraConfig;
  errorMessage: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface FtEvaluationDimensionMetric {
  dimension: string;
  baseScore: number;
  adapterScore: number;
  delta: number;
  regressed: boolean;
  unit: string;
}

export interface FtEvaluationReportResponse {
  id: string;
  domainId: string;
  domainSlug: string;
  datasetVersion: string;
  baseModel: string;
  adapterId: string;
  adapterVersion: string;
  canPromote: boolean;
  decision: FtEvaluationDecision;
  regressionFlags: string[];
  rejectionReasons: string[];
  metrics: FtEvaluationDimensionMetric[];
  evaluatedAt: string;
}

export interface FtEvaluationDecisionRequest {
  decision: "APPROVED" | "REJECTED";
  note?: string | null;
}

export interface FtModelAdapterResponse {
  id: string;
  domainId: string;
  domainSlug: string;
  version: string;
  baseModel: string;
  parentAdapterVersion: string | null;
  datasetVersion: string;
  trainingJobId: string | null;
  status: FtAdapterStatus;
  artifactUri: string | null;
  checksumSha256: string | null;
  evalApproved: boolean;
  promotedAt: string | null;
  createdAt: string;
}
