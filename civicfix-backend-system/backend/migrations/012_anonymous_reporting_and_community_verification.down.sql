-- ============================================================================
-- Migration 012 (DOWN): Rollback Anonymous Flag & Community Verification Table
-- ============================================================================

DROP TRIGGER IF EXISTS trg_community_verifications_updated_at ON community_verifications;
DROP TABLE IF EXISTS community_verifications;
DROP INDEX IF EXISTS idx_issues_is_anonymous;
ALTER TABLE issues DROP COLUMN IF EXISTS is_anonymous;
