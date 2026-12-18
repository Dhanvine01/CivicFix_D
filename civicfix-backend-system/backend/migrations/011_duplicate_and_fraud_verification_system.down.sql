-- ============================================================================
-- Migration 011 (DOWN): Rollback Duplicate Detection & Fraud Detection Tables
-- ============================================================================

DROP TABLE IF EXISTS complaint_fraud_history;
DROP TABLE IF EXISTS complaint_fraud_assessments;
DROP TABLE IF EXISTS fraud_risk_weights;
DROP TABLE IF EXISTS duplicate_candidate_matches;
DROP TABLE IF EXISTS duplicate_category_rules;

DROP INDEX IF EXISTS idx_issues_image_sha256;
DROP INDEX IF EXISTS idx_issues_image_phash;
DROP INDEX IF EXISTS idx_issues_is_demo;

ALTER TABLE issues
    DROP COLUMN IF EXISTS affected_citizen_count,
    DROP COLUMN IF EXISTS exif_present,
    DROP COLUMN IF EXISTS exif_captured_at,
    DROP COLUMN IF EXISTS exif_longitude,
    DROP COLUMN IF EXISTS exif_latitude,
    DROP COLUMN IF EXISTS image_sha256,
    DROP COLUMN IF EXISTS image_phash,
    DROP COLUMN IF EXISTS demo_group,
    DROP COLUMN IF EXISTS is_demo;

DROP INDEX IF EXISTS idx_users_is_demo;
ALTER TABLE users
    DROP COLUMN IF EXISTS is_demo;
