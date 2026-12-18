-- ============================================================================
-- CivicFix PostgreSQL Indexes
-- File: database/indexes.sql
-- Purpose: Idempotent indexes on frequently queried, filtered, sorted,
--          and joined columns.
-- ============================================================================

-- Users indexes
CREATE INDEX IF NOT EXISTS idx_users_email
    ON users (email);

CREATE UNIQUE INDEX IF NOT EXISTS idx_users_email_lower
    ON users (LOWER(email));

CREATE INDEX IF NOT EXISTS idx_users_role
    ON users (role);

-- Issues indexes
CREATE INDEX IF NOT EXISTS idx_issues_user_id
    ON issues (user_id);

CREATE INDEX IF NOT EXISTS idx_issues_category_id
    ON issues (category_id);

CREATE INDEX IF NOT EXISTS idx_issues_status
    ON issues (status);

CREATE INDEX IF NOT EXISTS idx_issues_submitted_at
    ON issues (submitted_at DESC);

CREATE INDEX IF NOT EXISTS idx_issues_resolved_at
    ON issues (resolved_at DESC)
    WHERE resolved_at IS NOT NULL;

-- Composite index for escalation scans and overdue queries
CREATE INDEX IF NOT EXISTS idx_issues_status_submitted_at
    ON issues (status, submitted_at ASC);

-- Spatial bounding-box index for location-based queries
CREATE INDEX IF NOT EXISTS idx_issues_lat_lng
    ON issues (latitude, longitude);

-- Issue status history indexes
CREATE INDEX IF NOT EXISTS idx_issue_status_history_issue_id
    ON issue_status_history (issue_id);

CREATE INDEX IF NOT EXISTS idx_issue_status_history_issue_created
    ON issue_status_history (issue_id, created_at ASC);

-- Notifications indexes
CREATE INDEX IF NOT EXISTS idx_notifications_user_id
    ON notifications (user_id);

CREATE INDEX IF NOT EXISTS idx_notifications_user_unread
    ON notifications (user_id, is_read, created_at DESC);

-- Escalation logs indexes
CREATE INDEX IF NOT EXISTS idx_escalation_logs_issue_id
    ON escalation_logs (issue_id);

CREATE INDEX IF NOT EXISTS idx_escalation_logs_escalated_at
    ON escalation_logs (escalated_at DESC);
