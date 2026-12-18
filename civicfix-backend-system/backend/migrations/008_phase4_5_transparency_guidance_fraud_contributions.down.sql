-- ============================================================================
-- Migration 008 (DOWN): Rollback Phases 4 & 5 — Transparency, Guidance, Fraud,
-- and Community Contributions
-- ============================================================================

DROP TABLE IF EXISTS contribution_points_ledger;
DROP TABLE IF EXISTS contribution_rules;
DROP TABLE IF EXISTS fraud_flags;
DROP TABLE IF EXISTS grievance_guidance;
