-- ============================================================================
-- Migration 004 (UP): Resolution Verification Evidence, Citizen Feedback &
-- Configurable Algorithm Settings (Features 6, 8, 9, 10)
-- ============================================================================

-- 1. issue_resolution_evidence: Stores after-resolution photos without overwriting issues.image_path
CREATE TABLE IF NOT EXISTS issue_resolution_evidence (
    id SERIAL PRIMARY KEY,
    issue_id INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
    uploaded_by INTEGER NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    image_path VARCHAR(500) NOT NULL,
    notes TEXT,
    verification_status VARCHAR(30) NOT NULL DEFAULT 'pending_confirmation',
    citizen_verified_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    citizen_verification_notes TEXT,
    citizen_verified_at TIMESTAMPTZ,
    uploaded_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 2. issue_feedback: Resolution & service ratings with duplicate prevention & privacy control
CREATE TABLE IF NOT EXISTS issue_feedback (
    id SERIAL PRIMARY KEY,
    issue_id INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    department_id INTEGER REFERENCES departments(id) ON DELETE SET NULL,
    resolution_rating SMALLINT NOT NULL,
    service_rating SMALLINT,
    feedback_comment TEXT,
    is_public_comment BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_issue_feedback_issue_user UNIQUE (issue_id, user_id)
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_evidence_verification_status') THEN
        ALTER TABLE issue_resolution_evidence
            ADD CONSTRAINT chk_evidence_verification_status
            CHECK (verification_status IN ('pending_confirmation', 'confirmed', 'disputed'));
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_feedback_resolution_rating') THEN
        ALTER TABLE issue_feedback
            ADD CONSTRAINT chk_feedback_resolution_rating
            CHECK (resolution_rating BETWEEN 1 AND 5);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_feedback_service_rating') THEN
        ALTER TABLE issue_feedback
            ADD CONSTRAINT chk_feedback_service_rating
            CHECK (service_rating IS NULL OR service_rating BETWEEN 1 AND 5);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'trg_issue_feedback_updated_at') THEN
        CREATE TRIGGER trg_issue_feedback_updated_at
        BEFORE UPDATE ON issue_feedback
        FOR EACH ROW
        EXECUTE FUNCTION set_updated_at_timestamp();
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_resolution_evidence_issue_id ON issue_resolution_evidence (issue_id, uploaded_at DESC);
CREATE INDEX IF NOT EXISTS idx_resolution_evidence_status ON issue_resolution_evidence (verification_status);
CREATE INDEX IF NOT EXISTS idx_issue_feedback_issue_id ON issue_feedback (issue_id);
CREATE INDEX IF NOT EXISTS idx_issue_feedback_department_id ON issue_feedback (department_id);
CREATE INDEX IF NOT EXISTS idx_issue_feedback_user_id ON issue_feedback (user_id);

-- Configurable algorithm settings (idempotent, never overwrites customized values)
INSERT INTO system_settings (setting_key, setting_value)
VALUES
    ('duplicate_radius_meters', '250'),
    ('duplicate_time_window_days', '30'),
    ('recurring_radius_meters', '300'),
    ('recurring_window_days', '180'),
    ('recurring_min_occurrences', '2'),
    ('priority_weight_severity', '0.35'),
    ('priority_weight_supporters', '0.25'),
    ('priority_weight_recurrence', '0.20'),
    ('priority_weight_safety', '0.20')
ON CONFLICT (setting_key) DO NOTHING;
