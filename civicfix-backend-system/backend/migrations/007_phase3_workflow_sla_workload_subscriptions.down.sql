-- ============================================================================
-- Migration 007 (DOWN): Rollback Phase 3 — Government Workflow & Automation
-- ============================================================================

DELETE FROM system_settings
WHERE setting_key IN (
    'sla_warning_threshold_percent',
    'prediction_min_historical_issues',
    'prediction_lookback_days',
    'prediction_cluster_radius_meters'
);

DROP TABLE IF EXISTS citizen_subscriptions;

ALTER TABLE issue_assignments
    DROP COLUMN IF EXISTS suggestion_metadata;

ALTER TABLE users
    DROP CONSTRAINT IF EXISTS chk_users_max_active_assignments,
    DROP COLUMN IF EXISTS is_available_for_assignment,
    DROP COLUMN IF EXISTS max_active_assignments;

DROP INDEX IF EXISTS idx_issues_sla_due;
DROP TABLE IF EXISTS sla_events;

ALTER TABLE issues
    DROP CONSTRAINT IF EXISTS chk_issues_sla_status,
    DROP COLUMN IF EXISTS sla_status,
    DROP COLUMN IF EXISTS sla_breached_at,
    DROP COLUMN IF EXISTS sla_warning_sent_at,
    DROP COLUMN IF EXISTS resolution_due_at,
    DROP COLUMN IF EXISTS first_response_at,
    DROP COLUMN IF EXISTS first_response_due_at,
    DROP COLUMN IF EXISTS sla_target_hours,
    DROP COLUMN IF EXISTS sla_policy_id;

DROP TABLE IF EXISTS sla_policies;
