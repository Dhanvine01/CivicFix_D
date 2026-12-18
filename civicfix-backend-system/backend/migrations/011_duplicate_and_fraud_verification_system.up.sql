-- ============================================================================
-- Migration 011 (UP): Multi-Factor Duplicate Detection, Perceptual Hashing,
-- EXIF Forensics, Separate Fraud Risk Scoring, Citizen Guidance & Admin Review
-- ============================================================================

-- 1. Safe demo flag & forensic image/EXIF/affected-citizen metadata
ALTER TABLE users
    ADD COLUMN IF NOT EXISTS is_demo BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX IF NOT EXISTS idx_users_is_demo ON users (is_demo) WHERE is_demo = TRUE;

ALTER TABLE issues
    ADD COLUMN IF NOT EXISTS is_demo BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS demo_group VARCHAR(80),
    ADD COLUMN IF NOT EXISTS image_phash VARCHAR(64),
    ADD COLUMN IF NOT EXISTS image_sha256 VARCHAR(64),
    ADD COLUMN IF NOT EXISTS exif_latitude NUMERIC(10, 7),
    ADD COLUMN IF NOT EXISTS exif_longitude NUMERIC(10, 7),
    ADD COLUMN IF NOT EXISTS exif_captured_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS exif_present BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS affected_citizen_count INTEGER NOT NULL DEFAULT 1;

CREATE INDEX IF NOT EXISTS idx_issues_is_demo ON issues (is_demo);
CREATE INDEX IF NOT EXISTS idx_issues_image_phash ON issues (image_phash) WHERE image_phash IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_issues_image_sha256 ON issues (image_sha256) WHERE image_sha256 IS NOT NULL;

UPDATE issues
SET affected_citizen_count = GREATEST(1, COALESCE(supporter_count, 0) + 1)
WHERE affected_citizen_count IS NULL OR affected_citizen_count < 1;

-- 2. Category-specific duplicate distance thresholds & compatible category mappings
CREATE TABLE IF NOT EXISTS duplicate_category_rules (
    id SERIAL PRIMARY KEY,
    category_id INTEGER NOT NULL UNIQUE REFERENCES categories(id) ON DELETE CASCADE,
    distance_threshold_meters INTEGER NOT NULL DEFAULT 50 CHECK (distance_threshold_meters BETWEEN 5 AND 5000),
    compatible_category_ids INTEGER[] NOT NULL DEFAULT '{}',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

DO $$
DECLARE
    r RECORD;
    roads_id INT;
    waste_id INT;
    drain_id INT;
    water_id INT;
    light_id INT;
    sanitation_id INT;
    waterlog_id INT;
    other_id INT;
BEGIN
    SELECT id INTO roads_id FROM categories WHERE LOWER(category_name) LIKE '%road%' OR LOWER(category_name) LIKE '%pothole%' ORDER BY id LIMIT 1;
    SELECT id INTO waste_id FROM categories WHERE LOWER(category_name) LIKE '%waste%' OR LOWER(category_name) LIKE '%garbage%' ORDER BY id LIMIT 1;
    SELECT id INTO drain_id FROM categories WHERE LOWER(category_name) LIKE '%drain%' ORDER BY id LIMIT 1;
    SELECT id INTO water_id FROM categories WHERE LOWER(category_name) LIKE '%water supply%' ORDER BY id LIMIT 1;
    SELECT id INTO light_id FROM categories WHERE LOWER(category_name) LIKE '%light%' ORDER BY id LIMIT 1;
    SELECT id INTO sanitation_id FROM categories WHERE LOWER(category_name) LIKE '%sanit%' ORDER BY id LIMIT 1;
    SELECT id INTO waterlog_id FROM categories WHERE LOWER(category_name) LIKE '%waterlog%' ORDER BY id LIMIT 1;
    SELECT id INTO other_id FROM categories WHERE LOWER(category_name) = 'other' ORDER BY id LIMIT 1;

    FOR r IN SELECT id FROM categories LOOP
        IF r.id = roads_id THEN
            INSERT INTO duplicate_category_rules (category_id, distance_threshold_meters, compatible_category_ids)
            VALUES (r.id, 55, ARRAY_REMOVE(ARRAY[r.id], NULL)) ON CONFLICT (category_id) DO NOTHING;
        ELSIF r.id = waste_id THEN
            INSERT INTO duplicate_category_rules (category_id, distance_threshold_meters, compatible_category_ids)
            VALUES (r.id, 50, ARRAY_REMOVE(ARRAY[r.id, sanitation_id], NULL)) ON CONFLICT (category_id) DO NOTHING;
        ELSIF r.id = drain_id THEN
            INSERT INTO duplicate_category_rules (category_id, distance_threshold_meters, compatible_category_ids)
            VALUES (r.id, 60, ARRAY_REMOVE(ARRAY[r.id, waterlog_id, water_id], NULL)) ON CONFLICT (category_id) DO NOTHING;
        ELSIF r.id = water_id THEN
            INSERT INTO duplicate_category_rules (category_id, distance_threshold_meters, compatible_category_ids)
            VALUES (r.id, 55, ARRAY_REMOVE(ARRAY[r.id, drain_id, waterlog_id], NULL)) ON CONFLICT (category_id) DO NOTHING;
        ELSIF r.id = light_id THEN
            INSERT INTO duplicate_category_rules (category_id, distance_threshold_meters, compatible_category_ids)
            VALUES (r.id, 50, ARRAY_REMOVE(ARRAY[r.id], NULL)) ON CONFLICT (category_id) DO NOTHING;
        ELSIF r.id = sanitation_id THEN
            INSERT INTO duplicate_category_rules (category_id, distance_threshold_meters, compatible_category_ids)
            VALUES (r.id, 50, ARRAY_REMOVE(ARRAY[r.id, waste_id], NULL)) ON CONFLICT (category_id) DO NOTHING;
        ELSIF r.id = waterlog_id THEN
            INSERT INTO duplicate_category_rules (category_id, distance_threshold_meters, compatible_category_ids)
            VALUES (r.id, 70, ARRAY_REMOVE(ARRAY[r.id, drain_id, water_id], NULL)) ON CONFLICT (category_id) DO NOTHING;
        ELSE
            INSERT INTO duplicate_category_rules (category_id, distance_threshold_meters, compatible_category_ids)
            VALUES (r.id, 50, ARRAY_REMOVE(ARRAY[r.id], NULL)) ON CONFLICT (category_id) DO NOTHING;
        END IF;
    END LOOP;
END $$;

-- 3. Persistent duplicate candidate detections & citizen/admin confirmations
CREATE TABLE IF NOT EXISTS duplicate_candidate_matches (
    id SERIAL PRIMARY KEY,
    source_issue_id INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
    candidate_issue_id INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
    confidence_score NUMERIC(5, 2) NOT NULL DEFAULT 0,
    confidence_band VARCHAR(30) NOT NULL DEFAULT 'possible',
    location_score NUMERIC(5, 2),
    description_score NUMERIC(5, 2),
    category_score NUMERIC(5, 2),
    image_score NUMERIC(5, 2),
    distance_meters INTEGER,
    detection_reasons JSONB NOT NULL DEFAULT '[]'::jsonb,
    ai_explanation TEXT,
    citizen_decision VARCHAR(30) NOT NULL DEFAULT 'pending',
    citizen_decided_at TIMESTAMPTZ,
    admin_decision VARCHAR(30) NOT NULL DEFAULT 'pending',
    admin_decided_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    admin_decision_reason TEXT,
    admin_decided_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_dup_match_no_self CHECK (source_issue_id <> candidate_issue_id),
    CONSTRAINT uq_dup_match_pair UNIQUE (source_issue_id, candidate_issue_id),
    CONSTRAINT chk_dup_confidence_band CHECK (confidence_band IN ('none', 'possible', 'strong', 'very_strong')),
    CONSTRAINT chk_dup_citizen_decision CHECK (citizen_decision IN ('pending', 'confirmed_same', 'rejected_different')),
    CONSTRAINT chk_dup_admin_decision CHECK (admin_decision IN ('pending', 'confirmed_duplicate', 'rejected_suggestion'))
);

CREATE INDEX IF NOT EXISTS idx_dup_matches_source ON duplicate_candidate_matches (source_issue_id, confidence_score DESC);
CREATE INDEX IF NOT EXISTS idx_dup_matches_candidate ON duplicate_candidate_matches (candidate_issue_id, admin_decision);
CREATE INDEX IF NOT EXISTS idx_dup_matches_pending_admin ON duplicate_candidate_matches (admin_decision, confidence_score DESC, created_at DESC);

-- 4. Configurable Fraud Risk Weights & Separate Fraud Assessments / History
CREATE TABLE IF NOT EXISTS fraud_risk_weights (
    id SERIAL PRIMARY KEY,
    config_key VARCHAR(40) NOT NULL UNIQUE DEFAULT 'default',
    image_reuse_weight INTEGER NOT NULL DEFAULT 25,
    ai_consistency_weight INTEGER NOT NULL DEFAULT 25,
    gps_consistency_weight INTEGER NOT NULL DEFAULT 20,
    description_category_weight INTEGER NOT NULL DEFAULT 15,
    submission_behaviour_weight INTEGER NOT NULL DEFAULT 15,
    low_risk_max INTEGER NOT NULL DEFAULT 29,
    medium_risk_max INTEGER NOT NULL DEFAULT 59,
    high_risk_max INTEGER NOT NULL DEFAULT 79,
    updated_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_fraud_weights_positive CHECK (
        image_reuse_weight >= 0 AND
        ai_consistency_weight >= 0 AND
        gps_consistency_weight >= 0 AND
        description_category_weight >= 0 AND
        submission_behaviour_weight >= 0 AND
        (image_reuse_weight + ai_consistency_weight + gps_consistency_weight +
         description_category_weight + submission_behaviour_weight) > 0
    ),
    CONSTRAINT chk_fraud_thresholds_ordered CHECK (
        low_risk_max >= 0 AND low_risk_max < medium_risk_max AND medium_risk_max < high_risk_max AND high_risk_max < 100
    )
);

INSERT INTO fraud_risk_weights (
    config_key,
    image_reuse_weight,
    ai_consistency_weight,
    gps_consistency_weight,
    description_category_weight,
    submission_behaviour_weight,
    low_risk_max,
    medium_risk_max,
    high_risk_max
)
VALUES ('default', 25, 25, 20, 15, 15, 29, 59, 79)
ON CONFLICT (config_key) DO NOTHING;

CREATE TABLE IF NOT EXISTS complaint_fraud_assessments (
    id SERIAL PRIMARY KEY,
    issue_id INTEGER NOT NULL UNIQUE REFERENCES issues(id) ON DELETE CASCADE,
    risk_score NUMERIC(5, 2) NOT NULL DEFAULT 0.00,
    risk_classification VARCHAR(20) NOT NULL DEFAULT 'low',
    evidence_coverage_percent NUMERIC(5, 2) NOT NULL DEFAULT 0.00,
    factor_scores JSONB NOT NULL DEFAULT '{}'::jsonb,
    image_reuse_findings JSONB NOT NULL DEFAULT '{}'::jsonb,
    ai_consistency_findings JSONB NOT NULL DEFAULT '{}'::jsonb,
    gps_consistency_findings JSONB NOT NULL DEFAULT '{}'::jsonb,
    behaviour_findings JSONB NOT NULL DEFAULT '{}'::jsonb,
    citizen_guidance_message TEXT,
    verification_status VARCHAR(35) NOT NULL DEFAULT 'pending_verification',
    admin_decision VARCHAR(35),
    admin_decision_reason TEXT,
    decided_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    decided_at TIMESTAMPTZ,
    is_ai_overridden BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_fraud_classification CHECK (risk_classification IN ('low', 'medium', 'high', 'critical')),
    CONSTRAINT chk_fraud_verification_status CHECK (
        verification_status IN (
            'pending_verification',
            'genuine',
            'additional_evidence_requested',
            'fraudulent',
            're_review_requested',
            'ai_overridden'
        )
    )
);

CREATE INDEX IF NOT EXISTS idx_fraud_assess_class ON complaint_fraud_assessments (risk_classification, verification_status, risk_score DESC);

CREATE TABLE IF NOT EXISTS complaint_fraud_history (
    id SERIAL PRIMARY KEY,
    issue_id INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
    assessment_id INTEGER REFERENCES complaint_fraud_assessments(id) ON DELETE SET NULL,
    action_type VARCHAR(50) NOT NULL,
    previous_status VARCHAR(35),
    new_status VARCHAR(35),
    risk_score NUMERIC(5, 2),
    risk_classification VARCHAR(20),
    reason TEXT,
    actor_id INTEGER REFERENCES users(id) ON DELETE SET NULL,
    actor_role VARCHAR(30) NOT NULL DEFAULT 'system',
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_fraud_history_issue ON complaint_fraud_history (issue_id, created_at DESC);

-- Triggers for updated_at on mutable tables
DO $$
DECLARE
    tbl TEXT;
BEGIN
    FOREACH tbl IN ARRAY ARRAY[
        'duplicate_category_rules',
        'duplicate_candidate_matches',
        'fraud_risk_weights',
        'complaint_fraud_assessments'
    ]
    LOOP
        IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'trg_' || tbl || '_updated_at') THEN
            EXECUTE format(
                'CREATE TRIGGER trg_%I_updated_at BEFORE UPDATE ON %I FOR EACH ROW EXECUTE FUNCTION set_updated_at_timestamp()',
                tbl, tbl
            );
        END IF;
    END LOOP;
END $$;
