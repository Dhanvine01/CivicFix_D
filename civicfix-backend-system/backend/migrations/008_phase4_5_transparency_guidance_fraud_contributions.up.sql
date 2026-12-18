-- ============================================================================
-- Migration 008 (UP): Phases 4 & 5 — Transparency, Grievance Guidance,
-- Evidence Timeline, Fraud & Spam Detection, and Community Contributions
-- (Features 19-25)
--
-- Implements additive, non-destructive PostgreSQL structures for:
--   21. Grievance Guidance (DB-managed procedural guidance in English & Kannada;
--       Super Admin manageable; zero fabricated laws or fake contacts)
--   24. Fraud & Spam Detection (suspicious report/comment flags, deterministic +
--       optional AI risk scoring, Super Admin moderation review, citizen appeal
--       & false-positive resolution)
--   25. Community Contribution System (verifiable contribution_rules and
--       append/reversal-capable contribution_points_ledger with unique
--       reference_key preventing point farming; zero administrative privileges)
-- ============================================================================

-- 1. Grievance Guidance table (Feature 21)
CREATE TABLE IF NOT EXISTS grievance_guidance (
    id SERIAL PRIMARY KEY,
    slug VARCHAR(100) NOT NULL UNIQUE,
    category_id INTEGER REFERENCES categories(id) ON DELETE SET NULL,
    department_id INTEGER REFERENCES departments(id) ON DELETE SET NULL,
    title_en VARCHAR(200) NOT NULL,
    title_kn VARCHAR(200),
    summary_en TEXT NOT NULL,
    summary_kn TEXT,
    lifecycle_steps JSONB NOT NULL DEFAULT '[]'::jsonb,
    escalation_stages JSONB NOT NULL DEFAULT '[]'::jsonb,
    evidence_checklist JSONB NOT NULL DEFAULT '[]'::jsonb,
    official_channels JSONB NOT NULL DEFAULT '[]'::jsonb,
    is_published BOOLEAN NOT NULL DEFAULT TRUE,
    display_order INTEGER NOT NULL DEFAULT 10,
    updated_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_grievance_guidance_title_nonempty CHECK (LENGTH(TRIM(title_en)) > 0)
);

CREATE INDEX IF NOT EXISTS idx_grievance_guidance_published
    ON grievance_guidance (is_published, display_order ASC, id ASC);

-- Seed accurate, verifiable platform workflow guidance (no invented statutory acts or fake phone numbers)
INSERT INTO grievance_guidance (
    slug, title_en, title_kn, summary_en, summary_kn,
    lifecycle_steps, escalation_stages, evidence_checklist, official_channels,
    is_published, display_order
)
VALUES (
    'civicfix-standard-complaint-lifecycle',
    'How CivicFix Complaint Verification, Assignment & Resolution Works',
    'ಸಿವಿಕ್‌ಫಿಕ್ಸ್ ದೂರು ಪರಿಶೀಲನೆ, ನಿಯೋಜನೆ ಮತ್ತು ಪರಿಹಾರ ಪ್ರಕ್ರಿಯೆ ಹೇಗೆ ಕಾರ್ಯನಿರ್ವಹಿಸುತ್ತದೆ',
    'Understand each stage of a civic complaint on CivicFix from submission through Super Administrator verification, department resolution with photographic proof, and citizen confirmation.',
    'ದೂರು ಸಲ್ಲಿಕೆಯಿಂದ ಪ್ರಾರಂಭಿಸಿ ಸೂಪರ್ ಅಡ್ಮಿನಿಸ್ಟ್ರೇಟರ್ ಪರಿಶೀಲನೆ, ಇಲಾಖೆಯ ಫೋಟೋ ಸಾಕ್ಷ್ಯದೊಂದಿಗೆ ಪರಿಹಾರ ಮತ್ತು ನಾಗರಿಕರ ದೃಢೀಕರಣದವರೆಗಿನ ಪ್ರತಿ ಹಂತವನ್ನು ತಿಳಿಯಿರಿ.',
    '[
      {"stage": "1. Pending", "actor": "Citizen", "description_en": "Complaint is submitted with GPS coordinates, address, and optional photograph (or voice/offline draft). You can edit or delete your complaint while it is Pending.", "description_kn": "ಜಿಪಿಎಸ್ ಸ್ಥಳ, ವಿಳಾಸ ಮತ್ತು ಫೋಟೋದೊಂದಿಗೆ ದೂರು ಸಲ್ಲಿಸಲಾಗುತ್ತದೆ. ದೂರು Pending ಸ್ಥಿತಿಯಲ್ಲಿರುವಾಗ ನೀವು ತಿದ್ದುಪಡಿ ಮಾಡಬಹುದು."},
      {"stage": "2. Verified", "actor": "Super Administrator", "description_en": "Super Administrator reviews the complaint, checks AI category/department suggestions and jurisdiction data, and verifies the issue.", "description_kn": "ಸೂಪರ್ ಅಡ್ಮಿನಿಸ್ಟ್ರೇಟರ್ ದೂರನ್ನು ಪರಿಶೀಲಿಸಿ ದೃಢೀಕರಿಸುತ್ತಾರೆ."},
      {"stage": "3. Assigned", "actor": "Super Administrator", "description_en": "Super Administrator assigns the verified complaint to the responsible municipal department and an active Department Administrator.", "description_kn": "ಸೂಪರ್ ಅಡ್ಮಿನಿಸ್ಟ್ರೇಟರ್ ದೂರನ್ನು ಸಂಬಂಧಿತ ಇಲಾಖೆ ಮತ್ತು ಇಲಾಖಾ ಅಧಿಕಾರಿಗೆ ನಿಯೋಜಿಸುತ್ತಾರೆ."},
      {"stage": "4. In Progress", "actor": "Department Administrator", "description_en": "The assigned Department Administrator begins field repair or maintenance work.", "description_kn": "ನಿಯೋಜಿತ ಇಲಾಖಾ ಅಧಿಕಾರಿ ದುರಸ್ತಿ ಕಾರ್ಯವನ್ನು ಪ್ರಾರಂಭಿಸುತ್ತಾರೆ."},
      {"stage": "5. Resolved", "actor": "Department Administrator", "description_en": "Department Administrator uploads after-resolution photographic evidence without overwriting your original photo and marks the complaint Resolved.", "description_kn": "ಇಲಾಖಾ ಅಧಿಕಾರಿ ಪರಿಹಾರದ ನಂತರದ ಫೋಟೋ ಸಾಕ್ಷ್ಯವನ್ನು ಅಪ್‌ಲೋಡ್ ಮಾಡಿ ದೂರನ್ನು Resolved ಎಂದು ಗುರುತಿಸುತ್ತಾರೆ."},
      {"stage": "6. Closed or Escalated", "actor": "Citizen / Super Administrator", "description_en": "You inspect the resolution photo and either Confirm Resolution (transitions to Closed) or Dispute Resolution within the reopen window (transitions to Escalated for Super Administrator review).", "description_kn": "ನೀವು ಪರಿಹಾರದ ಫೋಟೋ ಪರಿಶೀಲಿಸಿ ದೃಢೀಕರಿಸಬಹುದು (Closed) ಅಥವಾ ಸಮಸ್ಯೆ ಮುಂದುವರಿದಿದ್ದಲ್ಲಿ ಮರು-ತೆರೆಯಬಹುದು (Escalated)."}
    ]'::jsonb,
    '[
      {"level": 1, "trigger": "Automatic SLA Deadline Breach or Department Escalation", "handler": "Super Administrator", "action_en": "Complaints exceeding their configured SLA threshold or escalated by a Department Administrator are flagged in the Super Administrator escalation queue for priority review or reassignment."},
      {"level": 2, "trigger": "Citizen Resolution Dispute / Reopen", "handler": "Super Administrator", "action_en": "When a citizen disputes a Resolved complaint within the configured reopen window, the complaint transitions directly to Escalated and alerts all active Super Administrators."}
    ]'::jsonb,
    '[
      "Capture a clear photograph showing the civic issue and a recognizable nearby landmark.",
      "Ensure device GPS location is enabled so accurate coordinates are recorded.",
      "Check potential duplicate suggestions before submitting—supporting an existing complaint increases its Smart Priority Score."
    ]'::jsonb,
    '[
      {"channel": "CivicFix In-App Tracker", "details": "Track real-time status history, SLA deadlines, and photographic resolution evidence directly in your CivicFix complaint timeline."}
    ]'::jsonb,
    TRUE,
    1
)
ON CONFLICT (slug) DO NOTHING;

-- 2. Fraud & Spam Detection table (Feature 24)
CREATE TABLE IF NOT EXISTS fraud_flags (
    id SERIAL PRIMARY KEY,
    target_type VARCHAR(20) NOT NULL,
    issue_id INTEGER REFERENCES issues(id) ON DELETE CASCADE,
    comment_id INTEGER REFERENCES issue_comments(id) ON DELETE CASCADE,
    flagged_user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    risk_score NUMERIC(5, 2) NOT NULL DEFAULT 0.00,
    risk_level VARCHAR(20) NOT NULL DEFAULT 'Low',
    rule_triggers JSONB NOT NULL DEFAULT '[]'::jsonb,
    ai_assessment JSONB,
    detection_source VARCHAR(30) NOT NULL DEFAULT 'deterministic_rules',
    status VARCHAR(30) NOT NULL DEFAULT 'flagged',
    appeal_reason TEXT,
    appealed_at TIMESTAMPTZ,
    reviewed_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    review_notes TEXT,
    reviewed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_fraud_flags_target_type CHECK (
        (target_type = 'issue' AND issue_id IS NOT NULL)
        OR (target_type = 'comment' AND comment_id IS NOT NULL)
    ),
    CONSTRAINT chk_fraud_flags_risk_level CHECK (
        risk_level IN ('Low', 'Medium', 'High', 'Critical')
    ),
    CONSTRAINT chk_fraud_flags_detection_source CHECK (
        detection_source IN ('deterministic_rules', 'ai_assisted', 'hybrid', 'manual_admin')
    ),
    CONSTRAINT chk_fraud_flags_status CHECK (
        status IN ('flagged', 'under_review', 'appealed', 'confirmed_fraud', 'false_positive')
    )
);

CREATE INDEX IF NOT EXISTS idx_fraud_flags_status_risk
    ON fraud_flags (status, risk_score DESC, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_fraud_flags_user
    ON fraud_flags (flagged_user_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_fraud_flags_issue
    ON fraud_flags (issue_id)
    WHERE issue_id IS NOT NULL;

-- 3. Community Contribution System tables (Feature 25)
-- Points are strictly civic recognition metrics and NEVER grant administrative roles or permissions.
CREATE TABLE IF NOT EXISTS contribution_rules (
    id SERIAL PRIMARY KEY,
    action_code VARCHAR(60) NOT NULL UNIQUE,
    display_name VARCHAR(120) NOT NULL,
    description TEXT NOT NULL,
    points_amount INTEGER NOT NULL,
    max_per_day INTEGER,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_contribution_rules_points_nonzero CHECK (points_amount <> 0)
);

INSERT INTO contribution_rules (action_code, display_name, description, points_amount, max_per_day, is_active)
VALUES
    ('ISSUE_VERIFIED_BY_ADMIN', 'Verified Civic Report', 'Awarded when a citizen complaint is verified by a Super Administrator as a genuine civic issue.', 15, 5, TRUE),
    ('ISSUE_RESOLUTION_CONFIRMED', 'Verified Resolution Confirmation', 'Awarded when a citizen inspects after-resolution evidence and confirms their complaint is resolved.', 10, 10, TRUE),
    ('HELPFUL_ISSUE_SUPPORT', 'Community Duplicate Support', 'Awarded when a citizen supports another citizen''s verified complaint instead of submitting a duplicate.', 3, 10, TRUE),
    ('CONSTRUCTIVE_FEEDBACK_SUBMITTED', 'Resolution Accountability Feedback', 'Awarded when a citizen submits post-resolution rating feedback on their resolved complaint.', 5, 5, TRUE)
ON CONFLICT (action_code) DO NOTHING;

CREATE TABLE IF NOT EXISTS contribution_points_ledger (
    id SERIAL PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    action_code VARCHAR(60) NOT NULL REFERENCES contribution_rules(action_code) ON DELETE RESTRICT,
    issue_id INTEGER REFERENCES issues(id) ON DELETE SET NULL,
    points_delta INTEGER NOT NULL,
    reference_key VARCHAR(140) NOT NULL UNIQUE,
    status VARCHAR(20) NOT NULL DEFAULT 'awarded',
    reason TEXT NOT NULL,
    awarded_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    reversed_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    reversal_reason TEXT,
    reversed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_contribution_ledger_status CHECK (status IN ('awarded', 'reversed'))
);

CREATE INDEX IF NOT EXISTS idx_contribution_ledger_user_status
    ON contribution_points_ledger (user_id, status, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_contribution_ledger_issue
    ON contribution_points_ledger (issue_id)
    WHERE issue_id IS NOT NULL;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'trg_grievance_guidance_updated_at') THEN
        CREATE TRIGGER trg_grievance_guidance_updated_at
        BEFORE UPDATE ON grievance_guidance
        FOR EACH ROW
        EXECUTE FUNCTION set_updated_at_timestamp();
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'trg_fraud_flags_updated_at') THEN
        CREATE TRIGGER trg_fraud_flags_updated_at
        BEFORE UPDATE ON fraud_flags
        FOR EACH ROW
        EXECUTE FUNCTION set_updated_at_timestamp();
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'trg_contribution_rules_updated_at') THEN
        CREATE TRIGGER trg_contribution_rules_updated_at
        BEFORE UPDATE ON contribution_rules
        FOR EACH ROW
        EXECUTE FUNCTION set_updated_at_timestamp();
    END IF;
END $$;
