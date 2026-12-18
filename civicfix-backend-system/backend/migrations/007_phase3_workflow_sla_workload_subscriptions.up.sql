-- ============================================================================
-- Migration 007 (UP): Phase 3 — Government Workflow & Automation (Features 15-18)
--
-- Implements additive, non-destructive PostgreSQL structures for:
--   15. SLA Management (configurable deadlines by department, category, severity;
--       first-response & resolution deadlines, pre-deadline warning alerts,
--       overdue breach history integrated with the single escalation scheduler)
--   16. Automatic Workload Balancing (admin capacity/availability metadata &
--       persisted workload suggestion telemetry; Super Admin keeps final authority)
--   17. Predictive Issue Detection (configurable minimum-history thresholds in
--       system_settings; predictions derived from live historical complaints)
--   18. Citizen Subscriptions (issue, locality, and department subscriptions with
--       access control and automatic update notifications)
-- ============================================================================

-- 1. SLA Policies table (Feature 15)
CREATE TABLE IF NOT EXISTS sla_policies (
    id SERIAL PRIMARY KEY,
    name VARCHAR(150) NOT NULL UNIQUE,
    department_id INTEGER REFERENCES departments(id) ON DELETE CASCADE,
    category_id INTEGER REFERENCES categories(id) ON DELETE CASCADE,
    severity_level VARCHAR(20),
    first_response_hours INTEGER NOT NULL DEFAULT 24,
    in_progress_hours INTEGER NOT NULL DEFAULT 36,
    resolution_hours INTEGER NOT NULL DEFAULT 72,
    warning_threshold_percent INTEGER NOT NULL DEFAULT 75,
    escalation_level INTEGER NOT NULL DEFAULT 1,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_sla_policies_severity CHECK (
        severity_level IS NULL OR severity_level IN ('Low', 'Medium', 'High', 'Critical')
    ),
    CONSTRAINT chk_sla_policies_hours_positive CHECK (
        first_response_hours > 0
        AND in_progress_hours > 0
        AND resolution_hours > 0
        AND first_response_hours <= resolution_hours
    ),
    CONSTRAINT chk_sla_policies_warning_pct CHECK (
        warning_threshold_percent BETWEEN 10 AND 99
    )
);

CREATE INDEX IF NOT EXISTS idx_sla_policies_lookup
    ON sla_policies (is_active, department_id, category_id, severity_level);

-- Seed default configurable SLA policies by severity tier & department
INSERT INTO sla_policies (
    name, department_id, category_id, severity_level,
    first_response_hours, in_progress_hours, resolution_hours, warning_threshold_percent, is_active
)
VALUES
    ('Global Critical Severity SLA', NULL, NULL, 'Critical', 6, 12, 24, 75, TRUE),
    ('Global High Severity SLA', NULL, NULL, 'High', 12, 24, 48, 75, TRUE),
    ('Global Medium Severity SLA', NULL, NULL, 'Medium', 24, 36, 72, 75, TRUE),
    ('Global Low Severity SLA', NULL, NULL, 'Low', 24, 48, 96, 80, TRUE)
ON CONFLICT (name) DO NOTHING;

-- 2. SLA Tracking columns on issues & SLA events audit log (Feature 15)
ALTER TABLE issues
    ADD COLUMN IF NOT EXISTS sla_policy_id INTEGER REFERENCES sla_policies(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS sla_target_hours INTEGER,
    ADD COLUMN IF NOT EXISTS first_response_due_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS first_response_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS resolution_due_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS sla_warning_sent_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS sla_breached_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS sla_status VARCHAR(30) NOT NULL DEFAULT 'on_track';

-- Backfill SLA deadlines for existing issues based on department sla_hours or 72h default
UPDATE issues i
SET sla_target_hours = COALESCE(
        (SELECT d.sla_hours FROM departments d WHERE d.id = i.department_id),
        72
    ),
    first_response_due_at = COALESCE(
        i.first_response_due_at,
        i.submitted_at + INTERVAL '24 hours'
    ),
    first_response_at = COALESCE(
        i.first_response_at,
        i.verified_at,
        i.assigned_at,
        i.in_progress_at,
        i.resolved_at
    ),
    resolution_due_at = COALESCE(
        i.resolution_due_at,
        i.submitted_at + (
            COALESCE(
                (SELECT d.sla_hours FROM departments d WHERE d.id = i.department_id),
                72
            ) * INTERVAL '1 hour'
        )
    )
WHERE i.resolution_due_at IS NULL OR i.sla_target_hours IS NULL;

CREATE TABLE IF NOT EXISTS sla_events (
    id SERIAL PRIMARY KEY,
    issue_id INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
    sla_policy_id INTEGER REFERENCES sla_policies(id) ON DELETE SET NULL,
    event_type VARCHAR(40) NOT NULL,
    threshold_hours NUMERIC(8, 2),
    elapsed_hours NUMERIC(8, 2),
    details TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_sla_events_type CHECK (
        event_type IN (
            'sla_assigned',
            'pre_deadline_warning',
            'first_response_breach',
            'resolution_breach',
            'sla_met_resolved',
            'sla_recalculated'
        )
    )
);

CREATE INDEX IF NOT EXISTS idx_sla_events_issue
    ON sla_events (issue_id, created_at ASC);

CREATE INDEX IF NOT EXISTS idx_issues_sla_due
    ON issues (status, resolution_due_at ASC);

-- 3. Automatic Workload Balancing columns on users & issue_assignments (Feature 16)
ALTER TABLE users
    ADD COLUMN IF NOT EXISTS max_active_assignments INTEGER NOT NULL DEFAULT 15,
    ADD COLUMN IF NOT EXISTS is_available_for_assignment BOOLEAN NOT NULL DEFAULT TRUE;

ALTER TABLE issue_assignments
    ADD COLUMN IF NOT EXISTS suggestion_metadata JSONB;

-- 4. Citizen Subscriptions table (Feature 18)
CREATE TABLE IF NOT EXISTS citizen_subscriptions (
    id SERIAL PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    subscription_type VARCHAR(20) NOT NULL,
    issue_id INTEGER REFERENCES issues(id) ON DELETE CASCADE,
    locality VARCHAR(150),
    department_id INTEGER REFERENCES departments(id) ON DELETE CASCADE,
    notify_on_status_change BOOLEAN NOT NULL DEFAULT TRUE,
    notify_on_new_issues BOOLEAN NOT NULL DEFAULT TRUE,
    notify_on_resolution BOOLEAN NOT NULL DEFAULT TRUE,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_citizen_subscriptions_type CHECK (
        (subscription_type = 'issue' AND issue_id IS NOT NULL AND locality IS NULL AND department_id IS NULL)
        OR (subscription_type = 'locality' AND locality IS NOT NULL AND LENGTH(TRIM(locality)) > 0 AND issue_id IS NULL AND department_id IS NULL)
        OR (subscription_type = 'department' AND department_id IS NOT NULL AND issue_id IS NULL AND locality IS NULL)
    )
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_citizen_sub_issue
    ON citizen_subscriptions (user_id, issue_id)
    WHERE subscription_type = 'issue';

CREATE UNIQUE INDEX IF NOT EXISTS uq_citizen_sub_locality
    ON citizen_subscriptions (user_id, LOWER(TRIM(locality)))
    WHERE subscription_type = 'locality';

CREATE UNIQUE INDEX IF NOT EXISTS uq_citizen_sub_department
    ON citizen_subscriptions (user_id, department_id)
    WHERE subscription_type = 'department';

CREATE INDEX IF NOT EXISTS idx_citizen_sub_lookup_issue
    ON citizen_subscriptions (issue_id, is_active)
    WHERE subscription_type = 'issue';

CREATE INDEX IF NOT EXISTS idx_citizen_sub_lookup_locality
    ON citizen_subscriptions (LOWER(TRIM(locality)), is_active)
    WHERE subscription_type = 'locality';

CREATE INDEX IF NOT EXISTS idx_citizen_sub_lookup_dept
    ON citizen_subscriptions (department_id, is_active)
    WHERE subscription_type = 'department';

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_sla_status') THEN
        ALTER TABLE issues
            ADD CONSTRAINT chk_issues_sla_status
            CHECK (sla_status IN ('on_track', 'at_risk', 'breached', 'met', 'resolved_late'));
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_users_max_active_assignments') THEN
        ALTER TABLE users
            ADD CONSTRAINT chk_users_max_active_assignments
            CHECK (max_active_assignments >= 1 AND max_active_assignments <= 500);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'trg_sla_policies_updated_at') THEN
        CREATE TRIGGER trg_sla_policies_updated_at
        BEFORE UPDATE ON sla_policies
        FOR EACH ROW
        EXECUTE FUNCTION set_updated_at_timestamp();
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'trg_citizen_subscriptions_updated_at') THEN
        CREATE TRIGGER trg_citizen_subscriptions_updated_at
        BEFORE UPDATE ON citizen_subscriptions
        FOR EACH ROW
        EXECUTE FUNCTION set_updated_at_timestamp();
    END IF;
END $$;

-- 5. Predictive Issue Detection & SLA settings (Feature 15 & 17)
INSERT INTO system_settings (setting_key, setting_value)
VALUES
    ('sla_warning_threshold_percent', '75'),
    ('prediction_min_historical_issues', '3'),
    ('prediction_lookback_days', '180'),
    ('prediction_cluster_radius_meters', '350')
ON CONFLICT (setting_key) DO NOTHING;
