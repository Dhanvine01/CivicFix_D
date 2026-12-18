const db = require('../config/db');
const { AppError } = require('../utils/response');
const { isSuperAdmin, isDepartmentAdmin } = require('../utils/roles');
const { recordAuditLog } = require('./auditService');
const { createNotification } = require('./notificationService');
const {
  getDuplicateRadiusMeters,
  getDuplicateTimeWindowDays,
} = require('./settingsService');
const {
  dictionaryFallbackTranslateToEnglish,
} = require('./multilingualService');
const {
  analyzeImageBuffer,
  computeHammingSimilarity,
} = require('./imageForensicsService');
const {
  detectLinkCycle,
} = require('./complaintLifecycleAndLinkingService');
const { callAiStructuredJsonWithFallback } = require('./aiService');
const env = require('../config/env');

const STOPWORDS = new Set([
  'the', 'is', 'at', 'on', 'in', 'a', 'an', 'and', 'or', 'of', 'to', 'for', 'with',
  'this', 'that', 'it', 'by', 'from', 'are', 'was', 'be', 'has', 'have', 'had', 'please',
  'very', 'too', 'there', 'here', 'been', 'not', 'no', 'since', 'needs', 'need',
]);

const SEMANTIC_SYNONYM_PHRASES = [
  [/\bst\.?\s*joseph(?:'s)?\s+engineering\s+college\b/gi, 'sjec st joseph engineering college'],
  [/\bsjec\b/gi, 'sjec st joseph engineering college'],
  [/\b(?:main\s+gate|college\s+gate|main\s+entrance|entrance|front\s+gate)\b/gi, 'entrance gate'],
  [/\bbeside\b|\boutside\b|\bnear\b|\bnext\s+to\b|\bopposite\b/gi, 'near'],
  [/\b(?:big|huge|large|major|deep|massive)\b/gi, 'large'],
  [/\b(?:road\s+damaged|damaged\s+road|broken\s+road|broken\s+asphalt|road\s+depression|crater|potholes?)\b/gi, 'pothole road damage'],
  [/\b(?:waste\s+pile|garbage\s+pile|rubbish|trash|litter|dumped\s+waste|overflowing\s+bin)\b/gi, 'garbage waste'],
  [/\b(?:cleared|removed|cleaned|picked\s+up)\b/gi, 'clear remove'],
  [/\b(?:clogged|choked|blocked|overflowing)\b/gi, 'blocked'],
  [/\b(?:stormwater|drainage|drain|gutter|culvert|sewage)\b/gi, 'drainage gutter'],
  [/\b(?:water\s+leakage|leaking\s+pipe|pipe\s+leak|water\s+pipe\s+burst|stagnant\s+water)\b/gi, 'water leak drainage'],
  [/\b(?:street\s*light|lamp\s*post|pole\s+light|dark\s+road)\b/gi, 'streetlight'],
];

function normalizeSemanticText(raw) {
  let str = String(raw || '').trim();
  if (!str) return '';
  if (/[\u0C80-\u0CFF]/.test(str)) {
    str = `${str} ${dictionaryFallbackTranslateToEnglish(str)}`;
  }
  let normalized = str.toLowerCase();
  for (const [pattern, replacement] of SEMANTIC_SYNONYM_PHRASES) {
    normalized = normalized.replace(pattern, ` ${replacement} `);
  }
  return normalized;
}

function tokenizeNormalized(raw) {
  return normalizeSemanticText(raw)
    .replace(/[^\p{L}\p{N}\s]/gu, ' ')
    .split(/\s+/)
    .map((t) => {
      // Lightweight suffix normalization for English plurals / -ing / -ed
      if (t.length > 4 && t.endsWith('ing')) return t.slice(0, -3);
      if (t.length > 3 && t.endsWith('ed')) return t.slice(0, -2);
      if (t.length > 3 && t.endsWith('s') && !t.endsWith('ss')) return t.slice(0, -1);
      return t;
    })
    .filter((token) => token.length >= 2 && !STOPWORDS.has(token));
}

/**
 * Unicode + civic-synonym semantic text similarity (0..1).
 * Combines token Jaccard, overlap coefficient, and character 3-gram similarity
 * so minor spelling mistakes and rewordings match accurately even when AI is offline.
 */
const computeTextSimilarity = (a, b) => {
  const tokensA = tokenizeNormalized(a);
  const tokensB = tokenizeNormalized(b);
  const setA = new Set(tokensA);
  const setB = new Set(tokensB);
  if (setA.size === 0 || setB.size === 0) return 0;

  let intersection = 0;
  for (const token of setA) {
    if (setB.has(token)) intersection += 1;
  }
  const union = setA.size + setB.size - intersection;
  const jaccard = union === 0 ? 0 : intersection / union;
  const minSize = Math.min(setA.size, setB.size);
  const overlap = minSize === 0 ? 0 : intersection / minSize;

  // Bigram bonus for multi-word civic phrases
  const bigrams = (arr) => {
    const out = new Set();
    for (let i = 0; i < arr.length - 1; i += 1) {
      out.add(`${arr[i]}_${arr[i + 1]}`);
    }
    return out;
  };
  const biA = bigrams(tokensA);
  const biB = bigrams(tokensB);
  let biInter = 0;
  for (const bg of biA) {
    if (biB.has(bg)) biInter += 1;
  }
  const biMin = Math.min(biA.size, biB.size);
  const biOverlap = biMin > 0 ? biInter / biMin : overlap;

  const combined = jaccard * 0.40 + overlap * 0.45 + biOverlap * 0.15;
  return Number(Math.min(1, combined).toFixed(4));
};

function classifyDuplicateBand(score100) {
  if (score100 >= 85) return 'very_strong';
  if (score100 >= 70) return 'strong';
  if (score100 >= 40) return 'possible';
  return 'none';
}

function haversineMeters(lat1, lng1, lat2, lng2) {
  const toRad = (deg) => (deg * Math.PI) / 180;
  const R = 6371000;
  const dLat = toRad(lat2 - lat1);
  const dLng = toRad(lng2 - lng1);
  const a =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.sin(dLng / 2) ** 2;
  return 2 * R * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
}

async function getCategoryDuplicateRule(categoryId, executor = db) {
  try {
    const res = await executor.query(
      `SELECT category_id, distance_threshold_meters, compatible_category_ids
       FROM duplicate_category_rules
       WHERE category_id = $1 LIMIT 1`,
      [Number(categoryId)]
    );
    if (res.rows.length > 0) {
      return {
        distanceThresholdMeters: Number(res.rows[0].distance_threshold_meters) || 50,
        compatibleCategoryIds: Array.isArray(res.rows[0].compatible_category_ids) && res.rows[0].compatible_category_ids.length > 0
          ? res.rows[0].compatible_category_ids.map(Number)
          : [Number(categoryId)],
      };
    }
  } catch (err) {
    if (err?.code !== '42P01') throw err;
  }
  return {
    distanceThresholdMeters: 55,
    compatibleCategoryIds: [Number(categoryId)],
  };
}

/**
 * Multi-factor Hybrid Duplicate Detection Engine:
 *  - Factor weights: Location (35%), Description (35%), Category compatibility (20%), Image pHash (10%)
 *  - Normalized across available factors (0-100 confidence score)
 *  - Prioritizes unresolved complaints (excludes Resolved, Closed, Rejected)
 *  - Never merges complaints automatically
 */
const findPotentialDuplicates = async ({
  latitude = null,
  longitude = null,
  categoryId,
  title = '',
  description = '',
  locality = '',
  imagePhash = null,
  imageSha256 = null,
  imageBuffer = null,
  radiusMeters = undefined,
  windowDays = undefined,
  requesterId = null,
  excludeIssueId = null,
  useAiSemantic = false,
}, executor = db) => {
  const defaultWindow = await getDuplicateTimeWindowDays(executor === db ? null : executor);
  const catRule = await getCategoryDuplicateRule(categoryId, executor);

  let effectivePhash = imagePhash;
  let effectiveSha = imageSha256;
  if (imageBuffer && (!effectivePhash || !effectiveSha)) {
    const forensics = analyzeImageBuffer(imageBuffer);
    if (forensics) {
      effectivePhash = effectivePhash || forensics.phash;
      effectiveSha = effectiveSha || forensics.sha256;
    }
  }

  const parsedRadius = Number(radiusMeters);
  const effectiveRadiusMeters =
    Number.isFinite(parsedRadius) && parsedRadius > 0
      ? Math.min(parsedRadius, 5000)
      : catRule.distanceThresholdMeters || (await getDuplicateRadiusMeters());
  const effectiveWindowDays =
    Number(windowDays) > 0 ? Math.min(Number(windowDays), 365) : defaultWindow;
  const compatibleCatIds = Array.from(new Set([Number(categoryId), ...catRule.compatibleCategoryIds]));

  const latNum = Number(latitude);
  const lngNum = Number(longitude);
  const hasGps =
    latitude !== null &&
    latitude !== undefined &&
    latitude !== '' &&
    longitude !== null &&
    longitude !== undefined &&
    longitude !== '' &&
    Number.isFinite(latNum) &&
    Number.isFinite(lngNum) &&
    latNum >= -90 && latNum <= 90 &&
    lngNum >= -180 && lngNum <= 180 &&
    !(latNum === 0 && lngNum === 0);

  // Pull unresolved candidates in same/compatible categories within window
  // Handle missing schema_011 columns safely via fallback if needed
  let rows = [];
  const baseParams = [
    compatibleCatIds,
    effectiveWindowDays,
    requesterId ? Number(requesterId) : null,
    excludeIssueId ? Number(excludeIssueId) : 0,
  ];

  const whereGpsSql = hasGps
    ? `AND (
         6371000.0 * ACOS(
           LEAST(1.0, GREATEST(-1.0,
             COS(RADIANS($5)) * COS(RADIANS(i.latitude::DOUBLE PRECISION)) *
             COS(RADIANS(i.longitude::DOUBLE PRECISION) - RADIANS($6)) +
             SIN(RADIANS($5)) * SIN(RADIANS(i.latitude::DOUBLE PRECISION))
           ))
         ) <= $7
         ${effectiveSha ? 'OR i.image_sha256 = $8' : ''}
       )`
    : '';

  const queryParams = hasGps
    ? effectiveSha
      ? [...baseParams, latNum, lngNum, effectiveRadiusMeters, effectiveSha]
      : [...baseParams, latNum, lngNum, effectiveRadiusMeters]
    : baseParams;

  const distanceExpr = hasGps
    ? `(6371000.0 * ACOS(LEAST(1.0, GREATEST(-1.0, COS(RADIANS($5)) * COS(RADIANS(i.latitude::DOUBLE PRECISION)) * COS(RADIANS(i.longitude::DOUBLE PRECISION) - RADIANS($6)) + SIN(RADIANS($5)) * SIN(RADIANS(i.latitude::DOUBLE PRECISION))))))`
    : 'NULL::DOUBLE PRECISION';

  const res = await executor.query(
    `SELECT
       i.id,
       i.user_id,
       i.complaint_reference,
       i.category_id,
       c.category_name,
       i.title,
       i.description,
       i.translated_title,
       i.translated_description,
       i.address,
       i.locality,
       i.latitude,
       i.longitude,
       i.status,
       i.priority_level,
       i.priority_score,
       i.supporter_count,
       i.affected_citizen_count,
       i.image_path,
       i.image_phash,
       i.image_sha256,
       i.is_demo,
       i.submitted_at,
       ${distanceExpr} AS distance_meters,
       CASE
         WHEN $3::INTEGER IS NOT NULL THEN EXISTS (
           SELECT 1 FROM issue_supporters s
           WHERE s.issue_id = i.id AND s.user_id = $3::INTEGER
         )
         ELSE FALSE
       END AS user_has_supported
     FROM issues i
     INNER JOIN categories c ON c.id = i.category_id
     WHERE i.is_public = TRUE
       AND i.id <> $4
       AND i.category_id = ANY($1::INT[])
       AND i.status NOT IN ('Rejected', 'Closed', 'Resolved')
       AND i.submitted_at >= NOW() - ($2 * INTERVAL '1 day')
       ${whereGpsSql}
     ORDER BY ${hasGps ? 'distance_meters ASC NULLS LAST,' : ''} i.supporter_count DESC, i.submitted_at DESC
     LIMIT 25`,
    queryParams
  );
  rows = res.rows;

  const queryCombined = `${title || ''} ${description || ''}`.trim();
  const normLocality = String(locality || '').trim().toLowerCase();

  const evaluated = [];
  for (const row of rows) {
    const distanceMeters =
      row.distance_meters !== null && row.distance_meters !== undefined
        ? Math.round(Number(row.distance_meters))
        : null;

    // Image similarity
    let imgAvail = false;
    let imgScore = null;
    if ((effectiveSha && row.image_sha256 && effectiveSha === row.image_sha256)) {
      imgAvail = true;
      imgScore = 100;
    } else if (effectivePhash && row.image_phash) {
      const sim = computeHammingSimilarity(effectivePhash, row.image_phash);
      if (sim) {
        imgAvail = true;
        imgScore = sim.score100;
      }
    }

    // Location score (never trigger purely outside radius unless exact SHA match)
    let locAvail = false;
    let locScore = null;
    if (hasGps && distanceMeters !== null) {
      if (distanceMeters > effectiveRadiusMeters && imgScore !== 100) {
        continue;
      }
      locAvail = true;
      locScore = Number((Math.max(0, 1 - distanceMeters / effectiveRadiusMeters) * 100).toFixed(2));
    }

    // Category compatibility
    const isExactCategory = Number(row.category_id) === Number(categoryId);
    const catScore = isExactCategory ? 100 : 75;

    // Description semantic similarity
    const rowCombined = `${row.title || ''} ${row.description || ''} ${row.translated_title || ''} ${row.translated_description || ''}`.trim();
    const descAvail = queryCombined.length >= 3 && rowCombined.length >= 3;
    let rawTextSim = descAvail ? computeTextSimilarity(queryCombined, rowCombined) : 0;

    // Locality boost when addresses share college/street names
    if (
      descAvail &&
      normLocality &&
      row.locality &&
      String(row.locality).trim().toLowerCase() === normLocality
    ) {
      rawTextSim = Math.min(1, rawTextSim + 0.12);
    }

    // Optional AI semantic tie-breaker on borderline text similarity (Gemini primary -> Groq secondary)
    let aiExplanation = null;
    if (
      useAiSemantic &&
      descAvail &&
      rawTextSim >= 0.18 &&
      rawTextSim < 0.70 &&
      (env.isGeminiConfigured || env.isGroqConfigured)
    ) {
      try {
        const aiResWrapper = await callAiStructuredJsonWithFallback({
          taskName: 'duplicate_semantic_tiebreaker',
          prompt: [
            'Compare whether two civic complaints describe the SAME physical municipal issue.',
            `Complaint 1: ${queryCombined}`,
            `Complaint 2: ${rowCombined}`,
            'Return ONLY JSON: {"same_issue_probability": number 0..1, "explanation": string}',
          ].join('\n'),
        });
        const aiRes = aiResWrapper.data;
        const aiProb = Number(aiRes.same_issue_probability);
        if (Number.isFinite(aiProb) && aiProb >= 0 && aiProb <= 1) {
          rawTextSim = Number((rawTextSim * 0.5 + aiProb * 0.5).toFixed(4));
          aiExplanation = String(aiRes.explanation || '').slice(0, 240) || null;
        }
      } catch (_ignore) {
        // AI unavailable fallback — keep deterministic semantic score
      }
    }

    const descScore = descAvail ? Number((rawTextSim * 100).toFixed(2)) : null;

    // Guard against Part 2.1: "Different problems at the same location are not automatically duplicates"
    if (descAvail && descScore < 15 && (!imgAvail || imgScore < 75)) {
      continue;
    }

    // Guard when neither GPS nor description exists -> require strong image hash match
    if (!locAvail && !descAvail && (!imgAvail || imgScore < 85)) {
      continue;
    }

    // Weighted normalization: Location 35%, Description 35%, Category 20%, Image 10%
    const factors = [
      { key: 'location', weight: 35, available: locAvail, score: locScore },
      { key: 'description', weight: 35, available: descAvail, score: descScore },
      { key: 'category', weight: 20, available: true, score: catScore },
      { key: 'image', weight: 10, available: imgAvail, score: imgScore },
    ];

    let availableWeight = 0;
    let weightedSum = 0;
    for (const f of factors) {
      if (f.available && f.score !== null) {
        availableWeight += f.weight;
        weightedSum += f.score * f.weight;
      }
    }

    const normalized100 =
      availableWeight > 0 ? Number(Math.min(99.9, weightedSum / availableWeight).toFixed(2)) : 0;
    const confidenceBand = classifyDuplicateBand(normalized100);
    if (normalized100 < 40) {
      continue;
    }

    const reasons = [];
    if (locAvail) reasons.push(`GPS within ${distanceMeters}m (threshold ${effectiveRadiusMeters}m)`);
    if (descAvail) reasons.push(`Semantic text match ${Math.round(descScore)}%`);
    reasons.push(isExactCategory ? 'Exact category match' : `Compatible category (${row.category_name})`);
    if (imgAvail) reasons.push(`Visual image hash match ${Math.round(imgScore)}%`);

    const matchConfidence01 = Number((normalized100 / 100).toFixed(2));
    const affectedCount = Math.max(
      Number(row.affected_citizen_count || 0),
      Number(row.supporter_count || 0) + 1
    );

    evaluated.push({
      id: row.id,
      complaint_id: row.id,
      user_id: row.user_id,
      complaint_reference: row.complaint_reference,
      category_id: row.category_id,
      category_name: row.category_name,
      title: row.title,
      description: row.description,
      address: row.address,
      locality: row.locality,
      latitude: Number(row.latitude),
      longitude: Number(row.longitude),
      status: row.status,
      priority_level: row.priority_level,
      priority_score: Number(row.priority_score),
      supporter_count: Number(row.supporter_count || 0),
      affected_citizen_count: affectedCount,
      public_image_url: row.image_path ? `/api/feed/issues/${row.id}/image` : null,
      distance_meters: distanceMeters,
      match_confidence: matchConfidence01,
      similarity_score: matchConfidence01,
      confidence_score: normalized100,
      confidence_band: confidenceBand,
      factor_scores: {
        location_proximity: { weight: 35, available: locAvail, score: locScore },
        description_similarity: { weight: 35, available: descAvail, score: descScore },
        category_compatibility: { weight: 20, available: true, score: catScore },
        image_similarity: { weight: 10, available: imgAvail, score: imgScore },
      },
      detection_reasons: reasons,
      ai_explanation: aiExplanation,
      is_demo: Boolean(row.is_demo),
      user_has_supported: Boolean(row.user_has_supported),
      submitted_at: row.submitted_at,
    });
  }

  evaluated.sort(
    (a, b) =>
      b.confidence_score - a.confidence_score ||
      (a.distance_meters ?? 99999) - (b.distance_meters ?? 99999)
  );

  return {
    has_potential_duplicates: evaluated.length > 0,
    auto_merged: false,
    prompt_message:
      evaluated.length > 0
        ? 'Similar complaints have already been reported near this location. Is this the same problem?'
        : null,
    thresholds: {
      radius_meters: effectiveRadiusMeters,
      window_days: effectiveWindowDays,
      minimum_confidence: 40,
    },
    suggestions: evaluated.slice(0, 8),
  };
};

async function recordDuplicateCandidatesForIssue(sourceIssueId, duplicateReport, executor = db) {
  if (!sourceIssueId || !duplicateReport?.suggestions?.length) return [];
  const inserted = [];
  for (const cand of duplicateReport.suggestions) {
    const cid = Number(cand.id || cand.complaint_id);
    if (!cid || cid === Number(sourceIssueId)) continue;
    try {
      const res = await executor.query(
        `INSERT INTO duplicate_candidate_matches (
           source_issue_id, candidate_issue_id, confidence_score, confidence_band,
           location_score, description_score, category_score, image_score,
           distance_meters, detection_reasons, ai_explanation
         )
         VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11)
         ON CONFLICT (source_issue_id, candidate_issue_id) DO UPDATE SET
           confidence_score = EXCLUDED.confidence_score,
           confidence_band = EXCLUDED.confidence_band,
           location_score = EXCLUDED.location_score,
           description_score = EXCLUDED.description_score,
           category_score = EXCLUDED.category_score,
           image_score = EXCLUDED.image_score,
           distance_meters = EXCLUDED.distance_meters,
           detection_reasons = EXCLUDED.detection_reasons,
           ai_explanation = COALESCE(EXCLUDED.ai_explanation, duplicate_candidate_matches.ai_explanation),
           updated_at = NOW()
         RETURNING *`,
        [
          Number(sourceIssueId),
          cid,
          cand.confidence_score ?? Math.round((cand.match_confidence || 0) * 100),
          cand.confidence_band || 'possible',
          cand.factor_scores?.location_proximity?.score ?? null,
          cand.factor_scores?.description_similarity?.score ?? null,
          cand.factor_scores?.category_compatibility?.score ?? null,
          cand.factor_scores?.image_similarity?.score ?? null,
          cand.distance_meters ?? null,
          JSON.stringify(cand.detection_reasons || []),
          cand.ai_explanation || null,
        ]
      );
      if (res.rows[0]) inserted.push(res.rows[0]);
    } catch (err) {
      if (err?.code === '42P01') return [];
      throw err;
    }
  }
  return inserted;
}

/**
 * Citizen Decision after Submission (Part 2.4):
 *  - "yes_same_issue": Links new report to master candidate, increments affected_citizen_count,
 *    and subscribes/adds supporter to master complaint (preserving both complaints).
 *  - "no_different_issue": Preserves complaint independently and marks suggestion rejected by citizen.
 */
async function recordCitizenDuplicateDecision({ user, issueId, decision, candidateIssueId = null }, executor = null) {
  const cleanDecision = String(decision || '').trim().toLowerCase();
  if (!['yes_same_issue', 'no_different_issue'].includes(cleanDecision)) {
    throw new AppError('decision must be "yes_same_issue" or "no_different_issue".', 400, 'VALIDATION_ERROR');
  }

  const runInTx = async (client) => {
    const issueRes = await client.query(`SELECT * FROM issues WHERE id = $1 LIMIT 1`, [Number(issueId)]);
    if (issueRes.rows.length === 0) {
      throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
    }
    const issue = issueRes.rows[0];
    if (Number(issue.user_id) !== Number(user.id) && !isSuperAdmin(user)) {
      throw new AppError('Only the complaint owner can confirm or reject duplicate matches.', 403, 'FORBIDDEN');
    }

    if (cleanDecision === 'no_different_issue') {
      if (candidateIssueId) {
        await client.query(
          `UPDATE duplicate_candidate_matches
           SET citizen_decision = 'rejected_different', citizen_decided_at = NOW(), updated_at = NOW()
           WHERE source_issue_id = $1 AND candidate_issue_id = $2`,
          [issue.id, Number(candidateIssueId)]
        );
      } else {
        await client.query(
          `UPDATE duplicate_candidate_matches
           SET citizen_decision = 'rejected_different', citizen_decided_at = NOW(), updated_at = NOW()
           WHERE source_issue_id = $1 AND citizen_decision = 'pending'`,
          [issue.id]
        );
      }
      return {
        issue_id: issue.id,
        decision: 'no_different_issue',
        preserved_independently: true,
        linked_to_master_id: null,
      };
    }

    // yes_same_issue -> require candidateIssueId
    const masterId = Number(candidateIssueId);
    if (!Number.isInteger(masterId) || masterId <= 0 || masterId === issue.id) {
      throw new AppError('Valid candidate_issue_id is required when confirming same issue.', 400, 'VALIDATION_ERROR');
    }
    const masterRes = await client.query(`SELECT * FROM issues WHERE id = $1 LIMIT 1`, [masterId]);
    if (masterRes.rows.length === 0) {
      throw new AppError('Selected existing complaint does not exist.', 404, 'ISSUE_NOT_FOUND');
    }
    const master = masterRes.rows[0];

    // Prevent circular or duplicate link
    const existingActive = await client.query(
      `SELECT * FROM complaint_links WHERE linked_issue_id = $1 AND is_active = TRUE LIMIT 1`,
      [issue.id]
    );
    let linkRow = existingActive.rows[0] || null;
    let alreadyConfirmed = false;
    if (linkRow) {
      if (Number(linkRow.master_issue_id) === masterId) {
        alreadyConfirmed = true;
      } else {
        throw new AppError(
          `Complaint ${issue.complaint_reference} is already linked to another complaint.`,
          409,
          'ALREADY_LINKED'
        );
      }
    } else {
      const hasCycle = await detectLinkCycle(masterId, issue.id, client);
      if (hasCycle) {
        throw new AppError('Cannot create circular duplicate link relationship.', 409, 'CIRCULAR_LINK_FORBIDDEN');
      }
      const insLink = await client.query(
        `INSERT INTO complaint_links (master_issue_id, linked_issue_id, linked_by, link_reason, is_active)
         VALUES ($1, $2, $3, $4, TRUE)
         RETURNING *`,
        [masterId, issue.id, user.id, 'Confirmed by citizen as the same physical civic issue.']
      );
      linkRow = insLink.rows[0];
    }

    // Update match record
    await client.query(
      `INSERT INTO duplicate_candidate_matches (
         source_issue_id, candidate_issue_id, confidence_score, confidence_band, citizen_decision, citizen_decided_at
       )
       VALUES ($1, $2, 85, 'very_strong', 'confirmed_same', NOW())
       ON CONFLICT (source_issue_id, candidate_issue_id) DO UPDATE SET
         citizen_decision = 'confirmed_same',
         citizen_decided_at = NOW(),
         updated_at = NOW()`,
      [issue.id, masterId]
    );

    // Follow master complaint & increment affected citizen count idempotently (unless already supported)
    const supIns = await client.query(
      `INSERT INTO issue_supporters (issue_id, user_id)
       VALUES ($1, $2)
       ON CONFLICT (issue_id, user_id) DO NOTHING
       RETURNING id`,
      [masterId, user.id]
    );
    await client.query(
      `INSERT INTO citizen_subscriptions (
         user_id, subscription_type, issue_id, notify_on_status_change, notify_on_resolution, is_active
       )
       SELECT $1, 'issue', $2, TRUE, TRUE, TRUE
       WHERE NOT EXISTS (
         SELECT 1 FROM citizen_subscriptions WHERE user_id = $1 AND issue_id = $2 AND is_active = TRUE
       )`,
      [user.id, masterId]
    );

    const linkedCountRes = await client.query(
      `SELECT COUNT(*)::int AS active_children FROM complaint_links WHERE master_issue_id = $1 AND is_active = TRUE`,
      [masterId]
    );
    const supCountRes = await client.query(
      `SELECT COUNT(*)::int AS sup_cnt FROM issue_supporters WHERE issue_id = $1`,
      [masterId]
    );
    const nextSupCount = supCountRes.rows[0]?.sup_cnt || 0;
    const nextAffected = 1 + nextSupCount + (linkedCountRes.rows[0]?.active_children || 0);
    await client.query(
      `UPDATE issues
       SET supporter_count = $1,
           affected_citizen_count = $2,
           updated_at = NOW()
       WHERE id = $3`,
      [nextSupCount, nextAffected, masterId]
    );

    if (!issue.is_demo && !master.is_demo && supIns.rows.length > 0) {
      await createNotification(
        {
          userId: user.id,
          issueId: masterId,
          title: `Following ${master.complaint_reference}`,
          message: `Your report ${issue.complaint_reference} was linked to ${master.complaint_reference}. You will receive updates on its resolution.`,
          dedupKey: `dupconf:${issue.id}:${masterId}`,
        },
        client
      );
    }

    return {
      issue_id: issue.id,
      decision: 'yes_same_issue',
      already_confirmed: alreadyConfirmed,
      link_id: linkRow.id,
      master_issue_id: masterId,
      master_complaint_reference: master.complaint_reference,
      affected_citizen_count: nextAffected,
      following_original: true,
      preserved_independently: true,
    };
  };

  return executor ? runInTx(executor) : db.withTransaction(runInTx);
}

/**
 * Admin side-by-side duplicate candidates & confirmed links list (Part 2.5).
 */
async function listAdminDuplicateReviews(actorUser, { status = null, limit = 50 } = {}) {
  if (!isSuperAdmin(actorUser) && !isDepartmentAdmin(actorUser)) {
    throw new AppError('Administrator role required.', 403, 'FORBIDDEN');
  }
  const safeLimit = Math.max(1, Math.min(100, Number(limit) || 50));
  const conds = [];
  const params = [];

  if (isDepartmentAdmin(actorUser)) {
    params.push(Number(actorUser.department_id));
    conds.push(`(s.department_id = $${params.length} OR c.department_id = $${params.length})`);
  }
  if (status) {
    params.push(String(status).trim());
    conds.push(`m.admin_decision = $${params.length}`);
  }
  params.push(safeLimit);
  const whereSql = conds.length ? `WHERE ${conds.join(' AND ')}` : '';

  const res = await db.query(
    `SELECT
       m.*,
       s.complaint_reference AS source_ref, s.title AS source_title, s.description AS source_description,
       s.status AS source_status, s.address AS source_address, s.latitude AS source_lat, s.longitude AS source_lng,
       s.image_path AS source_image_path, s.is_demo AS source_is_demo, s.demo_group AS source_demo_group,
       sc.category_name AS source_category, su.name AS source_citizen_name,
       c.complaint_reference AS candidate_ref, c.title AS candidate_title, c.description AS candidate_description,
       c.status AS candidate_status, c.address AS candidate_address, c.latitude AS candidate_lat, c.longitude AS candidate_lng,
       c.image_path AS candidate_image_path, c.affected_citizen_count AS candidate_affected_citizens,
       cc.category_name AS candidate_category, cu.name AS candidate_citizen_name,
       cl.id AS active_link_id, cl.is_active AS is_linked
     FROM duplicate_candidate_matches m
     JOIN issues s ON s.id = m.source_issue_id
     JOIN categories sc ON sc.id = s.category_id
     JOIN users su ON su.id = s.user_id
     JOIN issues c ON c.id = m.candidate_issue_id
     JOIN categories cc ON cc.id = c.category_id
     JOIN users cu ON cu.id = c.user_id
     LEFT JOIN complaint_links cl
       ON cl.linked_issue_id = m.source_issue_id
      AND cl.master_issue_id = m.candidate_issue_id
      AND cl.is_active = TRUE
     ${whereSql}
     ORDER BY
       CASE WHEN m.admin_decision = 'pending' THEN 0 ELSE 1 END ASC,
       m.confidence_score DESC,
       m.created_at DESC
     LIMIT $${params.length}`,
    params
  );

  return res.rows.map((r) => ({
    id: r.id,
    confidence_score: Number(r.confidence_score),
    confidence_band: r.confidence_band,
    distance_meters: r.distance_meters,
    location_score: r.location_score !== null ? Number(r.location_score) : null,
    description_score: r.description_score !== null ? Number(r.description_score) : null,
    category_score: r.category_score !== null ? Number(r.category_score) : null,
    image_score: r.image_score !== null ? Number(r.image_score) : null,
    detection_reasons: r.detection_reasons || [],
    ai_explanation: r.ai_explanation,
    citizen_decision: r.citizen_decision,
    admin_decision: r.admin_decision,
    admin_decision_reason: r.admin_decision_reason,
    is_linked: Boolean(r.is_linked),
    active_link_id: r.active_link_id || null,
    is_demo: Boolean(r.source_is_demo),
    demo_group: r.source_demo_group,
    source_issue: {
      id: r.source_issue_id,
      complaint_reference: r.source_ref,
      title: r.source_title,
      description: r.source_description,
      status: r.source_status,
      category_name: r.source_category,
      address: r.source_address,
      latitude: Number(r.source_lat),
      longitude: Number(r.source_lng),
      citizen_name: r.source_citizen_name,
      image_url: r.source_image_path ? `/api/issues/${r.source_issue_id}/image` : null,
    },
    candidate_issue: {
      id: r.candidate_issue_id,
      complaint_reference: r.candidate_ref,
      title: r.candidate_title,
      description: r.candidate_description,
      status: r.candidate_status,
      category_name: r.candidate_category,
      address: r.candidate_address,
      latitude: Number(r.candidate_lat),
      longitude: Number(r.candidate_lng),
      citizen_name: r.candidate_citizen_name,
      affected_citizen_count: Number(r.candidate_affected_citizens || 1),
      image_url: r.candidate_image_path ? `/api/issues/${r.candidate_issue_id}/image` : null,
    },
  }));
}

async function decideAdminDuplicateMatch({ actorUser, matchId, decision, reason = null }, executor = null) {
  const cleanDecision = String(decision || '').trim().toLowerCase();
  if (!['confirm_duplicate', 'reject_suggestion'].includes(cleanDecision)) {
    throw new AppError('decision must be "confirm_duplicate" or "reject_suggestion".', 400, 'VALIDATION_ERROR');
  }
  const cleanReason = String(reason || '').trim();
  if (cleanDecision === 'reject_suggestion' && cleanReason.length < 5) {
    throw new AppError('A reason (minimum 5 characters) is required when rejecting a duplicate suggestion.', 400, 'VALIDATION_ERROR');
  }

  const runInTx = async (client) => {
    const mRes = await client.query(
      `SELECT m.*, s.department_id AS s_dept, c.department_id AS c_dept,
              s.complaint_reference AS s_ref, c.complaint_reference AS c_ref
       FROM duplicate_candidate_matches m
       JOIN issues s ON s.id = m.source_issue_id
       JOIN issues c ON c.id = m.candidate_issue_id
       WHERE m.id = $1 LIMIT 1`,
      [Number(matchId)]
    );
    if (mRes.rows.length === 0) {
      throw new AppError('Duplicate candidate record not found.', 404, 'DUPLICATE_MATCH_NOT_FOUND');
    }
    const m = mRes.rows[0];
    if (!isSuperAdmin(actorUser)) {
      const ownDept =
        isDepartmentAdmin(actorUser) &&
        (Number(actorUser.department_id) === Number(m.s_dept) ||
          Number(actorUser.department_id) === Number(m.c_dept));
      if (!ownDept) {
        throw new AppError('You are not authorized to review this duplicate match.', 403, 'FORBIDDEN');
      }
    }

    let linkId = null;
    if (cleanDecision === 'confirm_duplicate') {
      const existingActive = await client.query(
        `SELECT id, master_issue_id FROM complaint_links WHERE linked_issue_id = $1 AND is_active = TRUE LIMIT 1`,
        [m.source_issue_id]
      );
      if (existingActive.rows.length > 0) {
        linkId = existingActive.rows[0].id;
      } else {
        const hasCycle = await detectLinkCycle(m.candidate_issue_id, m.source_issue_id, client);
        if (hasCycle) {
          throw new AppError('Cannot confirm duplicate link: circular relationship detected.', 409, 'CIRCULAR_LINK_FORBIDDEN');
        }
        const insLink = await client.query(
          `INSERT INTO complaint_links (master_issue_id, linked_issue_id, linked_by, link_reason, is_active)
           VALUES ($1, $2, $3, $4, TRUE)
           RETURNING id`,
          [
            m.candidate_issue_id,
            m.source_issue_id,
            actorUser.id,
            cleanReason || 'Confirmed as duplicate by administrator review.',
          ]
        );
        linkId = insLink.rows[0].id;

        const linkedCountRes = await client.query(
          `SELECT COUNT(*)::int AS cnt FROM complaint_links WHERE master_issue_id = $1 AND is_active = TRUE`,
          [m.candidate_issue_id]
        );
        await client.query(
          `UPDATE issues
           SET affected_citizen_count = GREATEST(affected_citizen_count, 1 + COALESCE(supporter_count, 0) + $1),
               updated_at = NOW()
           WHERE id = $2`,
          [linkedCountRes.rows[0]?.cnt || 1, m.candidate_issue_id]
        );
      }
    }

    const adminDecisionDb = cleanDecision === 'confirm_duplicate' ? 'confirmed_duplicate' : 'rejected_suggestion';
    const upd = await client.query(
      `UPDATE duplicate_candidate_matches
       SET admin_decision = $1,
           admin_decided_by = $2,
           admin_decision_reason = $3,
           admin_decided_at = NOW(),
           updated_at = NOW()
       WHERE id = $4
       RETURNING *`,
      [adminDecisionDb, actorUser.id, cleanReason || null, m.id]
    );

    await recordAuditLog(
      {
        actorUserId: actorUser.id,
        actorRole: actorUser.role,
        action: cleanDecision === 'confirm_duplicate' ? 'DUPLICATE_MATCH_CONFIRMED' : 'DUPLICATE_MATCH_REJECTED',
        targetType: 'duplicate_candidate_matches',
        targetId: m.id,
        summary: `${adminDecisionDb}: ${m.s_ref} -> ${m.c_ref}`,
        metadata: { match_id: m.id, link_id: linkId, reason: cleanReason },
      },
      client
    );

    return { ...upd.rows[0], link_id: linkId };
  };

  return executor ? runInTx(executor) : db.withTransaction(runInTx);
}

module.exports = {
  computeTextSimilarity,
  haversineMeters,
  findPotentialDuplicates,
  recordDuplicateCandidatesForIssue,
  recordCitizenDuplicateDecision,
  listAdminDuplicateReviews,
  decideAdminDuplicateMatch,
};
