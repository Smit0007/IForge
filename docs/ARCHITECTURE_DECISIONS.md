# Architecture Decision Records (ADRs)

This document records the core architectural decisions behind AgentForge, their rationale, and their trade-offs.

---

## ADR-001: Zero Redis — RCache-Ready L1/L3 + PostgreSQL `pgvector` L2 Cache

- **Status:** Accepted
- **Context:** Multi-agent LLM workflows issue repeated exact prompts, semantically similar queries, and expensive document parsing/embedding operations. Adding Redis introduces another stateful service to deploy, secure, monitor, and back up.
- **Decision:** Keep a **zero-Redis** architecture:
  - **L1 Exact / Prompt Cache** behind a `CacheBackend` abstraction (RCache-ready), keyed by deterministic hashes of model, prompts, parameters, and tenant/project scope.
  - **L2 Semantic Cache** backed by PostgreSQL + `pgvector` cosine similarity search.
  - **L3 Tool & Artifact Cache** content-addressed by file bytes, operation, and parameters.
- **Consequences:**
  - *Positive:* Fewer moving parts and lower operational cost; cache data inherits PostgreSQL backup/restore, transactional consistency, and tenant isolation.
  - *Negative:* Slightly higher read latency for L2 vector lookups compared to an in-memory vector cache; future high-throughput deployments may still plug an external RCache backend into the `CacheBackend` interface without refactoring callers.

---

## ADR-002: Docker Compose + NGINX Reverse Proxy vs Kubernetes

- **Status:** Accepted
- **Context:** AgentForge targets fast, reproducible single-node and small-cluster production deployments with a lean engineering footprint (Next.js frontend, Spring Boot control plane, FastAPI AI service, PostgreSQL, Kafka, Prometheus/Grafana/OTel).
- **Decision:** Standardize on **Docker Compose** behind an **NGINX TLS reverse proxy** (`infra/docker-compose.yml` and `infra/nginx/nginx.conf`) rather than maintaining Kubernetes manifests and a control plane at this stage.
- **Consequences:**
  - *Positive:* Simple local-to-prod parity, explicit TLS/HSTS/CSP/rate-limit configuration, zero-buffering SSE tuning in one file, and straightforward backup/restore scripts.
  - *Negative:* No built-in multi-node autoscaling or automated pod rescheduling. Migration path to Kubernetes remains clean because all services are stateless containers (except PostgreSQL and Kafka) configured via environment variables with health endpoints and Prometheus metrics.

---

## ADR-003: Transactional Outbox vs Direct Kafka Publishing

- **Status:** Accepted
- **Context:** Control-plane mutations (document uploads, fine-tuning jobs, analytics events) must update PostgreSQL and notify downstream consumers via Kafka. Dual-writing directly to PostgreSQL and Kafka risks silent inconsistencies if one write succeeds and the other fails.
- **Decision:** Use the **Transactional Outbox** pattern: persist event records in PostgreSQL inside the same database transaction as the domain mutation, then relay them asynchronously to Kafka.
- **Consequences:**
  - *Positive:* Guarantees atomicity between database state and emitted events; provides natural resilience when Kafka is temporarily unavailable (events queue in Postgres and drain on recovery).
  - *Negative:* Adds modest database write overhead and requires a relay loop plus idempotent consumers to handle at-least-once delivery.

---

## ADR-004: `HttpOnly` Cookies + Origin CSRF Guard vs `localStorage` Tokens

- **Status:** Accepted
- **Context:** Storing JWT access/refresh tokens in browser `localStorage` exposes credentials to any XSS payload. Conversely, browser cookies automatically attach to cross-site requests unless protected against CSRF.
- **Decision:** Store authentication tokens in **`HttpOnly` cookies** (never `localStorage`) paired with an **Origin CSRF guard** on state-changing requests, token rotation, `jti`-based revocation, and strict CORS allowlists.
- **Consequences:**
  - *Positive:* Protects session tokens from JavaScript exfiltration (XSS); enforces explicit cross-origin boundaries for mutating endpoints.
  - *Negative:* Requires `CORS_ALLOWED_ORIGINS` and cookie flags (`SameSite`, `Secure` in HTTPS environments) to be configured accurately across frontend and backend origins.
