-- ============================================================================
-- Migration 002 (UP): Departments & Issue Assignments (Feature 7)
-- Supports department performance analytics & future jurisdiction expansion.
-- ============================================================================

CREATE TABLE IF NOT EXISTS departments (
    id SERIAL PRIMARY KEY,
    name VARCHAR(150) NOT NULL UNIQUE,
    code VARCHAR(40) NOT NULL UNIQUE,
    description TEXT,
    jurisdiction VARCHAR(150) NOT NULL DEFAULT 'City-Wide',
    contact_email VARCHAR(255),
    contact_phone VARCHAR(30),
    sla_hours INTEGER NOT NULL DEFAULT 72,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_departments_sla_positive') THEN
        ALTER TABLE departments
            ADD CONSTRAINT chk_departments_sla_positive CHECK (sla_hours > 0);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_departments_name_nonempty') THEN
        ALTER TABLE departments
            ADD CONSTRAINT chk_departments_name_nonempty CHECK (LENGTH(TRIM(name)) > 0);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'trg_departments_updated_at') THEN
        CREATE TRIGGER trg_departments_updated_at
        BEFORE UPDATE ON departments
        FOR EACH ROW
        EXECUTE FUNCTION set_updated_at_timestamp();
    END IF;
END $$;

-- Link issues.department_id -> departments(id)
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_issues_department_id') THEN
        ALTER TABLE issues
            ADD CONSTRAINT fk_issues_department_id
            FOREIGN KEY (department_id) REFERENCES departments(id) ON DELETE SET NULL;
    END IF;
END $$;

-- Optional department link on users for future jurisdiction/authority expansion
ALTER TABLE users
    ADD COLUMN IF NOT EXISTS department_id INTEGER;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_users_department_id') THEN
        ALTER TABLE users
            ADD CONSTRAINT fk_users_department_id
            FOREIGN KEY (department_id) REFERENCES departments(id) ON DELETE SET NULL;
    END IF;
END $$;

-- Track every department assignment and reassignment cleanly
CREATE TABLE IF NOT EXISTS issue_assignments (
    id SERIAL PRIMARY KEY,
    issue_id INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
    department_id INTEGER NOT NULL REFERENCES departments(id) ON DELETE RESTRICT,
    assigned_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    assigned_to_user_id INTEGER REFERENCES users(id) ON DELETE SET NULL,
    remarks TEXT,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    assigned_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    unassigned_at TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_issues_department_id ON issues (department_id);
CREATE INDEX IF NOT EXISTS idx_users_department_id ON users (department_id);
CREATE INDEX IF NOT EXISTS idx_departments_jurisdiction ON departments (LOWER(jurisdiction));
CREATE INDEX IF NOT EXISTS idx_issue_assignments_issue_id ON issue_assignments (issue_id, assigned_at DESC);
CREATE INDEX IF NOT EXISTS idx_issue_assignments_dept_active ON issue_assignments (department_id, is_active);

-- Idempotent seed of standard municipal departments
INSERT INTO departments (name, code, description, jurisdiction, sla_hours, is_active)
VALUES
    ('Public Works & Roads', 'PWD-ROADS', 'Road repairs, pothole filling, pavements, and public civil infrastructure.', 'City-Wide', 72, TRUE),
    ('Solid Waste Management', 'SWM', 'Garbage collection, bin maintenance, waste disposal, and street sweeping.', 'City-Wide', 48, TRUE),
    ('Stormwater & Drainage', 'DRAINAGE', 'Blocked storm drains, sewage lines, manholes, and waterlogging clearance.', 'City-Wide', 48, TRUE),
    ('Water Supply & Distribution', 'WATER', 'Drinking water pipelines, leak repairs, pressure restoration, and supply quality.', 'City-Wide', 36, TRUE),
    ('Street Lighting & Electrical', 'LIGHTING', 'Streetlight maintenance, electrical poles, and public walkway illumination.', 'City-Wide', 48, TRUE),
    ('Public Health & Sanitation', 'SANITATION', 'Public toilets, market hygiene, pest control, and urban sanitation.', 'City-Wide', 48, TRUE),
    ('General Municipal Services', 'GENERAL', 'Cross-departmental and miscellaneous public civic grievances.', 'City-Wide', 72, TRUE)
ON CONFLICT (code) DO NOTHING;
