# AgentForge Operations Runbook

This runbook covers SLO targets, production startup, alerting, incident response playbooks, secret rotation, and database backup/restore procedures for AgentForge.

---

## 1. Service Level Objectives (SLOs)

| Metric | Target | Measurement |
| --- | --- | --- |
| Control Plane Availability (`backend-java`) | `>= 99.9%` monthly | `up{job="backend-java"} == 1` |
| AI Service Availability (`ai-service-python`) | `>= 99.5%` monthly | `up{job="ai-service-python"} == 1` |
| HTTP 5xx Error Rate | `< 1%` (alert at `> 5%` for 3m) | `http_server_requests_seconds_count{status=~"5.."}` / total |
| API p95 Latency (non-SSE) | `< 1.0s` (alert at `> 2.0s` for 5m) | `histogram_quantile(0.95, ...)` on `backend-java` |
| Rate-Limit Rejections (`429`) | `< 2%` of traffic | `http_server_requests_seconds_count{status="429"}` / total |
| Recovery Point Objective (RPO) | `<= 24 hours` | Daily `backup-db.sh` cron (`RETENTION_DAYS=14`) |
| Recovery Time Objective (RTO) | `<= 30 minutes` | Verified restore via `restore-db.sh` |

---

## 2. Production Startup

1. **Create `infra/.env` from the template:**
   ```bash
   cp infra/.env.example infra/.env
   ```
2. **Generate and set strong, unique secrets in `infra/.env`:**
   - `POSTGRES_PASSWORD`: strong random database password
   - `JWT_SECRET`: at least 32 random bytes (e.g., `openssl rand -hex 32`)
   - `AI_SERVICE_INTERNAL_KEY`: shared secret for `backend-java` <-> `ai-service-python` calls (e.g., `openssl rand -hex 32`)
   - `GEMINI_API_KEY`: Gemini API key for live LLM generation (and/or `OPENAI_API_KEY`)
   - `GRAFANA_ADMIN_PASSWORD`: strong admin password (`GF_AUTH_ANONYMOUS_ENABLED=false`)
   - `NEXT_PUBLIC_API_URL` & `CORS_ALLOWED_ORIGINS`: set to your HTTPS origin (e.g., `https://app.example.com`)
3. **Provision TLS certificates** (when fronting with `infra/nginx/nginx.conf`):
   - Mount `fullchain.pem` and `privkey.pem` at `/etc/nginx/certs/`.
4. **Start the stack:**
   ```bash
   docker compose --env-file infra/.env -f infra/docker-compose.yml up -d --build
   ```
5. **Verify health endpoints:**
   ```bash
   curl -f http://localhost:8080/actuator/health
   curl -f http://127.0.0.1:8000/health
   docker compose -f infra/docker-compose.yml ps
   ```

---

## 3. Alert Reference (`infra/prometheus/alerts.yml`)

| Alert | Severity | Condition | Playbook |
| --- | --- | --- | --- |
| `ServiceDown` | critical | `up{job="backend-java"} == 0` for 1m | [Service Outages](#service-outages) |
| `AiServiceDown` | critical | `up{job="ai-service-python"} == 0` for 1m | [AI Provider or Service Outage](#ai-provider-or-service-outage) |
| `HighHttpErrorRate` | critical | 5xx ratio `> 5%` for 3m | [High Error Rate](#high-error-rate) |
| `HighP95Latency` | warning | p95 HTTP latency `> 2s` for 5m | [High Latency](#high-latency) |
| `RateLimitSpike` | warning | HTTP 429 rate `> 5 req/s` for 2m | [Rate-Limit Spikes](#rate-limit-spikes) |
| `HighRateLimitRejections` | warning | HTTP 429 ratio `> 10%` for 3m | [Rate-Limit Spikes](#rate-limit-spikes) |

Reload Prometheus rules after editing `infra/prometheus/alerts.yml`:
```bash
curl -X POST http://localhost:9090/-/reload
```

---

## 4. Incident Playbooks

### Service Outages
1. Check container status and recent logs:
   ```bash
   docker compose -f infra/docker-compose.yml ps
   docker compose -f infra/docker-compose.yml logs --tail=200 backend-java
   ```
2. Verify upstream dependencies (`postgres`, `kafka`) are healthy.
3. Restart if wedged:
   ```bash
   docker compose -f infra/docker-compose.yml restart backend-java
   ```
4. Confirm `GET /actuator/health` returns `UP` and alert clears.

### Database (PostgreSQL / `pgvector`) Down
1. Inspect container health and logs:
   ```bash
   docker compose -f infra/docker-compose.yml logs --tail=200 postgres
   ```
2. Check disk space on the host volume (`pgdata`) with `df -h`.
3. Restart PostgreSQL:
   ```bash
   docker compose -f infra/docker-compose.yml restart postgres
   ```
4. Verify connectivity:
   ```bash
   docker exec agentforge-postgres pg_isready -U agentforge -d agentforge
   ```
5. If data corruption is suspected, follow [Backup and Restore](#backup-and-restore).

### Kafka Down
1. Check broker logs and health:
   ```bash
   docker compose -f infra/docker-compose.yml logs --tail=200 kafka
   ```
2. Restart Kafka and re-run topic initialization if needed:
   ```bash
   docker compose -f infra/docker-compose.yml restart kafka
   docker compose -f infra/docker-compose.yml up kafka-init
   ```
3. Verify required topics exist (`document.ingestion`, `finetuning.jobs`, `analytics.events`):
   ```bash
   docker exec agentforge-kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --list
   ```
4. Because `backend-java` uses the transactional outbox pattern, pending events remain persisted in PostgreSQL and will drain once Kafka recovers.

### AI Provider or Service Outage
1. Check `ai-service-python` status and logs:
   ```bash
   docker compose -f infra/docker-compose.yml logs --tail=200 ai-service-python
   curl -f http://127.0.0.1:8000/health
   ```
2. Check for upstream LLM provider errors (HTTP 429 quota, 5xx outage, invalid `GEMINI_API_KEY` / `OPENAI_API_KEY`).
3. Verify `AI_SERVICE_INTERNAL_KEY` matches in both `backend-java` and `ai-service-python`.
4. Confirm whether the secondary provider key is configured if the primary provider is experiencing an outage.
5. Restart `ai-service-python` after updating environment variables:
   ```bash
   docker compose --env-file infra/.env -f infra/docker-compose.yml up -d ai-service-python
   ```

### SSE Stream Failures
1. Trace requests end-to-end using the `X-Correlation-Id` header across NGINX access logs, `backend-java`, and `ai-service-python`.
2. Confirm NGINX proxy settings in `infra/nginx/nginx.conf` have:
   - `proxy_buffering off;`
   - `proxy_cache off;`
   - `proxy_read_timeout 360s;`
   - `chunked_transfer_encoding on;`
3. Test streaming directly against `backend-java` (bypassing NGINX) to isolate gateway vs application issues.
4. Check for `ERROR` or `STREAM_UPSTREAM_FAILED` events emitted to the UI; verify `ai-service-python` is reachable at `AI_SERVICE_URL`.

### High Error Rate
1. Check Grafana (`AgentForge Overview`) and Prometheus for affected endpoints and status codes.
2. Correlate `X-Correlation-Id` from failing requests in `backend-java` logs.
3. Check whether errors spiked right after a deploy; if so, roll back to the previous image tag.

### High Latency
1. Inspect `backend-java` p95 latency and `ai-service-python` `agentforge_request_latency_p95_ms`.
2. Check PostgreSQL slow queries and connection saturation.
3. Verify cache hit rates (`agentforge_cache_hits_total`) in Grafana.

### Rate-Limit Spikes
1. Identify offending client IPs or paths in NGINX access logs (`/var/log/nginx/access.log`).
2. Confirm whether traffic is legitimate burst demand or abuse.
3. Adjust `limit_req_zone` rates/bursts in `infra/nginx/nginx.conf` only after confirming capacity, or block abusive IPs at the upstream firewall/CDN.

---

## 5. Secret Rotation

1. **`JWT_SECRET`:**
   - Generate a new value (`openssl rand -hex 32`), update `infra/.env`, and restart `backend-java`.
   - Active tokens signed with the previous secret will fail validation and users will need to re-authenticate. Schedule during a low-traffic window.
2. **`AI_SERVICE_INTERNAL_KEY`:**
   - Generate a new value, update `infra/.env`, and recreate both `ai-service-python` and `backend-java` together (`docker compose --env-file infra/.env -f infra/docker-compose.yml up -d ai-service-python backend-java`).
3. **`GEMINI_API_KEY` / `OPENAI_API_KEY`:**
   - Provision the new key in the provider console, update `infra/.env`, recreate `ai-service-python`, verify a test task succeeds, then revoke the old key.
4. **`POSTGRES_PASSWORD`:**
   - Run `ALTER USER agentforge WITH PASSWORD '<new>';` inside PostgreSQL, update `infra/.env`, and recreate `backend-java` and `ai-service-python`.

---

## 6. Backup and Restore

### Automated / Manual Backup
```bash
DOCKER_CONTAINER=agentforge-postgres \
POSTGRES_DB=agentforge \
POSTGRES_USER=agentforge \
POSTGRES_PASSWORD="<password>" \
BACKUP_DIR=/var/backups/agentforge \
RETENTION_DAYS=14 \
./infra/scripts/backup-db.sh
```
This writes a compressed custom-format dump (`*.dump`), a matching SHA-256 checksum (`*.dump.sha256`), and prunes backups older than `RETENTION_DAYS`.

### Safe Restore
1. Stop application writers to avoid inconsistent writes during restore:
   ```bash
   docker compose -f infra/docker-compose.yml stop backend-java ai-service-python
   ```
2. Run the restore script (verifies `.sha256` checksum and requires typing the DB name to confirm):
   ```bash
   DOCKER_CONTAINER=agentforge-postgres \
   POSTGRES_DB=agentforge \
   POSTGRES_USER=agentforge \
   POSTGRES_PASSWORD="<password>" \
   ./infra/scripts/restore-db.sh /var/backups/agentforge/agentforge_agentforge_YYYYMMDDTHHMMSSZ.dump
   ```
3. Restart application services and verify health:
   ```bash
   docker compose -f infra/docker-compose.yml start backend-java ai-service-python
   curl -f http://localhost:8080/actuator/health
   curl -f http://127.0.0.1:8000/health
   ```
