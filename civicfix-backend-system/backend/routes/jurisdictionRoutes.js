const express = require('express');
const router = express.Router();
const { sendSuccess, sendCreated } = require('../utils/response');
const { authenticate, optionalAuthenticate } = require('../middleware/authMiddleware');
const { requireSuperAdmin } = require('../middleware/roleMiddleware');
const {
  detectJurisdictionForCoordinates,
  listJurisdictions,
  createOrUpdateJurisdiction,
  getWardLevelDashboardAnalytics,
} = require('../services/jurisdictionService');

/* ============================================================================
 * FEATURE 14: SMART JURISDICTION DETECTION & BOUNDARY MANAGEMENT
 * ============================================================================ */

const parseOptionalId = (val) => {
  if (
    val === undefined ||
    val === null ||
    val === '' ||
    String(val).toLowerCase() === 'null' ||
    String(val).toLowerCase() === 'undefined'
  ) {
    return null;
  }
  const n = Number(val);
  return Number.isInteger(n) && n > 0 ? n : null;
};

// GET /api/jurisdictions/detect?latitude=...&longitude=...
router.get('/jurisdictions/detect', optionalAuthenticate, async (req, res, next) => {
  try {
    const result = await detectJurisdictionForCoordinates({
      latitude: req.query.latitude,
      longitude: req.query.longitude,
      locality: req.query.locality || null,
      manualJurisdictionId: parseOptionalId(req.query.jurisdiction_id),
    });
    return sendSuccess(res, { ...result, detection: result }, result.message);
  } catch (err) {
    return next(err);
  }
});

// POST /api/jurisdictions/detect
router.post('/jurisdictions/detect', optionalAuthenticate, async (req, res, next) => {
  try {
    const result = await detectJurisdictionForCoordinates({
      latitude: req.body.latitude,
      longitude: req.body.longitude,
      locality: req.body.locality || null,
      manualJurisdictionId: parseOptionalId(req.body.jurisdiction_id),
    });
    return sendSuccess(res, { ...result, detection: result }, result.message);
  } catch (err) {
    return next(err);
  }
});

// GET /api/jurisdictions
router.get('/jurisdictions', optionalAuthenticate, async (req, res, next) => {
  try {
    const jurisdictions = await listJurisdictions({
      onlyVerified: String(req.query.verified_only).toLowerCase() === 'true',
      includeInactive:
        req.user?.role === 'super_admin' &&
        String(req.query.include_inactive).toLowerCase() === 'true',
    });
    const verifiedCount = jurisdictions.filter((j) => j.is_verified && j.is_active).length;
    const activeCount = jurisdictions.filter((j) => j.is_active).length;
    return sendSuccess(
      res,
      {
        jurisdictions,
        verified_count: verifiedCount,
        active_count: activeCount,
        ward_boundaries_configured: verifiedCount > 0,
        allow_submission_without_jurisdiction: true,
      },
      'Jurisdictions retrieved successfully.'
    );
  } catch (err) {
    return next(err);
  }
});

// POST /api/jurisdictions (Super Admin only)
router.post('/jurisdictions', authenticate, requireSuperAdmin, async (req, res, next) => {
  try {
    const jurisdiction = await createOrUpdateJurisdiction(req.user, req.body, null);
    return sendCreated(res, { jurisdiction }, 'Jurisdiction created successfully.');
  } catch (err) {
    return next(err);
  }
});

// PATCH /api/jurisdictions/:id (Super Admin only)
router.patch('/jurisdictions/:id', authenticate, requireSuperAdmin, async (req, res, next) => {
  try {
    const jurisdiction = await createOrUpdateJurisdiction(
      req.user,
      req.body,
      Number(req.params.id)
    );
    return sendSuccess(res, { jurisdiction }, 'Jurisdiction updated successfully.');
  } catch (err) {
    return next(err);
  }
});

/* ============================================================================
 * FEATURE 19: WARD-LEVEL DASHBOARDS & COMPARISONS
 * ============================================================================ */

const getWardDashboardHandler = async (req, res, next) => {
  try {
    const data = await getWardLevelDashboardAnalytics({
      jurisdictionId: req.query.jurisdiction_id || null,
    });
    return sendSuccess(res, data, 'Ward-level dashboard analytics retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

router.get('/wards/dashboard', optionalAuthenticate, getWardDashboardHandler);
router.get('/wards/comparison', optionalAuthenticate, getWardDashboardHandler);
router.get('/analytics/wards', optionalAuthenticate, getWardDashboardHandler);

module.exports = router;
