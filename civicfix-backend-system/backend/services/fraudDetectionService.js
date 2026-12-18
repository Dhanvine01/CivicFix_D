const path = require('path');
const db = require('../config/db');
const env = require('../config/env');
const { AppError } = require('../utils/response');
const { isSuperAdmin, isDepartmentAdmin, canAccessIssueRecord } = require('../utils/roles');
const { recordAuditLog } = require('./auditService');
const { createNotification } = require('./notificationService');
const { callAiStructuredJsonWithFallback, getGeminiQuotaState } = require('./aiService');
const {
  analyzeImageFile,
  computeHammingSimilarity,
} = require('./imageForensicsService');
const { haversineMeters, computeTextSimilarity } = require('./duplicateService');

const DEFAULT_FRAUD_WEIGHTS = Object.freeze({
  image_reuse_weight: 25,
  ai_consistency_weight: 25,
  gps_consistency_weight: 20,
  description_category_weight: 15,
  submission_behaviour_weight: 15,
  low_risk_max: 29,
  medium_risk_max: 59,
  high_risk_max: 79,
});

const CATEGORY_CONTRADICTION_HINTS = {
  streetlights: {
    own: ['streetlight', 'light', 'lamp', 'bulb', 'pole', 'dark', 'wire', 'electric', 'illumination'],
    foreign: ['pothole', 'garbage pile', 'overflowing bin', 'drainage', 'sewage', 'water pipe'],
  },
  'roads and potholes': {
    own: ['road', 'pothole', 'asphalt', 'pavement', 'street', 'footpath', 'shoulder', 'crater', 'tar'],
    foreign: ['streetlight', 'lamp post', 'bulb not working'],
  },
  'waste management': {
    own: ['garbage', 'waste', 'trash', 'rubbish', 'bin', 'dump', 'litter', 'cleaning'],
    foreign: ['streetlight', 'lamp post', 'transformer', 'broken pole'],
  },
};

function classifyRiskScore(score, thresholds = DEFAULT_FRAUD_WEIGHTS) {
  const s = Number(score || 0);
  if (s <= Number(thresholds.low_risk_max ?? 29)) return 'low';
  if (s <= Number(thresholds.medium_risk_max ?? 59)) return 'medium';
  if (s <= Number(thresholds.high_risk_max ?? 79)) return 'high';
  return 'critical';
}

const VALID_AI_VERIFICATION_STATUSES = new Set([
  'verified',
  'ai_unavailable',
  'missing_evidence',
  'quota_exceeded',
]);

function deriveAiVerificationMeta(row = {}) {
  const findings = row.ai_consistency_findings && typeof row.ai_consistency_findings === 'object'
    ? row.ai_consistency_findings
    : {};
  const factorAi = row.factor_scores && typeof row.factor_scores === 'object'
    ? row.factor_scores.ai_image_description_inconsistency || {}
    : {};

  let aiStatus = String(findings.verification_status || factorAi.verification_status || '').trim();
  if (!VALID_AI_VERIFICATION_STATUSES.has(aiStatus)) {
    if (findings.ai_used === true) {
      aiStatus = 'verified';
    } else if (findings.error_code === 'AI_QUOTA_EXCEEDED' || factorAi.status === 'quota_exceeded') {
      aiStatus = 'quota_exceeded';
    } else if (!row.image_path || factorAi.status === 'missing_evidence') {
      aiStatus = 'missing_evidence';
    } else {
      aiStatus = 'ai_unavailable';
    }
  }

  let message;
  if (aiStatus === 'quota_exceeded') {
    message = 'AI image verification unavailable – quota exceeded';
  } else if (aiStatus === 'ai_unavailable') {
    message = findings.explanation || 'AI image verification unavailable – service error or timeout';
  } else if (aiStatus === 'missing_evidence') {
    message = findings.explanation || 'AI image verification skipped – missing usable photograph or description';
  } else {
    message = findings.explanation || 'AI image verification completed successfully';
  }

  const completeness =
    aiStatus === 'verified'
      ? 'complete'
      : aiStatus === 'quota_exceeded'
      ? 'incomplete_ai_quota_exceeded'
      : aiStatus === 'ai_unavailable'
      ? 'incomplete_ai_unavailable'
      : 'partial_missing_evidence';

  return {
    ai_verification_status: aiStatus,
    ai_verification_message: message,
    assessment_completeness: completeness,
    is_assessment_complete: aiStatus === 'verified',
    needs_ai_re_evaluation: Boolean(row.image_path) && aiStatus !== 'verified',
  };
}

function formatAdminFraudAssessmentRow(row) {
  if (!row) return null;
  const aiMeta = deriveAiVerificationMeta(row);
  return {
    ...row,
    risk_score: Number(row.risk_score),
    evidence_coverage_percent: Number(row.evidence_coverage_percent),
    latitude: row.latitude !== undefined && row.latitude !== null ? Number(row.latitude) : null,
    longitude: row.longitude !== undefined && row.longitude !== null ? Number(row.longitude) : null,
    exif_latitude: row.exif_latitude !== null && row.exif_latitude !== undefined ? Number(row.exif_latitude) : null,
    exif_longitude: row.exif_longitude !== null && row.exif_longitude !== undefined ? Number(row.exif_longitude) : null,
    image_url: row.image_path ? `/api/issues/${row.issue_id}/image` : null,
    ...aiMeta,
    gemini_quota_state: getGeminiQuotaState(),
  };
}

function repetitionRatio(text = '') {
  const cleaned = String(text).replace(/\s+/g, '').toLowerCase();
  if (cleaned.length < 10) return 0;
  const freq = new Map();
  for (const ch of cleaned) freq.set(ch, (freq.get(ch) || 0) + 1);
  return Math.max(...freq.values()) / cleaned.length;
}

async function getFraudWeights(executor = db) {
  try {
    const res = await executor.query(
      `SELECT * FROM fraud_risk_weights WHERE config_key = 'default' LIMIT 1`
    );
    return res.rows[0] || { config_key: 'default', ...DEFAULT_FRAUD_WEIGHTS };
  } catch (err) {
    if (err?.code === '42P01') return { config_key: 'default', ...DEFAULT_FRAUD_WEIGHTS };
    throw err;
  }
}

async function updateFraudWeights(superAdminUser, payload = {}, executor = db) {
  const current = await getFraudWeights(executor);
  const weightKeys = [
    'image_reuse_weight',
    'ai_consistency_weight',
    'gps_consistency_weight',
    'description_category_weight',
    'submission_behaviour_weight',
  ];
  const next = {};
  for (const k of weightKeys) {
    const val = payload[k] !== undefined ? Number(payload[k]) : Number(current[k]);
    if (!Number.isInteger(val) || val < 0 || val > 100) {
      throw new AppError(`${k} must be an integer between 0 and 100.`, 400, 'VALIDATION_ERROR');
    }
    next[k] = val;
  }
  const sum = Object.values(next).reduce((a, b) => a + b, 0);
  if (sum <= 0) {
    throw new AppError('At least one fraud factor weight must be > 0.', 400, 'VALIDATION_ERROR');
  }

  const lowMax = payload.low_risk_max !== undefined ? Number(payload.low_risk_max) : Number(current.low_risk_max ?? 29);
  const medMax = payload.medium_risk_max !== undefined ? Number(payload.medium_risk_max) : Number(current.medium_risk_max ?? 59);
  const highMax = payload.high_risk_max !== undefined ? Number(payload.high_risk_max) : Number(current.high_risk_max ?? 79);
  if (!(lowMax >= 0 && lowMax < medMax && medMax < highMax && highMax < 100)) {
    throw new AppError('Risk thresholds must be strictly ordered (0 <= low < medium < high < 100).', 400, 'VALIDATION_ERROR');
  }

  const res = await executor.query(
    `UPDATE fraud_risk_weights
     SET image_reuse_weight = $1,
         ai_consistency_weight = $2,
         gps_consistency_weight = $3,
         description_category_weight = $4,
         submission_behaviour_weight = $5,
         low_risk_max = $6,
         medium_risk_max = $7,
         high_risk_max = $8,
         updated_by = $9,
         updated_at = NOW()
     WHERE config_key = 'default'
     RETURNING *`,
    [
      next.image_reuse_weight,
      next.ai_consistency_weight,
      next.gps_consistency_weight,
      next.description_category_weight,
      next.submission_behaviour_weight,
      lowMax,
      medMax,
      highMax,
      superAdminUser.id,
    ]
  );

  await recordAuditLog(
    {
      actorUserId: superAdminUser.id,
      actorRole: superAdminUser.role,
      action: 'FRAUD_WEIGHTS_UPDATED',
      targetType: 'fraud_risk_weights',
      targetId: res.rows[0]?.id || 1,
      summary: `Updated fraud risk weights/thresholds`,
      metadata: { ...next, low_risk_max: lowMax, medium_risk_max: medMax, high_risk_max: highMax },
    },
    executor
  );
  return res.rows[0];
}

function buildCitizenSafeGuidance({ classification, gpsStatus, aiStatus, reuseStatus }) {
  // Never expose internal API errors, Gemini quota state, risk scores, or weights to citizens.
  if (classification === 'low') {
    return 'Your complaint has been submitted for standard verification.';
  }
  if (gpsStatus === 'location_mismatch' || gpsStatus === 'invalid_coordinates') {
    return 'Your complaint has been submitted. Your reported location could not be independently verified. Please check the location.';
  }
  if (aiStatus === 'contradictory' || aiStatus === 'mismatch' || reuseStatus === 'suspicious_reuse') {
    return 'Your complaint has been submitted. Some evidence requires additional verification. Please upload a clearer photograph.';
  }
  return 'Your complaint has been submitted. Some evidence requires additional verification.';
}

/**
 * Evaluates all 5 Fraud Detection factors cleanly WITHOUT touching duplicate links
 * and WITHOUT auto-rejecting complaints or auto-banning citizens.
 */
async function evaluateComplaintFraudRisk(
  { issueId, forceAi = false, bypassAiCooldown = false, fetchImpl = fetch, customAiEvaluator = null, precomputedAiResult = null, actorUser = null },
  executor = db
) {
  const issueRes = await executor.query(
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
  const weights = await getFraudWeights(executor);

  // Always load prior assessment so transient outages or 429 quota exhaustion
  // never wipe out previously completed successful AI vision findings.
  const prevRes = await executor.query(
    `SELECT * FROM complaint_fraud_assessments WHERE issue_id = $1 LIMIT 1`,
    [issue.id]
  ).catch(() => ({ rows: [] }));
  const priorAssessment = prevRes.rows[0] || null;

  // Extract or reuse stored image forensics (SHA-256, dHash, EXIF GPS)
  let fileForensics = null;
  if (issue.image_path) {
    const fileName = path.basename(String(issue.image_path).replace(/\\/g, '/'));
    const fullPath = path.resolve(env.uploadsDir, fileName);
    fileForensics = await analyzeImageFile(fullPath).catch(() => null);
  }
  const sha256 = issue.image_sha256 || fileForensics?.sha256 || null;
  const phash = issue.image_phash || fileForensics?.phash || null;
  const exifLat =
    issue.exif_latitude !== null && issue.exif_latitude !== undefined
      ? Number(issue.exif_latitude)
      : fileForensics?.exif?.latitude ?? null;
  const exifLng =
    issue.exif_longitude !== null && issue.exif_longitude !== undefined
      ? Number(issue.exif_longitude)
      : fileForensics?.exif?.longitude ?? null;
  const exifPresent = Boolean(issue.exif_present || (exifLat !== null && exifLng !== null));

  // Persist forensic metadata back onto issue columns if newly extracted
  if (fileForensics && (!issue.image_sha256 || !issue.image_phash || (!issue.exif_present && exifPresent))) {
    await executor.query(
      `UPDATE issues
       SET image_sha256 = COALESCE(image_sha256, $1),
           image_phash = COALESCE(image_phash, $2),
           exif_latitude = COALESCE(exif_latitude, $3),
           exif_longitude = COALESCE(exif_longitude, $4),
           exif_present = (exif_present OR $5)
       WHERE id = $6`,
      [sha256, phash, exifLat, exifLng, exifPresent, issue.id]
    ).catch(() => {});
  }

  // -------------------------------------------------------------------------
  // Factor 1: Image Reuse & Similarity (25%)
  // -------------------------------------------------------------------------
  let reuseFactor = {
    score: null,
    status: 'missing_evidence',
    explanation: 'No complaint photograph was attached; marked unavailable without increasing risk.',
    supporting_evidence: {},
    available: false,
  };
  let imageReuseFindings = { status: 'no_image', matched_issues: [], manipulation_indicators: [] };

  if (issue.image_path && (sha256 || phash)) {
    const prevImagesRes = await executor.query(
      `SELECT i.id, i.complaint_reference, i.user_id, i.category_id, i.title, i.description,
              i.latitude, i.longitude, i.status, i.image_sha256, i.image_phash, i.submitted_at
       FROM issues i
       WHERE i.id <> $1
         AND (i.image_sha256 IS NOT NULL OR i.image_phash IS NOT NULL)
       ORDER BY i.submitted_at DESC
       LIMIT 200`,
      [issue.id]
    );

    const isDegenerateDhash = (hex) => {
      if (!hex || !/^[0-9a-f]{16}$/i.test(hex)) return true;
      let val = BigInt(`0x${hex}`);
      let ones = 0;
      while (val > 0n) {
        if ((val & 1n) === 1n) ones += 1;
        val >>= 1n;
      }
      return ones < 4 || ones > 60;
    };

    const matched = [];
    for (const prev of prevImagesRes.rows) {
      const exactSha = Boolean(sha256 && prev.image_sha256 && sha256 === prev.image_sha256);
      const canComparePhash = !isDegenerateDhash(phash) && !isDegenerateDhash(prev.image_phash);
      const pSim = canComparePhash ? computeHammingSimilarity(phash, prev.image_phash) : null;
      if (!exactSha && (!pSim || pSim.similarity < 0.85)) continue;

      const distMeters =
        Number.isFinite(Number(issue.latitude)) && Number.isFinite(Number(issue.longitude)) &&
        Number.isFinite(Number(prev.latitude)) && Number.isFinite(Number(prev.longitude))
          ? Math.round(haversineMeters(Number(issue.latitude), Number(issue.longitude), Number(prev.latitude), Number(prev.longitude)))
          : null;
      const textSim = computeTextSimilarity(
        `${issue.title} ${issue.description}`,
        `${prev.title} ${prev.description}`
      );
      const sameUser = Number(prev.user_id) === Number(issue.user_id);
      const sameCategory = Number(prev.category_id) === Number(issue.category_id);
      const nearby = distMeters !== null && distMeters <= 120;
      const legitimateFollowup = sameCategory && nearby && (sameUser || textSim >= 0.35);

      matched.push({
        issue_id: prev.id,
        complaint_reference: prev.complaint_reference,
        match_type: exactSha ? 'exact_sha256' : 'perceptual_dhash',
        visual_similarity_percent: exactSha ? 100 : Math.round((pSim?.similarity || 0) * 100),
        distance_meters: distMeters,
        same_user: sameUser,
        same_category: sameCategory,
        text_similarity: textSim,
        likely_legitimate_reuse: legitimateFollowup,
      });
    }
    // Evaluate chronology so original image owner follow-ups aren't penalized if another user later misused the photo
    matched.sort((a, b) => Number(a.issue_id) - Number(b.issue_id));

    const manipIndicators = [];
    if (fileForensics?.quality === 'low_resolution') {
      manipIndicators.push(`Low resolution image (${fileForensics.width}x${fileForensics.height})`);
    }
    if (fileForensics?.exif?.software && /photoshop|gimp|snapseed|canva|lightroom|picsart/i.test(fileForensics.exif.software)) {
      manipIndicators.push(`Edited image software tag detected: ${fileForensics.exif.software}`);
    }

    if (matched.length === 0) {
      const baseScore = manipIndicators.length > 0 ? 25 : 0;
      reuseFactor = {
        score: baseScore,
        status: manipIndicators.length > 0 ? 'quality_or_edit_notice' : 'unique_image',
        explanation: manipIndicators.length > 0
          ? `Unique photo, but metadata/quality observations: ${manipIndicators.join('; ')}.`
          : 'Photograph is visually unique compared against earlier complaints.',
        supporting_evidence: { sha256, phash, quality: fileForensics?.quality, manipulation_indicators: manipIndicators },
        available: true,
      };
      imageReuseFindings = { status: reuseFactor.status, matched_issues: [], manipulation_indicators: manipIndicators };
    } else {
      const earliestMatch = matched[0];
      const suspiciousMatches = earliestMatch?.likely_legitimate_reuse
        ? []
        : matched.filter((m) => !m.likely_legitimate_reuse);
      if (suspiciousMatches.length > 0) {
        const sScore = Math.min(95, 78 + Math.min(17, (suspiciousMatches.length - 1) * 8) + (manipIndicators.length ? 5 : 0));
        reuseFactor = {
          score: sScore,
          status: 'suspicious_reuse',
          explanation: `Photograph matches ${suspiciousMatches.length} unrelated previous complaint(s) (${suspiciousMatches.map((m) => m.complaint_reference).join(', ')}) at different location/category.`,
          supporting_evidence: { matched_issues: matched, manipulation_indicators: manipIndicators },
          available: true,
        };
        imageReuseFindings = { status: 'suspicious_reuse', matched_issues: matched, manipulation_indicators: manipIndicators };
      } else {
        // Legitimate follow-up / corroborating duplicate reuse
        reuseFactor = {
          score: 10,
          status: 'legitimate_reuse_possible',
          explanation: `Photograph resembles ${matched[0].complaint_reference} at the same location/category (likely follow-up or same-issue corroboration).`,
          supporting_evidence: { matched_issues: matched, manipulation_indicators: manipIndicators },
          available: true,
        };
        imageReuseFindings = { status: 'legitimate_reuse_possible', matched_issues: matched, manipulation_indicators: manipIndicators };
      }
    }
  }

  // -------------------------------------------------------------------------
  // Factor 2: AI Image-Description Inconsistency (25%)
  // -------------------------------------------------------------------------
  const hasUsableImage = Boolean(issue.image_path);
  const hasUsableDescription = `${issue.title || ''} ${issue.description || ''}`.trim().length >= 3;
  const fsp = require('fs/promises');
  const fs = require('fs');
  const imageFileName = hasUsableImage ? path.basename(String(issue.image_path).replace(/\\/g, '/')) : null;
  const imageFullPath = imageFileName ? path.resolve(env.uploadsDir, imageFileName) : null;
  const imageExistsOnDisk = Boolean(imageFullPath && fs.existsSync(imageFullPath));

  const missingEvidenceReason = !hasUsableImage
    ? 'No photograph uploaded; AI vision check skipped without increasing risk.'
    : !hasUsableDescription
    ? 'No usable complaint description provided; AI vision check skipped without increasing risk.'
    : !imageExistsOnDisk && !customAiEvaluator
    ? 'Uploaded photograph file unavailable on disk; AI vision check skipped without increasing risk.'
    : null;

  let aiFactor = {
    score: null,
    status: missingEvidenceReason ? 'missing_evidence' : 'ai_unavailable',
    verification_status: missingEvidenceReason ? 'missing_evidence' : 'ai_unavailable',
    explanation: missingEvidenceReason || 'AI image verification unavailable; deterministic checks completed without penalizing the citizen.',
    supporting_evidence: {},
    available: false,
  };
  let aiConsistencyFindings = {
    ai_used: false,
    verification_status: aiFactor.verification_status,
    detected_objects_and_conditions: [],
    category_consistent: 'unknown',
    description_consistent: 'unknown',
    explanation: aiFactor.explanation,
  };

  let aiAttemptFailureMeta = null;
  const canAttemptAi =
    !missingEvidenceReason &&
    (Boolean(customAiEvaluator) || env.isGeminiConfigured || env.isGroqConfigured);
  const hasPriorVerifiedAi = priorAssessment?.ai_consistency_findings?.ai_used === true;

  if (canAttemptAi && (forceAi || !hasPriorVerifiedAi)) {
    try {
      let parsed = null;
      let aiProviderUsed = 'gemini';
      let aiFallbackUsed = false;
      if (customAiEvaluator) {
        parsed = await customAiEvaluator(issue);
      } else if (!forceAi && precomputedAiResult?.data && typeof precomputedAiResult.data === 'object') {
        parsed = precomputedAiResult.data;
        aiProviderUsed = precomputedAiResult.provider_used || 'gemini';
        aiFallbackUsed = Boolean(precomputedAiResult.fallback_used);
      } else {
        const buf = await fsp.readFile(imageFullPath);
        const ext = path.extname(imageFileName).toLowerCase();
        const mimeType = ext === '.png' ? 'image/png' : ext === '.webp' ? 'image/webp' : 'image/jpeg';
        const prompt = [
          'You are a neutral CivicFix evidence verification assistant.',
          `Reported Category: ${issue.category_name}`,
          `Reported Title: ${issue.title}`,
          `Reported Description: ${issue.description}`,
          'Carefully check whether the photo shows the reported civic problem (e.g. a clean smooth road when a major pothole was reported is contradictory).',
          'Return ONLY valid JSON:',
          '{',
          '  "detected_objects_and_conditions": [string],',
          '  "category_consistent": "yes" | "partial" | "no" | "unclear",',
          '  "description_consistent": "yes" | "partial" | "no" | "unclear",',
          '  "inconsistency_score": number 0..100,',
          '  "confidence": number 0.0..1.0,',
          '  "explanation": string',
          '}',
        ].join('\n');
        const aiResult = await callAiStructuredJsonWithFallback({
          taskName: 'fraud_consistency',
          prompt,
          parts: [{ inline_data: { mime_type: mimeType, data: buf.toString('base64') } }],
          maxOutputTokens: 400,
          bypassCooldown: Boolean(bypassAiCooldown),
          fetchImpl,
        });
        parsed = aiResult.data;
        aiProviderUsed = aiResult.provider_used || 'gemini';
        aiFallbackUsed = Boolean(aiResult.fallback_used);
      }

      if (parsed && typeof parsed === 'object') {
        const catC = String(parsed.category_consistent || 'unclear').toLowerCase();
        const descC = String(parsed.description_consistent || 'unclear').toLowerCase();
        let inconScore = Number(parsed.inconsistency_score);
        if (!Number.isFinite(inconScore)) {
          inconScore =
            descC === 'no' || catC === 'no'
              ? 85
              : descC === 'partial' || catC === 'partial'
              ? 45
              : 8;
        }
        inconScore = Math.max(0, Math.min(100, Math.round(inconScore)));
        const status = inconScore >= 60 ? 'contradictory' : inconScore >= 30 ? 'partially_consistent' : 'consistent';
        aiFactor = {
          score: inconScore,
          status,
          verification_status: 'verified',
          explanation: String(parsed.explanation || 'AI vision comparison completed.'),
          supporting_evidence: {
            detected_objects_and_conditions: Array.isArray(parsed.detected_objects_and_conditions)
              ? parsed.detected_objects_and_conditions
              : [],
            category_consistent: catC,
            description_consistent: descC,
            confidence: Number(parsed.confidence ?? 0.7),
            provider_used: aiProviderUsed,
            fallback_used: aiFallbackUsed,
          },
          available: true,
        };
        aiConsistencyFindings = {
          ai_used: true,
          verification_status: 'verified',
          provider_used: aiProviderUsed,
          fallback_used: aiFallbackUsed,
          ...aiFactor.supporting_evidence,
          explanation: aiFactor.explanation,
        };
      } else {
        aiAttemptFailureMeta = { status: 'ai_unavailable', errorCode: 'AI_INVALID_RESPONSE', fromCooldown: false };
      }
    } catch (aiErr) {
      const errCode = String(aiErr?.code || 'AI_UNAVAILABLE');
      const errMsg = String(aiErr?.message || '');
      const isQuotaError =
        errCode === 'AI_QUOTA_EXCEEDED' ||
        aiErr?.isQuotaError === true ||
        Number(aiErr?.providerHttpStatus) === 429 ||
        String(aiErr?.providerErrorStatus || '').toUpperCase() === 'RESOURCE_EXHAUSTED' ||
        /resource_exhausted|quota/i.test(errMsg);

      const failStatus = isQuotaError ? 'quota_exceeded' : 'ai_unavailable';
      const failExplanation = isQuotaError
        ? 'AI image verification unavailable – quota exceeded. Deterministic checks completed; re-evaluation can be requested when Gemini is available.'
        : 'AI image verification could not be completed (service error or timeout). Deterministic checks completed without penalizing the citizen.';

      aiAttemptFailureMeta = { status: failStatus, errorCode: errCode, fromCooldown: Boolean(aiErr?.fromCooldown) };
      aiFactor = {
        score: null,
        status: failStatus,
        verification_status: failStatus,
        explanation: failExplanation,
        supporting_evidence: {
          error_code: errCode,
          cooldown_skipped: Boolean(aiErr?.fromCooldown),
        },
        available: false,
      };
      aiConsistencyFindings = {
        ai_used: false,
        verification_status: failStatus,
        error_code: errCode,
        cooldown_skipped: Boolean(aiErr?.fromCooldown),
        detected_objects_and_conditions: [],
        category_consistent: 'unknown',
        description_consistent: 'unknown',
        explanation: failExplanation,
      };
    }
  } else if (!missingEvidenceReason && !canAttemptAi) {
    aiFactor.supporting_evidence = { error_code: env.geminiConfigStatus || 'AI_NOT_CONFIGURED' };
    aiConsistencyFindings.error_code = env.geminiConfigStatus || 'AI_NOT_CONFIGURED';
  }

  // Preserve prior successful AI vision analysis when AI re-check wasn't forced or when Gemini was unavailable/quota-limited
  if (!aiFactor.available && hasPriorVerifiedAi) {
    const priorAiFactor = priorAssessment.factor_scores?.ai_image_description_inconsistency;
    if (priorAiFactor && priorAiFactor.available) {
      aiFactor = {
        score: priorAiFactor.score,
        status: priorAiFactor.status,
        verification_status: 'verified',
        explanation: priorAiFactor.explanation,
        supporting_evidence: priorAiFactor.supporting_evidence || {},
        available: true,
      };
      aiConsistencyFindings = {
        ...priorAssessment.ai_consistency_findings,
        ai_used: true,
        verification_status: 'verified',
        ...(aiAttemptFailureMeta
          ? {
              last_recheck_status: aiAttemptFailureMeta.status,
              last_recheck_error_code: aiAttemptFailureMeta.errorCode,
            }
          : {}),
      };
    }
  }

  // -------------------------------------------------------------------------
  // Factor 3: GPS Consistency & Image EXIF GPS Verification (20%)
  // -------------------------------------------------------------------------
  const lat = Number(issue.latitude);
  const lng = Number(issue.longitude);
  const coordsValid =
    issue.latitude !== null && issue.longitude !== null &&
    Number.isFinite(lat) && Number.isFinite(lng) &&
    lat >= -90 && lat <= 90 && lng >= -180 && lng <= 180 && !(lat === 0 && lng === 0);

  let gpsFactor;
  let gpsConsistencyFindings = {
    coordinates_valid: coordsValid,
    reported_latitude: coordsValid ? lat : null,
    reported_longitude: coordsValid ? lng : null,
    exif_present: exifPresent,
    exif_latitude: exifLat,
    exif_longitude: exifLng,
    exif_distance_meters: null,
  };

  if (!coordsValid) {
    gpsFactor = {
      score: 65,
      status: 'invalid_coordinates',
      explanation: 'Reported GPS coordinates are invalid or zeroed; manual location verification advised.',
      supporting_evidence: gpsConsistencyFindings,
      available: true,
    };
  } else if (exifLat !== null && exifLng !== null) {
    const exifDist = Math.round(haversineMeters(lat, lng, exifLat, exifLng));
    gpsConsistencyFindings.exif_distance_meters = exifDist;
    if (exifDist > 5000) {
      gpsFactor = {
        score: 90,
        status: 'location_mismatch',
        explanation: `Image EXIF GPS (${exifLat.toFixed(4)}, ${exifLng.toFixed(4)}) is ~${(exifDist / 1000).toFixed(1)} km away from reported location (${lat.toFixed(4)}, ${lng.toFixed(4)}).`,
        supporting_evidence: gpsConsistencyFindings,
        available: true,
      };
    } else if (exifDist > 1000) {
      gpsFactor = {
        score: 65,
        status: 'minor_location_offset',
        explanation: `Image EXIF GPS is ${exifDist}m from reported complaint coordinates.`,
        supporting_evidence: gpsConsistencyFindings,
        available: true,
      };
    } else {
      gpsFactor = {
        score: 5,
        status: 'consistent',
        explanation: `Image EXIF GPS matches reported coordinates within ${exifDist}m.`,
        supporting_evidence: gpsConsistencyFindings,
        available: true,
      };
    }
  } else {
    // Missing EXIF data is NOT fraud! Check suspicious coordinate burst only as secondary check.
    const burstCoord = await executor.query(
      `SELECT COUNT(*)::int AS cnt FROM issues
       WHERE id <> $1
         AND ROUND(latitude::numeric, 6) = ROUND($2::numeric, 6)
         AND ROUND(longitude::numeric, 6) = ROUND($3::numeric, 6)
         AND submitted_at >= NOW() - INTERVAL '24 hours'`,
      [issue.id, lat, lng]
    );
    const coordBurstCount = burstCoord.rows[0]?.cnt || 0;
    gpsConsistencyFindings.coordinate_burst_24h = coordBurstCount;
    if (coordBurstCount >= 6) {
      gpsFactor = {
        score: 45,
        status: 'coordinate_burst_warning',
        explanation: 'Missing EXIF GPS (not suspicious alone), but 6+ complaints shared identical coordinates in 24 hours.',
        supporting_evidence: gpsConsistencyFindings,
        available: true,
      };
    } else {
      gpsFactor = {
        score: null,
        status: 'exif_missing',
        explanation: 'Image EXIF GPS metadata is unavailable (common after compression/privacy stripping; not treated as fraud).',
        supporting_evidence: gpsConsistencyFindings,
        available: false,
      };
    }
  }

  // -------------------------------------------------------------------------
  // Factor 4: Description & Category Mismatch / Copied Spam Check (15%)
  // -------------------------------------------------------------------------
  const combinedText = `${issue.title || ''} ${issue.description || ''}`.trim();
  const catLower = String(issue.category_name || '').toLowerCase();
  const hint = CATEGORY_CONTRADICTION_HINTS[catLower] || null;
  const repRatio = repetitionRatio(combinedText);

  const copiedElsewhereRes = await executor.query(
    `SELECT id, complaint_reference, latitude, longitude
     FROM issues
     WHERE id <> $1
       AND LOWER(TRIM(description)) = LOWER(TRIM($2))
       AND CHAR_LENGTH(TRIM($2)) >= 15
     LIMIT 5`,
    [issue.id, issue.description || '']
  );
  const distantCopies = copiedElsewhereRes.rows.filter((r) => {
    if (!coordsValid || !Number.isFinite(Number(r.latitude))) return false;
    return haversineMeters(lat, lng, Number(r.latitude), Number(r.longitude)) > 250;
  });

  let descScore = 0;
  let descStatus = 'consistent';
  let descExplanation = 'Description and category appear coherent (regional phrasing/short text not penalized).';

  if (/(https?:\/\/[^\s]+|buy cheap|free crypto|casino|whatsapp\s*\+?\d{8,})/i.test(combinedText)) {
    descScore = 90;
    descStatus = 'spam_pattern';
    descExplanation = 'Promotional link or spam keyword detected in submission text.';
  } else if (repRatio >= 0.55) {
    descScore = 75;
    descStatus = 'low_entropy_text';
    descExplanation = `Abnormal character repetition (${Math.round(repRatio * 100)}%) in complaint text.`;
  } else if (distantCopies.length > 0) {
    descScore = 65;
    descStatus = 'copied_description';
    descExplanation = `Identical description copied across distant location(s): ${distantCopies.map((c) => c.complaint_reference).join(', ')}.`;
  } else if (hint) {
    const lowerText = combinedText.toLowerCase();
    const hasOwn = hint.own.some((k) => lowerText.includes(k));
    const foreignMatch = hint.foreign.find((k) => lowerText.includes(k));
    if (!hasOwn && foreignMatch) {
      descScore = 62;
      descStatus = 'category_mismatch';
      descExplanation = `Text describes "${foreignMatch}" which conflicts with category "${issue.category_name}".`;
    }
  }

  const descFactor = {
    score: descScore,
    status: descStatus,
    explanation: descExplanation,
    supporting_evidence: {
      category_name: issue.category_name,
      distant_identical_copies: distantCopies.map((c) => c.complaint_reference),
    },
    available: true,
  };

  // -------------------------------------------------------------------------
  // Factor 5: Suspicious Submission Behaviour & Historical Outcomes (15%)
  // -------------------------------------------------------------------------
  const behavRes = await executor.query(
    `SELECT
       COUNT(*) FILTER (WHERE submitted_at >= NOW() - INTERVAL '10 minutes')::int AS burst_10m,
       COUNT(*) FILTER (WHERE status IN ('Verified','Assigned','In Progress','Resolved','Closed'))::int AS verified_history,
       COUNT(*)::int AS total_prior
     FROM issues WHERE user_id = $1 AND id <> $2`,
    [issue.user_id, issue.id]
  );
  const histFlagsRes = await executor.query(
    `SELECT
       COUNT(*) FILTER (WHERE status = 'confirmed_fraud')::int AS confirmed_fraud_cnt,
       COUNT(*) FILTER (WHERE status = 'false_positive')::int AS cleared_cnt
     FROM fraud_flags WHERE flagged_user_id = $1`,
    [issue.user_id]
  );

  const burst10m = behavRes.rows[0]?.burst_10m || 0;
  const verifiedHist = behavRes.rows[0]?.verified_history || 0;
  const confirmedFraudCnt = histFlagsRes.rows[0]?.confirmed_fraud_cnt || 0;
  const clearedCnt = histFlagsRes.rows[0]?.cleared_cnt || 0;

  let behavScore = 0;
  const behavNotes = [];
  if (burst10m >= 5) {
    behavScore += 45;
    behavNotes.push(`${burst10m + 1} rapid submissions within 10 minutes`);
  }
  if (confirmedFraudCnt >= 1) {
    behavScore += Math.min(50, confirmedFraudCnt * 30);
    behavNotes.push(`${confirmedFraudCnt} prior confirmed fraud record(s)`);
  }
  // Positive history protects genuine prolific citizens
  if (verifiedHist >= 2 && confirmedFraudCnt === 0) {
    behavScore = Math.max(0, behavScore - 20);
    behavNotes.push(`${verifiedHist} prior verified civic complaint(s) (positive signal)`);
  }
  if (clearedCnt > 0 && confirmedFraudCnt === 0) {
    behavScore = Math.max(0, behavScore - 10);
  }
  behavScore = Math.max(0, Math.min(100, behavScore));

  const behaviourFindings = {
    burst_10m: burst10m,
    verified_history_count: verifiedHist,
    confirmed_fraud_count: confirmedFraudCnt,
    cleared_flag_count: clearedCnt,
    notes: behavNotes,
  };
  const behavFactor = {
    score: behavScore,
    status: behavScore >= 50 ? 'suspicious_pattern' : behavScore >= 25 ? 'elevated_activity' : 'normal',
    explanation: behavNotes.length > 0 ? behavNotes.join('; ') : 'Normal citizen submission pattern.',
    supporting_evidence: behaviourFindings,
    available: true,
  };

  // -------------------------------------------------------------------------
  // Aggregate & Normalize Available Evidence
  // -------------------------------------------------------------------------
  const factorScores = {
    image_reuse_and_similarity: { weight: weights.image_reuse_weight, ...reuseFactor },
    ai_image_description_inconsistency: { weight: weights.ai_consistency_weight, ...aiFactor },
    gps_consistency: { weight: weights.gps_consistency_weight, ...gpsFactor },
    description_category_mismatch: { weight: weights.description_category_weight, ...descFactor },
    suspicious_submission_behaviour: { weight: weights.submission_behaviour_weight, ...behavFactor },
  };

  let totalWeight = 0;
  let availWeight = 0;
  let weightedSum = 0;
  let maxSignalScore = 0;

  for (const f of Object.values(factorScores)) {
    const w = Number(f.weight || 0);
    totalWeight += w;
    if (f.available && f.score !== null && w > 0) {
      availWeight += w;
      weightedSum += Number(f.score) * w;
      if (Number(f.score) > maxSignalScore) maxSignalScore = Number(f.score);
    }
  }

  const coveragePct = totalWeight > 0 ? Number(((availWeight / totalWeight) * 100).toFixed(2)) : 0;
  const weightedAvg = availWeight > 0 ? weightedSum / availWeight : 0;
  // Single high-confidence concrete anomaly (e.g. >5km EXIF mismatch, distant image reuse, or clear AI mismatch) ensures admin queue visibility
  const peakFloor = maxSignalScore >= 75 ? maxSignalScore * 0.55 : maxSignalScore >= 60 ? 35 : 0;
  const riskScore = Number(Math.min(100, Math.max(weightedAvg, peakFloor)).toFixed(2));
  const riskClass = classifyRiskScore(riskScore, weights);

  const guidanceMsg = buildCitizenSafeGuidance({
    classification: riskClass,
    gpsStatus: gpsFactor.status,
    aiStatus: aiFactor.status,
    reuseStatus: reuseFactor.status,
  });

  const savedRes = await executor.query(
    `INSERT INTO complaint_fraud_assessments (
       issue_id, risk_score, risk_classification, evidence_coverage_percent,
       factor_scores, image_reuse_findings, ai_consistency_findings,
       gps_consistency_findings, behaviour_findings, citizen_guidance_message
     )
     VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10)
     ON CONFLICT (issue_id) DO UPDATE SET
       risk_score = EXCLUDED.risk_score,
       risk_classification = EXCLUDED.risk_classification,
       evidence_coverage_percent = EXCLUDED.evidence_coverage_percent,
       factor_scores = EXCLUDED.factor_scores,
       image_reuse_findings = EXCLUDED.image_reuse_findings,
       ai_consistency_findings = EXCLUDED.ai_consistency_findings,
       gps_consistency_findings = EXCLUDED.gps_consistency_findings,
       behaviour_findings = EXCLUDED.behaviour_findings,
       citizen_guidance_message = EXCLUDED.citizen_guidance_message,
       updated_at = NOW()
     RETURNING *`,
    [
      issue.id,
      riskScore,
      riskClass,
      coveragePct,
      JSON.stringify(factorScores),
      JSON.stringify(imageReuseFindings),
      JSON.stringify(aiConsistencyFindings),
      JSON.stringify(gpsConsistencyFindings),
      JSON.stringify(behaviourFindings),
      guidanceMsg,
    ]
  );
  const assessment = savedRes.rows[0];
  const enrichedAssessment = formatAdminFraudAssessmentRow({
    ...assessment,
    image_path: issue.image_path,
  });

  await executor.query(
    `INSERT INTO complaint_fraud_history (
       issue_id, assessment_id, action_type, previous_status, new_status,
       risk_score, risk_classification, reason, actor_id, actor_role, metadata
     )
     VALUES ($1, $2, 'AUTOMATED_EVALUATION', NULL, $3, $4, $5, $6, $7, $8, $9)`,
    [
      issue.id,
      assessment.id,
      assessment.verification_status,
      riskScore,
      riskClass,
      `Automated multi-factor risk scan (${riskClass}, ${enrichedAssessment.assessment_completeness}, coverage ${coveragePct}%)`,
      actorUser?.id || null,
      actorUser?.role || 'system',
      JSON.stringify({
        ai_verification_status: enrichedAssessment.ai_verification_status,
        assessment_completeness: enrichedAssessment.assessment_completeness,
        factor_statuses: Object.fromEntries(Object.entries(factorScores).map(([k, v]) => [k, v.status])),
      }),
    ]
  );

  // Sync a review flag row when risk >= medium (skip if fraud_flag already exists cleanly for this issue)
  if (riskClass !== 'low') {
    const existingFlag = await executor.query(
      `SELECT id FROM fraud_flags WHERE issue_id = $1 AND target_type = 'issue' LIMIT 1`,
      [issue.id]
    );
    const triggers = Object.entries(factorScores)
      .filter(([, f]) => f.available && Number(f.score) >= 40)
      .map(([name, f]) => ({ rule: name.toUpperCase(), weight: f.weight, score: f.score, detail: f.explanation }));
    const mappedLevel = riskClass === 'critical' ? 'Critical' : riskClass === 'high' ? 'High' : 'Medium';
    const detectionSrc = aiFactor.available ? 'hybrid' : 'deterministic_rules';
    if (existingFlag.rows.length === 0 && triggers.length > 0) {
      await executor.query(
        `INSERT INTO fraud_flags (target_type, issue_id, flagged_user_id, risk_score, risk_level, rule_triggers, detection_source, status)
         VALUES ('issue', $1, $2, $3, $4, $5, $6, 'flagged')`,
        [issue.id, issue.user_id, riskScore, mappedLevel, JSON.stringify(triggers), detectionSrc]
      );
    }
  }

  return enrichedAssessment;
}

/**
 * Citizen-safe verification view (hides internal rules, risk weights, AI errors, and quota status).
 */
async function getCitizenVerificationSummary(issueId, requester, executor = db) {
  const issueRes = await executor.query(
    `SELECT id, user_id, department_id, is_public, complaint_reference, status
     FROM issues WHERE id = $1 LIMIT 1`,
    [Number(issueId)]
  );
  if (issueRes.rows.length === 0) {
    throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
  }
  const issue = issueRes.rows[0];
  if (!canAccessIssueRecord(requester, issue)) {
    throw new AppError('Access to this complaint is forbidden.', 403, 'FORBIDDEN');
  }

  const aRes = await executor.query(
    `SELECT verification_status, citizen_guidance_message, risk_classification
     FROM complaint_fraud_assessments WHERE issue_id = $1 LIMIT 1`,
    [issue.id]
  );
  const a = aRes.rows[0];
  const needsExtra = Boolean(
    a && (a.verification_status === 'additional_evidence_requested' || a.risk_classification !== 'low')
  );
  // Defense-in-depth: ensure neutral wording never leaks internal AI or quota terminology
  const rawGuidance = a?.citizen_guidance_message || '';
  const safeGuidance = /gemini|quota|429|resource_exhausted|api_key|weight|score/i.test(rawGuidance) || !rawGuidance
    ? 'Your complaint has been submitted for standard verification.'
    : rawGuidance;
  return {
    issue_id: issue.id,
    complaint_reference: issue.complaint_reference,
    verification_status: a?.verification_status || 'pending_verification',
    requires_additional_verification: needsExtra && a?.verification_status !== 'genuine',
    guidance_message: safeGuidance,
  };
}

/**
 * Admin Fraud Verification Queue & Detailed View (Part 5).
 */
async function listAdminFraudAssessments(actorUser, { riskClassification = null, verificationStatus = null, limit = 50 } = {}) {
  if (!isSuperAdmin(actorUser) && !isDepartmentAdmin(actorUser)) {
    throw new AppError('Administrator role required.', 403, 'FORBIDDEN');
  }
  const safeLimit = Math.max(1, Math.min(100, Number(limit) || 50));
  const conds = [];
  const params = [];

  if (isDepartmentAdmin(actorUser)) {
    params.push(Number(actorUser.department_id));
    conds.push(`i.department_id = $${params.length}`);
  }
  if (riskClassification) {
    params.push(String(riskClassification).trim().toLowerCase());
    conds.push(`cfa.risk_classification = $${params.length}`);
  }
  if (verificationStatus) {
    params.push(String(verificationStatus).trim().toLowerCase());
    conds.push(`cfa.verification_status = $${params.length}`);
  }
  params.push(safeLimit);
  const whereSql = conds.length ? `WHERE ${conds.join(' AND ')}` : '';

  const res = await db.query(
    `SELECT
       cfa.*,
       i.complaint_reference, i.title, i.description, i.status AS issue_status,
       i.address, i.locality, i.latitude, i.longitude, i.exif_latitude, i.exif_longitude,
       i.exif_present, i.image_path, i.is_demo, i.demo_group, i.submitted_at,
       c.category_name, d.name AS department_name, u.name AS citizen_name, u.email AS citizen_email,
       du.name AS decided_by_name
     FROM complaint_fraud_assessments cfa
     JOIN issues i ON i.id = cfa.issue_id
     JOIN categories c ON c.id = i.category_id
     JOIN users u ON u.id = i.user_id
     LEFT JOIN departments d ON d.id = i.department_id
     LEFT JOIN users du ON du.id = cfa.decided_by
     ${whereSql}
     ORDER BY
       CASE WHEN cfa.verification_status IN ('pending_verification','additional_evidence_requested','re_review_requested') THEN 0 ELSE 1 END ASC,
       cfa.risk_score DESC,
       cfa.updated_at DESC
     LIMIT $${params.length}`,
    params
  );

  return res.rows.map((r) => formatAdminFraudAssessmentRow(r));
}

async function getAdminFraudAssessmentDetail(actorUser, issueId) {
  if (!isSuperAdmin(actorUser) && !isDepartmentAdmin(actorUser)) {
    throw new AppError('Administrator role required.', 403, 'FORBIDDEN');
  }
  const res = await db.query(
    `SELECT
       cfa.*,
       i.complaint_reference, i.title, i.description, i.status AS issue_status, i.department_id,
       i.address, i.locality, i.latitude, i.longitude, i.exif_latitude, i.exif_longitude,
       i.exif_present, i.image_path, i.image_sha256, i.image_phash, i.is_demo, i.demo_group, i.submitted_at,
       c.category_name, d.name AS department_name, u.name AS citizen_name, du.name AS decided_by_name
     FROM complaint_fraud_assessments cfa
     JOIN issues i ON i.id = cfa.issue_id
     JOIN categories c ON c.id = i.category_id
     JOIN users u ON u.id = i.user_id
     LEFT JOIN departments d ON d.id = i.department_id
     LEFT JOIN users du ON du.id = cfa.decided_by
     WHERE cfa.issue_id = $1 LIMIT 1`,
    [Number(issueId)]
  );
  let row = res.rows[0] || null;
  if (!row) {
    // Evaluate on demand if complaint pre-dated migration 011
    await evaluateComplaintFraudRisk({ issueId: Number(issueId), actorUser });
    const reRes = await db.query(
      `SELECT cfa.*, i.complaint_reference, i.title, i.description, i.status AS issue_status, i.department_id,
              i.address, i.locality, i.latitude, i.longitude, i.exif_latitude, i.exif_longitude,
              i.exif_present, i.image_path, i.image_sha256, i.image_phash, i.is_demo, i.demo_group, i.submitted_at,
              c.category_name, d.name AS department_name, u.name AS citizen_name, du.name AS decided_by_name
       FROM complaint_fraud_assessments cfa
       JOIN issues i ON i.id = cfa.issue_id
       JOIN categories c ON c.id = i.category_id
       JOIN users u ON u.id = i.user_id
       LEFT JOIN departments d ON d.id = i.department_id
       LEFT JOIN users du ON du.id = cfa.decided_by
       WHERE cfa.issue_id = $1 LIMIT 1`,
      [Number(issueId)]
    );
    row = reRes.rows[0];
  }
  if (!row) throw new AppError('Fraud assessment not found.', 404, 'ISSUE_NOT_FOUND');
  if (isDepartmentAdmin(actorUser) && Number(row.department_id) !== Number(actorUser.department_id)) {
    throw new AppError('You are not authorized to inspect another department complaint.', 403, 'FORBIDDEN');
  }

  const histRes = await db.query(
    `SELECT h.*, u.name AS actor_name
     FROM complaint_fraud_history h
     LEFT JOIN users u ON u.id = h.actor_id
     WHERE h.issue_id = $1
     ORDER BY h.created_at DESC, h.id DESC`,
    [Number(issueId)]
  );

  return {
    ...formatAdminFraudAssessmentRow(row),
    history: histRes.rows,
  };
}

/**
 * Admin Fraud Decisions (Part 5):
 * 1. mark_genuine
 * 2. request_additional_evidence
 * 3. mark_fraudulent (mandatory reason)
 * 4. review_again
 * 5. override_ai_decision (mandatory reason)
 */
async function decideAdminFraudVerification(
  { actorUser, issueId, action, reason = null, fetchImpl = fetch, customAiEvaluator = null },
  executor = null
) {
  const cleanAction = String(action || '').trim().toLowerCase();
  const validActions = new Set([
    'mark_genuine',
    'request_additional_evidence',
    'mark_fraudulent',
    'review_again',
    'override_ai_decision',
  ]);
  if (!validActions.has(cleanAction)) {
    throw new AppError(
      'action must be one of: mark_genuine, request_additional_evidence, mark_fraudulent, review_again, override_ai_decision.',
      400,
      'VALIDATION_ERROR'
    );
  }
  const cleanReason = String(reason || '').trim();
  if ((cleanAction === 'mark_fraudulent' || cleanAction === 'override_ai_decision') && cleanReason.length < 5) {
    throw new AppError(
      'A mandatory administrator reason (minimum 5 characters) is required when confirming fraud or overriding an AI decision.',
      400,
      'REASON_REQUIRED'
    );
  }

  const runInTx = async (client) => {
    const issueRes = await client.query(`SELECT * FROM issues WHERE id = $1 LIMIT 1`, [Number(issueId)]);
    if (issueRes.rows.length === 0) {
      throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
    }
    const issue = issueRes.rows[0];
    if (!isSuperAdmin(actorUser) && !(isDepartmentAdmin(actorUser) && Number(issue.department_id) === Number(actorUser.department_id))) {
      throw new AppError('You are not authorized to decide verification for this complaint.', 403, 'FORBIDDEN');
    }

    // Ensure assessment exists before updating
    let aRes = await client.query(`SELECT * FROM complaint_fraud_assessments WHERE issue_id = $1 LIMIT 1`, [issue.id]);
    if (aRes.rows.length === 0) {
      await evaluateComplaintFraudRisk({ issueId: issue.id, actorUser }, client);
      aRes = await client.query(`SELECT * FROM complaint_fraud_assessments WHERE issue_id = $1 LIMIT 1`, [issue.id]);
    }
    const prev = aRes.rows[0];

    const statusMap = {
      mark_genuine: 'genuine',
      request_additional_evidence: 'additional_evidence_requested',
      mark_fraudulent: 'fraudulent',
      review_again: 're_review_requested',
      override_ai_decision: 'ai_overridden',
    };
    const nextStatus = statusMap[cleanAction];
    const isAiOverride = cleanAction === 'override_ai_decision';

    if (cleanAction === 'review_again') {
      await evaluateComplaintFraudRisk(
        { issueId: issue.id, forceAi: true, bypassAiCooldown: true, fetchImpl, customAiEvaluator, actorUser },
        client
      );
    }

    const updRes = await client.query(
      `UPDATE complaint_fraud_assessments
       SET verification_status = $1,
           admin_decision = $2,
           admin_decision_reason = COALESCE($3, admin_decision_reason),
           decided_by = $4,
           decided_at = NOW(),
           is_ai_overridden = (is_ai_overridden OR $5),
           updated_at = NOW()
       WHERE issue_id = $6
       RETURNING *`,
      [nextStatus, cleanAction, cleanReason || null, actorUser.id, isAiOverride, issue.id]
    );
    const updated = updRes.rows[0];

    await client.query(
      `INSERT INTO complaint_fraud_history (
         issue_id, assessment_id, action_type, previous_status, new_status,
         risk_score, risk_classification, reason, actor_id, actor_role, metadata
       )
       VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11)`,
      [
        issue.id,
        updated.id,
        `ADMIN_${cleanAction.toUpperCase()}`,
        prev.verification_status,
        nextStatus,
        updated.risk_score,
        updated.risk_classification,
        cleanReason || null,
        actorUser.id,
        actorUser.role,
        JSON.stringify({ is_ai_overridden: isAiOverride }),
      ]
    );

    if (cleanAction === 'request_additional_evidence') {
      await client.query(
        `INSERT INTO issue_verification_requests (issue_id, requested_by, request_type, status, message)
         VALUES ($1, $2, 'additional_evidence', 'open', $3)`,
        [issue.id, actorUser.id, cleanReason || 'Please upload a clearer photograph or verify your complaint location.']
      );
      if (!issue.is_demo) {
        await createNotification(
          {
            userId: issue.user_id,
            issueId: issue.id,
            title: `Verification Needed: ${issue.complaint_reference}`,
            message: cleanReason || 'Please upload a clearer photograph or verify your complaint location.',
            dedupKey: `fraud_req_ev:${issue.id}:${updated.id}:${Date.now()}`,
          },
          client
        );
      }
    }

    // Sync any linked fraud_flags rows cleanly
    if (cleanAction === 'mark_genuine' || cleanAction === 'override_ai_decision') {
      await client.query(
        `UPDATE fraud_flags SET status = 'false_positive', reviewed_by = $1, review_notes = $2, reviewed_at = NOW(), updated_at = NOW()
         WHERE issue_id = $3 AND status IN ('flagged','under_review','appealed')`,
        [actorUser.id, cleanReason || 'Marked genuine / overridden by administrator', issue.id]
      );
    } else if (cleanAction === 'mark_fraudulent') {
      await client.query(
        `UPDATE fraud_flags SET status = 'confirmed_fraud', reviewed_by = $1, review_notes = $2, reviewed_at = NOW(), updated_at = NOW()
         WHERE issue_id = $3 AND status IN ('flagged','under_review','appealed')`,
        [actorUser.id, cleanReason, issue.id]
      );
    } else if (cleanAction === 'review_again') {
      await client.query(
        `UPDATE fraud_flags SET status = 'under_review', reviewed_by = $1, review_notes = COALESCE($2, review_notes), reviewed_at = NOW(), updated_at = NOW()
         WHERE issue_id = $3`,
        [actorUser.id, cleanReason || 'Queued for secondary review', issue.id]
      );
    }

    await recordAuditLog(
      {
        actorUserId: actorUser.id,
        actorRole: actorUser.role,
        action: `FRAUD_${cleanAction.toUpperCase()}`,
        targetType: 'issue',
        targetId: issue.id,
        summary: `Fraud verification action ${cleanAction} on ${issue.complaint_reference}`,
        metadata: { previous_status: prev.verification_status, new_status: nextStatus, reason: cleanReason },
      },
      client
    );

    return formatAdminFraudAssessmentRow({
      ...updated,
      complaint_reference: issue.complaint_reference,
      title: issue.title,
      description: issue.description,
      issue_status: issue.status,
      address: issue.address,
      locality: issue.locality,
      latitude: issue.latitude,
      longitude: issue.longitude,
      exif_latitude: issue.exif_latitude,
      exif_longitude: issue.exif_longitude,
      exif_present: issue.exif_present,
      image_path: issue.image_path,
    });
  };

  return executor ? runInTx(executor) : db.withTransaction(runInTx);
}

/**
 * Citizen post-submission clarification (location / description / supplementary photo)
 * without overwriting original complaint photo evidence, re-running fraud check cleanly.
 */
async function submitCitizenEvidenceClarification({
  citizenUser,
  issueId,
  description = null,
  latitude = null,
  longitude = null,
  address = null,
  supplementaryImagePath = null,
}, executor = null) {
  const runInTx = async (client) => {
    const issueRes = await client.query(`SELECT * FROM issues WHERE id = $1 LIMIT 1`, [Number(issueId)]);
    if (issueRes.rows.length === 0) {
      throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
    }
    const issue = issueRes.rows[0];
    if (Number(issue.user_id) !== Number(citizenUser.id)) {
      throw new AppError('Only the complaint owner can provide verification clarifications.', 403, 'FORBIDDEN');
    }

    const updates = [];
    const params = [];
    if (description && String(description).trim().length >= 10) {
      params.push(String(description).trim());
      updates.push(`description = $${params.length}`);
    }
    const lat = Number(latitude);
    const lng = Number(longitude);
    if (latitude !== null && longitude !== null && Number.isFinite(lat) && Number.isFinite(lng) && !(lat === 0 && lng === 0)) {
      params.push(lat);
      updates.push(`latitude = $${params.length}`);
      params.push(lng);
      updates.push(`longitude = $${params.length}`);
    }
    if (address && String(address).trim().length >= 5) {
      params.push(String(address).trim());
      updates.push(`address = $${params.length}`);
    }

    if (updates.length > 0) {
      params.push(issue.id);
      await client.query(
        `UPDATE issues SET ${updates.join(', ')}, updated_at = NOW() WHERE id = $${params.length}`,
        params
      );
    }

    // Store supplementary photo/response without overwriting original issues.image_path
    const msgText = String(description || '').trim() || 'Citizen provided verification clarification/location update.';
    await client.query(
      `INSERT INTO issue_verification_requests (
         issue_id, requested_by, request_type, status, message,
         citizen_response_text, citizen_evidence_path, responded_by, responded_at
       )
       VALUES ($1, $2, 'additional_evidence', 'submitted', 'Citizen submitted verification clarification', $3, $4, $2, NOW())`,
      [issue.id, citizenUser.id, msgText, supplementaryImagePath || null]
    );

    const refreshed = await evaluateComplaintFraudRisk({ issueId: issue.id, actorUser: citizenUser }, client);
    return {
      issue_id: issue.id,
      verification_status: refreshed.verification_status,
      guidance_message: refreshed.citizen_guidance_message,
      supplementary_photo_saved: Boolean(supplementaryImagePath),
    };
  };

  return executor ? runInTx(executor) : db.withTransaction(runInTx);
}

module.exports = {
  DEFAULT_FRAUD_WEIGHTS,
  classifyRiskScore,
  deriveAiVerificationMeta,
  getFraudWeights,
  updateFraudWeights,
  evaluateComplaintFraudRisk,
  getCitizenVerificationSummary,
  listAdminFraudAssessments,
  getAdminFraudAssessmentDetail,
  decideAdminFraudVerification,
  submitCitizenEvidenceClarification,
};
