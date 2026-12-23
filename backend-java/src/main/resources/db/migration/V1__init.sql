-- AgentForge Phase 1 Schema (PostgreSQL 16 + pgvector)
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- Users
CREATE TABLE users (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email           VARCHAR(255) NOT NULL UNIQUE,
    full_name       VARCHAR(255) NOT NULL,
    password_hash   VARCHAR(255) NOT NULL,
    role            VARCHAR(32)  NOT NULL DEFAULT 'USER',
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_users_role CHECK (role IN ('USER', 'ADMIN'))
);

CREATE INDEX idx_users_email ON users (email);

-- Projects
CREATE TABLE projects (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID         NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name            VARCHAR(160) NOT NULL,
    description     TEXT,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_projects_user_id ON projects (user_id);
CREATE INDEX idx_projects_created_at ON projects (created_at DESC);

-- Tasks
CREATE TABLE tasks (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id      UUID         NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    objective       TEXT         NOT NULL,
    status          VARCHAR(32)  NOT NULL DEFAULT 'PENDING',
    final_result    TEXT,
    total_tokens    INTEGER      NOT NULL DEFAULT 0,
    cache_hits      INTEGER      NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    completed_at    TIMESTAMPTZ,
    CONSTRAINT chk_tasks_status CHECK (status IN ('PENDING', 'RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED'))
);

CREATE INDEX idx_tasks_project_id ON tasks (project_id);
CREATE INDEX idx_tasks_status ON tasks (status);
CREATE INDEX idx_tasks_created_at ON tasks (created_at DESC);

-- Files (uploaded supporting documents for RAG / data analysis)
CREATE TABLE files (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id          UUID         NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    filename            VARCHAR(255) NOT NULL,
    original_filename   VARCHAR(255) NOT NULL,
    content_hash        CHAR(64)     NOT NULL,
    mime_type           VARCHAR(128) NOT NULL,
    size_bytes          BIGINT       NOT NULL,
    storage_path        TEXT         NOT NULL,
    status              VARCHAR(32)  NOT NULL DEFAULT 'UPLOADED',
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_files_status CHECK (status IN ('UPLOADED', 'INDEXING', 'INDEXED', 'FAILED'))
);

CREATE INDEX idx_files_project_id ON files (project_id);
CREATE INDEX idx_files_content_hash ON files (content_hash);

-- Agent Executions (audit trail for LangGraph transitions & future fine-tuning exports)
CREATE TABLE agent_executions (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    task_id         UUID         NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    agent_name      VARCHAR(64)  NOT NULL,
    step_index      INTEGER      NOT NULL,
    input_summary   TEXT,
    output_summary  TEXT,
    model_used      VARCHAR(128),
    cache_tier      VARCHAR(32)  NOT NULL DEFAULT 'NONE',
    latency_ms      INTEGER      NOT NULL DEFAULT 0,
    tokens_used     INTEGER      NOT NULL DEFAULT 0,
    status          VARCHAR(32)  NOT NULL DEFAULT 'STARTED',
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_agent_executions_cache_tier CHECK (cache_tier IN ('NONE', 'L1_EXACT', 'L2_SEMANTIC', 'L3_ARTIFACT')),
    CONSTRAINT chk_agent_executions_status CHECK (status IN ('STARTED', 'COMPLETED', 'FAILED'))
);

CREATE INDEX idx_agent_executions_task_id ON agent_executions (task_id, step_index);
CREATE INDEX idx_agent_executions_agent_name ON agent_executions (agent_name);
