-- ============================================================================
-- Migration 005 (UP): Three-Level Role-Based Administration & Integrity-Protected Audit Logs
--
-- Upgrades CivicFix from two roles ('citizen', 'admin') to three active roles:
--   1. citizen
--   2. department_admin (strictly bound to exactly one active department)
--   3. super_admin      (global administrative authority)
--
-- Safety guarantees:
--   - Non-destructive: preserves all existing tables, users, complaints,
--     categories, images, status history, notifications, and V2 tables.
--   - Zero blind privilege escalation: any pre-existing 'admin' accounts are
--     quarantined (is_active = FALSE, legacy_role_migration_required = TRUE)
--     until explicitly mapped via server-side CLI (npm run migrate-admin).
--   - Database-enforced department binding & assigned_admin_id integrity.
--   - Append-only, SHA-256 hash-chained admin_audit_logs table.
-- ============================================================================

-- 1. User governance columns on users
ALTER TABLE users
    ADD COLUMN IF NOT EXISTS created_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS deactivated_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS deactivated_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS legacy_role_migration_required BOOLEAN NOT NULL DEFAULT FALSE;

-- Normalize any pre-existing citizen rows that should not hold a department_id
UPDATE users
SET department_id = NULL
WHERE role = 'citizen' AND department_id IS NOT NULL;

-- Quarantine all pre-existing legacy 'admin' accounts (NEVER auto-promote to super_admin)
UPDATE users
SET is_active = FALSE,
    deactivated_at = COALESCE(deactivated_at, NOW()),
    legacy_role_migration_required = TRUE,
    department_id = NULL,
    updated_at = NOW()
WHERE role = 'admin';

-- Update role constraint: active users may ONLY hold citizen, department_admin, or super_admin.
-- Legacy 'admin' rows may exist ONLY while inactive and awaiting explicit CLI migration.
ALTER TABLE users DROP CONSTRAINT IF EXISTS chk_users_role;
ALTER TABLE users
    ADD CONSTRAINT chk_users_role CHECK (
        role IN ('citizen', 'department_admin', 'super_admin')
        OR (role = 'admin' AND is_active = FALSE AND legacy_role_migration_required = TRUE)
    );

-- Enforce exact single-department binding for department_admin; NULL for citizen & super_admin
ALTER TABLE users DROP CONSTRAINT IF EXISTS chk_users_department_binding;
ALTER TABLE users
    ADD CONSTRAINT chk_users_department_binding CHECK (
        (role = 'department_admin' AND department_id IS NOT NULL)
        OR (role <> 'department_admin' AND department_id IS NULL)
    );

-- Enforce that active department_admin accounts always reference an active department
CREATE OR REPLACE FUNCTION validate_department_admin_binding()
RETURNS TRIGGER AS $$
DECLARE
    dept_active BOOLEAN;
BEGIN
    IF NEW.role = 'department_admin' THEN
        SELECT d.is_active INTO dept_active
        FROM departments d
        WHERE d.id = NEW.department_id;

        IF dept_active IS NULL THEN
            RAISE EXCEPTION 'Department administrator must reference a valid existing department (department_id=%).', NEW.department_id
                USING ERRCODE = '23514';
        END IF;

        IF NEW.is_active = TRUE AND dept_active IS DISTINCT FROM TRUE THEN
            RAISE EXCEPTION 'Active department administrator must be bound to an active department (department_id=%).', NEW.department_id
                USING ERRCODE = '23514';
        END IF;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_users_active_department_binding ON users;
CREATE TRIGGER trg_users_active_department_binding
BEFORE INSERT OR UPDATE OF role, department_id, is_active ON users
FOR EACH ROW
EXECUTE FUNCTION validate_department_admin_binding();

CREATE INDEX IF NOT EXISTS idx_users_role_dept_active
    ON users (role, department_id, is_active);

-- 2. Verification & department-admin assignment columns on issues
ALTER TABLE issues
    ADD COLUMN IF NOT EXISTS verified_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS assigned_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS assigned_admin_id INTEGER REFERENCES users(id) ON DELETE SET NULL;

CREATE INDEX IF NOT EXISTS idx_issues_dept_status
    ON issues (department_id, status);

CREATE INDEX IF NOT EXISTS idx_issues_assigned_admin_status
    ON issues (assigned_admin_id, status);

CREATE INDEX IF NOT EXISTS idx_issues_unassigned_queue
    ON issues (status, submitted_at DESC)
    WHERE department_id IS NULL;

-- Enforce that assigned_admin_id always references an active department_admin
-- belonging to the issue's active assigned department when assigned/reassigned.
CREATE OR REPLACE FUNCTION validate_issue_assigned_admin()
RETURNS TRIGGER AS $$
DECLARE
    admin_role VARCHAR(30);
    admin_dept_id INTEGER;
    admin_active BOOLEAN;
    dept_active BOOLEAN;
BEGIN
    IF NEW.assigned_admin_id IS NOT NULL THEN
        IF NEW.department_id IS NULL THEN
            RAISE EXCEPTION 'Cannot set assigned_admin_id without a matching department_id on issue.'
                USING ERRCODE = '23514';
        END IF;

        IF TG_OP = 'INSERT'
           OR NEW.assigned_admin_id IS DISTINCT FROM OLD.assigned_admin_id
           OR NEW.department_id IS DISTINCT FROM OLD.department_id THEN

            SELECT u.role, u.department_id, u.is_active, d.is_active
            INTO admin_role, admin_dept_id, admin_active, dept_active
            FROM users u
            LEFT JOIN departments d ON d.id = u.department_id
            WHERE u.id = NEW.assigned_admin_id;

            IF admin_role IS NULL THEN
                RAISE EXCEPTION 'assigned_admin_id=% does not exist.', NEW.assigned_admin_id
                    USING ERRCODE = '23514';
            END IF;

            IF admin_role <> 'department_admin' THEN
                RAISE EXCEPTION 'assigned_admin_id=% must hold role department_admin (found %).', NEW.assigned_admin_id, admin_role
                    USING ERRCODE = '23514';
            END IF;

            IF admin_active IS DISTINCT FROM TRUE THEN
                RAISE EXCEPTION 'assigned_admin_id=% must be an active department administrator.', NEW.assigned_admin_id
                    USING ERRCODE = '23514';
            END IF;

            IF admin_dept_id IS DISTINCT FROM NEW.department_id THEN
                RAISE EXCEPTION 'assigned_admin_id=% belongs to department % and cannot be assigned to department %.', NEW.assigned_admin_id, admin_dept_id, NEW.department_id
                    USING ERRCODE = '23514';
            END IF;

            IF dept_active IS DISTINCT FROM TRUE THEN
                RAISE EXCEPTION 'Target department % must be active for assignment.', NEW.department_id
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_issues_validate_assigned_admin ON issues;
CREATE TRIGGER trg_issues_validate_assigned_admin
BEFORE INSERT OR UPDATE OF assigned_admin_id, department_id ON issues
FOR EACH ROW
EXECUTE FUNCTION validate_issue_assigned_admin();

-- 3. Reassignment history extensions & single-active-assignment guarantee on issue_assignments
ALTER TABLE issue_assignments
    ADD COLUMN IF NOT EXISTS assignment_type VARCHAR(20) NOT NULL DEFAULT 'initial',
    ADD COLUMN IF NOT EXISTS previous_department_id INTEGER REFERENCES departments(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS previous_assigned_to_user_id INTEGER REFERENCES users(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS reason TEXT;

ALTER TABLE issue_assignments DROP CONSTRAINT IF EXISTS chk_issue_assignments_type;
ALTER TABLE issue_assignments
    ADD CONSTRAINT chk_issue_assignments_type CHECK (assignment_type IN ('initial', 'reassignment'));

-- Deduplicate any pre-existing overlapping active rows before adding partial unique index
WITH ranked_active AS (
    SELECT id,
           ROW_NUMBER() OVER (PARTITION BY issue_id ORDER BY assigned_at DESC, id DESC) AS rn
    FROM issue_assignments
    WHERE is_active = TRUE
)
UPDATE issue_assignments
SET is_active = FALSE,
    unassigned_at = COALESCE(unassigned_at, NOW())
WHERE id IN (SELECT id FROM ranked_active WHERE rn > 1);

CREATE UNIQUE INDEX IF NOT EXISTS uq_issue_assignments_active_issue
    ON issue_assignments (issue_id)
    WHERE is_active = TRUE;

CREATE INDEX IF NOT EXISTS idx_issue_assignments_assigned_to
    ON issue_assignments (assigned_to_user_id, is_active);

CREATE OR REPLACE FUNCTION validate_issue_assignment_record()
RETURNS TRIGGER AS $$
DECLARE
    admin_role VARCHAR(30);
    admin_dept_id INTEGER;
    admin_active BOOLEAN;
    dept_active BOOLEAN;
BEGIN
    IF NEW.is_active = TRUE THEN
        SELECT d.is_active INTO dept_active
        FROM departments d
        WHERE d.id = NEW.department_id;

        IF dept_active IS DISTINCT FROM TRUE THEN
            RAISE EXCEPTION 'Active issue assignment must reference an active department (department_id=%).', NEW.department_id
                USING ERRCODE = '23514';
        END IF;

        IF NEW.assigned_to_user_id IS NOT NULL AND (
            TG_OP = 'INSERT'
            OR NEW.assigned_to_user_id IS DISTINCT FROM OLD.assigned_to_user_id
            OR NEW.department_id IS DISTINCT FROM OLD.department_id
            OR NEW.is_active IS DISTINCT FROM OLD.is_active
        ) THEN
            SELECT u.role, u.department_id, u.is_active
            INTO admin_role, admin_dept_id, admin_active
            FROM users u
            WHERE u.id = NEW.assigned_to_user_id;

            IF admin_role IS NULL OR admin_role <> 'department_admin' OR admin_active IS DISTINCT FROM TRUE THEN
                RAISE EXCEPTION 'assigned_to_user_id=% must reference an active department_admin.', NEW.assigned_to_user_id
                    USING ERRCODE = '23514';
            END IF;

            IF admin_dept_id IS DISTINCT FROM NEW.department_id THEN
                RAISE EXCEPTION 'assigned_to_user_id=% does not belong to department %.', NEW.assigned_to_user_id, NEW.department_id
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_issue_assignments_validate_assignee ON issue_assignments;
CREATE TRIGGER trg_issue_assignments_validate_assignee
BEFORE INSERT OR UPDATE OF assigned_to_user_id, department_id, is_active ON issue_assignments
FOR EACH ROW
EXECUTE FUNCTION validate_issue_assignment_record();

-- 4. Table #17: Append-only, SHA-256 hash-chained admin_audit_logs
CREATE TABLE IF NOT EXISTS admin_audit_logs (
    id SERIAL PRIMARY KEY,
    sequence_no BIGSERIAL NOT NULL UNIQUE,
    actor_user_id INTEGER REFERENCES users(id) ON DELETE SET NULL,
    actor_role VARCHAR(30) NOT NULL,
    action VARCHAR(80) NOT NULL,
    target_type VARCHAR(40) NOT NULL,
    target_id INTEGER,
    department_id INTEGER REFERENCES departments(id) ON DELETE SET NULL,
    summary TEXT NOT NULL,
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
    ip_address VARCHAR(64),
    previous_hash CHAR(64) NOT NULL,
    entry_hash CHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_admin_audit_prev_hash_hex CHECK (previous_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_admin_audit_entry_hash_hex CHECK (entry_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_admin_audit_action_nonempty CHECK (LENGTH(TRIM(action)) > 0),
    CONSTRAINT chk_admin_audit_summary_nonempty CHECK (LENGTH(TRIM(summary)) > 0)
);

CREATE INDEX IF NOT EXISTS idx_admin_audit_logs_created_at
    ON admin_audit_logs (created_at DESC, sequence_no DESC);

CREATE INDEX IF NOT EXISTS idx_admin_audit_logs_actor
    ON admin_audit_logs (actor_user_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_admin_audit_logs_target
    ON admin_audit_logs (target_type, target_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_admin_audit_logs_department
    ON admin_audit_logs (department_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_admin_audit_logs_action
    ON admin_audit_logs (action, created_at DESC);

-- Prevent ordinary application operations from updating or deleting audit records
CREATE OR REPLACE FUNCTION prevent_admin_audit_log_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'admin_audit_logs is append-only; UPDATE and DELETE operations are prohibited.'
        USING ERRCODE = '42501';
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_admin_audit_logs_immutable ON admin_audit_logs;
CREATE TRIGGER trg_admin_audit_logs_immutable
BEFORE UPDATE OR DELETE ON admin_audit_logs
FOR EACH ROW
EXECUTE FUNCTION prevent_admin_audit_log_mutation();
