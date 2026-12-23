-- AgentForge Email OTP Verification (Phase 5+ Security Enhancement)

ALTER TABLE users
    ADD COLUMN IF NOT EXISTS email_verified BOOLEAN NOT NULL DEFAULT FALSE;

-- Preserve access for accounts created before OTP verification existed
UPDATE users SET email_verified = TRUE WHERE email_verified = FALSE;

CREATE TABLE IF NOT EXISTS email_otps (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email           VARCHAR(255)   NOT NULL,
    code_hash       CHAR(64)       NOT NULL,
    purpose         VARCHAR(32)    NOT NULL DEFAULT 'SIGNUP',
    attempts        INT            NOT NULL DEFAULT 0,
    expires_at      TIMESTAMPTZ    NOT NULL,
    consumed_at     TIMESTAMPTZ,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_email_otps_email_purpose_created
    ON email_otps (email, purpose, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_email_otps_expires_at
    ON email_otps (expires_at);
