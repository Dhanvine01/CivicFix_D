-- ============================================================================
-- Migration 005 (DOWN): Safe, Archive-Backed Rollback of Three-Level RBAC
--
-- IMPORTANT SECURITY & DATA-PRESERVATION RULES:
--   1. NOT LOSSLESS WITHOUT A VERIFIED BACKUP:
--      Reverting to the two-role schema disables three-level role enforcement
--      and removes V3-specific live columns on users, issues, and issue_assignments.
--      Operators MUST take and verify a full pg_dump backup BEFORE executing rollback.
--   2. ZERO PRIVILEGE ESCALATION:
--      NEVER reactivates legacy admin accounts.
--      NEVER converts department_admin or super_admin into active generic admin accounts.
--      ALL administrative accounts are explicitly forced to is_active = FALSE
--      until an operator explicitly reviews and re-authorizes them.
--   3. GOVERNANCE & AUDIT PRESERVATION:
--      - Preserves admin_audit_logs AND its append-only immutability trigger IN PLACE
--        (never drops historical audit records).
--      - Snapshots all V3 user role bindings, issue verification/assignment references,
--        and reassignment reasons/history into rbac_v3_rollback_archive before
--        removing V3 columns from live tables.
--      - Leaves all 16 pre-existing tables, citizen accounts, complaints, categories,
--        images, status history, and notifications completely intact.
-- ============================================================================

-- 1. Archive table for preserving V3 governance metadata across rollback
CREATE TABLE IF NOT EXISTS rbac_v3_rollback_archive (
    id SERIAL PRIMARY KEY,
    rolled_back_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    snapshot_type VARCHAR(60) NOT NULL,
    record_count INTEGER NOT NULL DEFAULT 0,
    payload JSONB NOT NULL DEFAULT '[]'::jsonb
);

-- Snapshot all non-citizen user accounts and their exact V3 role/department bindings
INSERT INTO rbac_v3_rollback_archive (snapshot_type, record_count, payload)
SELECT
    'users_admin_roles',
    COUNT(*)::INTEGER,
    COALESCE(
        JSONB_AGG(
            JSONB_BUILD_OBJECT(
                'user_id', u.id,
                'email', u.email,
                'name', u.name,
                'previous_role', u.role,
                'department_id', u.department_id,
                'was_active', u.is_active,
                'created_by', u.created_by,
                'deactivated_at', u.deactivated_at,
                'deactivated_by', u.deactivated_by,
                'legacy_role_migration_required', u.legacy_role_migration_required
            )
            ORDER BY u.id
        ),
        '[]'::jsonb
    )
FROM users u
WHERE u.role <> 'citizen';

-- Snapshot issue verification & department-admin assignment metadata
INSERT INTO rbac_v3_rollback_archive (snapshot_type, record_count, payload)
SELECT
    'issues_v3_assignment_metadata',
    COUNT(*)::INTEGER,
    COALESCE(
        JSONB_AGG(
            JSONB_BUILD_OBJECT(
                'issue_id', i.id,
                'complaint_reference', i.complaint_reference,
                'department_id', i.department_id,
                'verified_by', i.verified_by,
                'assigned_by', i.assigned_by,
                'assigned_admin_id', i.assigned_admin_id
            )
            ORDER BY i.id
        ),
        '[]'::jsonb
    )
FROM issues i
WHERE i.verified_by IS NOT NULL
   OR i.assigned_by IS NOT NULL
   OR i.assigned_admin_id IS NOT NULL;

-- Snapshot issue_assignments V3 reassignment history metadata
INSERT INTO rbac_v3_rollback_archive (snapshot_type, record_count, payload)
SELECT
    'issue_assignments_v3_reassignment_metadata',
    COUNT(*)::INTEGER,
    COALESCE(
        JSONB_AGG(
            JSONB_BUILD_OBJECT(
                'assignment_id', a.id,
                'issue_id', a.issue_id,
                'department_id', a.department_id,
                'assigned_to_user_id', a.assigned_to_user_id,
                'assignment_type', a.assignment_type,
                'previous_department_id', a.previous_department_id,
                'previous_assigned_to_user_id', a.previous_assigned_to_user_id,
                'reason', a.reason,
                'is_active', a.is_active
            )
            ORDER BY a.id
        ),
        '[]'::jsonb
    )
FROM issue_assignments a
WHERE a.assignment_type <> 'initial'
   OR a.previous_department_id IS NOT NULL
   OR a.previous_assigned_to_user_id IS NOT NULL
   OR a.reason IS NOT NULL;

-- 2. Intentionally KEEP admin_audit_logs and trg_admin_audit_logs_immutable IN PLACE
--    so historical governance audit records and their hash chain are never destroyed.

-- 3. Drop V3 triggers and constraints on live operational tables
DROP TRIGGER IF EXISTS trg_issue_assignments_validate_assignee ON issue_assignments;
DROP FUNCTION IF EXISTS validate_issue_assignment_record();

DROP TRIGGER IF EXISTS trg_issues_validate_assigned_admin ON issues;
DROP FUNCTION IF EXISTS validate_issue_assigned_admin();

DROP TRIGGER IF EXISTS trg_users_active_department_binding ON users;
DROP FUNCTION IF EXISTS validate_department_admin_binding();

ALTER TABLE users DROP CONSTRAINT IF EXISTS chk_users_department_binding;
ALTER TABLE users DROP CONSTRAINT IF EXISTS chk_users_role;
ALTER TABLE issue_assignments DROP CONSTRAINT IF EXISTS chk_issue_assignments_type;

-- 4. ZERO PRIVILEGE ESCALATION:
--    Force EVERY non-citizen administrative account to is_active = FALSE.
--    Neither legacy admins, department_admins, nor super_admins may remain active
--    under the legacy two-role authorization model until manually reviewed & authorized.
--    Note: users.department_id (from Migration 002) is preserved as reference metadata.
UPDATE users
SET is_active = FALSE,
    role = 'admin',
    updated_at = NOW()
WHERE role IN ('super_admin', 'department_admin', 'admin');

-- Restore V2 two-role constraint (citizens active; all admin rows forced inactive above)
ALTER TABLE users
    ADD CONSTRAINT chk_users_role CHECK (role IN ('citizen', 'admin'));

-- 5. Drop only Migration 005 indexes & columns (all V1/V2 columns remain intact)
DROP INDEX IF EXISTS uq_issue_assignments_active_issue;
DROP INDEX IF EXISTS idx_issue_assignments_assigned_to;
DROP INDEX IF EXISTS idx_issues_unassigned_queue;
DROP INDEX IF EXISTS idx_issues_assigned_admin_status;
DROP INDEX IF EXISTS idx_issues_dept_status;
DROP INDEX IF EXISTS idx_users_role_dept_active;

ALTER TABLE issue_assignments
    DROP COLUMN IF EXISTS reason,
    DROP COLUMN IF EXISTS previous_assigned_to_user_id,
    DROP COLUMN IF EXISTS previous_department_id,
    DROP COLUMN IF EXISTS assignment_type;

ALTER TABLE issues
    DROP COLUMN IF EXISTS assigned_admin_id,
    DROP COLUMN IF EXISTS assigned_by,
    DROP COLUMN IF EXISTS verified_by;

ALTER TABLE users
    DROP COLUMN IF EXISTS legacy_role_migration_required,
    DROP COLUMN IF EXISTS deactivated_by,
    DROP COLUMN IF EXISTS deactivated_at,
    DROP COLUMN IF EXISTS created_by;
