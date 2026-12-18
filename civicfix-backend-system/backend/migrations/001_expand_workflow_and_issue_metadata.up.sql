-- ============================================================================
-- Migration 001 (UP): Expand Issue Workflow & Add Advanced Issue Metadata
-- Safe, idempotent, non-destructive upgrade preserving all existing records.
-- ============================================================================

CREATE TABLE IF NOT EXISTS schema_migrations (
    version VARCHAR(120) PRIMARY KEY,
    applied_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Add new columns to issues safely without modifying existing data
ALTER TABLE issues
    ADD COLUMN IF NOT EXISTS locality VARCHAR(150),
    ADD COLUMN IF NOT EXISTS severity_level VARCHAR(20) NOT NULL DEFAULT 'Medium',
    ADD COLUMN IF NOT EXISTS public_safety_impact INTEGER NOT NULL DEFAULT 2,
    ADD COLUMN IF NOT EXISTS priority_score NUMERIC(6, 2) NOT NULL DEFAULT 0.00,
    ADD COLUMN IF NOT EXISTS priority_level VARCHAR(20) NOT NULL DEFAULT 'Low',
    ADD COLUMN IF NOT EXISTS supporter_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS comment_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS reopen_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS department_id INTEGER,
    ADD COLUMN IF NOT EXISTS verified_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS assigned_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS in_progress_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS closed_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS is_public BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN IF NOT EXISTS share_token VARCHAR(32);

-- Backfill unique share_token for any pre-existing issues that lack one
UPDATE issues
SET share_token = LOWER(SUBSTRING(MD5(id::TEXT || '-' || complaint_reference || '-' || submitted_at::TEXT) FROM 1 FOR 16))
WHERE share_token IS NULL;

-- Backfill locality from address for existing issues if not yet populated
UPDATE issues
SET locality = LEFT(TRIM(SPLIT_PART(address, ',', 1)), 150)
WHERE (locality IS NULL OR TRIM(locality) = '') AND address IS NOT NULL;

-- Safely widen status CHECK constraints to support backward-compatible expanded workflow:
-- Pending -> Verified -> Assigned -> In Progress -> Resolved -> Closed (+ Rejected, Escalated)
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_status') THEN
        ALTER TABLE issues DROP CONSTRAINT chk_issues_status;
    END IF;
    ALTER TABLE issues
        ADD CONSTRAINT chk_issues_status
        CHECK (status IN ('Pending', 'Verified', 'Assigned', 'In Progress', 'Resolved', 'Closed', 'Rejected', 'Escalated'));

    IF EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_history_previous_status') THEN
        ALTER TABLE issue_status_history DROP CONSTRAINT chk_history_previous_status;
    END IF;
    ALTER TABLE issue_status_history
        ADD CONSTRAINT chk_history_previous_status
        CHECK (
            previous_status IS NULL
            OR previous_status IN ('Pending', 'Verified', 'Assigned', 'In Progress', 'Resolved', 'Closed', 'Rejected', 'Escalated')
        );

    IF EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_history_new_status') THEN
        ALTER TABLE issue_status_history DROP CONSTRAINT chk_history_new_status;
    END IF;
    ALTER TABLE issue_status_history
        ADD CONSTRAINT chk_history_new_status
        CHECK (new_status IN ('Pending', 'Verified', 'Assigned', 'In Progress', 'Resolved', 'Closed', 'Rejected', 'Escalated'));

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_severity_level') THEN
        ALTER TABLE issues
            ADD CONSTRAINT chk_issues_severity_level
            CHECK (severity_level IN ('Low', 'Medium', 'High', 'Critical'));
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_priority_level') THEN
        ALTER TABLE issues
            ADD CONSTRAINT chk_issues_priority_level
            CHECK (priority_level IN ('Low', 'Medium', 'High', 'Critical'));
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_public_safety_impact') THEN
        ALTER TABLE issues
            ADD CONSTRAINT chk_issues_public_safety_impact
            CHECK (public_safety_impact BETWEEN 1 AND 5);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_priority_score_range') THEN
        ALTER TABLE issues
            ADD CONSTRAINT chk_issues_priority_score_range
            CHECK (priority_score >= 0 AND priority_score <= 100);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_nonnegative_counts') THEN
        ALTER TABLE issues
            ADD CONSTRAINT chk_issues_nonnegative_counts
            CHECK (supporter_count >= 0 AND comment_count >= 0 AND reopen_count >= 0);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'uq_issues_share_token') THEN
        ALTER TABLE issues
            ADD CONSTRAINT uq_issues_share_token UNIQUE (share_token);
    END IF;
END $$;

-- Performance indexes for new columns
CREATE INDEX IF NOT EXISTS idx_issues_locality_lower ON issues (LOWER(locality));
CREATE INDEX IF NOT EXISTS idx_issues_priority_score ON issues (priority_score DESC, submitted_at DESC);
CREATE INDEX IF NOT EXISTS idx_issues_priority_level ON issues (priority_level);
CREATE INDEX IF NOT EXISTS idx_issues_public_submitted ON issues (is_public, submitted_at DESC);
CREATE INDEX IF NOT EXISTS idx_issues_supporter_count ON issues (supporter_count DESC, submitted_at DESC);
CREATE INDEX IF NOT EXISTS idx_issues_share_token ON issues (share_token);
