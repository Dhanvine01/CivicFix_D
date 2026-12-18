-- ============================================================================
-- Migration 003 (DOWN): Rollback AI Analysis, Supporters, Comments & Moderation
-- ============================================================================

DROP INDEX IF EXISTS uq_open_report_comment;
DROP INDEX IF EXISTS uq_open_report_issue;
DROP INDEX IF EXISTS idx_moderation_reports_status;
DROP INDEX IF EXISTS idx_issue_comments_user_id;
DROP INDEX IF EXISTS idx_issue_comments_issue_status;
DROP INDEX IF EXISTS idx_issue_supporters_user_id;
DROP INDEX IF EXISTS idx_issue_supporters_issue_id;
DROP INDEX IF EXISTS idx_ai_analysis_issue_id;
DROP INDEX IF EXISTS idx_ai_analysis_user_id;

DROP TABLE IF EXISTS moderation_reports;
DROP TABLE IF EXISTS issue_comments;
DROP TABLE IF EXISTS issue_supporters;
DROP TABLE IF EXISTS issue_ai_analysis;
