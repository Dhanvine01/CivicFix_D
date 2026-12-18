-- ============================================================================
-- CivicFix PostgreSQL Initial Seed Data
-- File: database/seed.sql
-- Purpose: Idempotent insertion of initial civic categories and configurable
--          system settings. Does NOT create mock complaints or hardcoded
--          admin credentials.
-- ============================================================================

-- Initial Civic Issue Categories
INSERT INTO categories (category_name, description, is_active)
VALUES
    ('Roads and Potholes', 'Damaged road surfaces, potholes, broken pavements, and unsafe intersections.', TRUE),
    ('Waste Management', 'Overflowing garbage bins, missed waste collection, and illegal dumping.', TRUE),
    ('Drainage Problems', 'Blocked storm drains, damaged manholes, and sewage overflow issues.', TRUE),
    ('Water Supply', 'Pipe leakages, low water pressure, contaminated supply, or water outages.', TRUE),
    ('Streetlights', 'Non-functional streetlights, flickering poles, and dark public walkways.', TRUE),
    ('Public Sanitation', 'Unsanitary public toilets, unhygienic market areas, and civic cleanliness.', TRUE),
    ('Waterlogging', 'Stagnant rainwater, flooded streets, and poor runoff clearance.', TRUE),
    ('Other', 'Other public infrastructure and municipal civic concerns not listed above.', TRUE)
ON CONFLICT (category_name) DO NOTHING;

-- Default System Configuration Settings
INSERT INTO system_settings (setting_key, setting_value)
VALUES
    ('escalation_hours', '72'),
    ('reopen_window_days', '7'),
    ('max_reopen_count', '2')
ON CONFLICT (setting_key) DO NOTHING;
