-- ============================================================================
-- Migration 001 (DOWN): Rollback Expanded Issue Workflow & Metadata Columns
-- Maps expanded statuses safely back to legacy statuses before tightening CHECK.
-- ============================================================================

UPDATE issues SET status = 'Pending' WHERE status IN ('Verified', 'Assigned');
UPDATE issues SET status = 'Resolved' WHERE status = 'Closed';

UPDATE issue_status_history SET previous_status = 'Pending' WHERE previous_status IN ('Verified', 'Assigned');
UPDATE issue_status_history SET previous_status = 'Resolved' WHERE previous_status = 'Closed';
UPDATE issue_status_history SET new_status = 'Pending' WHERE new_status IN ('Verified', 'Assigned');
UPDATE issue_status_history SET new_status = 'Resolved' WHERE new_status = 'Closed';

DROP INDEX IF EXISTS idx_issues_share_token;
DROP INDEX IF EXISTS idx_issues_supporter_count;
DROP INDEX IF EXISTS idx_issues_public_submitted;
DROP INDEX IF EXISTS idx_issues_priority_level;
DROP INDEX IF EXISTS idx_issues_priority_score;
DROP INDEX IF EXISTS idx_issues_locality_lower;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'uq_issues_share_token') THEN
        ALTER TABLE issues DROP CONSTRAINT uq_issues_share_token;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_nonnegative_counts') THEN
        ALTER TABLE issues DROP CONSTRAINT chk_issues_nonnegative_counts;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_priority_score_range') THEN
        ALTER TABLE issues DROP CONSTRAINT chk_issues_priority_score_range;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_public_safety_impact') THEN
        ALTER TABLE issues DROP CONSTRAINT chk_issues_public_safety_impact;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_priority_level') THEN
        ALTER TABLE issues DROP CONSTRAINT chk_issues_priority_level;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_severity_level') THEN
        ALTER TABLE issues DROP CONSTRAINT chk_issues_severity_level;
    END IF;

    IF EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_status') THEN
        ALTER TABLE issues DROP CONSTRAINT chk_issues_status;
    END IF;
    ALTER TABLE issues
        ADD CONSTRAINT chk_issues_status
        CHECK (status IN ('Pending', 'In Progress', 'Resolved', 'Rejected', 'Escalated'));

    IF EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_history_previous_status') THEN
        ALTER TABLE issue_status_history DROP CONSTRAINT chk_history_previous_status;
    END IF;
    ALTER TABLE issue_status_history
        ADD CONSTRAINT chk_history_previous_status
        CHECK (
            previous_status IS NULL
            OR previous_status IN ('Pending', 'In Progress', 'Resolved', 'Rejected', 'Escalated')
        );

    IF EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_history_new_status') THEN
        ALTER TABLE issue_status_history DROP CONSTRAINT chk_history_new_status;
    END IF;
    ALTER TABLE issue_status_history
        ADD CONSTRAINT chk_history_new_status
        CHECK (new_status IN ('Pending', 'In Progress', 'Resolved', 'Rejected', 'Escalated'));
END $$;

ALTER TABLE issues
    DROP COLUMN IF EXISTS share_token,
    DROP COLUMN IF EXISTS is_public,
    DROP COLUMN IF EXISTS closed_at,
    DROP COLUMN IF EXISTS in_progress_at,
    DROP COLUMN IF EXISTS assigned_at,
    DROP COLUMN IF EXISTS verified_at,
    DROP COLUMN IF EXISTS department_id,
    DROP COLUMN IF EXISTS reopen_count,
    DROP COLUMN IF EXISTS comment_count,
    DROP COLUMN IF EXISTS supporter_count,
    DROP COLUMN IF EXISTS priority_level,
    DROP COLUMN IF EXISTS priority_score,
    DROP COLUMN IF EXISTS public_safety_impact,
    DROP COLUMN IF EXISTS severity_level,
    DROP COLUMN IF EXISTS locality;
