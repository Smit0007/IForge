# AgentForge — API Specification (Draft)

## 1. Control Plane (Spring Boot — `/api/v1`)

### Auth
- `POST /api/v1/auth/register` — Register user
- `POST /api/v1/auth/login` — Authenticate and return JWT

### Projects & Documents
- `GET /api/v1/projects` — List user projects
- `POST /api/v1/projects` — Create project
- `POST /api/v1/projects/{projectId}/documents` — Upload supporting file (PDF, CSV, XLSX, TXT)
- `GET /api/v1/projects/{projectId}/documents` — List uploaded documents & ingestion status

### Tasks & Live Execution
- `POST /api/v1/projects/{projectId}/tasks` — Submit objective for multi-agent execution
- `GET /api/v1/tasks/{taskId}` — Get task status, intermediate findings, and final result
- `GET /api/v1/tasks/{taskId}/stream` — **SSE** stream of live agent events (`node_started`, `tool_called`, `cache_hit`, `critic_feedback`, `completed`)
- `GET /api/v1/tasks/{taskId}/analytics` — Token usage, latency, and cache hit breakdown

---

## 2. AI Execution Plane (FastAPI — `/internal/v1`)

- `POST /internal/v1/ingest` — Parse, chunk, embed, and index a document into `pgvector`
- `POST /internal/v1/execute` — Run LangGraph multi-agent workflow (returns SSE stream)
- `GET /internal/v1/cache/stats` — Inspect L1/L2/L3 cache hit rates
- `POST /internal/v1/models/register` — Register a fine-tuned model endpoint in `model_registry`
