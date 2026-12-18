-- ============================================================================
-- Migration 009 (UP): Audit Bug Fixes & Section 6 Civic Enhancements
--  1. Idempotent resolution evidence uploads (client_upload_id)
--  2. Persistent Geographic Hotspot Alerts (hotspot_alerts)
--  3. Last reopen metadata on issues (last_reopened_at, last_reopened_reason)
-- ============================================================================

-- 1. Resolution evidence idempotency key to prevent duplicate uploads on retries
ALTER TABLE issue_resolution_evidence
    ADD COLUMN IF NOT EXISTS client_upload_id VARCHAR(120);

CREATE UNIQUE INDEX IF NOT EXISTS uq_resolution_evidence_client_upload
    ON issue_resolution_evidence (issue_id, client_upload_id)
    WHERE client_upload_id IS NOT NULL;

-- 2. Reopen audit fields on issues
ALTER TABLE issues
    ADD COLUMN IF NOT EXISTS last_reopened_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS last_reopened_reason TEXT;

-- 3. Geographic Hotspot Alerts generated from predictive/recurring issue clusters
CREATE TABLE IF NOT EXISTS hotspot_alerts (
    id SERIAL PRIMARY KEY,
    jurisdiction_id INTEGER REFERENCES jurisdictions(id) ON DELETE SET NULL,
    category_id INTEGER REFERENCES categories(id) ON DELETE SET NULL,
    locality VARCHAR(150) NOT NULL,
    center_latitude NUMERIC(10, 7) NOT NULL,
    center_longitude NUMERIC(10, 7) NOT NULL,
    risk_score NUMERIC(5, 2) NOT NULL,
    severity VARCHAR(20) NOT NULL,
    complaint_count INTEGER NOT NULL DEFAULT 0,
    alert_status VARCHAR(20) NOT NULL DEFAULT 'active',
    message TEXT NOT NULL,
    acknowledged_by INTEGER REFERENCES users(id) ON DELETE SET NULL,
    acknowledged_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_hotspot_alerts_status') THEN
        ALTER TABLE hotspot_alerts
            ADD CONSTRAINT chk_hotspot_alerts_status
            CHECK (alert_status IN ('active', 'acknowledged', 'resolved'));
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'trg_hotspot_alerts_updated_at') THEN
        CREATE TRIGGER trg_hotspot_alerts_updated_at
        BEFORE UPDATE ON hotspot_alerts
        FOR EACH ROW
        EXECUTE FUNCTION set_updated_at_timestamp();
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_hotspot_alerts_status ON hotspot_alerts (alert_status, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_hotspot_alerts_locality ON hotspot_alerts (LOWER(locality));
