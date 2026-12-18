const express = require('express');
const router = express.Router();
const { sendSuccess, sendCreated, sendPaginated } = require('../utils/response');
const { authenticate, optionalAuthenticate } = require('../middleware/authMiddleware');
const { requireSuperAdmin, requireAnyAdmin } = require('../middleware/roleMiddleware');
const { recordAuditLog } = require('../services/auditService');
const {
  listSlaPolicies,
  upsertSlaPolicy,
  getSlaOverview,
} = require('../services/slaService');
const { processOverdueComplaints } = require('../services/escalationService');
const {
  getDepartmentAdminWorkloadSnapshot,
} = require('../services/workloadService');
const {
  getPredictiveIssueHotspots,
  generateHotspotAlerts,
  listHotspotAlerts,
  acknowledgeHotspotAlert,
} = require('../services/predictionService');
const {
  subscribeCitizen,
  unsubscribeCitizen,
  listCitizenSubscriptions,
} = require('../services/subscriptionService');
const {
  getPublicTransparencySummary,
  listPublicTransparencyIssues,
  listGrievanceGuidance,
  upsertGrievanceGuidance,
} = require('../services/transparencyService');
const {
  listFraudFlags,
  listMyFraudFlags,
  submitFraudFlagAppeal,
  reviewFraudFlag,
  getCitizenContributionSummary,
  getPublicContributionLeaderboard,
  listContributionRules,
  updateContributionRule,
} = require('../services/fraudAndContributionService');

/* ============================================================================
 * FEATURE 15: SLA MANAGEMENT
 * ============================================================================ */

// GET /api/sla/overview & /api/sla/dashboard (Admin SLA overview)
const getSlaOverviewHandler = async (req, res, next) => {
  try {
    const deptId =
      req.user.role === 'department_admin'
        ? req.user.department_id
        : req.query.department_id
          ? Number(req.query.department_id)
          : null;
    const overview = await getSlaOverview({ departmentId: deptId });
    return sendSuccess(res, overview, 'SLA monitoring overview retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};
router.get('/sla/overview', authenticate, requireAnyAdmin, getSlaOverviewHandler);
router.get('/sla/dashboard', authenticate, requireAnyAdmin, getSlaOverviewHandler);

// GET /api/sla/policies
router.get('/sla/policies', optionalAuthenticate, async (req, res, next) => {
  try {
    const policies = await listSlaPolicies({
      includeInactive:
        req.user?.role === 'super_admin' &&
        String(req.query.include_inactive).toLowerCase() === 'true',
    });
    return sendSuccess(res, { policies }, 'SLA policies retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

// POST /api/sla/policies (Super Admin only)
router.post('/sla/policies', authenticate, requireSuperAdmin, async (req, res, next) => {
  try {
    const policy = await upsertSlaPolicy(req.user, req.body, null);
    return sendCreated(res, { policy }, 'SLA policy created successfully.');
  } catch (err) {
    return next(err);
  }
});

// PATCH /api/sla/policies/:id (Super Admin only)
router.patch('/sla/policies/:id', authenticate, requireSuperAdmin, async (req, res, next) => {
  try {
    const policy = await upsertSlaPolicy(req.user, req.body, Number(req.params.id));
    return sendSuccess(res, { policy }, 'SLA policy updated successfully.');
  } catch (err) {
    return next(err);
  }
});

// POST /api/sla/evaluate (Super Admin trigger for SLA pre-deadline warning + overdue breach sweep)
router.post('/sla/evaluate', authenticate, requireSuperAdmin, async (req, res, next) => {
  try {
    const result = await processOverdueComplaints();
    const breachesEscalated =
      result.escalatedCount ??
      result.escalated_count ??
      result.slaSummary?.breaches_triggered_count ??
      0;
    const warningsIssued =
      result.slaSummary?.warnings_triggered_count ?? result.sla_warning_count ?? 0;
    const enriched = {
      ...result,
      breaches_escalated: breachesEscalated,
      warnings_issued: warningsIssued,
    };
    await recordAuditLog({
      actorUserId: req.user.id,
      actorRole: req.user.role,
      action: 'SLA_SWEEP_EXECUTED',
      targetType: 'system',
      targetId: 0,
      summary: 'Manual SLA pre-deadline warning and breach sweep triggered by Super Admin.',
      metadata: enriched,
      ipAddress: req.ip,
    });
    return sendSuccess(
      res,
      { ...enriched, evaluation: enriched },
      'SLA pre-deadline warning and breach sweep completed.'
    );
  } catch (err) {
    return next(err);
  }
});

/* ============================================================================
 * FEATURE 16: AUTOMATIC WORKLOAD BALANCING
 * ============================================================================ */

// GET /api/workload/suggest-assignee?department_id=...
router.get('/workload/suggest-assignee', authenticate, requireAnyAdmin, async (req, res, next) => {
  try {
    const departmentId =
      req.user.role === 'department_admin'
        ? req.user.department_id
        : Number(req.query.department_id);
    const suggestion = await getDepartmentAdminWorkloadSnapshot(departmentId);
    return sendSuccess(
      res,
      suggestion,
      'Workload-balanced assignee recommendation computed.'
    );
  } catch (err) {
    return next(err);
  }
});

// GET /api/workload/departments/:departmentId
router.get(
  '/workload/departments/:departmentId',
  authenticate,
  requireAnyAdmin,
  async (req, res, next) => {
    try {
      const requestedDeptId = Number(req.params.departmentId);
      if (
        req.user.role === 'department_admin' &&
        Number(req.user.department_id) !== requestedDeptId
      ) {
        return res.status(403).json({
          success: false,
          error: {
            code: 'FORBIDDEN_DEPARTMENT_ACCESS',
            message: 'Department administrators may only inspect workload for their own department.',
          },
        });
      }
      const snapshot = await getDepartmentAdminWorkloadSnapshot(requestedDeptId);
      return sendSuccess(res, snapshot, 'Department workload snapshot retrieved successfully.');
    } catch (err) {
      return next(err);
    }
  }
);

/* ============================================================================
 * FEATURE 17: PREDICTIVE ISSUE DETECTION
 * ============================================================================ */

const getPredictionsHandler = async (req, res, next) => {
  try {
    const insights = await getPredictiveIssueHotspots({
      locality: req.query.locality || null,
      categoryId: req.query.category_id || null,
      jurisdictionId: req.query.jurisdiction_id || null,
      lookbackDays: req.query.lookback_days || 180,
      minHistoricalThreshold:
        req.query.min_historical_threshold || req.query.min_cluster_size || null,
    });

    return sendSuccess(
      res,
      insights,
      insights.sufficient_data
        ? 'Predictive issue risk insights generated from historical complaints.'
        : insights.message
    );
  } catch (err) {
    return next(err);
  }
};

router.get('/predictions/hotspots', optionalAuthenticate, getPredictionsHandler);
router.get('/analytics/predictions', optionalAuthenticate, getPredictionsHandler);

// Feature Section 6: Geographic Hotspot Alerts
router.get('/predictions/alerts', optionalAuthenticate, async (req, res, next) => {
  try {
    const alerts = await listHotspotAlerts({
      status: req.query.status || 'active',
      limit: req.query.limit || 30,
    });
    return sendSuccess(res, { alerts }, 'Geographic hotspot alerts retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

router.post('/predictions/alerts/generate', authenticate, requireSuperAdmin, async (req, res, next) => {
  try {
    const result = await generateHotspotAlerts({
      minRiskScore: req.body?.min_risk_score || 55,
    });
    return sendCreated(res, result, `Generated ${result.generated_count} new geographic hotspot alert(s).`);
  } catch (err) {
    return next(err);
  }
});

router.patch('/predictions/alerts/:id/acknowledge', authenticate, requireAnyAdmin, async (req, res, next) => {
  try {
    const updated = await acknowledgeHotspotAlert(
      Number(req.params.id),
      req.user,
      req.body?.status || 'acknowledged'
    );
    return sendSuccess(res, { alert: updated }, 'Hotspot alert updated successfully.');
  } catch (err) {
    return next(err);
  }
});

/* ============================================================================
 * FEATURE 18: CITIZEN SUBSCRIPTIONS
 * ============================================================================ */

// POST /api/subscriptions
router.post('/subscriptions', authenticate, async (req, res, next) => {
  try {
    const subscription = await subscribeCitizen(req.user, req.body);
    return sendCreated(res, { subscription }, 'Subscription saved successfully.');
  } catch (err) {
    return next(err);
  }
});

// GET /api/subscriptions
router.get('/subscriptions', authenticate, async (req, res, next) => {
  try {
    const subscriptions = await listCitizenSubscriptions(req.user.id);
    return sendSuccess(res, { subscriptions }, 'Subscriptions retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

// DELETE /api/subscriptions/:id
router.delete('/subscriptions/:id', authenticate, async (req, res, next) => {
  try {
    const unsubscribed = await unsubscribeCitizen(req.user.id, Number(req.params.id));
    return sendSuccess(res, { subscription: unsubscribed }, 'Unsubscribed successfully.');
  } catch (err) {
    return next(err);
  }
});

/* ============================================================================
 * FEATURE 20: PUBLIC TRANSPARENCY PORTAL APIS
 * ============================================================================ */

// GET /api/transparency/summary & /api/transparency/overview
const getTransparencySummaryHandler = async (_req, res, next) => {
  try {
    const summary = await getPublicTransparencySummary();
    return sendSuccess(res, summary, 'Public transparency portal summary retrieved.');
  } catch (err) {
    return next(err);
  }
};

router.get('/transparency/summary', getTransparencySummaryHandler);
router.get('/transparency/overview', getTransparencySummaryHandler);

// GET /api/transparency/issues
router.get('/transparency/issues', async (req, res, next) => {
  try {
    const { items, pagination } = await listPublicTransparencyIssues(req.query);
    return sendPaginated(
      res,
      items,
      pagination,
      'Public transparency issues retrieved (PII and private records excluded).'
    );
  } catch (err) {
    return next(err);
  }
});

/* ============================================================================
 * FEATURE 21: GRIEVANCE GUIDANCE
 * ============================================================================ */

// GET /api/guidance
router.get('/guidance', optionalAuthenticate, async (req, res, next) => {
  try {
    const guidance = await listGrievanceGuidance({
      language: req.query.lang || req.query.language || 'en',
      categoryId: req.query.category_id || null,
      departmentId: req.query.department_id || null,
      includeUnpublished:
        req.user?.role === 'super_admin' &&
        String(req.query.include_unpublished).toLowerCase() === 'true',
    });
    return sendSuccess(res, { guidance }, 'Grievance guidance retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

// POST /api/guidance (Super Admin only)
router.post('/guidance', authenticate, requireSuperAdmin, async (req, res, next) => {
  try {
    const entry = await upsertGrievanceGuidance(req.user, req.body, null);
    return sendCreated(res, { guidance: entry }, 'Grievance guidance created successfully.');
  } catch (err) {
    return next(err);
  }
});

// PATCH /api/guidance/:id (Super Admin only)
router.patch('/guidance/:id', authenticate, requireSuperAdmin, async (req, res, next) => {
  try {
    const entry = await upsertGrievanceGuidance(
      req.user,
      req.body,
      Number(req.params.id)
    );
    return sendSuccess(res, { guidance: entry }, 'Grievance guidance updated successfully.');
  } catch (err) {
    return next(err);
  }
});

/* ============================================================================
 * FEATURE 24: FRAUD & SPAM DETECTION (MODERATION & CITIZEN APPEAL)
 * ============================================================================ */

// GET /api/fraud/flags (Super Admin views all; Citizen views flags on their own submissions)
router.get('/fraud/flags', authenticate, async (req, res, next) => {
  try {
    if (req.user.role === 'super_admin') {
      const flags = await listFraudFlags(req.query);
      return sendSuccess(res, { flags }, 'Fraud/spam flags retrieved successfully.');
    }
    const flags = await listMyFraudFlags(req.user.id);
    return sendSuccess(res, { flags }, 'Your account moderation flags retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

// GET /api/fraud/my-flags
router.get('/fraud/my-flags', authenticate, async (req, res, next) => {
  try {
    const flags = await listMyFraudFlags(req.user.id);
    return sendSuccess(res, { flags }, 'Your account moderation flags retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

// POST /api/fraud/flags/:id/appeal (Citizen appeals a flag on their own item)
router.post('/fraud/flags/:id/appeal', authenticate, async (req, res, next) => {
  try {
    const flag = await submitFraudFlagAppeal(req.user.id, Number(req.params.id), {
      appeal_reason: req.body.appeal_reason || req.body.appeal_notes || req.body.reason,
    });
    return sendSuccess(res, { flag }, 'Fraud flag appeal submitted for Super Admin review.');
  } catch (err) {
    return next(err);
  }
});

// PATCH /api/fraud/flags/:id/review (Super Admin marks confirmed_fraud or false_positive)
router.patch('/fraud/flags/:id/review', authenticate, requireSuperAdmin, async (req, res, next) => {
  try {
    const status = req.body.status || req.body.review_status || req.body.decision;
    const flag = await reviewFraudFlag(req.user, Number(req.params.id), {
      status,
      review_notes: req.body.review_notes || req.body.reason,
    });
    return sendSuccess(res, { flag }, `Fraud flag reviewed and marked as ${status}.`);
  } catch (err) {
    return next(err);
  }
});

/* ============================================================================
 * FEATURE 25: COMMUNITY CONTRIBUTION SYSTEM
 * ============================================================================ */

// GET /api/contributions/me
router.get('/contributions/me', authenticate, async (req, res, next) => {
  try {
    const profile = await getCitizenContributionSummary(req.user.id);
    return sendSuccess(res, profile, 'Your community contribution summary retrieved.');
  } catch (err) {
    return next(err);
  }
});

// GET /api/contributions/leaderboard
router.get('/contributions/leaderboard', optionalAuthenticate, async (req, res, next) => {
  try {
    const data = await getPublicContributionLeaderboard({
      limit: req.query.limit || 20,
    });
    return sendSuccess(res, data, 'Community contribution leaderboard retrieved.');
  } catch (err) {
    return next(err);
  }
});

// GET /api/contributions/rules
router.get('/contributions/rules', optionalAuthenticate, async (_req, res, next) => {
  try {
    const rules = await listContributionRules();
    return sendSuccess(res, { rules }, 'Community contribution rules retrieved.');
  } catch (err) {
    return next(err);
  }
});

// PATCH /api/contributions/rules/:actionCode (Super Admin only)
router.patch(
  '/contributions/rules/:actionCode',
  authenticate,
  requireSuperAdmin,
  async (req, res, next) => {
    try {
      const rule = await updateContributionRule(
        req.user,
        req.params.actionCode,
        req.body
      );
      return sendSuccess(res, { rule }, 'Contribution rule updated successfully.');
    } catch (err) {
      return next(err);
    }
  }
);

module.exports = router;
