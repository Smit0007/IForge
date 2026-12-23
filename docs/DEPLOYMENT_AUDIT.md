# AgentForge — Deployment & Security Audit

> **Date:** 2026-12-23  
> **Repository:** `D:\Project\IForge`  
> **Constraints:** Zero Redis (custom RCache / in-memory / PostgreSQL) · Zero Kubernetes · Docker Compose · Gemini as production LLM provider · vLLM optional

## 1. Current Architecture

| Service | Container | Port | Stack | Role |
|---|---|---|---|---|
| Frontend | `agentforge-frontend` | `3000` | Next.js 15 | Editorial UI, Auth + OTP, Projects, Models, Observability, `/finetuning` |
| Control Plane | `agentforge-backend` | `8080` | Spring Boot 3.4 / Java 21 | Auth (JWT + refresh rotation + Brevo SMTP OTP), REST APIs, SSE proxy, Flyway V1–V7, Kafka transactional outbox |
| AI Service | `agentforge-ai-service` | `127.0.0.1:8000` | FastAPI / Python 3.12 | MarkItDown ingestion, `gemini-embedding-001` (1536-dim), `pgvector` RAG, LangGraph multi-agent workflows, `LLMRouter`, DSFT |
| Database | `agentforge-postgres` | `5432` | PostgreSQL 16 + `pgvector` | Primary store, HNSW vector index, L2/L3 cache tables, transactional outbox |
| Event Bus | `agentforge-kafka` | `9092` | Apache Kafka 3.9 (KRaft) | Topics: `document.ingestion`, `finetuning.jobs`, `analytics.events` |
| Telemetry | `agentforge-otel-collector` | `4317/4318/8889` | OTel Collector Contrib | Trace/metric ingestion |
| Metrics & Alerts | `agentforge-prometheus` | `9090` | Prometheus | Scrapes Java, Python, OTel; loads `/etc/prometheus/alerts.yml` (incl. `agentforge.dsft`) |
| Dashboards | `agentforge-grafana` | `3001` | Grafana 13.4.1 | Provisioned dashboards & Prometheus datasource |

## 2. Deployment Blockers (for Public Internet Exposure)

1. **No TLS / Reverse Proxy active in Compose:** `infra/nginx/nginx.conf` exists, but public HTTPS termination (e.g., Let's Encrypt / Caddy / managed load balancer) and domain DNS must be provisioned on the target host.
2. **No Git repository initialized yet:** `git init`, secret-clean first commit, and GitHub remote push have not been executed.
3. **Large adapter binaries exceed GitHub 100 MB limit:** `adapter_export.zip` (104 MB) and `artifacts/adapters/software-engineering-v1/adapter_model.safetensors` (114.2 MB) are now excluded by `.gitignore` and must be published via GitHub Releases, Hugging Face Hub, or Git LFS.
4. **No `LICENSE` file yet:** Requires explicit author confirmation before publishing.
5. **No cloud host / deployment credentials configured in this session:** Cannot deploy live to the public internet without a target VPS/cloud account and domain.

## 3. Security Posture

- **Secrets:** `infra/.env` is excluded by `.gitignore`; `ProductionSecretsValidator` validates required production secrets.
- **Auth & OTP:** JWT access token TTL `1h`, refresh token TTL `7d` with family rotation/reuse detection, `HttpOnly; SameSite=Lax` cookies, Brevo SMTP 6-digit SHA-256 OTP (`60s` resend cooldown, `5` max attempts).
- **Internal Auth:** `X-Internal-Api-Key` enforced between Java and Python (`401 Unauthorized` verified live).
- **Rate Limiting & CSRF:** `RateLimitFilter` (`120 RPM`, `30` burst, trusted-proxy gated) + `OriginValidationFilter`.
- **Headers:** Next.js CSP, HSTS, `DENY`, `nosniff`, `Referrer-Policy`, `Permissions-Policy`.

## 4. Required Environment Variables

See `infra/.env.example` for the full list: `POSTGRES_*`, `JWT_SECRET`, `AI_SERVICE_INTERNAL_KEY`, `GEMINI_API_KEY`, `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `SMTP_FROM`, `CORS_ALLOWED_ORIGINS`, `NEXT_PUBLIC_API_URL`, `GRAFANA_ADMIN_*`.

## 5. Preserved Functionality

- Zero Redis, zero Kubernetes, PostgreSQL + `pgvector` HNSW, custom RCache, Kafka KRaft transactional outbox, MarkItDown document ingestion, Gemini LLM/embeddings, DSFT lifecycle, and `LLMRouter` provider fallback chain (`vLLM/TGI → OpenAI → Gemini → offline`).
