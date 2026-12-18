-- ============================================================================
-- CivicFix PostgreSQL Database Constraints
-- File: database/constraints.sql
-- Purpose: Idempotent CHECK and UNIQUE constraints enforcing domain rules,
--          coordinate ranges, valid statuses, roles, and duplicate escalation
--          prevention.
-- ============================================================================

DO $$
BEGIN
    -- users: enforce valid roles
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_users_role'
    ) THEN
        ALTER TABLE users
        ADD CONSTRAINT chk_users_role
        CHECK (role IN ('citizen', 'admin'));
    END IF;

    -- users: enforce non-blank name and email
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_users_name_nonempty'
    ) THEN
        ALTER TABLE users
        ADD CONSTRAINT chk_users_name_nonempty
        CHECK (LENGTH(TRIM(name)) > 0);
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_users_email_nonempty'
    ) THEN
        ALTER TABLE users
        ADD CONSTRAINT chk_users_email_nonempty
        CHECK (LENGTH(TRIM(email)) > 3);
    END IF;

    -- categories: enforce non-blank category_name
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_categories_name_nonempty'
    ) THEN
        ALTER TABLE categories
        ADD CONSTRAINT chk_categories_name_nonempty
        CHECK (LENGTH(TRIM(category_name)) > 0);
    END IF;

    -- issues: enforce valid workflow statuses
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_status'
    ) THEN
        ALTER TABLE issues
        ADD CONSTRAINT chk_issues_status
        CHECK (status IN ('Pending', 'In Progress', 'Resolved', 'Rejected', 'Escalated'));
    END IF;

    -- issues: enforce valid GPS coordinate bounds
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_latitude_range'
    ) THEN
        ALTER TABLE issues
        ADD CONSTRAINT chk_issues_latitude_range
        CHECK (latitude >= -90.0 AND latitude <= 90.0);
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_longitude_range'
    ) THEN
        ALTER TABLE issues
        ADD CONSTRAINT chk_issues_longitude_range
        CHECK (longitude >= -180.0 AND longitude <= 180.0);
    END IF;

    -- issues: enforce non-blank title, description, address
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_title_nonempty'
    ) THEN
        ALTER TABLE issues
        ADD CONSTRAINT chk_issues_title_nonempty
        CHECK (LENGTH(TRIM(title)) > 0);
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_description_nonempty'
    ) THEN
        ALTER TABLE issues
        ADD CONSTRAINT chk_issues_description_nonempty
        CHECK (LENGTH(TRIM(description)) > 0);
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_address_nonempty'
    ) THEN
        ALTER TABLE issues
        ADD CONSTRAINT chk_issues_address_nonempty
        CHECK (LENGTH(TRIM(address)) > 0);
    END IF;

    -- issue_status_history: enforce valid status values
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_history_previous_status'
    ) THEN
        ALTER TABLE issue_status_history
        ADD CONSTRAINT chk_history_previous_status
        CHECK (
            previous_status IS NULL
            OR previous_status IN ('Pending', 'In Progress', 'Resolved', 'Rejected', 'Escalated')
        );
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_history_new_status'
    ) THEN
        ALTER TABLE issue_status_history
        ADD CONSTRAINT chk_history_new_status
        CHECK (new_status IN ('Pending', 'In Progress', 'Resolved', 'Rejected', 'Escalated'));
    END IF;

    -- notifications: enforce non-blank title and message
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_notifications_title_nonempty'
    ) THEN
        ALTER TABLE notifications
        ADD CONSTRAINT chk_notifications_title_nonempty
        CHECK (LENGTH(TRIM(title)) > 0);
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_notifications_message_nonempty'
    ) THEN
        ALTER TABLE notifications
        ADD CONSTRAINT chk_notifications_message_nonempty
        CHECK (LENGTH(TRIM(message)) > 0);
    END IF;

    -- escalation_logs: enforce positive escalation level and prevent duplicates per level
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_escalation_level_positive'
    ) THEN
        ALTER TABLE escalation_logs
        ADD CONSTRAINT chk_escalation_level_positive
        CHECK (escalation_level >= 1);
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'uq_escalation_logs_issue_level'
    ) THEN
        ALTER TABLE escalation_logs
        ADD CONSTRAINT uq_escalation_logs_issue_level
        UNIQUE (issue_id, escalation_level);
    END IF;

    -- system_settings: enforce non-blank key
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_system_settings_key_nonempty'
    ) THEN
        ALTER TABLE system_settings
        ADD CONSTRAINT chk_system_settings_key_nonempty
        CHECK (LENGTH(TRIM(setting_key)) > 0);
    END IF;
END $$;
