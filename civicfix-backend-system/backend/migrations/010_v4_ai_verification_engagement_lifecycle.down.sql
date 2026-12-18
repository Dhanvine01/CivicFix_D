-- ============================================================================
-- Migration 010 (DOWN): Rollback V4 AI, Verification, Linking, Lifecycle & Achievements
-- ============================================================================

DROP TABLE IF EXISTS user_achievements CASCADE;
DROP TABLE IF EXISTS achievement_definitions CASCADE;
DROP TABLE IF EXISTS complaint_trust_assessments CASCADE;
DROP TABLE IF EXISTS verification_score_weights CASCADE;
DROP TABLE IF EXISTS issue_verification_requests CASCADE;
DROP TABLE IF EXISTS issue_field_inspections CASCADE;
DROP TABLE IF EXISTS issue_lifecycle_milestones CASCADE;
DROP TABLE IF EXISTS complaint_links CASCADE;
DROP TABLE IF EXISTS issue_ai_summaries CASCADE;
DROP TABLE IF EXISTS ai_description_improvements CASCADE;

DELETE FROM contribution_rules
WHERE action_code IN ('SUPPORTING_EVIDENCE_ACCEPTED', 'HELPFUL_COMMUNITY_CONTRIBUTION');

DROP INDEX IF EXISTS uq_notifications_user_dedup;
ALTER TABLE notifications
    DROP COLUMN IF EXISTS dedup_key;
