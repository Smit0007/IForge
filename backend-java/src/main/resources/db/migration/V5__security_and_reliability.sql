-- AgentForge Wave 1 & 2 Schema: Security, Audit, Idempotency, Outbox & Reliability

CREATE TABLE IF NOT EXISTS refresh_tokens (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID           NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    family_id       UUID           NOT NULL,
    token_hash      CHAR(64)       NOT NULL UNIQUE,
    jti             UUID           NOT NULL,
    expires_at      TIMESTAMPTZ    NOT NULL,
    revoked_at      TIMESTAMPTZ,
    replaced_by_id  UUID,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_refresh_tokens_user_id
    ON refresh_tokens (user_id);

CREATE INDEX IF NOT EXISTS idx_refresh_tokens_family_id
    ON refresh_tokens (family_id);

CREATE INDEX IF NOT EXISTS idx_refresh_tokens_expires_at
    ON refresh_tokens (expires_at);

CREATE TABLE IF NOT EXISTS audit_logs (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID,
    action          VARCHAR(64)    NOT NULL,
    resource_type   VARCHAR(64)    NOT NULL,
    resource_id     VARCHAR(128),
    ip_address      VARCHAR(64),
    correlation_id  VARCHAR(64),
    outcome         VARCHAR(16)    NOT NULL,
    details         JSONB          NOT NULL DEFAULT '{}'::jsonb,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_audit_logs_user_created
    ON audit_logs (user_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_audit_logs_action_created
    ON audit_logs (action, created_at DESC);

CREATE TABLE IF NOT EXISTS idempotency_keys (
    key             VARCHAR(128) PRIMARY KEY,
    user_id         UUID           NOT NULL,
    endpoint        VARCHAR(160)   NOT NULL,
    response_status INT            NOT NULL,
    response_body   JSONB,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    expires_at      TIMESTAMPTZ    NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_idempotency_keys_expires_at
    ON idempotency_keys (expires_at);

CREATE TABLE IF NOT EXISTS outbox_events (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    topic           VARCHAR(128)   NOT NULL,
    event_key       VARCHAR(128),
    payload         JSONB          NOT NULL DEFAULT '{}'::jsonb,
    status          VARCHAR(16)    NOT NULL DEFAULT 'PENDING',
    attempts        INT            NOT NULL DEFAULT 0,
    last_error      TEXT,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    published_at    TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_outbox_events_status_created
    ON outbox_events (status, created_at);

CREATE TABLE IF NOT EXISTS dead_letter_events (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    original_event_id UUID,
    topic             VARCHAR(128)   NOT NULL,
    event_key         VARCHAR(128),
    payload           JSONB          NOT NULL DEFAULT '{}'::jsonb,
    last_error        TEXT,
    attempts          INT            NOT NULL DEFAULT 0,
    failed_at         TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_dead_letter_events_topic_failed
    ON dead_letter_events (topic, failed_at DESC);

ALTER TABLE projects
    ADD COLUMN IF NOT EXISTS data_version INT NOT NULL DEFAULT 1;
