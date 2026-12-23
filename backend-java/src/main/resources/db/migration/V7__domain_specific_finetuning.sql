-- AgentForge Workstream 1: Domain-Specific Fine-Tuning (DSFT) Schema
-- NOTE: Model binaries/weights are NEVER stored in PostgreSQL; only metadata, URIs, and checksums.

CREATE TABLE IF NOT EXISTS ft_domains (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id           UUID           NOT NULL,
    slug                VARCHAR(64)    NOT NULL,
    name                VARCHAR(128)   NOT NULL,
    description         TEXT,
    base_model          VARCHAR(255)   NOT NULL DEFAULT 'meta-llama/Llama-3.1-8B-Instruct',
    status              VARCHAR(32)    NOT NULL DEFAULT 'ACTIVE'
                        CHECK (status IN ('ACTIVE', 'ARCHIVED', 'DISABLED')),
    is_system           BOOLEAN        NOT NULL DEFAULT FALSE,
    active_adapter_id   UUID,
    config              JSONB          NOT NULL DEFAULT '{}'::jsonb,
    created_by          UUID REFERENCES users(id) ON DELETE SET NULL,
    created_at          TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_ft_domains_tenant_slug
    ON ft_domains (tenant_id, slug);

CREATE INDEX IF NOT EXISTS idx_ft_domains_tenant_status
    ON ft_domains (tenant_id, status);

CREATE TABLE IF NOT EXISTS ft_datasets (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id           UUID           NOT NULL,
    domain_id           UUID           NOT NULL REFERENCES ft_domains(id) ON DELETE CASCADE,
    name                VARCHAR(128)   NOT NULL,
    description         TEXT,
    format              VARCHAR(32)    NOT NULL DEFAULT 'jsonl'
                        CHECK (format IN ('jsonl', 'parquet', 'csv', 'alpaca', 'sharegpt')),
    status              VARCHAR(32)    NOT NULL DEFAULT 'DRAFT'
                        CHECK (status IN ('DRAFT', 'VALIDATING', 'READY', 'INVALID', 'ARCHIVED')),
    record_count        INT            NOT NULL DEFAULT 0,
    validation_summary  JSONB          NOT NULL DEFAULT '{}'::jsonb,
    created_by          UUID REFERENCES users(id) ON DELETE SET NULL,
    created_at          TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_ft_datasets_tenant_domain_name
    ON ft_datasets (tenant_id, domain_id, name);

CREATE INDEX IF NOT EXISTS idx_ft_datasets_tenant_domain
    ON ft_datasets (tenant_id, domain_id);

CREATE INDEX IF NOT EXISTS idx_ft_datasets_status
    ON ft_datasets (status);

CREATE TABLE IF NOT EXISTS ft_dataset_versions (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id           UUID           NOT NULL,
    dataset_id          UUID           NOT NULL REFERENCES ft_datasets(id) ON DELETE CASCADE,
    version_number      INT            NOT NULL,
    storage_uri         TEXT           NOT NULL,
    checksum_sha256     CHAR(64),
    record_count        INT            NOT NULL DEFAULT 0,
    token_count         BIGINT         NOT NULL DEFAULT 0,
    validation_status   VARCHAR(32)    NOT NULL DEFAULT 'PENDING'
                        CHECK (validation_status IN ('PENDING', 'VALIDATING', 'VALID', 'INVALID')),
    stats               JSONB          NOT NULL DEFAULT '{}'::jsonb,
    created_by          UUID REFERENCES users(id) ON DELETE SET NULL,
    created_at          TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_ft_dataset_versions_dataset_ver
    ON ft_dataset_versions (dataset_id, version_number);

CREATE INDEX IF NOT EXISTS idx_ft_dataset_versions_tenant_dataset
    ON ft_dataset_versions (tenant_id, dataset_id);

CREATE TABLE IF NOT EXISTS ft_training_jobs (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id           UUID           NOT NULL,
    domain_id           UUID           NOT NULL REFERENCES ft_domains(id) ON DELETE CASCADE,
    dataset_version_id  UUID           NOT NULL REFERENCES ft_dataset_versions(id) ON DELETE RESTRICT,
    name                VARCHAR(128)   NOT NULL,
    base_model          VARCHAR(255)   NOT NULL,
    execution_mode      VARCHAR(32)    NOT NULL DEFAULT 'COLAB_MODE_A'
                        CHECK (execution_mode IN ('COLAB_MODE_A', 'LOCAL_WORKER', 'REMOTE_GPU')),
    status              VARCHAR(32)    NOT NULL DEFAULT 'SUBMITTED'
                        CHECK (status IN ('SUBMITTED', 'QUEUED', 'RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED')),
    hyperparameters     JSONB          NOT NULL DEFAULT '{}'::jsonb,
    colab_notebook_url  TEXT,
    checkpoint_uri      TEXT,
    error_message       TEXT,
    progress_percent    INT            NOT NULL DEFAULT 0
                        CHECK (progress_percent >= 0 AND progress_percent <= 100),
    created_by          UUID REFERENCES users(id) ON DELETE SET NULL,
    started_at          TIMESTAMPTZ,
    completed_at        TIMESTAMPTZ,
    created_at          TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_ft_training_jobs_tenant_status
    ON ft_training_jobs (tenant_id, status);

CREATE INDEX IF NOT EXISTS idx_ft_training_jobs_domain_created
    ON ft_training_jobs (domain_id, created_at DESC);

CREATE TABLE IF NOT EXISTS ft_training_metrics (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id           UUID           NOT NULL,
    training_job_id     UUID           NOT NULL REFERENCES ft_training_jobs(id) ON DELETE CASCADE,
    step                INT            NOT NULL,
    epoch               NUMERIC(6,3),
    metric_name         VARCHAR(64)    NOT NULL,
    metric_value        NUMERIC(12,6)  NOT NULL,
    recorded_at         TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_ft_training_metrics_job_step
    ON ft_training_metrics (training_job_id, step);

CREATE TABLE IF NOT EXISTS ft_model_adapters (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id           UUID           NOT NULL,
    domain_id           UUID           NOT NULL REFERENCES ft_domains(id) ON DELETE CASCADE,
    training_job_id     UUID REFERENCES ft_training_jobs(id) ON DELETE SET NULL,
    name                VARCHAR(128)   NOT NULL,
    version             VARCHAR(64)    NOT NULL,
    base_model          VARCHAR(255)   NOT NULL,
    adapter_type        VARCHAR(32)    NOT NULL DEFAULT 'LORA'
                        CHECK (adapter_type IN ('LORA', 'QLORA', 'FULL', 'PROMPT_TUNING')),
    artifact_uri        TEXT           NOT NULL,
    artifact_checksum   CHAR(64),
    status              VARCHAR(32)    NOT NULL DEFAULT 'CANDIDATE'
                        CHECK (status IN ('CANDIDATE', 'EVALUATING', 'APPROVED', 'ACTIVE', 'ROLLED_BACK', 'ARCHIVED', 'REJECTED')),
    lora_config         JSONB          NOT NULL DEFAULT '{}'::jsonb,
    created_by          UUID REFERENCES users(id) ON DELETE SET NULL,
    promoted_at         TIMESTAMPTZ,
    created_at          TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_ft_model_adapters_tenant_domain_name_ver
    ON ft_model_adapters (tenant_id, domain_id, name, version);

CREATE INDEX IF NOT EXISTS idx_ft_model_adapters_tenant_domain_status
    ON ft_model_adapters (tenant_id, domain_id, status);

CREATE TABLE IF NOT EXISTS ft_model_evaluations (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id           UUID           NOT NULL,
    adapter_id          UUID           NOT NULL REFERENCES ft_model_adapters(id) ON DELETE CASCADE,
    dataset_version_id  UUID REFERENCES ft_dataset_versions(id) ON DELETE SET NULL,
    base_model          VARCHAR(255)   NOT NULL,
    base_score          NUMERIC(6,4),
    adapter_score       NUMERIC(6,4),
    delta_score         NUMERIC(6,4),
    status              VARCHAR(32)    NOT NULL DEFAULT 'PASSED'
                        CHECK (status IN ('PENDING', 'RUNNING', 'PASSED', 'FAILED')),
    approved            BOOLEAN        NOT NULL DEFAULT FALSE,
    metrics             JSONB          NOT NULL DEFAULT '{}'::jsonb,
    notes               TEXT,
    evaluated_by        UUID REFERENCES users(id) ON DELETE SET NULL,
    created_at          TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_ft_model_evaluations_adapter_created
    ON ft_model_evaluations (adapter_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_ft_model_evaluations_tenant_status
    ON ft_model_evaluations (tenant_id, status);

CREATE TABLE IF NOT EXISTS ft_model_deployments (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id           UUID           NOT NULL,
    domain_id           UUID           NOT NULL REFERENCES ft_domains(id) ON DELETE CASCADE,
    adapter_id          UUID           NOT NULL REFERENCES ft_model_adapters(id) ON DELETE RESTRICT,
    previous_adapter_id UUID REFERENCES ft_model_adapters(id) ON DELETE SET NULL,
    status              VARCHAR(32)    NOT NULL DEFAULT 'ACTIVE'
                        CHECK (status IN ('PENDING', 'ACTIVE', 'ROLLED_BACK', 'INACTIVE', 'FAILED')),
    deployed_by         UUID REFERENCES users(id) ON DELETE SET NULL,
    reason              TEXT,
    deployed_at         TIMESTAMPTZ    NOT NULL DEFAULT now(),
    rolled_back_at      TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_ft_model_deployments_tenant_domain_status
    ON ft_model_deployments (tenant_id, domain_id, status);

CREATE TABLE IF NOT EXISTS ft_model_routing_logs (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id           UUID           NOT NULL,
    domain_id           UUID REFERENCES ft_domains(id) ON DELETE SET NULL,
    adapter_id          UUID REFERENCES ft_model_adapters(id) ON DELETE SET NULL,
    request_id          VARCHAR(128),
    selected_model      VARCHAR(255)   NOT NULL,
    routing_reason      VARCHAR(128),
    latency_ms          INT,
    fallback_used       BOOLEAN        NOT NULL DEFAULT FALSE,
    created_at          TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_ft_model_routing_logs_tenant_created
    ON ft_model_routing_logs (tenant_id, created_at DESC);
