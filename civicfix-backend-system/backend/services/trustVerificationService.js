const crypto = require('crypto');
const fs = require('fs');
const fsp = require('fs/promises');
const path = require('path');
const db = require('../config/db');
const env = require('../config/env');
const { AppError } = require('../utils/response');
const { isSuperAdmin, isDepartmentAdmin, canAccessIssueRecord } = require('../utils/roles');
const { findPotentialDuplicates } = require('./duplicateService');
const { detectJurisdictionForCoordinates } = require('./jurisdictionService');
const { recordAuditLog } = require('./auditService');
const { createNotification } = require('./notificationService');
const { awardContributionPoints } = require('./fraudAndContributionService');
const { recordLifecycleMilestone } = require('./complaintLifecycleAndLinkingService');
const { callAiStructuredJsonWithFallback } = require('./aiService');

const DEFAULT_WEIGHTS = Object.freeze({
  image_relevance_weight: 25,
  location_plausibility_weight: 20,
  description_consistency_weight: 15,
  duplicate_similarity_weight: 15,
  community_evidence_weight: 15,
  citizen_history_weight: 10,
});

const CONFIDENCE_BAND_NOTE =
  'Trust scores are internal triage indicators (not calibrated probabilities). Administrators must never automatically reject or ban citizens solely from a score or AI output.';

async function getVerificationWeights(executor = db) {
  try {
    const res = await executor.query(
      `SELECT * FROM verification_score_weights WHERE config_key = 'default' LIMIT 1`
    );
    return res.rows[0] || { config_key: 'default', ...DEFAULT_WEIGHTS };
  } catch (err) {
    if (err?.code === '42P01') return { config_key: 'default', ...DEFAULT_WEIGHTS };
    throw err;
  }
}

async function updateVerificationWeights(superAdminUser, payload = {}, executor = db) {
  const fields = [
    'image_relevance_weight',
    'location_plausibility_weight',
    'description_consistency_weight',
    'duplicate_similarity_weight',
    'community_evidence_weight',
    'citizen_history_weight',
  ];
  const current = await getVerificationWeights(executor);
  const next = {};
  for (const f of fields) {
    const val = payload[f] !== undefined ? Number(payload[f]) : Number(current[f]);
    if (!Number.isInteger(val) || val < 0 || val > 100) {
      throw new AppError(`${f} must be an integer between 0 and 100.`, 400, 'VALIDATION_ERROR');
    }
    next[f] = val;
  }
  const sum = Object.values(next).reduce((a, b) => a + b, 0);
  if (sum <= 0) {
    throw new AppError('At least one trust score weight must be greater than zero.', 400, 'VALIDATION_ERROR');
  }

  const res = await executor.query(
    `UPDATE verification_score_weights
     SET image_relevance_weight = $1,
         location_plausibility_weight = $2,
         description_consistency_weight = $3,
         duplicate_similarity_weight = $4,
         community_evidence_weight = $5,
         citizen_history_weight = $6,
         updated_by = $7,
         updated_at = NOW()
     WHERE config_key = 'default'
     RETURNING *`,
    [
      next.image_relevance_weight,
      next.location_plausibility_weight,
      next.description_consistency_weight,
      next.duplicate_similarity_weight,
      next.community_evidence_weight,
      next.citizen_history_weight,
      superAdminUser.id,
    ]
  );

  await recordAuditLog(
    {
      actorUserId: superAdminUser.id,
      actorRole: superAdminUser.role,
      action: 'VERIFICATION_WEIGHTS_UPDATED',
      targetType: 'verification_score_weights',
      targetId: res.rows[0]?.id || 1,
      summary: `Updated verification score weights (total=${sum})`,
      metadata: next,
    },
    executor
  );
  return res.rows[0];
}

async function computeImageFileSha256(imagePath) {
  if (!imagePath) return null;
  const fileName = path.basename(String(imagePath).replace(/\\/g, '/'));
  const resolved = path.resolve(env.uploadsDir, fileName);
  if (!fs.existsSync(resolved)) return null;
  const buf = await fsp.readFile(resolved);
  return {
    sha256: crypto.createHash('sha256').update(buf).digest('hex'),
    base64: buf.toString('base64'),
    sizeBytes: buf.length,
    ext: path.extname(fileName).toLowerCase(),
  };
}

function classifyBand(score) {
  if (score === null || score === undefined) return 'needs_review';
  if (score >= 80) return 'high_confidence';
  if (score >= 50) return 'needs_review';
  return 'low_confidence';
}

function computeNormalizedTrustScore(componentScores) {
  let availableWeight = 0;
  let totalWeight = 0;
  let earnedWeighted = 0;

  for (const comp of Object.values(componentScores)) {
    const w = Number(comp.weight || 0);
    totalWeight += w;
    if (comp.available && w > 0) {
      availableWeight += w;
      earnedWeighted += (Number(comp.score_0_to_100 || 0) / 100) * w;
    }
  }

  const coverage = totalWeight > 0 ? Number(((availableWeight / totalWeight) * 100).toFixed(2)) : 0;
  const normalizedScore =
    availableWeight > 0 ? Number(((earnedWeighted / availableWeight) * 100).toFixed(2)) : null;

  return {
    trust_score: normalizedScore,
    evidence_coverage_percent: coverage,
    confidence_band: classifyBand(normalizedScore),
  };
}

const evaluateIssueTrust = async ({ issueId, forceAi = false, fetchImpl = fetch, requester = null }) => {
  const issueRes = await db.query(
    `SELECT i.*, c.category_name, u.name AS citizen_name, u.created_at AS citizen_created_at
     FROM issues i
     JOIN categories c ON c.id = i.category_id
     JOIN users u ON u.id = i.user_id
     WHERE i.id = $1 LIMIT 1`,
    [Number(issueId)]
  );
  if (issueRes.rows.length === 0) {
    throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
  }
  const issue = issueRes.rows[0];
  const weights = await getVerificationWeights();

  // 1. Location Verification (Section 19)
  const lat = Number(issue.latitude);
  const lng = Number(issue.longitude);
  const coordsValid =
    Number.isFinite(lat) && Number.isFinite(lng) && lat >= -90 && lat <= 90 && lng >= -180 && lng <= 180 && !(lat === 0 && lng === 0);

  let jurisdictionStatus = 'missing_location';
  let detectedJurisdiction = null;
  if (coordsValid) {
    const jurCheck = await detectJurisdictionForCoordinates({ latitude: lat, longitude: lng, locality: issue.locality || null }).catch(() => null);
    if (jurCheck?.detected && jurCheck.jurisdiction) {
      detectedJurisdiction = jurCheck.jurisdiction;
      jurisdictionStatus = 'within_jurisdiction';
    } else {
      const hasAnyBoundariesRes = await db.query(
        `SELECT EXISTS(SELECT 1 FROM jurisdictions WHERE is_active = TRUE AND min_lat IS NOT NULL) AS configured`
      );
      jurisdictionStatus = hasAnyBoundariesRes.rows[0]?.configured
        ? 'outside_jurisdiction'
        : 'manual_inspection_required';
    }
  }

  const repeatedCoordsRes = coordsValid
    ? await db.query(
        `SELECT COUNT(*)::int AS exact_coord_burst
         FROM issues
         WHERE id <> $1
           AND ROUND(latitude::numeric, 6) = ROUND($2::numeric, 6)
           AND ROUND(longitude::numeric, 6) = ROUND($3::numeric, 6)
           AND submitted_at >= NOW() - INTERVAL '24 hours'`,
        [issue.id, lat, lng]
      )
    : { rows: [{ exact_coord_burst: 0 }] };
  const exactCoordBurst = repeatedCoordsRes.rows[0]?.exact_coord_burst || 0;
  const addressConsistency = Boolean(issue.address && String(issue.address).trim().length >= 5);

  let locScore = 50;
  if (!coordsValid) {
    locScore = 20;
  } else {
    locScore = jurisdictionStatus === 'within_jurisdiction' ? 92 : jurisdictionStatus === 'manual_inspection_required' ? 75 : 55;
    if (!addressConsistency) locScore -= 15;
    if (exactCoordBurst >= 5) locScore -= 25;
  }
  locScore = Math.max(0, Math.min(100, locScore));

  const locationVerification = {
    status: jurisdictionStatus,
    coordinates_valid: coordsValid,
    address_consistent: addressConsistency,
    suspicious_repeated_coordinate_burst: exactCoordBurst >= 5,
    detected_jurisdiction: detectedJurisdiction ? detectedJurisdiction.name : null,
    note: 'GPS coordinates are plausibility signals only and are not treated as proof of genuineness.',
  };

  // 2. Duplicate & Repeated Image Detection (Section 20)
  const dupReport = coordsValid
    ? await findPotentialDuplicates({
        latitude: lat,
        longitude: lng,
        categoryId: issue.category_id,
        title: issue.title,
        description: issue.description,
        locality: issue.locality || '',
      }).catch(() => ({ candidates: [] }))
    : { candidates: [] };

  const imgFile = await computeImageFileSha256(issue.image_path);
  let repeatedImageCount = 0;
  if (imgFile?.sha256) {
    try {
      const shaRes = await db.query(
        `SELECT COUNT(*)::int AS cnt FROM complaint_trust_assessments WHERE image_sha256 = $1 AND issue_id <> $2`,
        [imgFile.sha256, issue.id]
      );
      repeatedImageCount = shaRes.rows[0]?.cnt || 0;
    } catch (err) {
      if (err?.code !== '42P01') throw err;
    }
  }

  const nearbyOtherUserReports = (dupReport.candidates || []).filter(
    (c) => Number(c.id) !== Number(issue.id) && Number(c.user_id) !== Number(issue.user_id)
  );
  const selfDuplicates = (dupReport.candidates || []).filter(
    (c) => Number(c.id) !== Number(issue.id) && Number(c.user_id) === Number(issue.user_id) && Number(c.similarity_score || 0) >= 0.85
  );

  let dupScore = 80;
  if (repeatedImageCount >= 1) dupScore -= 45;
  if (selfDuplicates.length >= 1) dupScore -= 25;
  if (nearbyOtherUserReports.length >= 1 && repeatedImageCount === 0) {
    // Independent reports of a real issue serve as positive corroboration
    dupScore = Math.min(100, dupScore + 15);
  }
  dupScore = Math.max(0, Math.min(100, dupScore));

  // 3. Community Confirmation (Section 22)
  const supportersCount = Number(issue.supporter_count || 0);
  const communityEvidenceAvailable = supportersCount > 0 || nearbyOtherUserReports.length > 0;
  const communityScore = communityEvidenceAvailable
    ? Math.min(100, 60 + supportersCount * 10 + nearbyOtherUserReports.length * 10)
    : 0;

  // 4. Citizen Credibility History (Section 21)
  const credRes = await db.query(
    `SELECT
       COUNT(*) FILTER (WHERE status IN ('Verified', 'Assigned', 'In Progress', 'Resolved', 'Closed'))::int AS verified_count,
       COUNT(*) FILTER (WHERE status = 'Rejected')::int AS rejected_count,
       COUNT(*) FILTER (WHERE status IN ('Pending', 'Assigned', 'In Progress', 'Escalated'))::int AS open_count
     FROM issues
     WHERE user_id = $1 AND id <> $2`,
    [issue.user_id, issue.id]
  );
  const fraudConfirmedRes = await db.query(
    `SELECT COUNT(*)::int AS confirmed_fraud_count
     FROM fraud_flags WHERE flagged_user_id = $1 AND status = 'confirmed_fraud'`,
    [issue.user_id]
  );
  const verifiedHistory = credRes.rows[0]?.verified_count || 0;
  const confirmedFraudCount = fraudConfirmedRes.rows[0]?.confirmed_fraud_count || 0;
  // Rule: New citizens start neutral-positive (75); department delays never penalize citizens; single rejection != fraud
  let citizenScore = 75 + Math.min(25, verifiedHistory * 8);
  if (confirmedFraudCount >= 1) citizenScore -= Math.min(60, confirmedFraudCount * 30);
  citizenScore = Math.max(0, Math.min(100, citizenScore));

  // 5 & 6. AI Image Relevance & Description Consistency (Section 18)
  let aiAnalysis = {
    image_relevance: 'unknown',
    description_consistency: 'unknown',
    evidence_quality: imgFile ? 'present_unreviewed' : 'missing',
    identified_concerns: [],
    explanation: imgFile
      ? 'Photograph attached; automated vision analysis was not executed or AI is unconfigured.'
      : 'No complaint photograph was attached; marked as unknown without blocking submission.',
    confidence_level: null,
    recommendation: 'Manual administrator review recommended.',
    ai_used: false,
  };
  let imageScore = null;
  let descConsistencyScore = null;

  // Check if description is clearly coherent non-spam text even without image
  const descLen = String(issue.description || '').trim().length;
  descConsistencyScore = descLen >= 25 ? 78 : descLen >= 10 ? 60 : 40;

  if (imgFile && (env.isGeminiConfigured || env.isGroqConfigured || forceAi)) {
    const mimeType =
      imgFile.ext === '.png' ? 'image/png' : imgFile.ext === '.webp' ? 'image/webp' : 'image/jpeg';
    const prompt = [
      'You are an objective municipal evidence reviewer for CivicFix.',
      `Reported Category: ${issue.category_name}`,
      `Reported Title: ${issue.title}`,
      `Reported Description: ${issue.description}`,
      'Analyze the attached image conservatively. Rules:',
      '- Never invent facts or claim the image proves more than visibly shown.',
      '- Do NOT infer GPS coordinates or capture timestamps.',
      '- Clearly state uncertainty if image is blurry or partial.',
      'Return ONLY valid JSON:',
      '{',
      '  "image_relevance": "high" | "partial" | "low" | "unclear",',
      '  "visually_identifiable": boolean,',
      '  "evidence_quality": "clear" | "acceptable" | "poor",',
      '  "description_consistency": "consistent" | "partially_consistent" | "contradictory" | "unclear",',
      '  "identified_concerns": [string],',
      '  "explanation": string,',
      '  "confidence_level": number between 0.0 and 1.0,',
      '  "recommendation": string,',
      '  "image_score": number 0..100,',
      '  "consistency_score": number 0..100',
      '}',
    ].join('\n');

    try {
      const res = await callAiStructuredJsonWithFallback({
        taskName: 'trust_verification',
        prompt,
        parts: [{ inline_data: { mime_type: mimeType, data: imgFile.base64 } }],
        fetchImpl,
      });
      const parsed = res.data;
      aiAnalysis = {
        image_relevance: parsed.image_relevance || 'unclear',
        visually_identifiable: Boolean(parsed.visually_identifiable),
        description_consistency: parsed.description_consistency || 'unclear',
        evidence_quality: parsed.evidence_quality || 'acceptable',
        identified_concerns: Array.isArray(parsed.identified_concerns) ? parsed.identified_concerns : [],
        explanation: String(parsed.explanation || 'AI evidence analysis completed.'),
        confidence_level: Number.isFinite(Number(parsed.confidence_level)) ? Number(parsed.confidence_level) : 0.6,
        recommendation: String(parsed.recommendation || 'Review alongside location and history.'),
        ai_used: true,
      };
      imageScore = Number.isFinite(Number(parsed.image_score))
        ? Math.max(0, Math.min(100, Number(parsed.image_score)))
        : aiAnalysis.image_relevance === 'high'
        ? 90
        : aiAnalysis.image_relevance === 'partial'
        ? 65
        : 35;
      descConsistencyScore = Number.isFinite(Number(parsed.consistency_score))
        ? Math.max(0, Math.min(100, Number(parsed.consistency_score)))
        : aiAnalysis.description_consistency === 'consistent'
        ? 88
        : aiAnalysis.description_consistency === 'partially_consistent'
        ? 62
        : 30;
    } catch (aiErr) {
      aiAnalysis.identified_concerns = [aiErr.code || 'AI_UNAVAILABLE'];
      aiAnalysis.explanation =
        'AI vision review unavailable right now; deterministic trust checks remain available.';
    }
  } else if (imgFile) {
    // Valid image uploaded & verified on disk, AI skipped/unavailable -> treat as partial neutral check if not evaluated
    imageScore = null;
  }

  const componentScores = {
    image_relevance_quality: {
      weight: weights.image_relevance_weight,
      available: imageScore !== null,
      score_0_to_100: imageScore,
      explanation: imageScore !== null ? aiAnalysis.explanation : 'Image quality/relevance unassessed or image absent (unknown).',
    },
    location_plausibility: {
      weight: weights.location_plausibility_weight,
      available: true,
      score_0_to_100: locScore,
      explanation: `Location check: ${jurisdictionStatus}${exactCoordBurst >= 5 ? ' (repeated coordinate burst detected)' : ''}.`,
    },
    description_consistency: {
      weight: weights.description_consistency_weight,
      available: descConsistencyScore !== null,
      score_0_to_100: descConsistencyScore,
      explanation: aiAnalysis.ai_used
        ? `Description-image consistency: ${aiAnalysis.description_consistency}.`
        : 'Baseline text completeness & clarity check.',
    },
    duplicate_similarity_analysis: {
      weight: weights.duplicate_similarity_weight,
      available: true,
      score_0_to_100: dupScore,
      explanation:
        repeatedImageCount > 0
          ? `Identical image hash matched ${repeatedImageCount} earlier report(s).`
          : nearbyOtherUserReports.length > 0
          ? `${nearbyOtherUserReports.length} independent nearby report(s) corroborate this issue.`
          : 'No suspicious duplication detected.',
    },
    independent_community_evidence: {
      weight: weights.community_evidence_weight,
      available: communityEvidenceAvailable,
      score_0_to_100: communityEvidenceAvailable ? communityScore : null,
      explanation: communityEvidenceAvailable
        ? `${supportersCount} supporter(s) and ${nearbyOtherUserReports.length} independent nearby report(s).`
        : 'No community confirmation yet (marked unknown; not penalized).',
    },
    citizen_contribution_history: {
      weight: weights.citizen_history_weight,
      available: true,
      score_0_to_100: citizenScore,
      explanation: `Prior verified reports: ${verifiedHistory}, confirmed fraud flags: ${confirmedFraudCount}.`,
    },
  };

  const normalized = computeNormalizedTrustScore(componentScores);

  try {
    const savedRes = await db.query(
      `INSERT INTO complaint_trust_assessments (
         issue_id, trust_score, evidence_coverage_percent, confidence_band,
         component_scores, ai_evidence_analysis, location_verification, image_sha256
       )
       VALUES ($1, $2, $3, $4, $5, $6, $7, $8)
       ON CONFLICT (issue_id) DO UPDATE SET
         trust_score = EXCLUDED.trust_score,
         evidence_coverage_percent = EXCLUDED.evidence_coverage_percent,
         confidence_band = EXCLUDED.confidence_band,
         component_scores = EXCLUDED.component_scores,
         ai_evidence_analysis = EXCLUDED.ai_evidence_analysis,
         location_verification = EXCLUDED.location_verification,
         image_sha256 = COALESCE(EXCLUDED.image_sha256, complaint_trust_assessments.image_sha256),
         updated_at = NOW()
       RETURNING *`,
      [
        issue.id,
        normalized.trust_score,
        normalized.evidence_coverage_percent,
        normalized.confidence_band,
        JSON.stringify(componentScores),
        JSON.stringify(aiAnalysis),
        JSON.stringify(locationVerification),
        imgFile?.sha256 || null,
      ]
    );
    return {
      ...savedRes.rows[0],
      disclaimer: CONFIDENCE_BAND_NOTE,
      notice: requester?.role === 'citizen' ? undefined : 'Internal triage assessment only; distinct from priority_score.',
    };
  } catch (err) {
    if (err?.code === '42P01') {
      return {
        issue_id: issue.id,
        ...normalized,
        component_scores: componentScores,
        ai_evidence_analysis: aiAnalysis,
        location_verification: locationVerification,
        disclaimer: CONFIDENCE_BAND_NOTE,
      };
    }
    throw err;
  }
};

const getVerificationQueue = async (actorUser, { status = null, limit = 30 } = {}) => {
  const safeLimit = Math.max(1, Math.min(100, Number(limit) || 30));
  const conds = [];
  const params = [];

  if (isDepartmentAdmin(actorUser)) {
    params.push(Number(actorUser.department_id));
    conds.push(`i.department_id = $${params.length}`);
  } else if (!isSuperAdmin(actorUser)) {
    throw new AppError('Administrator role required.', 403, 'FORBIDDEN');
  }

  if (status) {
    params.push(String(status).trim());
    conds.push(`i.status = $${params.length}`);
  } else {
    conds.push(`i.status IN ('Pending', 'Verified', 'Escalated', 'Rejected')`);
  }

  params.push(safeLimit);
  const whereSql = conds.length ? `WHERE ${conds.join(' AND ')}` : '';
  const res = await db.query(
    `SELECT
       i.id, i.complaint_reference, i.title, i.description, i.status,
       i.priority_level, i.priority_score, i.department_id, i.category_id,
       i.address, i.locality, i.jurisdiction_status, i.supporter_count,
       i.image_path, i.submitted_at,
       c.category_name, d.name AS department_name, u.name AS citizen_name,
       cta.trust_score, cta.evidence_coverage_percent, cta.confidence_band,
       cta.verification_decision, cta.ai_evidence_analysis, cta.location_verification
     FROM issues i
     JOIN categories c ON c.id = i.category_id
     JOIN users u ON u.id = i.user_id
     LEFT JOIN departments d ON d.id = i.department_id
     LEFT JOIN complaint_trust_assessments cta ON cta.issue_id = i.id
     ${whereSql}
     ORDER BY COALESCE(cta.trust_score, 50) ASC, i.priority_score DESC, i.submitted_at DESC
     LIMIT $${params.length}`,
    params
  );

  return res.rows.map((r) => ({
    ...r,
    image_url: r.image_path ? `/api/issues/${r.id}/image` : null,
    trust_score: r.trust_score !== null && r.trust_score !== undefined ? Number(r.trust_score) : null,
    evidence_coverage_percent:
      r.evidence_coverage_percent !== null && r.evidence_coverage_percent !== undefined
        ? Number(r.evidence_coverage_percent)
        : null,
  }));
};

const decideVerification = async ({ actorUser, issueId, decision, reason = null }, executor = null) => {
  const cleanDecision = String(decision || '').trim().toLowerCase();
  const allowed = new Set(['verify', 'request_info', 'request_inspection', 'flag', 'reject', 'reopen']);
  if (!allowed.has(cleanDecision)) {
    throw new AppError(
      'decision must be one of: verify, request_info, request_inspection, flag, reject, reopen.',
      400,
      'INVALID_DECISION'
    );
  }
  const cleanReason = String(reason || '').trim();
  if (cleanDecision === 'reject' && cleanReason.length < 5) {
    throw new AppError('A mandatory rejection reason (minimum 5 characters) is required.', 400, 'REJECTION_REASON_REQUIRED');
  }

  const runInTx = async (client) => {
    const issueRes = await client.query(`SELECT * FROM issues WHERE id = $1 LIMIT 1 FOR UPDATE`, [Number(issueId)]);
    if (issueRes.rows.length === 0) {
      throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
    }
    const issue = issueRes.rows[0];
    if (!isSuperAdmin(actorUser) && !(isDepartmentAdmin(actorUser) && Number(issue.department_id) === Number(actorUser.department_id))) {
      throw new AppError('You are not authorized to decide verification for this complaint.', 403, 'FORBIDDEN');
    }

    const previousStatus = issue.status;
    let nextStatus = previousStatus;
    let trustDecision = 'pending_review';
    let msCode = 'under_verification';

    if (cleanDecision === 'verify') {
      nextStatus = 'Verified';
      trustDecision = 'verified';
      msCode = 'verified';
      await client.query(
        `UPDATE issues SET status = 'Verified', verified_by = $1, verified_at = COALESCE(verified_at, NOW()), admin_remarks = COALESCE($2, admin_remarks), updated_at = NOW() WHERE id = $3`,
        [actorUser.id, cleanReason || null, issue.id]
      );
      await awardContributionPoints(
        {
          userId: issue.user_id,
          actionCode: 'ISSUE_VERIFIED_BY_ADMIN',
          issueId: issue.id,
          referenceKey: `issue_verified:${issue.id}`,
          reason: `Complaint ${issue.complaint_reference} verified by administrator`,
          awardedBy: actorUser.id,
        },
        client
      );
    } else if (cleanDecision === 'reject') {
      nextStatus = 'Rejected';
      trustDecision = 'rejected';
      await client.query(
        `UPDATE issues SET status = 'Rejected', admin_remarks = $1, updated_at = NOW() WHERE id = $2`,
        [cleanReason, issue.id]
      );
    } else if (cleanDecision === 'reopen') {
      nextStatus = 'Pending';
      trustDecision = 'reopened';
      msCode = 'reopened';
      await client.query(
        `UPDATE issues SET status = 'Pending', admin_remarks = COALESCE($1, admin_remarks), updated_at = NOW() WHERE id = $2`,
        [cleanReason || null, issue.id]
      );
    } else if (cleanDecision === 'request_info') {
      trustDecision = 'info_requested';
      await client.query(
        `INSERT INTO issue_verification_requests (issue_id, requested_by, request_type, status, message)
         VALUES ($1, $2, 'additional_evidence', 'open', $3)`,
        [issue.id, actorUser.id, cleanReason || 'Please upload clearer supporting evidence.']
      );
    } else if (cleanDecision === 'request_inspection') {
      trustDecision = 'inspection_requested';
      msCode = 'inspection_scheduled';
    } else if (cleanDecision === 'flag') {
      trustDecision = 'flagged';
      await client.query(
        `INSERT INTO fraud_flags (target_type, issue_id, flagged_user_id, risk_score, risk_level, rule_triggers, detection_source, status, review_notes, reviewed_by, reviewed_at)
         VALUES ('issue', $1, $2, 65, 'High', $3, 'manual_admin', 'under_review', $4, $5, NOW())`,
        [
          issue.id,
          issue.user_id,
          JSON.stringify([{ rule: 'ADMIN_VERIFICATION_FLAG', weight: 65, detail: cleanReason || 'Flagged for further investigation.' }]),
          cleanReason || 'Flagged during verification queue review.',
          actorUser.id,
        ]
      );
    }

    if (nextStatus !== previousStatus) {
      await client.query(
        `INSERT INTO issue_status_history (issue_id, previous_status, new_status, updated_by, remarks)
         VALUES ($1, $2, $3, $4, $5)`,
        [issue.id, previousStatus, nextStatus, actorUser.id, cleanReason || `Verification decision: ${cleanDecision}`]
      );
    }

    await client.query(
      `INSERT INTO complaint_trust_assessments (issue_id, verification_decision, decision_reason, decided_by, decided_at)
       VALUES ($1, $2, $3, $4, NOW())
       ON CONFLICT (issue_id) DO UPDATE SET
         verification_decision = EXCLUDED.verification_decision,
         decision_reason = EXCLUDED.decision_reason,
         decided_by = EXCLUDED.decided_by,
         decided_at = NOW()`,
      [issue.id, trustDecision, cleanReason || null, actorUser.id]
    );

    await recordLifecycleMilestone(
      {
        issueId: issue.id,
        milestoneCode: msCode,
        actorUser,
        notes: cleanReason || `Verification action: ${cleanDecision}`,
        metadata: { decision: cleanDecision, previous_status: previousStatus, new_status: nextStatus },
      },
      client
    );

    await createNotification(
      {
        userId: issue.user_id,
        issueId: issue.id,
        title: `${issue.complaint_reference}: Verification Update (${trustDecision.replace('_', ' ')})`,
        message: cleanReason || `Verification status updated to ${trustDecision.replace('_', ' ')}.`,
        dedupKey: `verdec:${issue.id}:${trustDecision}:${Math.floor(Date.now() / 60000)}`,
      },
      client
    );

    await recordAuditLog(
      {
        actorUserId: actorUser.id,
        actorRole: actorUser.role,
        action: `VERIFICATION_${cleanDecision.toUpperCase()}`,
        targetType: 'issue',
        targetId: issue.id,
        summary: `${cleanDecision} decision on ${issue.complaint_reference}`,
        metadata: { previous_status: previousStatus, new_status: nextStatus, reason: cleanReason },
      },
      client
    );

    return {
      issue_id: issue.id,
      complaint_reference: issue.complaint_reference,
      previous_status: previousStatus,
      new_status: nextStatus,
      verification_decision: trustDecision,
      reason: cleanReason || null,
    };
  };

  return executor ? runInTx(executor) : db.withTransaction(runInTx);
};

module.exports = {
  DEFAULT_WEIGHTS,
  computeNormalizedTrustScore,
  getVerificationWeights,
  updateVerificationWeights,
  evaluateIssueTrust,
  getVerificationQueue,
  decideVerification,
};
