-- ============================================================================
-- Migration 006 (DOWN): Rollback Phase 2 — Accessibility & Citizen Experience
-- ============================================================================

DROP INDEX IF EXISTS idx_issues_original_language;
DROP INDEX IF EXISTS idx_issues_jurisdiction_id;
DROP INDEX IF EXISTS uq_issues_user_client_sync_id;

ALTER TABLE issues
    DROP CONSTRAINT IF EXISTS chk_issues_jurisdiction_status,
    DROP CONSTRAINT IF EXISTS chk_issues_input_mode;

ALTER TABLE issues
    DROP COLUMN IF EXISTS jurisdiction_verified_at,
    DROP COLUMN IF EXISTS jurisdiction_verified_by,
    DROP COLUMN IF EXISTS jurisdiction_manually_corrected,
    DROP COLUMN IF EXISTS jurisdiction_detection_method,
    DROP COLUMN IF EXISTS jurisdiction_status,
    DROP COLUMN IF EXISTS jurisdiction_id,
    DROP COLUMN IF EXISTS synced_at,
    DROP COLUMN IF EXISTS client_created_at,
    DROP COLUMN IF EXISTS client_sync_id,
    DROP COLUMN IF EXISTS raw_voice_transcript,
    DROP COLUMN IF EXISTS voice_draft_id,
    DROP COLUMN IF EXISTS input_mode,
    DROP COLUMN IF EXISTS translation_provider,
    DROP COLUMN IF EXISTS translated_description,
    DROP COLUMN IF EXISTS translated_title,
    DROP COLUMN IF EXISTS translated_language,
    DROP COLUMN IF EXISTS original_description,
    DROP COLUMN IF EXISTS original_title,
    DROP COLUMN IF EXISTS original_language;

DROP TABLE IF EXISTS offline_issue_drafts;
DROP TABLE IF EXISTS voice_complaint_drafts;
DROP TABLE IF EXISTS jurisdictions;
DROP TABLE IF EXISTS category_translations;

ALTER TABLE users
    DROP COLUMN IF EXISTS preferred_language;
