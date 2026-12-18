-- ============================================================================
-- Migration 012 (UP): Anonymous Reporting Privacy Flag & Abuse-Limited
-- Community Peer Verification Support
-- ============================================================================

ALTER TABLE issues
    ADD COLUMN IF NOT EXISTS is_anonymous BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX IF NOT EXISTS idx_issues_is_anonymous
    ON issues (is_anonymous) WHERE is_anonymous = TRUE;

CREATE TABLE IF NOT EXISTS community_verifications (
    id SERIAL PRIMARY KEY,
    issue_id INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    vote_type VARCHAR(30) NOT NULL,
    notes TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_community_verif_issue_user UNIQUE (issue_id, user_id),
    CONSTRAINT chk_community_verif_type CHECK (
        vote_type IN ('confirm_exists', 'confirm_resolved', 'flag_inaccurate')
    )
);

CREATE INDEX IF NOT EXISTS idx_community_verif_issue
    ON community_verifications (issue_id, vote_type);
CREATE INDEX IF NOT EXISTS idx_community_verif_user_day
    ON community_verifications (user_id, created_at DESC);

DROP TRIGGER IF EXISTS trg_community_verifications_updated_at ON community_verifications;
CREATE TRIGGER trg_community_verifications_updated_at
    BEFORE UPDATE ON community_verifications
    FOR EACH ROW
    EXECUTE FUNCTION set_updated_at_timestamp();
