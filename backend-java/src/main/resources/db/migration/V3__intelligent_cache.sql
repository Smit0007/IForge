-- AgentForge Phase 3 Schema: Intelligent Caching (Zero Redis)

CREATE TABLE IF NOT EXISTS semantic_cache (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id      UUID REFERENCES projects(id) ON DELETE CASCADE,
    prompt_hash     VARCHAR(64)    NOT NULL,
    prompt_text     TEXT           NOT NULL,
    embedding       vector(1536)   NOT NULL,
    agent_name      VARCHAR(64)    NOT NULL,
    response_payload JSONB         NOT NULL,
    tokens_saved    INT            NOT NULL DEFAULT 0,
    cost_saved_usd  NUMERIC(10,6)  NOT NULL DEFAULT 0,
    hit_count       INT            NOT NULL DEFAULT 0,
    expires_at      TIMESTAMPTZ,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_semantic_cache_embedding_hnsw
    ON semantic_cache USING hnsw (embedding vector_cosine_ops);

CREATE INDEX IF NOT EXISTS idx_semantic_cache_project_id
    ON semantic_cache (project_id);

CREATE INDEX IF NOT EXISTS idx_semantic_cache_prompt_hash
    ON semantic_cache (prompt_hash);

CREATE TABLE IF NOT EXISTS artifact_cache (
    content_hash    VARCHAR(64)    PRIMARY KEY,
    project_id      UUID REFERENCES projects(id) ON DELETE CASCADE,
    artifact_type   VARCHAR(64)    NOT NULL,
    payload         JSONB          NOT NULL,
    size_bytes      BIGINT         NOT NULL DEFAULT 0,
    hit_count       INT            NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    last_accessed_at TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_artifact_cache_project_id
    ON artifact_cache (project_id);

CREATE TABLE IF NOT EXISTS cache_metrics (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id      UUID REFERENCES projects(id) ON DELETE CASCADE,
    tier            VARCHAR(8)     NOT NULL,
    hit             BOOLEAN        NOT NULL,
    tokens_saved    INT            NOT NULL DEFAULT 0,
    cost_saved_usd  NUMERIC(10,6)  NOT NULL DEFAULT 0,
    latency_ms      INT            NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_cache_metrics_project_created_at
    ON cache_metrics (project_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_cache_metrics_tier_created_at
    ON cache_metrics (tier, created_at DESC);
