-- ============================================================================
-- Migration 003 (UP): AI Analysis, Supporters, Comments & Moderation
-- Features 1 (AI Detection), 2 (Duplicates/Support), 3 (CivicFeed)
-- ============================================================================

-- 1. issue_ai_analysis: Stores Gemini vision analyses & citizen confirmations
CREATE TABLE IF NOT EXISTS issue_ai_analysis (
    id SERIAL PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    issue_id INTEGER REFERENCES issues(id) ON DELETE SET NULL,
    image_path VARCHAR(500),
    provider VARCHAR(50) NOT NULL DEFAULT 'gemini',
    model_name VARCHAR(100),
    detected_issue_type VARCHAR(100),
    suggested_category_id INTEGER REFERENCES categories(id) ON DELETE SET NULL,
    suggested_category_name VARCHAR(100),
    suggested_severity VARCHAR(20),
    confidence_score NUMERIC(5, 4),
    explanation TEXT,
    raw_validation_summary JSONB,
    citizen_action VARCHAR(30) NOT NULL DEFAULT 'pending',
    final_category_id INTEGER REFERENCES categories(id) ON DELETE SET NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'completed',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 2. issue_supporters: Unique citizen endorsements preventing duplicate support
CREATE TABLE IF NOT EXISTS issue_supporters (
    id SERIAL PRIMARY KEY,
    issue_id INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_issue_supporters_issue_user UNIQUE (issue_id, user_id)
);

-- 3. issue_comments: Public CivicFeed discussion with moderation states
CREATE TABLE IF NOT EXISTS issue_comments (
    id SERIAL PRIMARY KEY,
    issue_id INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    content TEXT NOT NULL,
    moderation_status VARCHAR(20) NOT NULL DEFAULT 'visible',
    moderated_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    moderation_reason TEXT,
    moderated_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 4. moderation_reports: Citizen reports of inappropriate issues or comments
CREATE TABLE IF NOT EXISTS moderation_reports (
    id SERIAL PRIMARY KEY,
    reporter_user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    target_type VARCHAR(20) NOT NULL,
    issue_id INTEGER REFERENCES issues(id) ON DELETE CASCADE,
    comment_id INTEGER REFERENCES issue_comments(id) ON DELETE CASCADE,
    reason VARCHAR(100) NOT NULL,
    details TEXT,
    status VARCHAR(20) NOT NULL DEFAULT 'open',
    reviewed_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    review_notes TEXT,
    reviewed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_ai_confidence_range') THEN
        ALTER TABLE issue_ai_analysis
            ADD CONSTRAINT chk_ai_confidence_range
            CHECK (confidence_score IS NULL OR (confidence_score >= 0 AND confidence_score <= 1));
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_ai_citizen_action') THEN
        ALTER TABLE issue_ai_analysis
            ADD CONSTRAINT chk_ai_citizen_action
            CHECK (citizen_action IN ('pending', 'confirmed', 'corrected', 'dismissed', 'fallback_manual'));
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_ai_status') THEN
        ALTER TABLE issue_ai_analysis
            ADD CONSTRAINT chk_ai_status
            CHECK (status IN ('completed', 'fallback', 'failed'));
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_comments_content_nonempty') THEN
        ALTER TABLE issue_comments
            ADD CONSTRAINT chk_comments_content_nonempty
            CHECK (LENGTH(TRIM(content)) > 0);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_comments_moderation_status') THEN
        ALTER TABLE issue_comments
            ADD CONSTRAINT chk_comments_moderation_status
            CHECK (moderation_status IN ('visible', 'flagged', 'hidden', 'removed'));
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_reports_target_type') THEN
        ALTER TABLE moderation_reports
            ADD CONSTRAINT chk_reports_target_type
            CHECK (
                (target_type = 'issue' AND issue_id IS NOT NULL AND comment_id IS NULL)
                OR (target_type = 'comment' AND comment_id IS NOT NULL)
            );
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_reports_status') THEN
        ALTER TABLE moderation_reports
            ADD CONSTRAINT chk_reports_status
            CHECK (status IN ('open', 'reviewed', 'action_taken', 'dismissed'));
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'trg_issue_ai_analysis_updated_at') THEN
        CREATE TRIGGER trg_issue_ai_analysis_updated_at
        BEFORE UPDATE ON issue_ai_analysis
        FOR EACH ROW
        EXECUTE FUNCTION set_updated_at_timestamp();
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'trg_issue_comments_updated_at') THEN
        CREATE TRIGGER trg_issue_comments_updated_at
        BEFORE UPDATE ON issue_comments
        FOR EACH ROW
        EXECUTE FUNCTION set_updated_at_timestamp();
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_ai_analysis_user_id ON issue_ai_analysis (user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_ai_analysis_issue_id ON issue_ai_analysis (issue_id);
CREATE INDEX IF NOT EXISTS idx_issue_supporters_issue_id ON issue_supporters (issue_id);
CREATE INDEX IF NOT EXISTS idx_issue_supporters_user_id ON issue_supporters (user_id);
CREATE INDEX IF NOT EXISTS idx_issue_comments_issue_status ON issue_comments (issue_id, moderation_status, created_at ASC);
CREATE INDEX IF NOT EXISTS idx_issue_comments_user_id ON issue_comments (user_id);
CREATE INDEX IF NOT EXISTS idx_moderation_reports_status ON moderation_reports (status, created_at DESC);

-- Prevent duplicate open reports by the same citizen for the same target
CREATE UNIQUE INDEX IF NOT EXISTS uq_open_report_issue
    ON moderation_reports (reporter_user_id, issue_id)
    WHERE target_type = 'issue' AND status = 'open';

CREATE UNIQUE INDEX IF NOT EXISTS uq_open_report_comment
    ON moderation_reports (reporter_user_id, comment_id)
    WHERE target_type = 'comment' AND status = 'open';
