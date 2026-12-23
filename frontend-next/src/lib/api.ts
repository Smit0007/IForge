import {
  API_ENDPOINTS,
  type AuthResponse,
  type CacheAnalyticsResponse,
  type CacheClearResponse,
  type CacheTierCode,
  type CreateModelRequest,
  type CreateProjectRequest,
  type CreateTaskRequest,
  type DatasetExportRequest,
  type DatasetExportResponse,
  type DocumentChunkResponse,
  type ErrorResponse,
  type FileResponse,
  type FtDatasetVersionResponse,
  type FtDomainResponse,
  type FtEvaluationDecisionRequest,
  type FtEvaluationReportResponse,
  type FtModelAdapterResponse,
  type FtTrainingJobResponse,
  type CreateFtDomainRequest,
  type CreateFtTrainingJobRequest,
  type LoginRequest,
  type ModelRegistryEntry,
  type ObservabilitySummaryResponse,
  type OtpStatusResponse,
  type ProjectResponse,
  type RefreshTokenRequest,
  type RegisterRequest,
  type SendOtpRequest,
  type TaskAnalyticsResponse,
  type TaskResponse,
  type UpdateProjectRequest,
  type UpdateTaskRequest,
  type UserResponse,
  type VerifyOtpRequest,
} from "@/types/api";
import {
  clearStoredSession,
  getAccessToken,
  getStoredUser,
  setDemoMode,
  setStoredSession,
  setStoredUser,
} from "./auth";
import {
  buildEmptyCacheStats,
  buildSimulatedCacheStats,
  buildSimulatedChunks,
  buildSimulatedDatasetExport,
  buildSimulatedObservabilitySummary,
  createDemoAuth,
  DEMO_USER,
  INITIAL_DEMO_EXPORTS,
  INITIAL_DEMO_FILES,
  INITIAL_DEMO_MODELS,
  INITIAL_DEMO_PROJECTS,
  INITIAL_DEMO_TASKS,
} from "./mock-data";

export const API_BASE_URL =
  process.env.NEXT_PUBLIC_API_URL?.replace(/\/+$/, "") ||
  "http://localhost:8080";

export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly path: string;
  readonly fieldErrors: Record<string, string>;
  readonly timestamp: string;

  constructor(payload: ErrorResponse) {
    super(payload.message || "Request failed");
    this.name = "ApiError";
    this.status = payload.status;
    this.code = payload.code;
    this.path = payload.path;
    this.fieldErrors = payload.fieldErrors ?? {};
    this.timestamp = payload.timestamp;
  }
}

function isNetworkFailure(err: unknown): boolean {
  if (err instanceof TypeError) return true;
  if (err instanceof DOMException && err.name === "AbortError") return false;
  return false;
}

/* ---------------- In-memory demo store (offline fallback only) ---------------- */

let demoProjects: ProjectResponse[] = [...INITIAL_DEMO_PROJECTS];
let demoModels: ModelRegistryEntry[] = [...INITIAL_DEMO_MODELS];
let demoExports: DatasetExportResponse[] = [...INITIAL_DEMO_EXPORTS];
const demoTasks: Record<string, TaskResponse[]> = { ...INITIAL_DEMO_TASKS };
const demoFiles: Record<string, FileResponse[]> = { ...INITIAL_DEMO_FILES };

function ensureDemoTaskBucket(projectId: string): TaskResponse[] {
  if (!demoTasks[projectId]) demoTasks[projectId] = [];
  return demoTasks[projectId];
}

function ensureDemoFileBucket(projectId: string): FileResponse[] {
  if (!demoFiles[projectId]) demoFiles[projectId] = [];
  return demoFiles[projectId];
}

function randomId(prefix: string): string {
  const rand = Math.random().toString(16).slice(2, 10);
  return `${prefix}-${rand}-${Date.now().toString(16)}`;
}

/* ----------------------------- Core fetch helper ----------------------------- */

export function createCorrelationId(): string {
  if (
    typeof crypto !== "undefined" &&
    typeof crypto.randomUUID === "function"
  ) {
    return crypto.randomUUID();
  }
  return `af-${Date.now().toString(16)}-${Math.random().toString(16).slice(2, 10)}`;
}

async function request<T>(
  path: string,
  options: RequestInit = {},
  authRequired = true,
): Promise<T> {
  const headers = new Headers(options.headers);
  if (!headers.has("Content-Type") && !(options.body instanceof FormData)) {
    headers.set("Content-Type", "application/json");
  }
  if (!headers.has("X-Correlation-Id")) {
    headers.set("X-Correlation-Id", createCorrelationId());
  }
  if (authRequired) {
    const token = getAccessToken();
    if (token) {
      headers.set("Authorization", `Bearer ${token}`);
    }
  }

  const response = await fetch(`${API_BASE_URL}${path}`, {
    ...options,
    headers,
    credentials: "include",
  });

  if (response.status === 204) {
    setDemoMode(false);
    return undefined as T;
  }

  const text = await response.text();
  let data: unknown = null;
  if (text) {
    try {
      data = JSON.parse(text);
    } catch {
      data = null;
    }
  }

  if (!response.ok) {
    if (response.status === 401 && authRequired) {
      clearStoredSession();
    }
    const errPayload: ErrorResponse =
      data && typeof data === "object" && "code" in data && "message" in data
        ? (data as ErrorResponse)
        : {
            timestamp: new Date().toISOString(),
            status: response.status,
            code: response.status === 401 ? "UNAUTHORIZED" : "INTERNAL_ERROR",
            message: response.statusText || "An unexpected error occurred.",
            path,
            fieldErrors: {},
          };
    throw new ApiError(errPayload);
  }

  setDemoMode(false);
  return data as T;
}

/* ---------------------------------- Auth API --------------------------------- */

export async function login(payload: LoginRequest): Promise<AuthResponse> {
  try {
    const res = await request<AuthResponse>(
      API_ENDPOINTS.auth.login,
      { method: "POST", body: JSON.stringify(payload) },
      false,
    );
    setStoredSession(res);
    return res;
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      const fallback = createDemoAuth(payload.email);
      setStoredSession(fallback);
      return fallback;
    }
    throw err;
  }
}

export async function register(payload: RegisterRequest): Promise<AuthResponse> {
  try {
    const res = await request<AuthResponse>(
      API_ENDPOINTS.auth.register,
      { method: "POST", body: JSON.stringify(payload) },
      false,
    );
    setStoredSession(res);
    return res;
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      const fallback = createDemoAuth(payload.email, payload.fullName);
      setStoredSession(fallback);
      return fallback;
    }
    throw err;
  }
}

export async function refresh(
  payload: RefreshTokenRequest,
): Promise<AuthResponse> {
  const res = await request<AuthResponse>(
    API_ENDPOINTS.auth.refresh,
    { method: "POST", body: JSON.stringify(payload) },
    false,
  );
  setStoredSession(res);
  return res;
}

export async function logout(): Promise<void> {
  try {
    await request<void>(API_ENDPOINTS.auth.logout, { method: "POST" }, false);
  } catch (err) {
    if (!isNetworkFailure(err)) {
      // Clear local session regardless of server logout errors
    }
  } finally {
    clearStoredSession();
  }
}

export async function sendSignupOtp(email: string): Promise<OtpStatusResponse> {
  const payload: SendOtpRequest = { email };
  return request<OtpStatusResponse>(
    API_ENDPOINTS.auth.otpSend,
    {
      method: "POST",
      body: JSON.stringify(payload),
    },
    false,
  );
}

export async function verifySignupOtp(
  email: string,
  code: string,
): Promise<OtpStatusResponse> {
  const payload: VerifyOtpRequest = { email, code };
  return request<OtpStatusResponse>(
    API_ENDPOINTS.auth.otpVerify,
    {
      method: "POST",
      body: JSON.stringify(payload),
    },
    false,
  );
}

export async function fetchMe(): Promise<UserResponse> {
  try {
    const user = await request<UserResponse>(API_ENDPOINTS.auth.me, {
      method: "GET",
    });
    setStoredUser(user);
    return user;
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      return getStoredUser() ?? DEMO_USER;
    }
    throw err;
  }
}

/* -------------------------------- Projects API ------------------------------- */

export async function listProjects(): Promise<ProjectResponse[]> {
  try {
    return await request<ProjectResponse[]>(API_ENDPOINTS.projects.list, {
      method: "GET",
    });
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      return [...demoProjects];
    }
    throw err;
  }
}

export async function getProject(projectId: string): Promise<ProjectResponse> {
  try {
    return await request<ProjectResponse>(
      API_ENDPOINTS.projects.byId(projectId),
      { method: "GET" },
    );
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      const found = demoProjects.find((p) => p.id === projectId);
      if (found) return found;
      throw new ApiError({
        timestamp: new Date().toISOString(),
        status: 404,
        code: "NOT_FOUND",
        message: "Project not found in offline preview.",
        path: API_ENDPOINTS.projects.byId(projectId),
        fieldErrors: {},
      });
    }
    throw err;
  }
}

export async function createProject(
  payload: CreateProjectRequest,
): Promise<ProjectResponse> {
  try {
    return await request<ProjectResponse>(API_ENDPOINTS.projects.create, {
      method: "POST",
      body: JSON.stringify(payload),
    });
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      const now = new Date().toISOString();
      const created: ProjectResponse = {
        id: randomId("proj"),
        userId: (getStoredUser() ?? DEMO_USER).id,
        name: payload.name.trim(),
        description: payload.description?.trim() || null,
        taskCount: 0,
        fileCount: 0,
        createdAt: now,
        updatedAt: now,
      };
      demoProjects = [created, ...demoProjects];
      demoTasks[created.id] = [];
      demoFiles[created.id] = [];
      return created;
    }
    throw err;
  }
}

export async function updateProject(
  projectId: string,
  payload: UpdateProjectRequest,
): Promise<ProjectResponse> {
  try {
    return await request<ProjectResponse>(
      API_ENDPOINTS.projects.byId(projectId),
      { method: "PUT", body: JSON.stringify(payload) },
    );
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      const idx = demoProjects.findIndex((p) => p.id === projectId);
      if (idx === -1) throw err;
      const updated: ProjectResponse = {
        ...demoProjects[idx],
        name: payload.name.trim(),
        description: payload.description?.trim() || null,
        updatedAt: new Date().toISOString(),
      };
      demoProjects[idx] = updated;
      return updated;
    }
    throw err;
  }
}

export async function deleteProject(projectId: string): Promise<void> {
  try {
    await request<void>(API_ENDPOINTS.projects.byId(projectId), {
      method: "DELETE",
    });
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      demoProjects = demoProjects.filter((p) => p.id !== projectId);
      delete demoTasks[projectId];
      delete demoFiles[projectId];
      return;
    }
    throw err;
  }
}

/* --------------------------------- Tasks API --------------------------------- */

export async function listTasks(projectId: string): Promise<TaskResponse[]> {
  try {
    return await request<TaskResponse[]>(
      API_ENDPOINTS.tasks.byProject(projectId),
      { method: "GET" },
    );
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      return [...ensureDemoTaskBucket(projectId)];
    }
    throw err;
  }
}

export async function getTask(taskId: string): Promise<TaskResponse> {
  try {
    return await request<TaskResponse>(API_ENDPOINTS.tasks.byId(taskId), {
      method: "GET",
    });
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      for (const bucket of Object.values(demoTasks)) {
        const found = bucket.find((t) => t.id === taskId);
        if (found) return found;
      }
    }
    throw err;
  }
}

export async function createTask(
  projectId: string,
  payload: CreateTaskRequest,
): Promise<TaskResponse> {
  try {
    return await request<TaskResponse>(
      API_ENDPOINTS.tasks.byProject(projectId),
      { method: "POST", body: JSON.stringify(payload) },
    );
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      const now = new Date().toISOString();
      const created: TaskResponse = {
        id: randomId("task"),
        projectId,
        objective: payload.objective.trim(),
        status: "PENDING",
        finalResult: null,
        totalTokens: 0,
        cacheHits: 0,
        executions: [],
        createdAt: now,
        updatedAt: now,
        completedAt: null,
      };
      const bucket = ensureDemoTaskBucket(projectId);
      demoTasks[projectId] = [created, ...bucket];
      demoProjects = demoProjects.map((p) =>
        p.id === projectId
          ? { ...p, taskCount: p.taskCount + 1, updatedAt: now }
          : p,
      );
      return created;
    }
    throw err;
  }
}

export async function updateTask(
  taskId: string,
  payload: UpdateTaskRequest,
): Promise<TaskResponse> {
  try {
    return await request<TaskResponse>(API_ENDPOINTS.tasks.byId(taskId), {
      method: "PATCH",
      body: JSON.stringify(payload),
    });
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      for (const [projectId, bucket] of Object.entries(demoTasks)) {
        const idx = bucket.findIndex((t) => t.id === taskId);
        if (idx !== -1) {
          const updated: TaskResponse = {
            ...bucket[idx],
            objective: payload.objective ?? bucket[idx].objective,
            status: payload.status ?? bucket[idx].status,
            updatedAt: new Date().toISOString(),
          };
          demoTasks[projectId][idx] = updated;
          return updated;
        }
      }
    }
    throw err;
  }
}

export async function deleteTask(taskId: string): Promise<void> {
  try {
    await request<void>(API_ENDPOINTS.tasks.byId(taskId), {
      method: "DELETE",
    });
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      for (const [projectId, bucket] of Object.entries(demoTasks)) {
        const next = bucket.filter((t) => t.id !== taskId);
        if (next.length !== bucket.length) {
          demoTasks[projectId] = next;
          demoProjects = demoProjects.map((p) =>
            p.id === projectId
              ? { ...p, taskCount: Math.max(0, p.taskCount - 1) }
              : p,
          );
          return;
        }
      }
      return;
    }
    throw err;
  }
}

export async function getTaskAnalytics(
  taskId: string,
): Promise<TaskAnalyticsResponse> {
  return request<TaskAnalyticsResponse>(API_ENDPOINTS.tasks.analytics(taskId), {
    method: "GET",
  });
}

/* --------------------------------- Files API --------------------------------- */

export async function listFiles(projectId: string): Promise<FileResponse[]> {
  try {
    return await request<FileResponse[]>(
      API_ENDPOINTS.files.byProject(projectId),
      { method: "GET" },
    );
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      return [...ensureDemoFileBucket(projectId)];
    }
    throw err;
  }
}

export function uploadFile(
  projectId: string,
  file: File,
  onProgress?: (percent: number) => void,
): Promise<FileResponse> {
  return new Promise<FileResponse>((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    const url = `${API_BASE_URL}${API_ENDPOINTS.files.byProject(projectId)}`;
    xhr.open("POST", url);
    xhr.withCredentials = true;
    xhr.setRequestHeader("X-Correlation-Id", createCorrelationId());

    const token = getAccessToken();
    if (token) {
      xhr.setRequestHeader("Authorization", `Bearer ${token}`);
    }

    xhr.upload.onprogress = (event) => {
      if (event.lengthComputable && onProgress) {
        onProgress(Math.round((event.loaded / event.total) * 100));
      }
    };

    xhr.onload = () => {
      if (xhr.status >= 200 && xhr.status < 300) {
        setDemoMode(false);
        try {
          resolve(JSON.parse(xhr.responseText) as FileResponse);
        } catch {
          reject(
            new ApiError({
              timestamp: new Date().toISOString(),
              status: xhr.status,
              code: "INTERNAL_ERROR",
              message: "Invalid upload response from server.",
              path: API_ENDPOINTS.files.byProject(projectId),
              fieldErrors: {},
            }),
          );
        }
        return;
      }

      try {
        const parsed = JSON.parse(xhr.responseText) as ErrorResponse;
        reject(new ApiError(parsed));
      } catch {
        reject(
          new ApiError({
            timestamp: new Date().toISOString(),
            status: xhr.status,
            code: xhr.status === 413 ? "FILE_TOO_LARGE" : "INTERNAL_ERROR",
            message: xhr.statusText || "File upload failed.",
            path: API_ENDPOINTS.files.byProject(projectId),
            fieldErrors: {},
          }),
        );
      }
    };

    xhr.onerror = () => {
      // Backend unreachable: simulate graceful offline upload preview
      setDemoMode(true);
      let pct = 20;
      const timer = window.setInterval(() => {
        pct = Math.min(100, pct + 30);
        onProgress?.(pct);
        if (pct >= 100) {
          window.clearInterval(timer);
          const now = new Date().toISOString();
          const uploaded: FileResponse = {
            id: randomId("file"),
            projectId,
            filename: file.name,
            originalFilename: file.name,
            contentHash: Math.random().toString(16).slice(2, 14),
            mimeType: file.type || "application/octet-stream",
            sizeBytes: file.size,
            status: "UPLOADED",
            createdAt: now,
          };
          const bucket = ensureDemoFileBucket(projectId);
          demoFiles[projectId] = [uploaded, ...bucket];
          demoProjects = demoProjects.map((p) =>
            p.id === projectId
              ? { ...p, fileCount: p.fileCount + 1, updatedAt: now }
              : p,
          );
          resolve(uploaded);
        }
      }, 120);
    };

    const formData = new FormData();
    formData.append("file", file);
    xhr.send(formData);
  });
}

export async function deleteFile(
  projectId: string,
  fileId: string,
): Promise<void> {
  try {
    await request<void>(API_ENDPOINTS.files.byId(projectId, fileId), {
      method: "DELETE",
    });
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      const bucket = ensureDemoFileBucket(projectId);
      demoFiles[projectId] = bucket.filter((f) => f.id !== fileId);
      demoProjects = demoProjects.map((p) =>
        p.id === projectId
          ? { ...p, fileCount: Math.max(0, p.fileCount - 1) }
          : p,
      );
      return;
    }
    throw err;
  }
}

export async function searchChunks(
  projectId: string,
  query: string,
  limit = 5,
): Promise<DocumentChunkResponse[]> {
  const params = new URLSearchParams({
    q: query.trim(),
    limit: String(limit),
  });
  const path = `${API_ENDPOINTS.files.chunks(projectId)}?${params.toString()}`;
  try {
    return await request<DocumentChunkResponse[]>(path, { method: "GET" });
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      return buildSimulatedChunks(projectId, query).slice(0, limit);
    }
    throw err;
  }
}

/* --------------------------------- Cache API --------------------------------- */

export async function getCacheStats(
  projectId?: string,
): Promise<CacheAnalyticsResponse> {
  const path = API_ENDPOINTS.cache.stats(projectId);
  try {
    return await request<CacheAnalyticsResponse>(path, { method: "GET" });
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      return buildSimulatedCacheStats(projectId);
    }
    throw err;
  }
}

export async function clearCache(
  projectId?: string,
  tier?: CacheTierCode,
): Promise<CacheClearResponse> {
  const path = API_ENDPOINTS.cache.clear(projectId, tier);
  try {
    return await request<CacheClearResponse>(path, { method: "DELETE" });
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      const mock = buildEmptyCacheStats(projectId, tier);
      return {
        projectId: projectId ?? null,
        tier: tier ?? null,
        clearedEntries: mock.clearedEntries,
        tiersCleared: mock.tiersCleared,
        message: "Offline preview cache cleared.",
        clearedAt: new Date().toISOString(),
      };
    }
    throw err;
  }
}

/* ------------------------ Model Registry & Datasets API ----------------------- */

export async function getModels(
  targetAgent?: string,
): Promise<ModelRegistryEntry[]> {
  const path = API_ENDPOINTS.models.list(targetAgent);
  try {
    return await request<ModelRegistryEntry[]>(path, { method: "GET" });
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      return targetAgent
        ? demoModels.filter((m) => m.targetAgent === targetAgent)
        : [...demoModels];
    }
    throw err;
  }
}

export async function createModel(
  payload: CreateModelRequest,
): Promise<ModelRegistryEntry> {
  try {
    return await request<ModelRegistryEntry>(API_ENDPOINTS.models.create, {
      method: "POST",
      body: JSON.stringify(payload),
    });
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      const now = new Date().toISOString();
      const targetAgent = payload.targetAgent?.trim() || "Critic";
      const created: ModelRegistryEntry = {
        id: randomId("model"),
        name: payload.name.trim(),
        version: payload.version.trim(),
        provider: payload.provider,
        endpointUrl: payload.endpointUrl?.trim() || null,
        baseModel: payload.baseModel.trim(),
        targetAgent,
        status: payload.status ?? "STAGING",
        isDefault: Boolean(payload.isDefault),
        evalScore: payload.evalScore ?? null,
        loraConfig: payload.loraConfig ?? {},
        createdAt: now,
        updatedAt: now,
      };
      if (created.isDefault) {
        demoModels = demoModels.map((m) =>
          m.targetAgent === targetAgent ? { ...m, isDefault: false } : m,
        );
      }
      demoModels = [created, ...demoModels];
      return created;
    }
    throw err;
  }
}

export async function activateModel(
  modelId: string,
): Promise<ModelRegistryEntry> {
  try {
    return await request<ModelRegistryEntry>(
      API_ENDPOINTS.models.activate(modelId),
      { method: "PATCH" },
    );
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      const target = demoModels.find((m) => m.id === modelId);
      if (!target) {
        throw new ApiError({
          timestamp: new Date().toISOString(),
          status: 404,
          code: "NOT_FOUND",
          message: "Model not found in offline preview.",
          path: API_ENDPOINTS.models.activate(modelId),
          fieldErrors: {},
        });
      }
      const now = new Date().toISOString();
      let activated: ModelRegistryEntry = {
        ...target,
        status: "ACTIVE",
        isDefault: true,
        updatedAt: now,
      };
      demoModels = demoModels.map((m) => {
        if (m.id === modelId) {
          activated = { ...m, status: "ACTIVE", isDefault: true, updatedAt: now };
          return activated;
        }
        if (m.targetAgent === target.targetAgent) {
          return { ...m, isDefault: false };
        }
        return m;
      });
      return activated;
    }
    throw err;
  }
}

export async function exportDataset(
  payload: DatasetExportRequest,
): Promise<DatasetExportResponse> {
  try {
    return await request<DatasetExportResponse>(API_ENDPOINTS.datasets.export, {
      method: "POST",
      body: JSON.stringify(payload),
    });
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      const created = buildSimulatedDatasetExport(
        payload.agentName,
        payload.limit,
        payload.projectId,
      );
      demoExports = [created, ...demoExports];
      return created;
    }
    throw err;
  }
}

export async function getDatasetExports(
  projectId?: string,
): Promise<DatasetExportResponse[]> {
  const path = API_ENDPOINTS.datasets.exports(projectId);
  try {
    return await request<DatasetExportResponse[]>(path, { method: "GET" });
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      return projectId
        ? demoExports.filter((e) => e.projectId === projectId)
        : [...demoExports];
    }
    throw err;
  }
}

/* ----------------------------- Observability API ----------------------------- */

export async function getObservabilitySummary(): Promise<ObservabilitySummaryResponse> {
  try {
    return await request<ObservabilitySummaryResponse>(
      API_ENDPOINTS.observability.summary,
      { method: "GET" },
    );
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      return buildSimulatedObservabilitySummary();
    }
    throw err;
  }
}

/* ------------------ Domain-Specific Fine-Tuning (DSFT) API ------------------ */

let demoFtDomains: FtDomainResponse[] = [
  {
    id: "dom-swe",
    slug: "software_engineering",
    name: "Software Engineering",
    description: "Code generation, debugging, refactoring, and architecture reviews.",
    isBuiltIn: true,
    activeAdapterId: "adp-swe-v12",
    activeAdapterVersion: "1.2.0",
    datasetCount: 2,
    createdAt: "2026-12-01T10:00:00Z",
  },
  {
    id: "dom-fin",
    slug: "finance",
    name: "Finance",
    description: "Financial modeling, risk memos, earnings analysis, and compliance.",
    isBuiltIn: true,
    activeAdapterId: null,
    activeAdapterVersion: null,
    datasetCount: 1,
    createdAt: "2026-12-02T10:00:00Z",
  },
  {
    id: "dom-law",
    slug: "law",
    name: "Law",
    description: "Contract review, clause comparison, and regulatory summaries.",
    isBuiltIn: true,
    activeAdapterId: null,
    activeAdapterVersion: null,
    datasetCount: 0,
    createdAt: "2026-12-03T10:00:00Z",
  },
];

let demoFtDatasetVersions: FtDatasetVersionResponse[] = [
  {
    id: "dsv-swe-1",
    datasetId: "ds-swe",
    domainId: "dom-swe",
    domainSlug: "software_engineering",
    version: "v1.2.0",
    recordCount: 1240,
    validCount: 1188,
    rejectedCount: 52,
    duplicateCount: 19,
    piiRedactedCount: 8,
    checksumSha256: "e3b0c44298fc1c149afbf4c8996fb924",
    status: "READY",
    createdAt: "2026-12-18T14:20:00Z",
  },
  {
    id: "dsv-fin-1",
    datasetId: "ds-fin",
    domainId: "dom-fin",
    domainSlug: "finance",
    version: "v1.0.0",
    recordCount: 640,
    validCount: 602,
    rejectedCount: 38,
    duplicateCount: 11,
    piiRedactedCount: 14,
    checksumSha256: "9f86d081884c7d659a2feaa0c55ad015",
    status: "READY",
    createdAt: "2026-12-20T09:15:00Z",
  },
];

let demoFtJobs: FtTrainingJobResponse[] = [
  {
    id: "job-swe-001",
    domainId: "dom-swe",
    domainSlug: "software_engineering",
    datasetVersionId: "dsv-swe-1",
    datasetVersion: "v1.2.0",
    baseModel: "meta-llama/Llama-3.1-8B-Instruct",
    status: "COMPLETED",
    progressPercent: 100,
    lastCheckpoint: "checkpoint-step-450",
    providerMode: "COLAB_T4_MANUAL",
    notebookPath: "ai-service-python/notebooks/agentforge_colab_t4_sft.ipynb",
    loraConfig: {
      method: "QLORA_4BIT",
      rank: 16,
      alpha: 32,
      dropout: 0.05,
      learningRate: 0.0002,
      epochs: 3,
      batchSize: 2,
    },
    errorMessage: null,
    createdAt: "2026-12-19T12:00:00Z",
    updatedAt: "2026-12-19T14:12:00Z",
  },
];

let demoFtEvaluations: FtEvaluationReportResponse[] = [
  {
    id: "eval-swe-001",
    domainId: "dom-swe",
    domainSlug: "software_engineering",
    datasetVersion: "v1.2.0",
    baseModel: "meta-llama/Llama-3.1-8B-Instruct",
    adapterId: "adp-swe-v12",
    adapterVersion: "1.2.0",
    canPromote: true,
    decision: "APPROVED",
    regressionFlags: [],
    rejectionReasons: [],
    metrics: [
      { dimension: "domain_accuracy", baseScore: 0.71, adapterScore: 0.84, delta: 0.13, regressed: false, unit: "score" },
      { dimension: "instruction_following", baseScore: 0.78, adapterScore: 0.86, delta: 0.08, regressed: false, unit: "score" },
      { dimension: "hallucination_rate", baseScore: 0.12, adapterScore: 0.06, delta: -0.06, regressed: false, unit: "rate" },
      { dimension: "rag_groundedness", baseScore: 0.74, adapterScore: 0.85, delta: 0.11, regressed: false, unit: "score" },
      { dimension: "latency_ms", baseScore: 420, adapterScore: 438, delta: 18, regressed: false, unit: "ms" },
    ],
    evaluatedAt: "2026-12-19T15:00:00Z",
  },
];

let demoFtAdapters: FtModelAdapterResponse[] = [
  {
    id: "adp-swe-v12",
    domainId: "dom-swe",
    domainSlug: "software_engineering",
    version: "1.2.0",
    baseModel: "meta-llama/Llama-3.1-8B-Instruct",
    parentAdapterVersion: "1.1.0",
    datasetVersion: "v1.2.0",
    trainingJobId: "job-swe-001",
    status: "ACTIVE",
    artifactUri: "s3://agentforge-adapters/swe/v1.2.0/adapter.safetensors",
    checksumSha256: "a665a45920422f9d417e4867efdc4fb8",
    evalApproved: true,
    promotedAt: "2026-12-19T16:00:00Z",
    createdAt: "2026-12-19T14:15:00Z",
  },
  {
    id: "adp-swe-v11",
    domainId: "dom-swe",
    domainSlug: "software_engineering",
    version: "1.1.0",
    baseModel: "meta-llama/Llama-3.1-8B-Instruct",
    parentAdapterVersion: null,
    datasetVersion: "v1.1.0",
    trainingJobId: null,
    status: "ARCHIVED",
    artifactUri: "s3://agentforge-adapters/swe/v1.1.0/adapter.safetensors",
    checksumSha256: "b3a8e0e1f9ab1bfe3a36f231f676f78b",
    evalApproved: true,
    promotedAt: "2026-12-10T11:00:00Z",
    createdAt: "2026-12-10T09:00:00Z",
  },
];

export async function listFtDomains(): Promise<FtDomainResponse[]> {
  try {
    return await request<FtDomainResponse[]>(API_ENDPOINTS.finetuning.domains, {
      method: "GET",
    });
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      return [...demoFtDomains];
    }
    throw err;
  }
}

export async function createFtDomain(
  payload: CreateFtDomainRequest,
): Promise<FtDomainResponse> {
  try {
    return await request<FtDomainResponse>(API_ENDPOINTS.finetuning.domains, {
      method: "POST",
      body: JSON.stringify(payload),
    });
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      const created: FtDomainResponse = {
        id: randomId("dom"),
        slug: payload.slug.trim().toLowerCase().replace(/\s+/g, "_"),
        name: payload.name.trim(),
        description: payload.description?.trim() || null,
        isBuiltIn: false,
        activeAdapterId: null,
        activeAdapterVersion: null,
        datasetCount: 0,
        createdAt: new Date().toISOString(),
      };
      demoFtDomains = [created, ...demoFtDomains];
      return created;
    }
    throw err;
  }
}

export async function listFtDatasetVersions(
  domainId?: string,
): Promise<FtDatasetVersionResponse[]> {
  try {
    return await request<FtDatasetVersionResponse[]>(
      API_ENDPOINTS.finetuning.datasetVersions(domainId),
      { method: "GET" },
    );
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      return domainId
        ? demoFtDatasetVersions.filter((d) => d.domainId === domainId)
        : [...demoFtDatasetVersions];
    }
    throw err;
  }
}

export async function uploadFtDataset(
  domainId: string,
  version: string,
  file: File,
): Promise<FtDatasetVersionResponse> {
  const formData = new FormData();
  formData.append("domainId", domainId);
  formData.append("version", version);
  formData.append("file", file);
  try {
    return await request<FtDatasetVersionResponse>(
      API_ENDPOINTS.finetuning.uploadDataset,
      { method: "POST", body: formData },
    );
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      const domain = demoFtDomains.find((d) => d.id === domainId);
      const created: FtDatasetVersionResponse = {
        id: randomId("dsv"),
        datasetId: randomId("ds"),
        domainId,
        domainSlug: domain?.slug ?? "custom",
        version: version.trim() || "v1.0.0",
        recordCount: 100,
        validCount: 96,
        rejectedCount: 4,
        duplicateCount: 2,
        piiRedactedCount: 1,
        checksumSha256: Math.random().toString(16).slice(2, 18),
        status: "READY",
        createdAt: new Date().toISOString(),
      };
      demoFtDatasetVersions = [created, ...demoFtDatasetVersions];
      return created;
    }
    throw err;
  }
}

export async function listFtTrainingJobs(): Promise<FtTrainingJobResponse[]> {
  try {
    return await request<FtTrainingJobResponse[]>(API_ENDPOINTS.finetuning.jobs, {
      method: "GET",
    });
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      return [...demoFtJobs];
    }
    throw err;
  }
}

export async function createFtTrainingJob(
  payload: CreateFtTrainingJobRequest,
): Promise<FtTrainingJobResponse> {
  try {
    return await request<FtTrainingJobResponse>(API_ENDPOINTS.finetuning.jobs, {
      method: "POST",
      body: JSON.stringify(payload),
    });
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      const domain = demoFtDomains.find((d) => d.id === payload.domainId);
      const dsv = demoFtDatasetVersions.find(
        (d) => d.id === payload.datasetVersionId,
      );
      const now = new Date().toISOString();
      const created: FtTrainingJobResponse = {
        id: randomId("job"),
        domainId: payload.domainId,
        domainSlug: domain?.slug ?? "custom",
        datasetVersionId: payload.datasetVersionId,
        datasetVersion: dsv?.version ?? "v1.0.0",
        baseModel: payload.baseModel,
        status: "PENDING",
        progressPercent: 0,
        lastCheckpoint: null,
        providerMode: "COLAB_T4_MANUAL",
        notebookPath:
          "ai-service-python/notebooks/agentforge_colab_t4_sft.ipynb",
        loraConfig: payload.loraConfig,
        errorMessage: null,
        createdAt: now,
        updatedAt: now,
      };
      demoFtJobs = [created, ...demoFtJobs];
      return created;
    }
    throw err;
  }
}

export async function cancelFtTrainingJob(
  jobId: string,
): Promise<FtTrainingJobResponse> {
  try {
    return await request<FtTrainingJobResponse>(
      API_ENDPOINTS.finetuning.cancelJob(jobId),
      { method: "POST" },
    );
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      let updated: FtTrainingJobResponse | null = null;
      demoFtJobs = demoFtJobs.map((j) => {
        if (j.id === jobId) {
          updated = { ...j, status: "CANCELLED", updatedAt: new Date().toISOString() };
          return updated;
        }
        return j;
      });
      if (updated) return updated;
    }
    throw err;
  }
}

export async function listFtEvaluations(): Promise<FtEvaluationReportResponse[]> {
  try {
    return await request<FtEvaluationReportResponse[]>(
      API_ENDPOINTS.finetuning.evaluations,
      { method: "GET" },
    );
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      return [...demoFtEvaluations];
    }
    throw err;
  }
}

export async function submitFtEvaluationDecision(
  evaluationId: string,
  payload: FtEvaluationDecisionRequest,
): Promise<FtEvaluationReportResponse> {
  try {
    return await request<FtEvaluationReportResponse>(
      API_ENDPOINTS.finetuning.evaluationDecision(evaluationId),
      { method: "POST", body: JSON.stringify(payload) },
    );
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      let updated: FtEvaluationReportResponse | null = null;
      demoFtEvaluations = demoFtEvaluations.map((ev) => {
        if (ev.id === evaluationId) {
          updated = { ...ev, decision: payload.decision };
          return updated;
        }
        return ev;
      });
      if (updated) return updated;
    }
    throw err;
  }
}

export async function listFtAdapters(
  domainId?: string,
): Promise<FtModelAdapterResponse[]> {
  try {
    return await request<FtModelAdapterResponse[]>(
      API_ENDPOINTS.finetuning.adapters(domainId),
      { method: "GET" },
    );
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      return domainId
        ? demoFtAdapters.filter((a) => a.domainId === domainId)
        : [...demoFtAdapters];
    }
    throw err;
  }
}

export async function promoteFtAdapter(
  adapterId: string,
): Promise<FtModelAdapterResponse> {
  try {
    return await request<FtModelAdapterResponse>(
      API_ENDPOINTS.finetuning.promoteAdapter(adapterId),
      { method: "POST" },
    );
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      const target = demoFtAdapters.find((a) => a.id === adapterId);
      if (!target) throw err;
      const now = new Date().toISOString();
      const promoted: FtModelAdapterResponse = { ...target, status: "ACTIVE", promotedAt: now };
      demoFtAdapters = demoFtAdapters.map((a) => {
        if (a.id === adapterId) return promoted;
        if (a.domainId === target.domainId && a.status === "ACTIVE") {
          return { ...a, status: "ARCHIVED" };
        }
        return a;
      });
      demoFtDomains = demoFtDomains.map((d) =>
        d.id === target.domainId
          ? { ...d, activeAdapterId: target.id, activeAdapterVersion: target.version }
          : d,
      );
      return promoted;
    }
    throw err;
  }
}

export async function rollbackFtAdapter(
  adapterId: string,
): Promise<FtModelAdapterResponse> {
  try {
    return await request<FtModelAdapterResponse>(
      API_ENDPOINTS.finetuning.rollbackAdapter(adapterId),
      { method: "POST" },
    );
  } catch (err) {
    if (isNetworkFailure(err)) {
      setDemoMode(true);
      const target = demoFtAdapters.find((a) => a.id === adapterId);
      if (!target) throw err;
      const rolled: FtModelAdapterResponse = { ...target, status: "ACTIVE" };
      demoFtAdapters = demoFtAdapters.map((a) => {
        if (a.id === adapterId) return rolled;
        if (a.domainId === target.domainId && a.status === "ACTIVE") {
          return { ...a, status: "ROLLED_BACK" };
        }
        return a;
      });
      demoFtDomains = demoFtDomains.map((d) =>
        d.id === target.domainId
          ? { ...d, activeAdapterId: target.id, activeAdapterVersion: target.version }
          : d,
      );
      return rolled;
    }
    throw err;
  }
}
