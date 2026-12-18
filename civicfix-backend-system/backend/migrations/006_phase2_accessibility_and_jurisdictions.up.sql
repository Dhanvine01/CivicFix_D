-- ============================================================================
-- Migration 006 (UP): Phase 2 — Accessibility & Citizen Experience (Features 11-14)
--
-- Implements additive, non-destructive PostgreSQL schema structures for:
--   11. Multilingual Reporting (English 'en', Kannada 'kn', extensible ISO codes)
--       - Preserves original citizen text untouched alongside optional translated text
--   12. Voice-Based Complaints (speech-to-text transcripts, validation, review/edit)
--   13. Offline Reporting (server-side drafts + idempotent client_sync_id dedup)
--   14. Smart Jurisdiction Detection (verified geographic ward/panchayat/municipality
--       boundaries, strictly separate from department_id assignment)
-- ============================================================================

-- 1. User preferred language (extensible ISO-639/BCP-47 code, defaults to 'en')
ALTER TABLE users
    ADD COLUMN IF NOT EXISTS preferred_language VARCHAR(16) NOT NULL DEFAULT 'en';

-- 2. Multilingual category translations table (Feature 11)
CREATE TABLE IF NOT EXISTS category_translations (
    id SERIAL PRIMARY KEY,
    category_id INTEGER NOT NULL REFERENCES categories(id) ON DELETE CASCADE,
    language_code VARCHAR(16) NOT NULL,
    translated_name VARCHAR(150) NOT NULL,
    translated_description TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_category_translations_cat_lang UNIQUE (category_id, language_code)
);

-- Seed verified Kannada ('kn') and English ('en') translations for the 8 civic categories
INSERT INTO category_translations (category_id, language_code, translated_name, translated_description)
SELECT id, 'en', category_name, description FROM categories
ON CONFLICT (category_id, language_code) DO NOTHING;

INSERT INTO category_translations (category_id, language_code, translated_name, translated_description)
SELECT c.id, 'kn', v.kn_name, v.kn_desc
FROM categories c
INNER JOIN (
    VALUES
        ('Roads and Potholes', 'ರಸ್ತೆಗಳು ಮತ್ತು ಗುಂಡಿಗಳು', 'ಹಾನಿಗೊಳಗಾದ ರಸ್ತೆಗಳು, ಗುಂಡಿಗಳು, ಒಡೆದ ಪಾದಚಾರಿ ಮಾರ್ಗಗಳು ಮತ್ತು ಅಸುರಕ್ಷಿತ ವೃತ್ತಗಳು.'),
        ('Waste Management', 'ತ್ಯಾಜ್ಯ ನಿರ್ವಹಣೆ', 'ತುಂಬಿ ಚೆಲ್ಲುತ್ತಿರುವ ಕಸದ ತೊಟ್ಟಿಗಳು, ಕಸ ವಿಲೇವಾರಿ ವಿಳಂಬ ಮತ್ತು ಅನಧಿಕೃತ ಕಸ ಸುರಿಯುವಿಕೆ.'),
        ('Drainage Problems', 'ಒಳಚರಂಡಿ ಸಮಸ್ಯೆಗಳು', 'ಕಟ್ಟಿಕೊಂಡಿರುವ ಮಳೆನೀರು ಚರಂಡಿಗಳು, ಹಾನಿಗೊಳಗಾದ ಮ್ಯಾನ್‌ಹೋಲ್‌ಗಳು ಮತ್ತು ಚರಂಡಿ ನೀರು ಉಕ್ಕಿ ಹರಿಯುವಿಕೆ.'),
        ('Water Supply', 'ನೀರು ಸರಬರಾಜು', 'ಕುಡಿಯುವ ನೀರಿನ ಪೈಪ್ ಸೋರಿಕೆ, ಕಡಿಮೆ ನೀರಿನ ಒತ್ತಡ, ಕಲುಷಿತ ನೀರು ಅಥವಾ ನೀರು ಪೂರೈಕೆ ವ್ಯತ್ಯಯ.'),
        ('Streetlights', 'ಬೀದಿ ದೀಪಗಳು', 'ಕೆಟ್ಟುಹೋದ ಬೀದಿ ದೀಪಗಳು, ಮಿನುಗುವ ವಿದ್ಯುತ್ ಕಂಬಗಳು ಮತ್ತು ಕತ್ತಲಾದ ಸಾರ್ವಜನಿಕ ರಸ್ತೆಗಳು.'),
        ('Public Sanitation', 'ಸಾರ್ವಜನಿಕ ನೈರ್ಮಲ್ಯ', 'ಅಶುಚಿಯಾದ ಸಾರ್ವಜನಿಕ ಶೌಚಾಲಯಗಳು, ಮಾರುಕಟ್ಟೆ ಪ್ರದೇಶಗಳ ಸ್ವಚ್ಛತೆ ಮತ್ತು ಸಾರ್ವಜನಿಕ ನೈರ್ಮಲ್ಯ.'),
        ('Waterlogging', 'ನೀರು ನಿಲ್ಲುವಿಕೆ', 'ಮಳೆನೀರು ನಿಂತುಕೊಳ್ಳುವುದು, ಜಲಾವೃತವಾದ ರಸ್ತೆಗಳು ಮತ್ತು ನೀರು ಸರಾಗವಾಗಿ ಹರಿಯದಿರುವುದು.'),
        ('Other', 'ಇತರೆ', 'ಮೇಲೆ ಪಟ್ಟಿ ಮಾಡದ ಇತರ ಸಾರ್ವಜನಿಕ ಮೂಲಸೌಕರ್ಯ ಮತ್ತು ನಾಗರಿಕ ಸಮಸ್ಯೆಗಳು.')
) AS v(en_name, kn_name, kn_desc) ON LOWER(c.category_name) = LOWER(v.en_name)
ON CONFLICT (category_id, language_code) DO NOTHING;

-- 3. Jurisdictions table (Feature 14 — Smart Jurisdiction Detection)
-- Stores verified administrative geographic boundaries (wards, panchayats, municipalities, zones).
-- Note: Zero invented polygons are seeded; only verified administrative boundaries configured
-- by Super Admin (or verified boundary datasets) are used for automatic containment matching.
CREATE TABLE IF NOT EXISTS jurisdictions (
    id SERIAL PRIMARY KEY,
    code VARCHAR(50) NOT NULL UNIQUE,
    name VARCHAR(150) NOT NULL,
    name_kn VARCHAR(150),
    jurisdiction_type VARCHAR(30) NOT NULL DEFAULT 'ward',
    parent_jurisdiction_name VARCHAR(150),
    ward_number INTEGER,
    min_lat NUMERIC(10, 7),
    max_lat NUMERIC(10, 7),
    min_lng NUMERIC(10, 7),
    max_lng NUMERIC(10, 7),
    boundary_geojson JSONB,
    is_verified BOOLEAN NOT NULL DEFAULT FALSE,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    verified_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    verified_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_jurisdictions_type CHECK (
        jurisdiction_type IN ('ward', 'panchayat', 'municipality', 'zone', 'corporation')
    ),
    CONSTRAINT chk_jurisdictions_bbox_valid CHECK (
        (min_lat IS NULL AND max_lat IS NULL AND min_lng IS NULL AND max_lng IS NULL)
        OR (
            min_lat >= -90 AND max_lat <= 90 AND min_lat <= max_lat
            AND min_lng >= -180 AND max_lng <= 180 AND min_lng <= max_lng
        )
    )
);

CREATE INDEX IF NOT EXISTS idx_jurisdictions_bbox
    ON jurisdictions (is_active, is_verified, min_lat, max_lat, min_lng, max_lng);

CREATE INDEX IF NOT EXISTS idx_jurisdictions_type
    ON jurisdictions (jurisdiction_type, is_active);

-- 4. Voice-Based Complaint Transcripts & Review Drafts (Feature 12)
CREATE TABLE IF NOT EXISTS voice_complaint_drafts (
    id SERIAL PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    issue_id INTEGER REFERENCES issues(id) ON DELETE SET NULL,
    language_code VARCHAR(16) NOT NULL DEFAULT 'en',
    raw_transcript TEXT NOT NULL,
    sanitized_transcript TEXT NOT NULL,
    reviewed_title VARCHAR(200),
    reviewed_description TEXT,
    translated_title VARCHAR(200),
    translated_description TEXT,
    translated_language VARCHAR(16),
    confidence_score NUMERIC(5, 4),
    transcription_source VARCHAR(40) NOT NULL DEFAULT 'android_speech_recognizer',
    status VARCHAR(30) NOT NULL DEFAULT 'pending_review',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_voice_drafts_status CHECK (
        status IN ('pending_review', 'reviewed', 'submitted', 'discarded')
    ),
    CONSTRAINT chk_voice_drafts_raw_nonempty CHECK (LENGTH(TRIM(raw_transcript)) > 0)
);

CREATE INDEX IF NOT EXISTS idx_voice_complaint_drafts_user
    ON voice_complaint_drafts (user_id, created_at DESC);

-- 5. Offline Reporting Drafts & Sync Queue (Feature 13)
-- Never pretends an unsynced draft is already a submitted complaint.
CREATE TABLE IF NOT EXISTS offline_issue_drafts (
    id SERIAL PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    client_sync_id VARCHAR(120) NOT NULL,
    category_id INTEGER REFERENCES categories(id) ON DELETE SET NULL,
    title VARCHAR(200),
    description TEXT,
    original_language VARCHAR(16) NOT NULL DEFAULT 'en',
    input_mode VARCHAR(30) NOT NULL DEFAULT 'offline_draft',
    voice_transcript TEXT,
    latitude NUMERIC(10, 7),
    longitude NUMERIC(10, 7),
    address TEXT,
    locality VARCHAR(150),
    jurisdiction_id INTEGER REFERENCES jurisdictions(id) ON DELETE SET NULL,
    image_path VARCHAR(500),
    is_public BOOLEAN NOT NULL DEFAULT TRUE,
    client_created_at TIMESTAMPTZ,
    sync_status VARCHAR(30) NOT NULL DEFAULT 'draft',
    synced_issue_id INTEGER REFERENCES issues(id) ON DELETE SET NULL,
    last_sync_error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    synced_at TIMESTAMPTZ,
    CONSTRAINT uq_offline_drafts_user_sync_id UNIQUE (user_id, client_sync_id),
    CONSTRAINT chk_offline_drafts_sync_status CHECK (
        sync_status IN ('draft', 'ready_to_sync', 'synced', 'sync_failed')
    )
);

CREATE INDEX IF NOT EXISTS idx_offline_issue_drafts_user_status
    ON offline_issue_drafts (user_id, sync_status, updated_at DESC);

-- 6. Additive columns on issues for Features 11, 12, 13, 14
ALTER TABLE issues
    ADD COLUMN IF NOT EXISTS original_language VARCHAR(16) NOT NULL DEFAULT 'en',
    ADD COLUMN IF NOT EXISTS original_title VARCHAR(200),
    ADD COLUMN IF NOT EXISTS original_description TEXT,
    ADD COLUMN IF NOT EXISTS translated_language VARCHAR(16),
    ADD COLUMN IF NOT EXISTS translated_title VARCHAR(200),
    ADD COLUMN IF NOT EXISTS translated_description TEXT,
    ADD COLUMN IF NOT EXISTS translation_provider VARCHAR(40),
    ADD COLUMN IF NOT EXISTS input_mode VARCHAR(30) NOT NULL DEFAULT 'text',
    ADD COLUMN IF NOT EXISTS voice_draft_id INTEGER REFERENCES voice_complaint_drafts(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS raw_voice_transcript TEXT,
    ADD COLUMN IF NOT EXISTS client_sync_id VARCHAR(120),
    ADD COLUMN IF NOT EXISTS client_created_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS synced_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS jurisdiction_id INTEGER REFERENCES jurisdictions(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS jurisdiction_status VARCHAR(40) NOT NULL DEFAULT 'unverified',
    ADD COLUMN IF NOT EXISTS jurisdiction_detection_method VARCHAR(40),
    ADD COLUMN IF NOT EXISTS jurisdiction_manually_corrected BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS jurisdiction_verified_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS jurisdiction_verified_at TIMESTAMPTZ;

-- Backfill original_title & original_description for pre-existing issues non-destructively
UPDATE issues
SET original_title = COALESCE(original_title, title),
    original_description = COALESCE(original_description, description)
WHERE original_title IS NULL OR original_description IS NULL;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_input_mode') THEN
        ALTER TABLE issues
            ADD CONSTRAINT chk_issues_input_mode
            CHECK (input_mode IN ('text', 'voice', 'offline_sync', 'multilingual_text'));
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_issues_jurisdiction_status') THEN
        ALTER TABLE issues
            ADD CONSTRAINT chk_issues_jurisdiction_status
            CHECK (
                jurisdiction_status IN (
                    'unverified',
                    'auto_detected',
                    'citizen_selected',
                    'manual_review_required',
                    'super_admin_verified'
                )
            );
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'trg_category_translations_updated_at') THEN
        CREATE TRIGGER trg_category_translations_updated_at
        BEFORE UPDATE ON category_translations
        FOR EACH ROW
        EXECUTE FUNCTION set_updated_at_timestamp();
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'trg_jurisdictions_updated_at') THEN
        CREATE TRIGGER trg_jurisdictions_updated_at
        BEFORE UPDATE ON jurisdictions
        FOR EACH ROW
        EXECUTE FUNCTION set_updated_at_timestamp();
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'trg_voice_complaint_drafts_updated_at') THEN
        CREATE TRIGGER trg_voice_complaint_drafts_updated_at
        BEFORE UPDATE ON voice_complaint_drafts
        FOR EACH ROW
        EXECUTE FUNCTION set_updated_at_timestamp();
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'trg_offline_issue_drafts_updated_at') THEN
        CREATE TRIGGER trg_offline_issue_drafts_updated_at
        BEFORE UPDATE ON offline_issue_drafts
        FOR EACH ROW
        EXECUTE FUNCTION set_updated_at_timestamp();
    END IF;
END $$;

-- Idempotency unique index preventing duplicate issue creation on offline retry
CREATE UNIQUE INDEX IF NOT EXISTS uq_issues_user_client_sync_id
    ON issues (user_id, client_sync_id)
    WHERE client_sync_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_issues_jurisdiction_id
    ON issues (jurisdiction_id, status);

CREATE INDEX IF NOT EXISTS idx_issues_original_language
    ON issues (original_language);
