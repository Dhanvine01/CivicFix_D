-- ============================================================================
-- Migration 013 (DOWN): Rollback Citizen Trust & Recognition Governance Schema
-- ============================================================================

DROP TRIGGER IF EXISTS trg_citizen_recognition_events_immutable ON citizen_recognition_events;
DROP TABLE IF EXISTS citizen_recognition_events;

DROP TRIGGER IF EXISTS trg_citizen_recognitions_updated_at ON citizen_recognitions;
DROP INDEX IF EXISTS uq_active_citizen_recognition;
DROP TABLE IF EXISTS citizen_recognitions;

DROP TRIGGER IF EXISTS trg_recognition_categories_updated_at ON recognition_categories;
DROP TABLE IF EXISTS recognition_categories;

DROP TRIGGER IF EXISTS trg_citizen_trust_history_immutable ON citizen_trust_history;
DROP TABLE IF EXISTS citizen_trust_history;
DROP FUNCTION IF EXISTS prevent_immutable_history_mutation();

DROP INDEX IF EXISTS idx_users_role_active;
DROP INDEX IF EXISTS idx_users_manual_trust_status;
ALTER TABLE users DROP CONSTRAINT IF EXISTS chk_users_manual_trust_status;
ALTER TABLE users
    DROP COLUMN IF EXISTS manual_trust_updated_at,
    DROP COLUMN IF EXISTS manual_trust_updated_by,
    DROP COLUMN IF EXISTS manual_trust_reason,
    DROP COLUMN IF EXISTS manual_trust_status,
    DROP COLUMN IF EXISTS locality,
    DROP COLUMN IF EXISTS profile_photo_path;
