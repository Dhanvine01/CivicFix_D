-- ============================================================================
-- Migration 010 (UP): Advanced AI, Verification Trust Scoring, Duplicate Linking,
-- Granular Lifecycle Tracking, Field Inspections, Appeals & Community Achievements
-- ============================================================================

-- 1. Notification deduplication key (Section 16)
ALTER TABLE notifications
    ADD COLUMN IF NOT EXISTS dedup_key VARCHAR(160);

CREATE UNIQUE INDEX IF NOT EXISTS uq_notifications_user_dedup
    ON notifications (user_id, dedup_key)
    WHERE dedup_key IS NOT NULL;

-- 2. AI Complaint Description Improvement audit/logs (Section 4)
CREATE TABLE IF NOT EXISTS ai_description_improvements (
    id SERIAL PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    issue_id INTEGER REFERENCES issues(id) ON DELETE SET NULL,
    original_description TEXT NOT NULL,
    improved_description TEXT NOT NULL,
    preserved_facts_note TEXT,
    action VARCHAR(20) NOT NULL DEFAULT 'generated',
    provider VARCHAR(30) NOT NULL DEFAULT 'gemini',
    model_name VARCHAR(100),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_ai_desc_action CHECK (action IN ('generated', 'accepted', 'edited', 'rejected'))
);

CREATE INDEX IF NOT EXISTS idx_ai_desc_user ON ai_description_improvements (user_id, created_at DESC);

-- 3. Cached AI-Generated Complaint Summaries (Section 5)
CREATE TABLE IF NOT EXISTS issue_ai_summaries (
    id SERIAL PRIMARY KEY,
    issue_id INTEGER NOT NULL UNIQUE REFERENCES issues(id) ON DELETE CASCADE,
    summary_text TEXT NOT NULL,
    reported_problem TEXT NOT NULL,
    location_summary TEXT NOT NULL,
    severity_indicators JSONB NOT NULL DEFAULT '[]'::jsonb,
    previous_actions JSONB NOT NULL DEFAULT '[]'::jsonb,
    unresolved_details JSONB NOT NULL DEFAULT '[]'::jsonb,
    reported_vs_verified JSONB NOT NULL DEFAULT '{}'::jsonb,
    source_hash VARCHAR(64) NOT NULL,
    generated_by_ai BOOLEAN NOT NULL DEFAULT TRUE,
    ai_unavailable_fallback BOOLEAN NOT NULL DEFAULT FALSE,
    provider VARCHAR(30) NOT NULL DEFAULT 'gemini',
    model_name VARCHAR(100),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 4. Duplicate Complaint Linking (Section 8)
CREATE TABLE IF NOT EXISTS complaint_links (
    id SERIAL PRIMARY KEY,
    master_issue_id INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
    linked_issue_id INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
    linked_by INTEGER NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    link_reason TEXT,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    unlinked_at TIMESTAMPTZ,
    unlinked_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    unlink_reason TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_complaint_links_no_self CHECK (master_issue_id <> linked_issue_id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_complaint_links_active_child
    ON complaint_links (linked_issue_id)
    WHERE is_active = TRUE;

CREATE INDEX IF NOT EXISTS idx_complaint_links_master
    ON complaint_links (master_issue_id, is_active);

-- 5. Granular Complaint Lifecycle Milestones (Section 9)
CREATE TABLE IF NOT EXISTS issue_lifecycle_milestones (
    id SERIAL PRIMARY KEY,
    issue_id INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
    milestone_code VARCHAR(50) NOT NULL,
    actor_id INTEGER REFERENCES users(id) ON DELETE SET NULL,
    actor_role VARCHAR(30) NOT NULL DEFAULT 'system',
    notes TEXT,
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_lifecycle_milestone_code CHECK (
        milestone_code IN (
            'submitted',
            'under_verification',
            'verified',
            'assigned_to_department',
            'officer_assigned',
            'inspection_scheduled',
            'inspection_completed',
            'work_started',
            'work_in_progress',
            'resolution_evidence_uploaded',
            'awaiting_citizen_confirmation',
            'resolved',
            'disputed',
            'reopened',
            'closed'
        )
    )
);

CREATE INDEX IF NOT EXISTS idx_issue_milestones_issue_time
    ON issue_lifecycle_milestones (issue_id, occurred_at ASC, id ASC);

-- 6. Field Inspections (Section 25)
CREATE TABLE IF NOT EXISTS issue_field_inspections (
    id SERIAL PRIMARY KEY,
    issue_id INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
    officer_id INTEGER NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    scheduled_for TIMESTAMPTZ,
    inspected_at TIMESTAMPTZ,
    notes TEXT,
    inspection_image_path VARCHAR(500),
    outcome VARCHAR(30) NOT NULL DEFAULT 'scheduled',
    recommendation VARCHAR(30),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_inspection_outcome CHECK (
        outcome IN ('scheduled', 'completed', 'cancelled')
    ),
    CONSTRAINT chk_inspection_recommendation CHECK (
        recommendation IS NULL OR recommendation IN ('recommend_verify', 'recommend_reject', 'needs_more_info')
    )
);

CREATE INDEX IF NOT EXISTS idx_field_inspections_issue ON issue_field_inspections (issue_id, created_at DESC);

-- 7. Evidence Requests & Citizen Appeals (Section 24 & 26)
CREATE TABLE IF NOT EXISTS issue_verification_requests (
    id SERIAL PRIMARY KEY,
    issue_id INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
    requested_by INTEGER NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    request_type VARCHAR(30) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'open',
    message TEXT NOT NULL,
    citizen_response_text TEXT,
    citizen_evidence_path VARCHAR(500),
    responded_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    responded_at TIMESTAMPTZ,
    resolved_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    resolved_notes TEXT,
    resolved_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_verification_req_type CHECK (request_type IN ('additional_evidence', 'citizen_appeal')),
    CONSTRAINT chk_verification_req_status CHECK (status IN ('open', 'submitted', 'approved', 'rejected', 'closed'))
);

CREATE INDEX IF NOT EXISTS idx_verification_req_issue ON issue_verification_requests (issue_id, created_at DESC);

-- 8. Configurable Verification Score Weights & Explainable Trust Assessments (Sections 17-23, 27-28)
CREATE TABLE IF NOT EXISTS verification_score_weights (
    id SERIAL PRIMARY KEY,
    config_key VARCHAR(40) NOT NULL UNIQUE DEFAULT 'default',
    image_relevance_weight INTEGER NOT NULL DEFAULT 25,
    location_plausibility_weight INTEGER NOT NULL DEFAULT 20,
    description_consistency_weight INTEGER NOT NULL DEFAULT 15,
    duplicate_similarity_weight INTEGER NOT NULL DEFAULT 15,
    community_evidence_weight INTEGER NOT NULL DEFAULT 15,
    citizen_history_weight INTEGER NOT NULL DEFAULT 10,
    updated_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_trust_weights_positive CHECK (
        image_relevance_weight >= 0 AND
        location_plausibility_weight >= 0 AND
        description_consistency_weight >= 0 AND
        duplicate_similarity_weight >= 0 AND
        community_evidence_weight >= 0 AND
        citizen_history_weight >= 0 AND
        (image_relevance_weight + location_plausibility_weight + description_consistency_weight +
         duplicate_similarity_weight + community_evidence_weight + citizen_history_weight) > 0
    )
);

INSERT INTO verification_score_weights (
    config_key,
    image_relevance_weight,
    location_plausibility_weight,
    description_consistency_weight,
    duplicate_similarity_weight,
    community_evidence_weight,
    citizen_history_weight
)
VALUES ('default', 25, 20, 15, 15, 15, 10)
ON CONFLICT (config_key) DO NOTHING;

CREATE TABLE IF NOT EXISTS complaint_trust_assessments (
    id SERIAL PRIMARY KEY,
    issue_id INTEGER NOT NULL UNIQUE REFERENCES issues(id) ON DELETE CASCADE,
    trust_score NUMERIC(5, 2),
    evidence_coverage_percent NUMERIC(5, 2) NOT NULL DEFAULT 0.00,
    confidence_band VARCHAR(30) NOT NULL DEFAULT 'needs_review',
    component_scores JSONB NOT NULL DEFAULT '{}'::jsonb,
    ai_evidence_analysis JSONB NOT NULL DEFAULT '{}'::jsonb,
    location_verification JSONB NOT NULL DEFAULT '{}'::jsonb,
    image_sha256 VARCHAR(64),
    verification_decision VARCHAR(30) NOT NULL DEFAULT 'pending_review',
    decision_reason TEXT,
    decided_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    decided_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_trust_confidence_band CHECK (confidence_band IN ('high_confidence', 'needs_review', 'low_confidence')),
    CONSTRAINT chk_trust_decision CHECK (
        verification_decision IN (
            'pending_review', 'verified', 'info_requested',
            'inspection_requested', 'flagged', 'rejected', 'reopened'
        )
    )
);

CREATE INDEX IF NOT EXISTS idx_trust_assessment_decision ON complaint_trust_assessments (verification_decision, updated_at DESC);
CREATE INDEX IF NOT EXISTS idx_trust_assessment_sha ON complaint_trust_assessments (image_sha256) WHERE image_sha256 IS NOT NULL;

-- 9. Achievement Definitions & User Achievements (Section 12)
CREATE TABLE IF NOT EXISTS achievement_definitions (
    id SERIAL PRIMARY KEY,
    code VARCHAR(60) NOT NULL UNIQUE,
    title VARCHAR(120) NOT NULL,
    description TEXT NOT NULL,
    category VARCHAR(40) NOT NULL DEFAULT 'civic',
    threshold INTEGER NOT NULL DEFAULT 1,
    icon_name VARCHAR(50) NOT NULL DEFAULT 'badge_civic',
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS user_achievements (
    id SERIAL PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    achievement_code VARCHAR(60) NOT NULL REFERENCES achievement_definitions(code) ON DELETE CASCADE,
    reference_key VARCHAR(120),
    unlocked_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_user_achievement UNIQUE (user_id, achievement_code)
);

CREATE INDEX IF NOT EXISTS idx_user_achievements_user ON user_achievements (user_id, unlocked_at DESC);

INSERT INTO achievement_definitions (code, title, description, category, threshold, icon_name, is_active)
VALUES
    ('FIRST_CIVIC_REPORT', 'First Civic Report', 'Submitted your first civic infrastructure complaint with location and details.', 'reporting', 1, 'ic_first_report', TRUE),
    ('COMMUNITY_CONTRIBUTOR', 'Community Contributor', 'Earned 25 or more validated Civic Points across verified civic actions.', 'points', 25, 'ic_community', TRUE),
    ('VERIFIED_REPORTER', 'Verified Reporter', 'Had at least 2 civic complaints verified by municipal administrators.', 'verification', 2, 'ic_verified', TRUE),
    ('ENVIRONMENTAL_CHAMPION', 'Environmental Champion', 'Reported or supported verified Waste Management, Sanitation, or Drainage improvements.', 'environment', 1, 'ic_eco', TRUE),
    ('RESOLUTION_SUPPORTER', 'Resolution Supporter', 'Supported community complaints or confirmed resolution evidence on fixed issues.', 'resolution', 1, 'ic_resolution', TRUE),
    ('LOCALITY_IMPROVEMENT_CHAMPION', 'Locality Improvement Champion', 'Contributed across 3 or more verified or confirmed resolved complaints in your locality.', 'locality', 3, 'ic_locality', TRUE),
    ('CONSISTENT_CONTRIBUTOR', 'Consistent Contributor', 'Logged 5 or more validated civic contribution actions in the ledger.', 'consistency', 5, 'ic_streak', TRUE)
ON CONFLICT (code) DO NOTHING;

-- Expand contribution_rules cleanly (idempotent) for Part 3 action types
INSERT INTO contribution_rules (action_code, display_name, description, points_amount, max_per_day, is_active)
VALUES
    ('SUPPORTING_EVIDENCE_ACCEPTED', 'Useful Supporting Evidence', 'Awarded when supplementary verification evidence provided by the citizen is accepted.', 5, 5, TRUE),
    ('HELPFUL_COMMUNITY_CONTRIBUTION', 'Helpful Community Contribution', 'Awarded when a helpful community contribution is approved by governance review.', 5, 5, TRUE)
ON CONFLICT (action_code) DO NOTHING;

-- Updated_at triggers on new mutable tables
DO $$
DECLARE
    tbl TEXT;
BEGIN
    FOREACH tbl IN ARRAY ARRAY[
        'issue_ai_summaries',
        'complaint_links',
        'issue_field_inspections',
        'issue_verification_requests',
        'verification_score_weights',
        'complaint_trust_assessments',
        'achievement_definitions'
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
