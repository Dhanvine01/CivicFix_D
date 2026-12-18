-- ============================================================================
-- Migration 014 (DOWN): Revert privacy processing & non-civic validation cols
-- ============================================================================

DROP INDEX IF EXISTS idx_issues_privacy_status;

ALTER TABLE issue_ai_analysis
    DROP COLUMN IF EXISTS validation_status,
    DROP COLUMN IF EXISTS consistency_status,
    DROP COLUMN IF EXISTS image_sha256;

ALTER TABLE issues DROP CONSTRAINT IF EXISTS chk_issues_privacy_status;

ALTER TABLE issues
    DROP COLUMN IF EXISTS privacy_status,
    DROP COLUMN IF EXISTS protected_image_path,
    DROP COLUMN IF EXISTS privacy_faces_detected,
    DROP COLUMN IF EXISTS privacy_plates_detected,
    DROP COLUMN IF EXISTS privacy_metadata,
    DROP COLUMN IF EXISTS privacy_processed_at,
    DROP COLUMN IF EXISTS privacy_error;
