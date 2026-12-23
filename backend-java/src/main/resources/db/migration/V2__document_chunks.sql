-- AgentForge Phase 2 Schema: Document Chunks (pgvector) & File Chunk Count

CREATE TABLE IF NOT EXISTS document_chunks (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id      UUID         NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    file_id         UUID         NOT NULL REFERENCES files(id) ON DELETE CASCADE,
    chunk_index     INTEGER      NOT NULL,
    content         TEXT         NOT NULL,
    embedding       vector(1536),
    token_count     INTEGER      NOT NULL DEFAULT 0,
    metadata        JSONB        NOT NULL DEFAULT '{}'::jsonb,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_document_chunks_file_chunk
    ON document_chunks (file_id, chunk_index);

CREATE INDEX IF NOT EXISTS idx_document_chunks_project_id
    ON document_chunks (project_id);

CREATE INDEX IF NOT EXISTS idx_document_chunks_file_id
    ON document_chunks (file_id);

CREATE INDEX IF NOT EXISTS idx_document_chunks_embedding_hnsw
    ON document_chunks USING hnsw (embedding vector_cosine_ops);

ALTER TABLE files
    ADD COLUMN IF NOT EXISTS chunk_count INTEGER NOT NULL DEFAULT 0;
