-- ============================================================================
-- Migration 014 (UP): Privacy Processing State, Protected Image Derivative
-- Tracking, and Non-Civic / Image-Consistency Validation Columns
-- ============================================================================

ALTER TABLE issues
    ADD COLUMN IF NOT EXISTS privacy_status VARCHAR(32) NOT NULL DEFAULT 'pending',
    ADD COLUMN IF NOT EXISTS protected_image_path VARCHAR(300),
    ADD COLUMN IF NOT EXISTS privacy_faces_detected INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS privacy_plates_detected INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS privacy_metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
    ADD COLUMN IF NOT EXISTS privacy_processed_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS privacy_error TEXT;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_privacy_status'
    ) THEN
        ALTER TABLE issues
            ADD CONSTRAINT chk_issues_privacy_status
            CHECK (privacy_status IN ('pending', 'processing', 'completed_redacted', 'completed_clean', 'failed'));
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_issues_privacy_status
    ON issues (privacy_status);

ALTER TABLE issue_ai_analysis
    ADD COLUMN IF NOT EXISTS validation_status VARCHAR(32),
    ADD COLUMN IF NOT EXISTS consistency_status VARCHAR(32),
    ADD COLUMN IF NOT EXISTS image_sha256 VARCHAR(64);
