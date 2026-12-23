# AgentForge DSFT Architecture

Domain-Specific Fine-Tuning (DSFT) extends AgentForge with tenant-scoped LoRA/QLoRA adapter training, evaluation-gated promotion, and automatic domain-aware routing—without requiring Redis or Kubernetes.

## Lifecycle

```text
Domain -> Dataset -> Colab T4 Training -> Evaluation Gate -> Model Registry -> Domain Routing
```

1. **Domain**: Register or select a target domain (`software_engineering`, `mathematics`, `medicine`, `law`, `finance`, `scientific_research`, `cybersecurity`, `general`, or custom).
2. **Dataset**: Upload JSONL training data. The pipeline (`ai-service-python/app/finetune/dataset_pipeline.py`) enforces schema validation, duplicate removal, PII redaction, strict train/val/test split isolation, quality filtering, SHA-256 checksums, and lineage metadata.
3. **Colab T4 Training**: Execute QLoRA/LoRA SFT via `TrainingProvider` (`ai-service-python/app/finetune/training_provider.py`) and `ai-service-python/notebooks/agentforge_colab_t4_sft.ipynb`, with hardware preflight checks and periodic checkpoint/artifact export.
4. **Evaluation Gate**: `ai-service-python/app/finetune/benchmark.py` compares the base model and fine-tuned adapter on identical held-out examples across 10 dimensions (`domain_accuracy`, `instruction_following`, `output_consistency`, `reasoning_quality`, `hallucination_rate`, `rag_groundedness`, `citation_correctness`, `latency_ms`, `token_consumption`, `regression_delta`). Promotion requires passing thresholds, no excessive regressions, and explicit human approval.
5. **Model Registry**: Tracks adapter versions, checksums, evaluation reports, lineage, active/approved status, promotion, and rollback.
6. **Domain Routing**: `ai-service-python/app/routing/domain_classifier.py` classifies requests (or honors explicit user-selected domain overrides). `LLMRouter` (`ai-service-python/app/finetune/router.py`) selects an `APPROVED`/`ACTIVE` adapter for high-confidence matches, logs routing decisions via `routing_log.py`, and gracefully falls back to the base model chain (`vLLM/TGI -> OpenAI -> Gemini -> offline`) on low confidence, missing adapter, or load failure.

## API Endpoints (`/api/v1/finetuning/**`)

- **Domains**: `GET /api/v1/finetuning/domains`, `POST /api/v1/finetuning/domains`
- **Datasets**: `GET /api/v1/finetuning/datasets`, `POST /api/v1/finetuning/datasets` (JSONL upload & validation)
- **Training Jobs**: `GET /api/v1/finetuning/jobs`, `POST /api/v1/finetuning/jobs`, `POST /api/v1/finetuning/jobs/{id}/cancel`, completion/failure callbacks
- **Evaluations**: `GET /api/v1/finetuning/evaluations`, `POST /api/v1/finetuning/evaluations/{id}/approve`, `POST /api/v1/finetuning/evaluations/{id}/reject`
- **Model Registry**: `GET /api/v1/finetuning/adapters`, `POST /api/v1/finetuning/adapters/{id}/promote`, `POST /api/v1/finetuning/adapters/{id}/rollback`

## Kafka Events

- Topic: `finetuning.jobs` (created by `kafka-init` in `infra/docker-compose.yml`, 3 partitions, RF=1)
- Carries job lifecycle events (queued, started, checkpointed, completed, failed, cancelled) between `backend-java` and `ai-service-python`.

## Flyway V7 Schema

Database tables (PostgreSQL + pgvector, Flyway `V7__*` migration) store:
- `dsft_domains` (tenant-scoped domain definitions and active adapter pointer)
- `dsft_datasets` (versioned JSONL metadata, SHA-256 checksum, validation stats, rejected count, lineage)
- `dsft_training_jobs` (base model, LoRA/QLoRA config, status, progress, last checkpoint URI)
- `dsft_evaluations` (held-out benchmark version, 10-dimension JSON report, promotion gate result, human approval flag)
- `dsft_model_registry` (adapter versions, artifact URI, SHA-256, deployment status, rollback lineage)
- `dsft_routing_logs` (base model, adapter ID/version, domain, confidence, fallback reason, timestamp)

## Colab T4 Constraints: Mode A vs Mode B

- **T4 GPU budget**: 16 GB VRAM; requires 4-bit QLoRA (bitsandbytes NF4), small batch sizes with gradient accumulation, and preflight VRAM/RAM/disk verification before training.
- **Mode A (`ManualColabTrainingProvider`, implemented)**: Generates a reproducible job bundle, manifest, dataset checksum, and instructions for running `agentforge_colab_t4_sft.ipynb` in Google Colab. Short-lived tokens/env inputs are supplied at runtime—no permanent credentials are embedded in notebooks.
- **Mode B (stub interface)**: Documents the contract for future official Colab API orchestration without implementing unsupported remote-control workarounds.
- Normal inference never depends on Colab availability.

## Security & Tenant Isolation

- All `/api/v1/finetuning/**` endpoints require authenticated access and enforce tenant scoping at the control plane.
- Inter-service calls between `backend-java` and `ai-service-python` are protected by `AI_SERVICE_INTERNAL_KEY`.
- `ai-service-python` is bound to `127.0.0.1` in `infra/docker-compose.yml` to prevent direct external exposure.
- Datasets undergo PII detection/redaction prior to training, and all dataset/adapter artifacts are verified with SHA-256 checksums.
- No secrets or API keys are committed to notebooks, configs, or logs.

## Observability and Alerts

Prometheus scrapes `backend-java` (`/actuator/prometheus`), `ai-service-python` (`/metrics`), and `otel-collector` (`/metrics`), loading rules from `/etc/prometheus/alerts.yml`.

DSFT alert group (`agentforge.dsft` in `infra/prometheus/alerts.yml`):
- `DsftTrainingJobFailures` (critical): training job failures detected in the last 15m.
- `DsftTrainingJobStuck` (warning): training job running longer than 6h.
- `DsftAdapterLoadFailures` (critical): adapter load failures causing fallback to base models.
- `DsftHighRoutingFallbackRate` (warning): >20% routing fallback rate over 10m.
- `DsftDatasetValidationFailures` (warning): >3 dataset validation failures in 15m.

> **Deployment note**: `infra/docker-compose.yml` must mount `./prometheus/alerts.yml:/etc/prometheus/alerts.yml:ro` under the `prometheus` service `volumes` so Prometheus can load `rule_files: ["/etc/prometheus/alerts.yml"]`.
