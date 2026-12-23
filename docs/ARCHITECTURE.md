# AgentForge — System Architecture

## 1. Overview
AgentForge is a Multi-Agent AI Workforce Platform combining:
1. **Multi-Agent Systems** — Specialized AI agents collaborating via a stateful orchestration graph.
2. **Fine-Tuning** — Task-specific open-weights models (QLoRA via PEFT + TRL) for specialized roles.
3. **Intelligent Caching** — Multi-tier caching (Exact/RCache-ready, Semantic via `pgvector`, and Artifact hash) with **zero Redis**.

---

## 2. Dual-Plane Architecture

```
Next.js + TypeScript UI
        │ HTTPS / SSE
        ▼
Control Plane (Java 21 + Spring Boot 3)
  - Auth (JWT / RBAC)
  - Project, Task & File Metadata API
  - SSE Stream Proxy
  - PostgreSQL (Users, Projects, Tasks, Audit)
        │ REST / SSE (Phase 1)  |  Kafka (Phase 2+)
        ▼
AI Execution Plane (Python 3.11+ + FastAPI)
  - LangGraph Multi-Agent Orchestrator
  - Document Ingestion (PDF, CSV, Excel, TXT -> pgvector)
  - Intelligent Cache (L1 Exact, L2 Semantic, L3 Artifact)
  - Pluggable LLM Router (External APIs + Fine-Tuned Endpoints)
        │
        ▼
Cloud GPU (RunPod / Colab / AWS)
  - QLoRA Fine-Tuning (Hugging Face + PEFT + TRL)
  - Model Serving (vLLM / TGI)
```

---

## 3. Multi-Agent Orchestration (LangGraph)

Execution is modeled as a stateful directed graph sharing an `AgentState`:
- **Supervisor / Orchestrator**: Decomposes the user objective + file metadata into subtasks and routes dynamically.
- **Research / RAG Agent**: Queries `pgvector` over uploaded documents and returns cited findings.
- **Data Analysis Agent**: Analyzes structured datasets (CSV, Excel) via sandboxed Python/Pandas.
- **Strategy / Synthesis Agent**: Combines research and data insights into a cohesive draft.
- **Critic / Validation Agent** *(Fine-tuning target)*: Evaluates outputs against the objective, checks for hallucinations/gaps, and either approves or routes back for revision.
- **Resolution Agent**: Produces the final consolidated deliverable.

---

## 4. Intelligent Caching (No Redis)

All caching sits behind a `CacheBackend` interface so **RCache** can be plugged in seamlessly:
- **L1 Exact / Prompt Cache (`RCache`-ready)**: `sha256(model_id + system_prompt + user_prompt + temperature)`.
- **L2 Semantic Cache (`pgvector`)**: Cosine similarity search on prompt embeddings (`>= 0.95` threshold).
- **L3 Tool & Artifact Cache**: Content-addressed (`sha256(file_bytes + operation + params)`) for parsing, embeddings, and CSV aggregations.

---

## 5. Database Schema (PostgreSQL + `pgvector`)

- `users`: `id, email, password_hash, role, created_at`
- `projects`: `id, user_id, name, description, created_at`
- `documents`: `id, project_id, filename, content_hash, mime_type, status, created_at`
- `document_chunks`: `id, document_id, content, embedding vector(1536), metadata jsonb`
- `tasks`: `id, project_id, objective, status, final_result, total_tokens, cache_hits, created_at`
- `agent_executions`: `id, task_id, agent_name, step_index, input_summary, output_summary, model_used, cache_tier, latency_ms, status`
- `semantic_cache`: `id, prompt_hash, prompt_embedding vector(1536), response, model_id, hit_count, created_at`
- `model_registry`: `id, name, provider, endpoint_url, role_affinity, is_active`
