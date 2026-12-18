-- ============================================================================
-- Migration 004 (DOWN): Rollback Resolution Evidence, Feedback & Settings
-- ============================================================================

DELETE FROM system_settings
WHERE setting_key IN (
    'duplicate_radius_meters',
    'duplicate_time_window_days',
    'recurring_radius_meters',
    'recurring_window_days',
    'recurring_min_occurrences',
    'priority_weight_severity',
    'priority_weight_supporters',
    'priority_weight_recurrence',
    'priority_weight_safety'
);

DROP INDEX IF EXISTS idx_issue_feedback_user_id;
DROP INDEX IF EXISTS idx_issue_feedback_department_id;
DROP INDEX IF EXISTS idx_issue_feedback_issue_id;
DROP INDEX IF EXISTS idx_resolution_evidence_status;
DROP INDEX IF EXISTS idx_resolution_evidence_issue_id;

DROP TABLE IF EXISTS issue_feedback;
DROP TABLE IF EXISTS issue_resolution_evidence;
