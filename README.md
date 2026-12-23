# IForge

**IForge** (AgentForge) is a multi-agent RAG, research, and Domain-Specific Fine-Tuning (DSFT) platform built with **Next.js 15**, **Spring Boot 3.4 (Java 21)**, **FastAPI (Python 3.12)**, **PostgreSQL 16 + `pgvector`**, and **Apache Kafka (KRaft)**.

- **Zero Redis** (in-memory / PostgreSQL-backed caching)
- **Zero Kubernetes** (Docker Compose deployment)
- **Production LLM & Embeddings:** Google Gemini (`gemini-flash-lite-latest`, `gemini-embedding-001` at `1536` dims)
- **Optional Open-Source Serving:** vLLM (`--enable-lora`) with automatic fallback to OpenAI / Gemini / offline

## Highlights & Verified Benchmarks

- **Stack:** Next.js 15, Spring Boot 3.4 (Java 21), FastAPI (Python 3.12), PostgreSQL 16 (`pgvector`), Apache Kafka (KRaft), OpenTelemetry, Prometheus, Grafana, Docker Compose (zero Redis, zero Kubernetes).
- **RAG & Retrieval:** `1536`-dim `gemini-embedding-001` vectors with `pgvector` HNSW cosine search (`0.8135` relevant vs `0.4748` distractor vs `0.4067` unrelated — **+0.34 margin**; `~716 ms/call` embedding latency).
- **DSFT (Google Colab T4):** End-to-end LoRA/QLoRA pipeline (`4-bit NF4`, `r=16`, `alpha=32`) on `Qwen/Qwen2.5-3B-Instruct` (`aa8e72537993ba99e69dfaafa59ed015b17504d1`), `3/3` epochs in **`14 s`** on T4, `119.8 MB` SHA-256 verified adapter, 10-dimension promotion gate, and domain-aware `LLMRouter` with vLLM/OpenAI/Gemini fallback.
- **Reliability & Disaster Recovery:** Verified `pg_dump`/`pg_restore` drill with SHA-256 check in **`1.21 s` total RTO** (`0.24 s` backup, `0.97 s` restore; `18/18` tables & HNSW index intact); `FOR UPDATE SKIP LOCKED` Kafka transactional outbox with DLQ.
- **Testing & Observability:** **`100` automated tests passing** (`40` Java incl. Testcontainers PG 16 + Kafka 3.8, `60` Python incl. FastAPI/DSFT/vLLM), Prometheus alert rules (`agentforge.dsft`), Grafana dashboards, and Next.js `96.1 req/s` (`p50 = 27.5 ms`).

## Screenshots

### Workspace & Auth
![IForge Dashboard](docs/screenshots/dashboard.png)

### Model Registry
![IForge Model Registry](docs/screenshots/models.png)

### Observability
![IForge Observability](docs/screenshots/observability.png)

## Architecture

```mermaid
flowchart LR
  User --> FE[Next.js 15 Frontend :3000]
  FE --> BE[Spring Boot 3.4 Control Plane :8080]
  BE --> PG[(PostgreSQL 16 + pgvector :5432)]
  BE --> K[Apache Kafka KRaft :9092]
  BE --> AI[FastAPI AI Service :8000]
  AI --> PG
  AI --> K
  AI --> G[Gemini API]
  AI -. optional .-> V[vLLM + LoRA]
  BE --> OTEL[OTel Collector]
  AI --> OTEL
  OTEL --> PROM[Prometheus :9090]
  PROM --> GRAF[Grafana :3001]
```

## Key Features

- **Document Ingestion & RAG:** Microsoft MarkItDown parsing (`PDF`, `DOCX`, `PPTX`, `XLSX`), chunking, `1536`-dim Gemini embeddings, `pgvector` HNSW cosine search.
- **Multi-Agent Workflows:** LangGraph orchestration with SSE streaming, prompt-injection defense, circuit breakers, and PII redaction.
- **Auth & Email OTP:** JWT (`1h` access / `7d` refresh with rotation), `HttpOnly; SameSite=Lax` cookies, Brevo SMTP 6-digit SHA-256 OTP signup verification, CSRF origin check, rate limiting (`120 RPM`).
- **Domain-Specific Fine-Tuning (DSFT):** Flyway `V7` schema (`ft_*` tables), dataset validation/dedup/split isolation, Google Colab T4 4-bit NF4 QLoRA notebook, 10-dimension evaluation & promotion gate, domain-aware `LLMRouter`, and `/finetuning` dashboard.
- **Observability:** OpenTelemetry Collector, Prometheus (with loaded `agentforge.dsft` alert rules), and Grafana dashboards.

## Quick Start (Docker Compose)

1. Copy the example environment file and fill in your secrets:
   ```bash
   cp infra/.env.example infra/.env
   ```
2. Start the full stack:
   ```bash
   docker compose --env-file infra/.env -f infra/docker-compose.yml up -d --build
   ```
3. Open:
   - Frontend: `http://localhost:3000`
   - Backend health: `http://localhost:8080/actuator/health`
   - Fine-Tuning UI: `http://localhost:3000/finetuning`
   - Prometheus: `http://localhost:9090`
   - Grafana: `http://localhost:3001`

## Verified Fine-Tuned Adapter (`software-engineering-v1`)

Trained on **Google Colab T4 (16 GB VRAM)** using [agentforge_colab_t4_sft.ipynb](ai-service-python/notebooks/agentforge_colab_t4_sft.ipynb):

- **Base model:** `Qwen/Qwen2.5-3B-Instruct`
- **Pinned revision:** `aa8e72537993ba99e69dfaafa59ed015b17504d1`
- **Method:** 4-bit NF4 QLoRA (`r=16`, `lora_alpha=32`, `lora_dropout=0.05`, `chat_template_applied=true`)
- **Archive SHA-256:** `63ccbc44c5d50a6b42099b3ec041981cc19ac22d94fb0a97d5baeedfb464d0e8`

*(The `114.2 MB` safetensors weights exceed GitHub's 100 MB ordinary Git limit and are excluded by `.gitignore`. Host the archive on GitHub Releases, Hugging Face Hub, or Git LFS.)*

## Documentation

- [docs/DEPLOYMENT_AUDIT.md](docs/DEPLOYMENT_AUDIT.md)
- [docs/DSFT_ARCHITECTURE.md](docs/DSFT_ARCHITECTURE.md)
- [docs/ARCHITECTURE_DECISIONS.md](docs/ARCHITECTURE_DECISIONS.md)
- [docs/RUNBOOK.md](docs/RUNBOOK.md)
- [docs/PRODUCTION_ACCEPTANCE_REPORT.md](docs/PRODUCTION_ACCEPTANCE_REPORT.md)
- [CONTRIBUTING.md](CONTRIBUTING.md)
- [SECURITY.md](SECURITY.md)

## License

Licensed under the [MIT License](LICENSE).
