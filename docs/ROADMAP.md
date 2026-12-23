# AgentForge — Implementation Roadmap

## Phase 1: Foundation & Control Plane
- [ ] Monorepo structure (`backend-java/`, `ai-service-python/`, `frontend-next/`, `infra/`).
- [ ] Docker Compose with PostgreSQL (`pgvector`), Spring Boot, FastAPI, and Next.js.
- [ ] Spring Boot: JWT auth, project/task CRUD, file upload, SSE proxy.
- [ ] Next.js: Auth, project dashboard, task submission, and file upload UI.

## Phase 2: Multi-Agent Core (LangGraph) & Document Ingestion
- [ ] FastAPI: PDF, CSV, Excel, TXT parsing + `pgvector` indexing.
- [ ] LangGraph: Supervisor, Research, Data Analysis, Strategy, Critic, and Resolution agents.
- [ ] Real-time SSE streaming of agent transitions to Next.js.

## Phase 3: Intelligent Caching (Zero Redis)
- [ ] `CacheBackend` abstraction + L1 in-memory (RCache-ready).
- [ ] L2 `pgvector` semantic cache.
- [ ] L3 content-addressed tool/artifact cache.
- [ ] Cache hit/miss & cost-savings analytics in UI.

## Phase 4: Fine-Tuning & LLM Router
- [ ] Dataset export pipeline from `agent_executions`.
- [ ] QLoRA training scripts (Hugging Face + PEFT + TRL) for Cloud GPU.
- [ ] vLLM/TGI serving integration + `model_registry` routing for Critic/Validation agent.

## Phase 5: Kafka, Observability & Production Hardening
- [ ] Kafka for async document ingestion, fine-tuning jobs, and analytics events.
- [ ] OpenTelemetry tracing + Prometheus + Grafana dashboards.
- [ ] Security hardening, rate limiting, and end-to-end integration tests.
