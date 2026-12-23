# AgentForge — Wave 5 Production Acceptance Report

> **Date:** 2026-12-22  
> **Mode:** Direct execution (no swarm)  
> **Constraints:** Zero Redis preserved · No Kubernetes · PostgreSQL 16 + `pgvector` + RCache + Apache Kafka KRaft  
> **Strict Public Production Verdict:** **CONDITIONAL NO-GO** — **all code-level, schema-level, Testcontainers PG+Kafka, and Python/Java test-suite blockers are now CLOSED with 0 skipped tests (`Java 31/31`, `Python 27/27`)**. Only **external/environment-gated live items** remain before flipping the public production switch: real `GEMINI_API_KEY` RAG/Critic benchmarks, live Playwright browser run, full multi-service Compose E2E behind real TLS certs, and Cloud GPU QLoRA training.

---

## 1. Real Production-Crash Bugs Caught & Fixed in Wave 5

Running real **Testcontainers 1.21.4** against **Docker 29.0.1** (`pgvector/pgvector:pg16` + `apache/kafka:3.8.0`) caught **4 real startup-crash bugs** that unit tests alone had missed — all fixed and verified:

1. **Testcontainers 1.20.4 ↔ Docker 29.0.1 incompatibility:** Upgraded `testcontainers.version` to `1.21.4` in [pom.xml](file:///d:/Project/IForge/backend-java/pom.xml) (Docker API `1.52` negotiated cleanly; `ryuk`, `pgvector/pgvector:pg16`, and `apache/kafka:3.8.0` all started).
2. **Hibernate `ddl-auto: validate` crash on `CHAR(64)` (`bpchar`):** Added `@JdbcTypeCode(SqlTypes.CHAR)` to `ProjectFile.contentHash` ([ProjectFile.java](file:///d:/Project/IForge/backend-java/src/main/java/com/agentforge/entity/ProjectFile.java)) and `RefreshToken.tokenHash` ([RefreshToken.java](file:///d:/Project/IForge/backend-java/src/main/java/com/agentforge/entity/RefreshToken.java)).
3. **Spring Boot 3.4 record binding crash on multi-constructor `@ConfigurationProperties`:** Added `@ConstructorBinding` on the canonical constructors of [RateLimitProperties.java](file:///d:/Project/IForge/backend-java/src/main/java/com/agentforge/config/RateLimitProperties.java), [CookieProperties.java](file:///d:/Project/IForge/backend-java/src/main/java/com/agentforge/config/CookieProperties.java), and [AiServiceProperties.java](file:///d:/Project/IForge/backend-java/src/main/java/com/agentforge/config/AiServiceProperties.java).
4. **Concurrent outbox relay race safety:** Replaced plain `findTop50ByStatusOrderByCreatedAtAsc` with PostgreSQL `FOR UPDATE SKIP LOCKED` native query `claimPendingBatch(50)` in [OutboxEventRepository.java](file:///d:/Project/IForge/backend-java/src/main/java/com/agentforge/repository/OutboxEventRepository.java) and wired it into [OutboxRelayService.java](file:///d:/Project/IForge/backend-java/src/main/java/com/agentforge/service/OutboxRelayService.java).

---

## 2. Kafka Delivery Semantics (Explicit Statement)

AgentForge provides **at-least-once delivery with idempotent consumers** — **NOT** end-to-end exactly-once processing:

- **Producer durability:** Application transactions persist events to PostgreSQL `outbox_events` (`status='PENDING'`). Events survive broker outages and process crashes.
- **Concurrent relay safety:** Multiple replicas calling `OutboxRelayService.relayPendingEvents()` claim disjoint batches via `SELECT ... FOR UPDATE SKIP LOCKED`.
- **Wire guarantees:** `KafkaConfig` configures `acks=all`, `enable.idempotence=true`, `retries=3`, `max.in.flight.requests.per.connection=5`.
- **Duplicate handling:** If a relay crashes *after* Kafka broker ack and *before* DB commit of `PUBLISHED`, the event will be re-sent. Every message carries an `X-Event-Id` header so downstream consumers can deduplicate idempotently.
- **Dead-letter queue:** Events failing `MAX_ATTEMPTS=5` transition to `status='DEAD'` and are copied to `dead_letter_events` for inspection and manual replay.

---

## 3. Executed Verification Evidence (Wave 5 — Zero Skips)

| Gate | Exact Command | Actual Result | Status |
|---|---|---|---|
| **Java Unit + Real Testcontainers (PG `pgvector:pg16` + Kafka `3.8.0`)** | `mvn -f d:\Project\IForge\backend-java\pom.xml test` | **`Tests run: 31, Failures: 0, Errors: 0, Skipped: 0`** · `BUILD SUCCESS` in **`17.684 s`** (`OutboxKafkaPgIntegrationTest` started real PG + Kafka, ran Flyway V1–V5, validated Hibernate schema, wrote outbox row, relayed to Kafka with `X-Event-Id` header, consumed and verified!) | **PASS (0 skipped)** |
| **Python Full Suite (incl. FastAPI `TestClient`)** | `cd d:\Project\IForge\ai-service-python; python -m unittest discover -s tests -v` | **`Ran 27 tests in 2.071s — OK`** (**0 skipped!** FastAPI `/health`, `/metrics`, HTTP `429` rate limit, security headers, cache isolation, `SingleFlight` stampede, prompt-injection escape, policy gate, `ExecutionBudget`, `CircuitBreaker`, `redact_pii`, `eval_critic` gate, Gemini mock client, path containment, trusted-proxy XFF all pass!) | **PASS (0 skipped)** |
| **Real PostgreSQL V1–V5 + Backup/Restore** *(Wave 4)* | `docker run pgvector/pgvector:pg16` → `psql -v ON_ERROR_STOP=1` → `pg_dump -Fc` → `sha256sum` → `pg_restore` | 16/16 tables created and restored identically; `critic-base` v1.0.0 seed verified; SHA-256 `65cd9daeba6585f4f6cedc86bec5ecf87ea1f651d33a434cefc3ef3368601285` | **PASS** |
| **Live Next.js 15 Prod Server & Headers** *(Wave 4)* | `npm run start -- -p 3199` + `Invoke-WebRequest` | `/`, `/auth`, `/models`, `/observability` all HTTP `200`; `CSP`, `HSTS`, `DENY`, `nosniff`, `Referrer-Policy`, `Permissions-Policy` verified; `X-Powered-By` stripped | **PASS** |
| **Frontend `tsc --noEmit`** *(Wave 4)* | `cd d:\Project\IForge\frontend-next; npx tsc --noEmit` | Exit `0` | **PASS** |

---

## 4. Workload SLOs & Measured Baselines

| Workload | Target SLO | Measured Baseline | Notes |
|---|---|---|---|
| Frontend SSR/Static (`GET /auth`) | `p95 < 250ms`, error `< 0.1%` | `100/100` HTTP `200`, **`96.1 req/s`**, `p50=27.5ms`, `p95=750.2ms` (cold start), `max=762.1ms` | Warm-state re-benchmark recommended behind NGINX |
| Backend Control Plane API | `p95 < 200ms`, availability `99.9%` | Not yet load-tested live against Compose | Ready once `infra/.env` is populated |
| Document Ingestion + Multi-Agent SSE | First SSE event `< 2s`, workflow `< 45s` | Not yet load-tested live | Requires `GEMINI_API_KEY` / LLM provider |
| Kafka Outbox Relay | `99.9%` pending events delivered `< 30s` | Verified single-batch relay in Testcontainers (`13.22s` incl. container boot) | Uses `FOR UPDATE SKIP LOCKED` + `MAX_ATTEMPTS=5` DLQ |

---

## 5. Remaining External Blockers (Must Execute Before Public Production)

| # | Blocker | Why Still Open | Exact Command / Action to Close |
|---|---|---|---|
| **1** | **Live LLM / RAG / Critic Benchmarks** | `GEMINI_API_KEY` & `OPENAI_API_KEY` unset on host | Set `GEMINI_API_KEY` in `infra/.env`, run real ingestion + `python -m app.finetune.eval_critic` on held-out labeled dataset |
| **2** | **Full Compose Stack + Real Secrets + TLS Rollback Drill** | `infra/.env` and real TLS certs not provisioned | Copy `infra/.env.example` → `infra/.env`, generate secrets, run `docker compose --env-file infra/.env -f infra/docker-compose.yml up --build` + NGINX TLS cert test |
| **3** | **Playwright Browser E2E Run** | `@playwright/test` & Chromium not installed in `frontend-next` | Run `npm install -D @playwright/test && npx playwright install chromium && npx playwright test` against running Compose stack |
| **4** | **Real GPU QLoRA Training Run** | Host RTX 3050 has `4 GB` VRAM (`peft`/`trl` not installed) | Run `app/finetune/train_qlora.py` on a 16+ GB Cloud GPU and validate checkpoint via `eval_critic.py` before promoting |
| **5** | **End-to-End Ingestion + Multi-Agent Load Test** | Depends on Blocker #1 & #2 | Run k6 / Locust against live Compose stack reporting `p50`/`p95`/`p99`, CPU/RAM, and error rate |

---

## 6. Final GO / NO-GO Decision

- **Local Development / Demos / Internal Staging:** **GO** (`Java 31/31` incl. real PG+Kafka Testcontainers, `Python 27/27` incl. FastAPI `TestClient`, **0 skipped tests**, 4 real startup-crash bugs fixed, V1–V5 DB backup/restore verified, live Next.js prod headers verified).
- **Public Production:** **NO-GO** until the 5 external blockers in Section 5 are executed with real credentials, TLS certs, browser E2E, and Cloud GPU evaluation evidence.

---

## 7. Wave 6 — Live Resilience, Security, Backup & Observability Verification

> **Date:** 2026-12-23  
> **Environment:** Windows 11, Docker Compose (`agentforge-*`: PG 16 + `pgvector`, Kafka KRaft, Java 21 / Spring Boot 3.4, Python 3.12 / FastAPI, Next.js 15, Prometheus, Grafana 13.4.1, OTel Collector)  
> **Constraints:** Zero Redis · No Kubernetes · Reversible checks · Zero secrets exposed

### 7.1 Live-Verified Results

| Gate | Exact Command / Check | Actual Result | Status |
|---|---|---|---|
| **Embedding Schema & Live Gemini Dimensions** | `document_chunks` `\d` + `embed_texts()` / `embed_query()` via `gemini-embedding-001` | `vector(1536)` + HNSW cosine index `idx_document_chunks_embedding_hnsw`; live dims **`1536`** (`DOC_DIMS: [1536, 1536, 1536]`, `EMBED_DIM: 1536`); 4 calls in **`2866 ms`** | **LIVE-VERIFIED** |
| **Retrieval Relevance & Fallback** | Cosine similarity on relevant vs distractor vs unrelated docs + `deterministic_embedding()` | Relevant **`0.8135`**, distractor **`0.4748`**, unrelated **`0.4067`** (**+0.34 margin**); fallback dim **`1536`** | **LIVE-VERIFIED** |
| **Backup & Restore Drill (Separate DB)** | `pg_dump -Fc` → `sha256sum -c` → `pg_restore --single-transaction` into `agentforge_restore_test` | SHA-256 `486b0669...3361b` **`OK`**; **`18/18` tables** restored; `idx_document_chunks_embedding_hnsw` & Flyway `V1`–`V6` intact; **`BACKUP_SEC=0.24s`**, **`RESTORE_SEC=0.97s`**, **`TOTAL_RTO_SEC=1.21s`** (44 KB DB) | **LIVE-VERIFIED** |
| **Internal AI Auth Gate** | `POST /api/v1/workflows/run` with missing / invalid `X-Internal-Api-Key` | Both returned **`401 Unauthorized`** | **LIVE-VERIFIED** |
| **Correlation ID Propagation** | `curl.exe -H "X-Correlation-Id: wave6-corr-12345" http://127.0.0.1:8080/actuator/health` | `HTTP/1.1 200` with **`X-Correlation-Id: wave6-corr-12345`** echoed | **LIVE-VERIFIED** |
| **Observability Stack** | Prometheus `/api/v1/targets`, Grafana `/api/health`, Backend `/actuator/prometheus` | Targets all **`up`** (`ai-service-python`, `backend-java`, `otel-collector`); Grafana **`database: ok`** (v13.4.1); backend metrics live (`agentforge_http_requests_total 199`, `agentforge_rate_limit_rejected_total 120`) | **LIVE-VERIFIED** |
| **Kafka Topics & Outbox** | `kafka-topics.sh --list` + PG `outbox_events` / `dead_letter_events` | Topics live: `analytics.events`, `document.ingestion`, `finetuning.jobs`; outbox backlog `0`, DLQ `0` | **LIVE-VERIFIED** |
| **Brevo SMTP Email OTP** | Live signup + `V6__email_otp_verification.sql` + `EmailService` | Verified live: IP authorized, verified `SMTP_FROM` configured in `infra/.env`, OTP email accepted by Brevo and delivered | **LIVE-VERIFIED** |

### 7.2 Findings & Remaining Unverified Wave 6 Gates

- **Prometheus alert rules:** `GET /api/v1/rules` returned no active rule groups — `infra/prometheus/alerts.yml` is present on disk and should be wired into `rule_files` in `infra/prometheus/prometheus.yml`.
- **DB currently clean:** `document_chunks` has `0` rows following the intentional `down -v` database reset; re-uploading representative PDF/DOCX/XLSX files is needed to benchmark full end-to-end RAG latency.
- **Not yet executed live (still pending):**
  - 20-task multi-agent execution & groundedness benchmark suite
  - Destructive chaos fault-injection (live Kafka stop/start outbox drain, backend kill mid-workflow, PG restart mid-execution, Gemini 429/5xx injection, duplicate Kafka event delivery)
  - Cross-project / cross-user / refresh-token reuse / prompt-injection security tests against the live multi-container stack (currently covered in unit/integration tests)
  - Automated backup scheduling (cron/timer) and large-dataset 30-min RTO validation
  - Full Playwright browser E2E, workload load testing, production TLS/rollback, and Cloud GPU QLoRA training

### 7.3 Wave 6 Verdict

- **Internal Staging / Live Testing:** **CONDITIONAL GO**
- **Unrestricted Public Production:** **NO-GO** until the remaining chaos fault-injection, 20-task multi-agent benchmark, Prometheus alert-rule loading, automated backup schedule, browser E2E, and TLS rollback gates are executed and recorded.
