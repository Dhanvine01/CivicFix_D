-- ============================================================================
-- Migration 013 (UP): Super Admin Citizen Management Directory, Manual Trust
-- Verification History, and Configurable Government Recognition & Certificates
-- ============================================================================

-- 1. Extend users table cleanly with optional profile photo, locality, and manual trust status
ALTER TABLE users
    ADD COLUMN IF NOT EXISTS profile_photo_path VARCHAR(300),
    ADD COLUMN IF NOT EXISTS locality VARCHAR(150),
    ADD COLUMN IF NOT EXISTS manual_trust_status VARCHAR(32) NOT NULL DEFAULT 'unverified',
    ADD COLUMN IF NOT EXISTS manual_trust_reason TEXT,
    ADD COLUMN IF NOT EXISTS manual_trust_updated_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS manual_trust_updated_at TIMESTAMPTZ;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'chk_users_manual_trust_status'
    ) THEN
        ALTER TABLE users
            ADD CONSTRAINT chk_users_manual_trust_status
            CHECK (manual_trust_status IN ('unverified', 'trusted', 'under_review', 'revoked'));
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_users_manual_trust_status
    ON users (manual_trust_status);
CREATE INDEX IF NOT EXISTS idx_users_role_active
    ON users (role, is_active);

-- 2. Immutable append-only manual trust audit history (separate from automated system scores)
CREATE TABLE IF NOT EXISTS citizen_trust_history (
    id SERIAL PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    action VARCHAR(32) NOT NULL,
    previous_status VARCHAR(32) NOT NULL,
    new_status VARCHAR(32) NOT NULL,
    reason TEXT NOT NULL,
    private_admin_notes TEXT,
    actor_id INTEGER REFERENCES users(id) ON DELETE SET NULL,
    actor_role VARCHAR(32),
    system_trust_snapshot JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_trust_history_action CHECK (
        action IN ('marked_trusted', 'revoked_trusted', 'marked_for_review', 'cleared_review', 'citizen_appeal')
    )
);

CREATE INDEX IF NOT EXISTS idx_citizen_trust_history_user
    ON citizen_trust_history (user_id, created_at DESC);

CREATE OR REPLACE FUNCTION prevent_immutable_history_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'Audit history tables cannot be modified or deleted.';
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_citizen_trust_history_immutable ON citizen_trust_history;
CREATE TRIGGER trg_citizen_trust_history_immutable
    BEFORE UPDATE OR DELETE ON citizen_trust_history
    FOR EACH ROW
    EXECUTE FUNCTION prevent_immutable_history_mutation();

-- 3. Configurable Recognition & Medal Categories
CREATE TABLE IF NOT EXISTS recognition_categories (
    id SERIAL PRIMARY KEY,
    code VARCHAR(64) NOT NULL UNIQUE,
    title VARCHAR(160) NOT NULL,
    description TEXT NOT NULL,
    issuing_authority_default VARCHAR(200) NOT NULL DEFAULT 'CivicFix Municipal Recognition Board',
    is_government_authorized BOOLEAN NOT NULL DEFAULT FALSE,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    min_verified_complaints INTEGER NOT NULL DEFAULT 1,
    min_resolved_complaints INTEGER NOT NULL DEFAULT 0,
    created_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

DROP TRIGGER IF EXISTS trg_recognition_categories_updated_at ON recognition_categories;
CREATE TRIGGER trg_recognition_categories_updated_at
    BEFORE UPDATE ON recognition_categories
    FOR EACH ROW
    EXECUTE FUNCTION set_updated_at_timestamp();

INSERT INTO recognition_categories (
    code, title, description, issuing_authority_default, is_government_authorized, min_verified_complaints, min_resolved_complaints
) VALUES
    ('BEST_CIVIC_CONTRIBUTOR', 'Best Civic Contributor', 'Recognizes sustained, high-quality verified civic issue reporting across municipal wards.', 'CivicFix Municipal Recognition Board', FALSE, 2, 1),
    ('OUTSTANDING_CITIZEN', 'Outstanding Citizen', 'Honors exemplary civic responsibility, transparent reporting, and constructive community collaboration.', 'CivicFix Municipal Recognition Board', FALSE, 2, 1),
    ('CLEANLINESS_CHAMPION', 'Cleanliness Champion', 'Recognizes impactful contributions in waste management, drainage clearance, and public hygiene.', 'CivicFix Municipal Recognition Board', FALSE, 1, 1),
    ('ENVIRONMENTAL_PROTECTION_CONTRIBUTOR', 'Environmental Protection Contributor', 'Honors verified reporting and follow-up supporting clean waterways, sanitation, and green spaces.', 'CivicFix Municipal Recognition Board', FALSE, 1, 0),
    ('ROAD_SAFETY_CONTRIBUTOR', 'Road Safety Contributor', 'Recognizes actionable reports on dangerous potholes, road surfaces, signage, and dark intersections.', 'CivicFix Municipal Recognition Board', FALSE, 1, 0),
    ('COMMUNITY_SERVICE_EXCELLENCE', 'Community Service Excellence', 'Recognizes consistent community peer verification and resolution confirmation helping neighbors.', 'CivicFix Municipal Recognition Board', FALSE, 1, 0),
    ('BEST_LOCALITY_CONTRIBUTOR', 'Best Locality Contributor', 'Recognizes measurable improvement and sustained participation within a specific ward or locality.', 'CivicFix Municipal Recognition Board', FALSE, 2, 1),
    ('SPECIAL_GOVERNMENT_RECOGNITION', 'Special Government Recognition', 'Candidate category for forwarding to an authorized municipal or government authority; requires official sign-off outside CivicFix to qualify as an official state medal.', 'CivicFix Municipal Nomination Board (Pending Official Authority)', FALSE, 3, 1)
ON CONFLICT (code) DO NOTHING;

-- 4. Citizen Recognition Nominations, Approvals, Awards & Certificates
CREATE TABLE IF NOT EXISTS citizen_recognitions (
    id SERIAL PRIMARY KEY,
    citizen_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    category_id INTEGER NOT NULL REFERENCES recognition_categories(id) ON DELETE RESTRICT,
    award_title VARCHAR(200) NOT NULL,
    issuing_authority VARCHAR(200) NOT NULL DEFAULT 'CivicFix Municipal Recognition Board',
    is_official_government_award BOOLEAN NOT NULL DEFAULT FALSE,
    award_year INTEGER NOT NULL DEFAULT EXTRACT(YEAR FROM CURRENT_TIMESTAMP),
    award_date DATE,
    reason TEXT NOT NULL,
    private_admin_notes TEXT,
    supporting_evidence JSONB NOT NULL DEFAULT '{}'::jsonb,
    eligibility_score NUMERIC(5, 2),
    recognition_status VARCHAR(32) NOT NULL DEFAULT 'Nominated',
    nominated_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    nominated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    reviewed_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    reviewed_at TIMESTAMPTZ,
    approved_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    approval_timestamp TIMESTAMPTZ,
    awarded_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    awarded_at TIMESTAMPTZ,
    certificate_number VARCHAR(80) UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_citizen_recognition_status CHECK (
        recognition_status IN ('Nominated', 'Under Review', 'Approved', 'Rejected', 'Awarded')
    )
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_active_citizen_recognition
    ON citizen_recognitions (citizen_id, category_id, award_year)
    WHERE recognition_status IN ('Nominated', 'Under Review', 'Approved', 'Awarded');

CREATE INDEX IF NOT EXISTS idx_citizen_recognitions_citizen
    ON citizen_recognitions (citizen_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_citizen_recognitions_status
    ON citizen_recognitions (recognition_status, created_at DESC);

DROP TRIGGER IF EXISTS trg_citizen_recognitions_updated_at ON citizen_recognitions;
CREATE TRIGGER trg_citizen_recognitions_updated_at
    BEFORE UPDATE ON citizen_recognitions
    FOR EACH ROW
    EXECUTE FUNCTION set_updated_at_timestamp();

-- 5. Immutable recognition workflow audit log
CREATE TABLE IF NOT EXISTS citizen_recognition_events (
    id SERIAL PRIMARY KEY,
    recognition_id INTEGER NOT NULL REFERENCES citizen_recognitions(id) ON DELETE CASCADE,
    citizen_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    previous_status VARCHAR(32),
    new_status VARCHAR(32) NOT NULL,
    reason TEXT,
    private_admin_notes TEXT,
    actor_id INTEGER REFERENCES users(id) ON DELETE SET NULL,
    actor_role VARCHAR(32),
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_recognition_events_rec
    ON citizen_recognition_events (recognition_id, created_at ASC);

DROP TRIGGER IF EXISTS trg_citizen_recognition_events_immutable ON citizen_recognition_events;
CREATE TRIGGER trg_citizen_recognition_events_immutable
    BEFORE UPDATE OR DELETE ON citizen_recognition_events
    FOR EACH ROW
    EXECUTE FUNCTION prevent_immutable_history_mutation();
