import type {
  AuthResponse,
  CacheAnalyticsResponse,
  CacheTierCode,
  DatasetExportResponse,
  DocumentChunkResponse,
  FileResponse,
  ModelRegistryEntry,
  ObservabilitySummaryResponse,
  ProjectResponse,
  TaskResponse,
  TaskStreamEvent,
  UserResponse,
} from "@/types/api";

const nowIso = (offsetMinutes = 0) =>
  new Date(Date.now() - offsetMinutes * 60_000).toISOString();

export const DEMO_USER: UserResponse = {
  id: "00000000-0000-4000-8000-000000000001",
  email: "architect@agentforge.dev",
  fullName: "Elena Vance",
  role: "USER",
  createdAt: nowIso(60 * 24 * 12),
};

export function createDemoAuth(email?: string, fullName?: string): AuthResponse {
  const user: UserResponse = {
    ...DEMO_USER,
    email: email?.trim() || DEMO_USER.email,
    fullName: fullName?.trim() || DEMO_USER.fullName,
  };
  return {
    accessToken: "demo-local-access-token",
    refreshToken: "demo-local-refresh-token",
    tokenType: "Bearer",
    expiresInSeconds: 3600,
    user,
  };
}

export const INITIAL_DEMO_PROJECTS: ProjectResponse[] = [
  {
    id: "proj-1111-4000-8000-000000000001",
    userId: DEMO_USER.id,
    name: "Q4 Financial Audit",
    description:
      "Multi-agent synthesis across quarterly filings, variance notes, and auditor commentary.",
    taskCount: 3,
    fileCount: 2,
    createdAt: nowIso(60 * 48),
    updatedAt: nowIso(14),
  },
  {
    id: "proj-2222-4000-8000-000000000002",
    userId: DEMO_USER.id,
    name: "API Migration Spec",
    description:
      "Contract parity verification and rollout sequencing between legacy gateway and Spring Boot v3.",
    taskCount: 1,
    fileCount: 1,
    createdAt: nowIso(60 * 96),
    updatedAt: nowIso(185),
  },
  {
    id: "proj-3333-4000-8000-000000000003",
    userId: DEMO_USER.id,
    name: "Vendor Security Review",
    description: null,
    taskCount: 0,
    fileCount: 0,
    createdAt: nowIso(60 * 12),
    updatedAt: nowIso(60 * 12),
  },
];

export const INITIAL_DEMO_TASKS: Record<string, TaskResponse[]> = {
  "proj-1111-4000-8000-000000000001": [
    {
      id: "task-1001-4000-8000-000000000001",
      projectId: "proj-1111-4000-8000-000000000001",
      objective:
        "Extract gross margin variance drivers from Q4 ledger and flag anomalies exceeding 2.5%.",
      status: "COMPLETED",
      finalResult:
        "Identified three primary variance drivers: cloud egress (+1.8%), enterprise renewals (-0.9%), and regional contractor spend (+2.9%).",
      totalTokens: 4820,
      cacheHits: 2,
      executions: [
        {
          id: "exec-1",
          taskId: "task-1001-4000-8000-000000000001",
          agentName: "PlannerAgent",
          stepIndex: 1,
          inputSummary: "Parse audit objective and enumerate document sources.",
          outputSummary: "Created 3-step extraction plan across ledger and notes.",
          modelUsed: "claude-sonnet",
          cacheTier: "L1_EXACT",
          latencyMs: 142,
          tokensUsed: 640,
          status: "COMPLETED",
          createdAt: nowIso(22),
        },
        {
          id: "exec-2",
          taskId: "task-1001-4000-8000-000000000001",
          agentName: "ResearcherAgent",
          stepIndex: 2,
          inputSummary: "Retrieve margin rows and commentary citations.",
          outputSummary: "Isolated 14 variance lines with source references.",
          modelUsed: "claude-sonnet",
          cacheTier: "L2_SEMANTIC",
          latencyMs: 890,
          tokensUsed: 2680,
          status: "COMPLETED",
          createdAt: nowIso(20),
        },
        {
          id: "exec-3",
          taskId: "task-1001-4000-8000-000000000001",
          agentName: "CriticAgent",
          stepIndex: 3,
          inputSummary: "Cross-check anomaly thresholds against raw PDF totals.",
          outputSummary: "Verified arithmetic and approved final summary.",
          modelUsed: "claude-sonnet",
          cacheTier: "NONE",
          latencyMs: 1180,
          tokensUsed: 1500,
          status: "COMPLETED",
          createdAt: nowIso(18),
        },
      ],
      createdAt: nowIso(24),
      updatedAt: nowIso(18),
      completedAt: nowIso(18),
    },
    {
      id: "task-1002-4000-8000-000000000002",
      projectId: "proj-1111-4000-8000-000000000001",
      objective:
        "Draft executive risk memo summarizing open control exceptions for board review.",
      status: "RUNNING",
      finalResult: null,
      totalTokens: 1910,
      cacheHits: 1,
      executions: [
        {
          id: "exec-4",
          taskId: "task-1002-4000-8000-000000000002",
          agentName: "PlannerAgent",
          stepIndex: 1,
          inputSummary: "Structure memo outline by severity tier.",
          outputSummary: "Outline approved with 4 sections.",
          modelUsed: "claude-sonnet",
          cacheTier: "L1_EXACT",
          latencyMs: 118,
          tokensUsed: 520,
          status: "COMPLETED",
          createdAt: nowIso(6),
        },
      ],
      createdAt: nowIso(7),
      updatedAt: nowIso(5),
      completedAt: null,
    },
    {
      id: "task-1003-4000-8000-000000000003",
      projectId: "proj-1111-4000-8000-000000000001",
      objective: "Normalize footnote citations into consistent ISO references.",
      status: "PENDING",
      finalResult: null,
      totalTokens: 0,
      cacheHits: 0,
      executions: [],
      createdAt: nowIso(3),
      updatedAt: nowIso(3),
      completedAt: null,
    },
  ],
  "proj-2222-4000-8000-000000000002": [
    {
      id: "task-2001-4000-8000-000000000001",
      projectId: "proj-2222-4000-8000-000000000002",
      objective: "Compare legacy REST error payloads against ErrorResponse DTO.",
      status: "COMPLETED",
      finalResult:
        "All 7 error codes mapped cleanly with zero breaking field renames.",
      totalTokens: 2140,
      cacheHits: 1,
      executions: [],
      createdAt: nowIso(190),
      updatedAt: nowIso(185),
      completedAt: nowIso(185),
    },
  ],
  "proj-3333-4000-8000-000000000003": [],
};

export const INITIAL_DEMO_FILES: Record<string, FileResponse[]> = {
  "proj-1111-4000-8000-000000000001": [
    {
      id: "file-1",
      projectId: "proj-1111-4000-8000-000000000001",
      filename: "q4-consolidated-ledger.pdf",
      originalFilename: "q4-consolidated-ledger.pdf",
      contentHash: "a1b2c3d4e5f6",
      mimeType: "application/pdf",
      sizeBytes: 2_481_920,
      status: "INDEXED",
      chunkCount: 42,
      createdAt: nowIso(60 * 30),
    },
    {
      id: "file-2",
      projectId: "proj-1111-4000-8000-000000000001",
      filename: "auditor-variance-notes.md",
      originalFilename: "auditor-variance-notes.md",
      contentHash: "f6e5d4c3b2a1",
      mimeType: "text/markdown",
      sizeBytes: 48_320,
      status: "INDEXED",
      chunkCount: 8,
      createdAt: nowIso(60 * 18),
    },
  ],
  "proj-2222-4000-8000-000000000002": [
    {
      id: "file-3",
      projectId: "proj-2222-4000-8000-000000000002",
      filename: "gateway-openapi-v2.json",
      originalFilename: "gateway-openapi-v2.json",
      contentHash: "9f8e7d6c5b4a",
      mimeType: "application/json",
      sizeBytes: 192_410,
      status: "INDEXED",
      chunkCount: 16,
      createdAt: nowIso(60 * 80),
    },
  ],
  "proj-3333-4000-8000-000000000003": [],
};

export const INITIAL_DEMO_MODELS: ModelRegistryEntry[] = [
  {
    id: "model-critic-base",
    name: "critic-base",
    version: "1.0.0",
    provider: "LOCAL",
    endpointUrl: null,
    baseModel: "meta-llama/Llama-3.1-8B-Instruct",
    targetAgent: "Critic",
    status: "ACTIVE",
    isDefault: true,
    evalScore: 0.842,
    loraConfig: {},
    createdAt: nowIso(60 * 72),
    updatedAt: nowIso(60 * 72),
  },
  {
    id: "model-critic-qlora-v2",
    name: "critic-qlora-audit",
    version: "2.1.0",
    provider: "VLLM",
    endpointUrl: "http://localhost:8001/v1",
    baseModel: "meta-llama/Llama-3.1-8B-Instruct",
    targetAgent: "Critic",
    status: "STAGING",
    isDefault: false,
    evalScore: 0.918,
    loraConfig: { r: 16, alpha: 32, target_modules: ["q_proj", "v_proj"] },
    createdAt: nowIso(60 * 14),
    updatedAt: nowIso(60 * 6),
  },
  {
    id: "model-research-tgi",
    name: "research-synth",
    version: "1.2.0",
    provider: "TGI",
    endpointUrl: "http://localhost:8002",
    baseModel: "mistralai/Mistral-7B-Instruct-v0.3",
    targetAgent: "Research",
    status: "ACTIVE",
    isDefault: true,
    evalScore: 0.884,
    loraConfig: { r: 8, alpha: 16 },
    createdAt: nowIso(60 * 48),
    updatedAt: nowIso(60 * 24),
  },
];

export const INITIAL_DEMO_EXPORTS: DatasetExportResponse[] = [
  {
    id: "exp-1001",
    projectId: "proj-1111-4000-8000-000000000001",
    agentName: "Critic",
    format: "jsonl",
    recordCount: 128,
    filePath: "exports/critic_sft_20261221.jsonl",
    createdBy: DEMO_USER.id,
    createdAt: nowIso(60 * 8),
    previewLines: [
      '{"messages":[{"role":"system","content":"You are the AgentForge Critic."},{"role":"user","content":"Verify gross margin citations."},{"role":"assistant","content":"PASS: All 3 variance claims match raw ledger rows."}]}',
    ],
    source: "offline-preview",
  },
];

export function buildSimulatedDatasetExport(
  agentName?: string | null,
  limit?: number | null,
  projectId?: string | null,
): DatasetExportResponse {
  const agent = agentName?.trim() || "Critic";
  const count = Math.min(limit ?? 50, 3);
  return {
    id: `exp-${Date.now().toString(16)}`,
    projectId: projectId ?? null,
    agentName: agent,
    format: "jsonl",
    recordCount: count,
    filePath: `exports/${agent.toLowerCase()}_sft_preview.jsonl`,
    createdBy: DEMO_USER.id,
    createdAt: new Date().toISOString(),
    previewLines: [
      `{"messages":[{"role":"system","content":"You are AgentForge ${agent}."},{"role":"user","content":"Validate variance drivers above 2.0%."},{"role":"assistant","content":"PASS: Grounded in indexed Q4 ledger chunks."}]}`,
      `{"messages":[{"role":"system","content":"You are AgentForge ${agent}."},{"role":"user","content":"Check renewal citation consistency."},{"role":"assistant","content":"PASS: Matches auditor-variance-notes.md."}]}`,
    ],
    source: "offline-preview",
  };
}

export function buildSimulatedObservabilitySummary(): ObservabilitySummaryResponse {
  return {
    service: "backend-java",
    status: "UP",
    uptimeSeconds: 14_820,
    totalRequests: 2_418,
    errorCount: 11,
    errorRate: 11 / 2_418,
    p95LatencyMs: 138,
    rateLimitBlocks: 3,
    kafkaConnected: false,
    kafkaBrokerStatus: "in-memory-fallback (offline preview)",
    services: [
      {
        service: "backend-java",
        status: "UP",
        latencyMs: 12,
        details: "Spring Boot control plane",
      },
      {
        service: "ai-service-python",
        status: "UP",
        latencyMs: 44,
        details: "FastAPI + LangGraph engine",
      },
      {
        service: "postgres",
        status: "UP",
        latencyMs: 4,
        details: "pgvector HNSW enabled",
      },
      {
        service: "kafka",
        status: "DEGRADED",
        latencyMs: 0,
        details: "In-memory ring buffer fallback",
      },
    ],
    kafkaTopics: [
      {
        topic: "document.ingestion",
        publishedCount: 46,
        failedCount: 0,
        status: "fallback",
      },
      {
        topic: "finetuning.jobs",
        publishedCount: 9,
        failedCount: 0,
        status: "fallback",
      },
      {
        topic: "analytics.events",
        publishedCount: 184,
        failedCount: 0,
        status: "fallback",
      },
    ],
    securityPosture: {
      jwtStatelessAuth: true,
      rateLimitingEnabled: true,
      securityHeadersEnabled: true,
      projectScopedFileAccess: true,
      zeroRedisCache: true,
      rateLimitRequestsPerMinute: 120,
      rateLimitBurstCapacity: 30,
    },
    generatedAt: new Date().toISOString(),
  };
}

export function buildSimulatedCacheStats(
  projectId?: string,
): CacheAnalyticsResponse {
  const scale = projectId ? 0.42 : 1;
  const l1Hits = Math.round(64 * scale);
  const l1Misses = Math.round(28 * scale);
  const l2Hits = Math.round(41 * scale);
  const l2Misses = Math.round(19 * scale);
  const l3Hits = Math.round(29 * scale);
  const l3Misses = Math.round(11 * scale);

  const l1Tokens = Math.round(18_420 * scale);
  const l2Tokens = Math.round(42_150 * scale);
  const l3Tokens = Math.round(12_880 * scale);

  const l1Cost = Number((0.0921 * scale).toFixed(4));
  const l2Cost = Number((0.2108 * scale).toFixed(4));
  const l3Cost = Number((0.0644 * scale).toFixed(4));

  const totalHits = l1Hits + l2Hits + l3Hits;
  const totalMisses = l1Misses + l2Misses + l3Misses;
  const totalRequests = totalHits + totalMisses;

  return {
    projectId: projectId ?? null,
    totalRequests,
    totalHits,
    totalMisses,
    overallHitRate: totalRequests > 0 ? totalHits / totalRequests : 0,
    totalTokensSaved: l1Tokens + l2Tokens + l3Tokens,
    totalCostSavedUsd: Number((l1Cost + l2Cost + l3Cost).toFixed(4)),
    avgLatencyMs: 84,
    tiers: [
      {
        tier: "L1",
        hits: l1Hits,
        misses: l1Misses,
        hitRate: l1Hits + l1Misses > 0 ? l1Hits / (l1Hits + l1Misses) : 0,
        tokensSaved: l1Tokens,
        costSavedUsd: l1Cost,
        avgLatencyMs: 6,
        entryCount: Math.round(38 * scale),
      },
      {
        tier: "L2",
        hits: l2Hits,
        misses: l2Misses,
        hitRate: l2Hits + l2Misses > 0 ? l2Hits / (l2Hits + l2Misses) : 0,
        tokensSaved: l2Tokens,
        costSavedUsd: l2Cost,
        avgLatencyMs: 42,
        entryCount: Math.round(24 * scale),
      },
      {
        tier: "L3",
        hits: l3Hits,
        misses: l3Misses,
        hitRate: l3Hits + l3Misses > 0 ? l3Hits / (l3Hits + l3Misses) : 0,
        tokensSaved: l3Tokens,
        costSavedUsd: l3Cost,
        avgLatencyMs: 18,
        entryCount: Math.round(16 * scale),
      },
    ],
    source: "offline-preview",
    generatedAt: new Date().toISOString(),
  };
}

export function buildEmptyCacheStats(
  projectId?: string,
  tier?: CacheTierCode,
): { clearedEntries: number; tiersCleared: string[] } {
  const tiersCleared = tier ? [tier] : ["L1", "L2", "L3"];
  return { clearedEntries: tier ? 12 : 48, tiersCleared };
}

export function buildSimulatedChunks(
  projectId: string,
  query: string,
): DocumentChunkResponse[] {
  const q = query.trim().toLowerCase();
  const base: DocumentChunkResponse[] = [
    {
      id: "chunk-1",
      projectId,
      fileId: "file-1",
      chunkIndex: 4,
      content:
        "Gross margin contracted 140 bps QoQ primarily due to elevated cloud egress charges (+1.8%) across multi-region inference workloads and temporary regional contractor spend (+2.9%).",
      tokenCount: 38,
      score: 0.94,
      metadata: { filename: "q4-consolidated-ledger.pdf" },
      createdAt: nowIso(60 * 28),
    },
    {
      id: "chunk-2",
      projectId,
      fileId: "file-2",
      chunkIndex: 2,
      content:
        "Auditor variance notes confirm enterprise annual renewals outperformed forecast by 0.9%, partially offsetting infrastructure overhead during peak Q4 ingestion.",
      tokenCount: 29,
      score: 0.87,
      metadata: { filename: "auditor-variance-notes.md" },
      createdAt: nowIso(60 * 16),
    },
    {
      id: "chunk-3",
      projectId,
      fileId: "file-1",
      chunkIndex: 11,
      content:
        "Recommended mitigation: enable semantic caching on repetitive document synthesis objectives to reduce external token spend by 40–60% in Q1.",
      tokenCount: 26,
      score: 0.79,
      metadata: { filename: "q4-consolidated-ledger.pdf" },
      createdAt: nowIso(60 * 28),
    },
  ];

  if (!q) return base;
  const matched = base.filter((c) => c.content.toLowerCase().includes(q));
  return matched.length > 0 ? matched : base.slice(0, 2);
}

export function buildSimulatedStreamEvents(taskId: string): TaskStreamEvent[] {
  const base = Date.now();
  const ts = (offsetMs: number) => new Date(base + offsetMs).toISOString();
  return [
    {
      taskId,
      eventType: "CONNECTED",
      agentName: null,
      stepIndex: null,
      cacheTier: null,
      latencyMs: null,
      message: "SSE stream established (offline preview).",
      metadata: { mode: "preview" },
      timestamp: ts(0),
    },
    {
      taskId,
      eventType: "NODE_STARTED",
      agentName: "Supervisor",
      stepIndex: 1,
      cacheTier: "NONE",
      latencyMs: null,
      message: "Decomposing objective and routing across specialized agents.",
      metadata: {},
      timestamp: ts(300),
    },
    {
      taskId,
      eventType: "NODE_COMPLETED",
      agentName: "Supervisor",
      stepIndex: 1,
      cacheTier: "L1_EXACT",
      latencyMs: 64,
      message: "Execution plan approved across 5 downstream nodes.",
      metadata: {},
      timestamp: ts(700),
    },
    {
      taskId,
      eventType: "NODE_STARTED",
      agentName: "Research",
      stepIndex: 2,
      cacheTier: "NONE",
      latencyMs: null,
      message: "Retrieving semantically relevant document chunks from pgvector.",
      metadata: { topK: 5 },
      timestamp: ts(1000),
    },
    {
      taskId,
      eventType: "CACHE_HIT",
      agentName: "Research",
      stepIndex: 2,
      cacheTier: "L2_SEMANTIC",
      latencyMs: 42,
      message: "Matched semantic embedding cluster from indexed project files.",
      metadata: { similarity: 0.94 },
      timestamp: ts(1350),
    },
    {
      taskId,
      eventType: "NODE_COMPLETED",
      agentName: "Research",
      stepIndex: 2,
      cacheTier: "L2_SEMANTIC",
      latencyMs: 310,
      message: "Assembled grounded context bundle with source citations.",
      metadata: {},
      timestamp: ts(1700),
    },
    {
      taskId,
      eventType: "NODE_STARTED",
      agentName: "Data Analysis",
      stepIndex: 3,
      cacheTier: "NONE",
      latencyMs: null,
      message: "Computing variance deltas and checking anomaly thresholds.",
      metadata: {},
      timestamp: ts(2000),
    },
    {
      taskId,
      eventType: "NODE_COMPLETED",
      agentName: "Data Analysis",
      stepIndex: 3,
      cacheTier: "NONE",
      latencyMs: 480,
      message: "Flagged 2 drivers exceeding 2.0% threshold.",
      metadata: {},
      timestamp: ts(2500),
    },
    {
      taskId,
      eventType: "NODE_STARTED",
      agentName: "Strategy",
      stepIndex: 4,
      cacheTier: "NONE",
      latencyMs: null,
      message: "Synthesizing prioritized recommendations and rollout actions.",
      metadata: {},
      timestamp: ts(2800),
    },
    {
      taskId,
      eventType: "NODE_COMPLETED",
      agentName: "Strategy",
      stepIndex: 4,
      cacheTier: "NONE",
      latencyMs: 390,
      message: "Drafted 3 actionable mitigation proposals.",
      metadata: {},
      timestamp: ts(3200),
    },
    {
      taskId,
      eventType: "CRITIC_FEEDBACK",
      agentName: "Critic",
      stepIndex: 5,
      cacheTier: "NONE",
      latencyMs: 265,
      message: "Verified citation integrity. Zero unsupported claims detected.",
      metadata: { verdict: "pass" },
      timestamp: ts(3550),
    },
    {
      taskId,
      eventType: "NODE_COMPLETED",
      agentName: "Critic",
      stepIndex: 5,
      cacheTier: "NONE",
      latencyMs: 265,
      message: "Quality gate passed.",
      metadata: {},
      timestamp: ts(3850),
    },
    {
      taskId,
      eventType: "NODE_STARTED",
      agentName: "Resolution",
      stepIndex: 6,
      cacheTier: "NONE",
      latencyMs: null,
      message: "Formatting final deliverable and persisting execution trace.",
      metadata: {},
      timestamp: ts(4150),
    },
    {
      taskId,
      eventType: "COMPLETED",
      agentName: "Resolution",
      stepIndex: 6,
      cacheTier: "L3_ARTIFACT",
      latencyMs: 148,
      message: "Execution complete. Output artifact persisted.",
      metadata: {},
      timestamp: ts(4500),
    },
  ];
}
