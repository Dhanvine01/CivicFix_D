const express = require('express');
const router = express.Router();
const { sendSuccess, sendCreated, AppError } = require('../utils/response');
const { authenticate, optionalAuthenticate } = require('../middleware/authMiddleware');
const { requireAnyAdmin, requireSuperAdmin } = require('../middleware/roleMiddleware');
const { aiLimiter, writeLimiter } = require('../middleware/rateLimitMiddleware');
const { uploadOptionalEvidenceImage } = require('../middleware/uploadMiddleware');
const { toRelativeImagePath } = require('../services/fileService');
const { isDepartmentAdmin, canAccessIssueRecord } = require('../utils/roles');
const { query } = require('../config/db');
const aiService = require('../services/aiService');
const lifecycleService = require('../services/complaintLifecycleAndLinkingService');
const trustService = require('../services/trustVerificationService');
const engagementService = require('../services/engagementAndIntelligenceService');
const duplicateService = require('../services/duplicateService');
const fraudDetectionService = require('../services/fraudDetectionService');
const citizenGovernanceService = require('../services/citizenGovernanceService');

// Helper: assert issue read/summary access cleanly before returning AI summary or trust assessment
async function loadAccessibleIssueForRead(issueId, requester) {
  const res = await query(
    `SELECT id, user_id, department_id, is_public FROM issues WHERE id = $1 LIMIT 1`,
    [Number(issueId)]
  );
  if (res.rows.length === 0) {
    throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
  }
  const issue = res.rows[0];
  if (!canAccessIssueRecord(requester, issue)) {
    throw new AppError('Access to this complaint is forbidden.', 403, 'FORBIDDEN');
  }
  return issue;
}

/* ============================================================================
 * PART 2: AI COMPLAINT DESCRIPTION IMPROVEMENT, SUMMARIES & INSIGHTS
 * ============================================================================ */

router.post('/ai/improve-description', authenticate, aiLimiter, async (req, res, next) => {
  try {
    const result = await aiService.improveComplaintDescription({
      userId: req.user.id,
      issueId: req.body?.issue_id || null,
      title: req.body?.title || '',
      categoryName: req.body?.category_name || '',
      locationText: req.body?.location_text || req.body?.address || '',
      originalDescription: req.body?.description || req.body?.original_description || '',
    });
    return sendSuccess(res, result, 'Complaint description improvement processed.');
  } catch (err) {
    return next(err);
  }
});

router.patch('/ai/improve-description/:id/action', authenticate, async (req, res, next) => {
  try {
    const updated = await aiService.recordDescriptionImprovementAction({
      userId: req.user.id,
      improvementId: Number(req.params.id),
      action: req.body?.action,
      issueId: req.body?.issue_id || null,
    });
    return sendSuccess(res, updated, 'Description improvement preference recorded.');
  } catch (err) {
    return next(err);
  }
});

router.get('/issues/:id/ai-summary', authenticate, async (req, res, next) => {
  try {
    await loadAccessibleIssueForRead(req.params.id, req.user);
    const force = String(req.query.force).toLowerCase() === 'true';
    const summary = await aiService.getOrGenerateIssueSummary({
      issueId: Number(req.params.id),
      forceRegenerate: force,
    });
    return sendSuccess(res, summary, 'Complaint summary retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

router.post('/issues/:id/ai-summary/regenerate', authenticate, requireAnyAdmin, aiLimiter, async (req, res, next) => {
  try {
    await loadAccessibleIssueForRead(req.params.id, req.user);
    const summary = await aiService.getOrGenerateIssueSummary({
      issueId: Number(req.params.id),
      forceRegenerate: true,
    });
    return sendSuccess(res, summary, 'Complaint summary regenerated successfully.');
  } catch (err) {
    return next(err);
  }
});

router.get('/analytics/ai-insights', authenticate, requireAnyAdmin, async (req, res, next) => {
  try {
    const deptId = isDepartmentAdmin(req.user)
      ? req.user.department_id
      : req.query.department_id
      ? Number(req.query.department_id)
      : null;
    const result = await aiService.generateDashboardInsights({
      roleScope: req.user.role,
      departmentId: deptId,
      locality: req.query.locality || null,
      periodDays: req.query.period_days ? Number(req.query.period_days) : 30,
    });
    return sendSuccess(res, result, 'Dashboard insights generated successfully.');
  } catch (err) {
    return next(err);
  }
});

/* ============================================================================
 * PART 2 & 4: DUPLICATE LINKING, GRANULAR MILESTONES, INSPECTIONS & APPEALS
 * ============================================================================ */

router.get('/issues/:id/links', authenticate, async (req, res, next) => {
  try {
    const summary = await lifecycleService.getComplaintLinksSummary({
      issueId: Number(req.params.id),
      requester: req.user,
    });
    return sendSuccess(res, summary, 'Complaint link relationships retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

router.post('/issues/links', authenticate, requireAnyAdmin, writeLimiter, async (req, res, next) => {
  try {
    const created = await lifecycleService.linkDuplicateComplaints({
      actorUser: req.user,
      masterIssueId: req.body?.master_issue_id,
      linkedIssueId: req.body?.linked_issue_id,
      reason: req.body?.reason,
    });
    return sendCreated(res, created, 'Complaint linked successfully.');
  } catch (err) {
    return next(err);
  }
});

router.delete('/issues/links/:linkId', authenticate, requireAnyAdmin, writeLimiter, async (req, res, next) => {
  try {
    const updated = await lifecycleService.unlinkDuplicateComplaint({
      actorUser: req.user,
      linkId: Number(req.params.linkId),
      reason: req.body?.reason || req.query?.reason,
    });
    return sendSuccess(res, updated, 'Complaint link removed successfully.');
  } catch (err) {
    return next(err);
  }
});

router.get('/issues/:id/milestones', authenticate, async (req, res, next) => {
  try {
    const data = await lifecycleService.getIssueMilestones({
      issueId: Number(req.params.id),
      requester: req.user,
    });
    return sendSuccess(res, data, 'Complaint lifecycle milestones retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

router.post('/issues/:id/milestones', authenticate, requireAnyAdmin, writeLimiter, async (req, res, next) => {
  try {
    const created = await lifecycleService.addAdminMilestoneUpdate({
      actorUser: req.user,
      issueId: Number(req.params.id),
      milestoneCode: req.body?.milestone_code,
      notes: req.body?.notes,
    });
    return sendCreated(res, created, 'Lifecycle milestone recorded successfully.');
  } catch (err) {
    return next(err);
  }
});

router.get('/issues/:id/inspections', authenticate, async (req, res, next) => {
  try {
    const items = await lifecycleService.getIssueInspections({
      issueId: Number(req.params.id),
      requester: req.user,
    });
    return sendSuccess(res, { inspections: items }, 'Field inspections retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

router.post(
  '/issues/:id/inspections',
  authenticate,
  requireAnyAdmin,
  writeLimiter,
  uploadOptionalEvidenceImage,
  async (req, res, next) => {
    try {
      const inspectionImagePath = req.file ? toRelativeImagePath(req.file.filename) : null;
      const created = await lifecycleService.scheduleOrRecordInspection({
        actorUser: req.user,
        issueId: Number(req.params.id),
        scheduledFor: req.body?.scheduled_for,
        notes: req.body?.notes,
        outcome: req.body?.outcome || 'scheduled',
        recommendation: req.body?.recommendation || null,
        inspectionImagePath,
      });
      return sendCreated(res, created, 'Field inspection saved successfully.');
    } catch (err) {
      return next(err);
    }
  }
);

router.get('/issues/:id/verification-requests', authenticate, async (req, res, next) => {
  try {
    const items = await lifecycleService.getIssueVerificationRequests({
      issueId: Number(req.params.id),
      requester: req.user,
    });
    return sendSuccess(res, { requests: items }, 'Verification requests retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

router.post(
  '/issues/:id/verification-requests',
  authenticate,
  writeLimiter,
  uploadOptionalEvidenceImage,
  async (req, res, next) => {
    try {
      const evidencePath = req.file ? toRelativeImagePath(req.file.filename) : null;
      const requestType =
        req.user.role === 'citizen'
          ? 'citizen_appeal'
          : req.body?.request_type || 'additional_evidence';
      const created = await lifecycleService.createVerificationRequestOrAppeal({
        actorUser: req.user,
        issueId: Number(req.params.id),
        requestType,
        message: req.body?.message || req.body?.reason,
        evidencePath,
      });
      return sendCreated(res, created, 'Verification request recorded successfully.');
    } catch (err) {
      return next(err);
    }
  }
);

router.patch(
  '/verification-requests/:requestId/respond',
  authenticate,
  writeLimiter,
  uploadOptionalEvidenceImage,
  async (req, res, next) => {
    try {
      const evidencePath = req.file ? toRelativeImagePath(req.file.filename) : null;
      const updated = await lifecycleService.respondToEvidenceRequest({
        citizenUser: req.user,
        requestId: Number(req.params.requestId),
        responseText: req.body?.response_text || req.body?.message || '',
        evidencePath,
      });
      return sendSuccess(res, updated, 'Evidence response submitted successfully.');
    } catch (err) {
      return next(err);
    }
  }
);

router.patch(
  '/verification-requests/:requestId/resolve',
  authenticate,
  requireAnyAdmin,
  writeLimiter,
  async (req, res, next) => {
    try {
      const updated = await lifecycleService.resolveVerificationRequest({
        actorUser: req.user,
        requestId: Number(req.params.requestId),
        status: req.body?.status,
        resolvedNotes: req.body?.resolved_notes || req.body?.notes || '',
      });
      return sendSuccess(res, updated, 'Verification request resolved successfully.');
    } catch (err) {
      return next(err);
    }
  }
);

/* ============================================================================
 * PART 4 & 5: HYBRID VERIFICATION QUEUE, TRUST SCORE & SUPER ADMIN GOVERNANCE
 * ============================================================================ */

router.get('/verification/weights', authenticate, requireAnyAdmin, async (req, res, next) => {
  try {
    const weights = await trustService.getVerificationWeights();
    return sendSuccess(res, weights, 'Verification score weights retrieved.');
  } catch (err) {
    return next(err);
  }
});

router.patch('/verification/weights', authenticate, requireSuperAdmin, writeLimiter, async (req, res, next) => {
  try {
    const updated = await trustService.updateVerificationWeights(req.user, req.body);
    return sendSuccess(res, updated, 'Verification score weights updated.');
  } catch (err) {
    return next(err);
  }
});

router.get('/verification/queue', authenticate, requireAnyAdmin, async (req, res, next) => {
  try {
    const items = await trustService.getVerificationQueue(req.user, {
      status: req.query.status || null,
      limit: req.query.limit ? Number(req.query.limit) : 30,
    });
    return sendSuccess(res, { items }, 'Verification queue retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

router.get('/issues/:id/trust-assessment', authenticate, async (req, res, next) => {
  try {
    await loadAccessibleIssueForRead(req.params.id, req.user);
    const assessment = await trustService.evaluateIssueTrust({
      issueId: Number(req.params.id),
      forceAi: false,
      requester: req.user,
    });
    return sendSuccess(res, assessment, 'Trust assessment retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

router.post('/issues/:id/trust-assessment/evaluate', authenticate, requireAnyAdmin, aiLimiter, async (req, res, next) => {
  try {
    await loadAccessibleIssueForRead(req.params.id, req.user);
    const assessment = await trustService.evaluateIssueTrust({
      issueId: Number(req.params.id),
      forceAi: true,
      requester: req.user,
    });
    return sendSuccess(res, assessment, 'Complaint trust assessment evaluated successfully.');
  } catch (err) {
    return next(err);
  }
});

router.post('/verification/issues/:id/decide', authenticate, requireAnyAdmin, writeLimiter, async (req, res, next) => {
  try {
    const result = await trustService.decideVerification({
      actorUser: req.user,
      issueId: Number(req.params.id),
      decision: req.body?.decision,
      reason: req.body?.reason,
    });
    return sendSuccess(res, result, 'Verification decision applied successfully.');
  } catch (err) {
    return next(err);
  }
});

/* ============================================================================
 * PART 3: ACHIEVEMENTS, ENHANCED LEADERBOARD, IMPACT, LOCALITY & MAINTENANCE
 * ============================================================================ */

router.get('/contributions/achievements/me', authenticate, async (req, res, next) => {
  try {
    const data = await engagementService.getUserAchievements(req.user.id);
    return sendSuccess(res, data, 'Achievements retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

router.get('/contributions/leaderboard/enhanced', optionalAuthenticate, async (req, res, next) => {
  try {
    const data = await engagementService.getEnhancedLeaderboard({
      timeframe: ['weekly', 'monthly', 'yearly', 'all'].includes(String(req.query.timeframe))
        ? String(req.query.timeframe)
        : 'all',
      locality: req.query.locality || null,
      jurisdictionId: req.query.jurisdiction_id || null,
      categoryId: req.query.category_id || null,
      limit: req.query.limit || 25,
    });
    return sendSuccess(res, data, 'Enhanced leaderboard retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

// Authenticated Citizen Self-View: Manual Trust Status, Appeals & Approved/Awarded Recognition Certificates
router.get('/contributions/trust-status/me', authenticate, async (req, res, next) => {
  try {
    const data = await citizenGovernanceService.getCitizenOwnTrustAndRecognitions(req.user.id);
    return sendSuccess(res, data, 'Trust verification and recognition summary retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

router.post('/contributions/trust-appeal', authenticate, writeLimiter, async (req, res, next) => {
  try {
    const data = await citizenGovernanceService.submitCitizenTrustAppeal(req.user, {
      reason: req.body?.reason,
    });
    return sendCreated(res, data, 'Trust verification appeal submitted successfully.');
  } catch (err) {
    return next(err);
  }
});

router.get('/contributions/recognitions/me', authenticate, async (req, res, next) => {
  try {
    const data = await citizenGovernanceService.getCitizenOwnTrustAndRecognitions(req.user.id);
    return sendSuccess(res, { recognitions: data.recognitions }, 'Citizen recognitions retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

router.get('/contributions/recognitions/:id/certificate.pdf', authenticate, async (req, res, next) => {
  try {
    const { buffer, filename } = await citizenGovernanceService.generateRecognitionCertificatePdf(req.params.id, req.user);
    res.setHeader('Content-Type', 'application/pdf');
    res.setHeader('Content-Disposition', `attachment; filename="${filename}"`);
    return res.send(buffer);
  } catch (err) {
    return next(err);
  }
});

router.post('/contributions/adjust', authenticate, requireSuperAdmin, writeLimiter, async (req, res, next) => {
  try {
    const row = await engagementService.adjustOrReverseContribution(req.user, {
      userId: req.body?.user_id,
      pointsDelta: req.body?.points_delta,
      reason: req.body?.reason,
      reverseLedgerId: req.body?.reverse_ledger_id || null,
    });
    return sendSuccess(res, row, 'Contribution adjustment recorded successfully.');
  } catch (err) {
    return next(err);
  }
});

router.get('/contributions/achievement-rules', authenticate, requireSuperAdmin, async (req, res, next) => {
  try {
    const rules = await engagementService.listAchievementDefinitions();
    return sendSuccess(res, { rules }, 'Achievement rules retrieved.');
  } catch (err) {
    return next(err);
  }
});

router.patch('/contributions/achievement-rules/:code', authenticate, requireSuperAdmin, writeLimiter, async (req, res, next) => {
  try {
    const updated = await engagementService.updateAchievementDefinition(req.user, req.params.code, req.body);
    return sendSuccess(res, updated, 'Achievement rule updated.');
  } catch (err) {
    return next(err);
  }
});

router.get('/impact/dashboard', authenticate, async (req, res, next) => {
  try {
    const data = await engagementService.getCommunityImpactDashboard({
      userId: req.user.id,
      locality: req.query.locality || null,
      dateFrom: req.query.date_from || null,
      dateTo: req.query.date_to || null,
    });
    return sendSuccess(res, data, 'Community impact dashboard retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

router.get('/localities/intelligence', optionalAuthenticate, async (req, res, next) => {
  try {
    const data = await engagementService.getLocalityIntelligence({
      locality: req.query.locality || null,
      jurisdictionId: req.query.jurisdiction_id || null,
      categoryId: req.query.category_id || null,
    });
    return sendSuccess(res, data, 'Locality intelligence retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

router.get('/predictions/maintenance', optionalAuthenticate, async (req, res, next) => {
  try {
    const data = await engagementService.getPredictiveMaintenance({
      locality: req.query.locality || null,
      categoryId: req.query.category_id || null,
      jurisdictionId: req.query.jurisdiction_id || null,
      lookbackDays: req.query.lookback_days || 180,
    });
    return sendSuccess(res, data, 'Predictive maintenance analysis retrieved.');
  } catch (err) {
    return next(err);
  }
});

/* ============================================================================
 * PART 2 & 3/4/5: DUPLICATE DECISIONS, ADMIN DUPLICATE REVIEW & FRAUD VERIFICATION
 * ============================================================================ */

// Citizen: confirm ("yes_same_issue") or reject ("no_different_issue") duplicate candidate
router.post('/issues/:id/duplicate-decision', authenticate, writeLimiter, async (req, res, next) => {
  try {
    const result = await duplicateService.recordCitizenDuplicateDecision({
      user: req.user,
      issueId: Number(req.params.id),
      decision: req.body?.decision,
      candidateIssueId: req.body?.candidate_issue_id || null,
    });
    return sendSuccess(res, result, 'Duplicate confirmation decision recorded.');
  } catch (err) {
    return next(err);
  }
});

// Admin: side-by-side duplicate candidates list & decision
router.get('/admin/duplicates', authenticate, requireAnyAdmin, async (req, res, next) => {
  try {
    const items = await duplicateService.listAdminDuplicateReviews(req.user, {
      status: req.query.status || null,
      limit: req.query.limit || 50,
    });
    return sendSuccess(res, { items }, 'Duplicate candidate comparisons retrieved.');
  } catch (err) {
    return next(err);
  }
});

router.post('/admin/duplicates/:matchId/decide', authenticate, requireAnyAdmin, writeLimiter, async (req, res, next) => {
  try {
    const updated = await duplicateService.decideAdminDuplicateMatch({
      actorUser: req.user,
      matchId: Number(req.params.matchId),
      decision: req.body?.decision,
      reason: req.body?.reason || null,
    });
    return sendSuccess(res, updated, 'Duplicate candidate decision recorded.');
  } catch (err) {
    return next(err);
  }
});

// Citizen: safe verification status & post-submission clarification (never exposes internal fraud rules)
router.get('/issues/:id/fraud-verification', authenticate, async (req, res, next) => {
  try {
    const summary = await fraudDetectionService.getCitizenVerificationSummary(Number(req.params.id), req.user);
    return sendSuccess(res, summary, 'Complaint verification summary retrieved.');
  } catch (err) {
    return next(err);
  }
});

router.patch(
  '/issues/:id/evidence-clarification',
  authenticate,
  writeLimiter,
  uploadOptionalEvidenceImage,
  async (req, res, next) => {
    try {
      const supplementaryImagePath = req.file ? toRelativeImagePath(req.file.filename) : null;
      const result = await fraudDetectionService.submitCitizenEvidenceClarification({
        citizenUser: req.user,
        issueId: Number(req.params.id),
        description: req.body?.description || null,
        latitude: req.body?.latitude ?? null,
        longitude: req.body?.longitude ?? null,
        address: req.body?.address || null,
        supplementaryImagePath,
      });
      return sendSuccess(res, result, 'Evidence clarification submitted.');
    } catch (err) {
      return next(err);
    }
  }
);

// Admin: multi-factor Fraud Detection Panel & 5 Verification Actions
router.get('/fraud/weights', authenticate, requireAnyAdmin, async (req, res, next) => {
  try {
    const weights = await fraudDetectionService.getFraudWeights();
    return sendSuccess(res, weights, 'Fraud risk weights retrieved.');
  } catch (err) {
    return next(err);
  }
});

router.patch('/fraud/weights', authenticate, requireSuperAdmin, writeLimiter, async (req, res, next) => {
  try {
    const updated = await fraudDetectionService.updateFraudWeights(req.user, req.body);
    return sendSuccess(res, updated, 'Fraud risk weights updated.');
  } catch (err) {
    return next(err);
  }
});

router.get('/admin/fraud/assessments', authenticate, requireAnyAdmin, async (req, res, next) => {
  try {
    const items = await fraudDetectionService.listAdminFraudAssessments(req.user, {
      riskClassification: req.query.risk_classification || null,
      verificationStatus: req.query.verification_status || null,
      limit: req.query.limit || 50,
    });
    return sendSuccess(res, { items }, 'Fraud risk assessments retrieved.');
  } catch (err) {
    return next(err);
  }
});

router.get('/admin/fraud/assessments/:issueId', authenticate, requireAnyAdmin, async (req, res, next) => {
  try {
    const detail = await fraudDetectionService.getAdminFraudAssessmentDetail(req.user, Number(req.params.issueId));
    return sendSuccess(res, detail, 'Fraud assessment detail retrieved.');
  } catch (err) {
    return next(err);
  }
});

router.post('/admin/fraud/assessments/:issueId/decide', authenticate, requireAnyAdmin, writeLimiter, async (req, res, next) => {
  try {
    const updated = await fraudDetectionService.decideAdminFraudVerification({
      actorUser: req.user,
      issueId: Number(req.params.issueId),
      action: req.body?.action,
      reason: req.body?.reason || null,
    });
    return sendSuccess(res, updated, 'Fraud verification decision recorded.');
  } catch (err) {
    return next(err);
  }
});

router.get('/issues/:id/community-verifications', optionalAuthenticate, async (req, res, next) => {
  try {
    await loadAccessibleIssueForRead(req.params.id, req.user || null);
    const summary = await engagementService.getCommunityVerifications({
      issueId: Number(req.params.id),
      requesterId: req.user?.id || null,
    });
    return sendSuccess(res, summary, 'Community verifications retrieved.');
  } catch (err) {
    return next(err);
  }
});

router.post('/issues/:id/community-verify', authenticate, writeLimiter, async (req, res, next) => {
  try {
    const summary = await engagementService.submitCommunityVerification({
      issueId: Number(req.params.id),
      userId: req.user.id,
      voteType: req.body?.vote_type,
      notes: req.body?.notes || null,
    });
    return sendSuccess(res, summary, 'Community verification recorded.');
  } catch (err) {
    return next(err);
  }
});

module.exports = router;
