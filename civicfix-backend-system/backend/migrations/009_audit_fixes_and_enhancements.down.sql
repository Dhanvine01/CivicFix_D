-- ============================================================================
-- Migration 009 (DOWN): Rollback Audit Bug Fixes & Section 6 Civic Enhancements
-- ============================================================================

DROP TRIGGER IF EXISTS trg_hotspot_alerts_updated_at ON hotspot_alerts;
DROP TABLE IF EXISTS hotspot_alerts;

DROP INDEX IF EXISTS uq_resolution_evidence_client_upload;

ALTER TABLE issues
    DROP COLUMN IF EXISTS last_reopened_at,
    DROP COLUMN IF EXISTS last_reopened_reason;

ALTER TABLE issue_resolution_evidence
    DROP COLUMN IF EXISTS client_upload_id;
