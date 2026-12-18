-- ============================================================================
-- Migration 002 (DOWN): Rollback Departments & Issue Assignments
-- ============================================================================

DROP INDEX IF EXISTS idx_issue_assignments_dept_active;
DROP INDEX IF EXISTS idx_issue_assignments_issue_id;
DROP INDEX IF EXISTS idx_departments_jurisdiction;
DROP INDEX IF EXISTS idx_users_department_id;
DROP INDEX IF EXISTS idx_issues_department_id;

DROP TABLE IF EXISTS issue_assignments;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_users_department_id') THEN
        ALTER TABLE users DROP CONSTRAINT fk_users_department_id;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_issues_department_id') THEN
        ALTER TABLE issues DROP CONSTRAINT fk_issues_department_id;
    END IF;
END $$;

ALTER TABLE users DROP COLUMN IF EXISTS department_id;
UPDATE issues SET department_id = NULL WHERE department_id IS NOT NULL;

DROP TABLE IF EXISTS departments;
