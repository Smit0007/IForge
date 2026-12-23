-- AgentForge Phase 4 Schema: Model Registry & Dataset Exports

CREATE TABLE IF NOT EXISTS model_registry (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name            VARCHAR(128)   NOT NULL,
    version         VARCHAR(64)    NOT NULL,
    provider        VARCHAR(32)    NOT NULL CHECK (provider IN ('VLLM','TGI','OPENAI','LOCAL')),
    endpoint_url    TEXT,
    base_model      VARCHAR(255)   NOT NULL,
    target_agent    VARCHAR(64)    NOT NULL DEFAULT 'Critic',
    status          VARCHAR(32)    NOT NULL CHECK (status IN ('TRAINING','STAGING','ACTIVE','ARCHIVED','FAILED')),
    is_default      BOOLEAN        NOT NULL DEFAULT FALSE,
    eval_score      NUMERIC(5,4),
    lora_config     JSONB          NOT NULL DEFAULT '{}'::jsonb,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_model_registry_name_version
    ON model_registry (name, version);

CREATE INDEX IF NOT EXISTS idx_model_registry_target_agent_default
    ON model_registry (target_agent, is_default DESC);

CREATE INDEX IF NOT EXISTS idx_model_registry_status
    ON model_registry (status);

CREATE TABLE IF NOT EXISTS dataset_exports (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id      UUID REFERENCES projects(id) ON DELETE SET NULL,
    agent_name      VARCHAR(64),
    format          VARCHAR(32)    NOT NULL DEFAULT 'jsonl',
    record_count    INT            NOT NULL DEFAULT 0,
    file_path       TEXT,
    created_by      UUID REFERENCES users(id) ON DELETE SET NULL,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_dataset_exports_created_at
    ON dataset_exports (created_at DESC);

CREATE INDEX IF NOT EXISTS idx_dataset_exports_project_id
    ON dataset_exports (project_id);

-- Idempotent baseline Critic model seed
INSERT INTO model_registry (
    name,
    version,
    provider,
    base_model,
    target_agent,
    status,
    is_default
)
VALUES (
    'critic-base',
    '1.0.0',
    'LOCAL',
    'meta-llama/Llama-3.1-8B-Instruct',
    'Critic',
    'ACTIVE',
    TRUE
)
ON CONFLICT (name, version) DO NOTHING;
