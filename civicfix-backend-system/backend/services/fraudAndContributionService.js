const db = require('../config/db');
const { AppError } = require('../utils/response');
const auditService = require('./auditService');
const notificationService = require('./notificationService');

const calculateCharacterRepetitionRatio = (text = '') => {
  const cleaned = String(text).replace(/\s+/g, '').toLowerCase();
  if (cleaned.length < 8) return 0;
  const freq = new Map();
  for (const ch of cleaned) {
    freq.set(ch, (freq.get(ch) || 0) + 1);
  }
  const maxCharCount = Math.max(...freq.values());
  return maxCharCount / cleaned.length;
};

const evaluateAndFlagIssueSubmission = async (
  issue,
  { duplicateReport = null } = {},
  executor = db
) => {
  if (!issue || !issue.id || !issue.user_id) return null;

  const triggers = [];
  let riskScore = 0;

  const combinedText = `${issue.title || ''} ${issue.description || ''}`.trim();

  const repetitionRatio = calculateCharacterRepetitionRatio(combinedText);
  if (repetitionRatio >= 0.55) {
    triggers.push({
      rule: 'LOW_ENTROPY_REPEATED_TEXT',
      weight: 35,
      detail: `High character repetition ratio (${(repetitionRatio * 100).toFixed(1)}%) detected in title/description.`,
    });
    riskScore += 35;
  }

  if (/(https?:\/\/[^\s]+|buy cheap|free crypto|casino|whatsapp\s*\+?\d{8,})/i.test(combinedText)) {
    triggers.push({
      rule: 'PROMOTIONAL_OR_SPAM_KEYWORDS',
      weight: 45,
      detail: 'External promotional link or spam pattern detected in submission text.',
    });
    riskScore += 45;
  }

  const burstRes = await executor.query(
    `SELECT COUNT(*)::int AS recent_count
     FROM issues
     WHERE user_id = $1
       AND id <> $2
       AND submitted_at >= CURRENT_TIMESTAMP - INTERVAL '10 minutes'`,
    [issue.user_id, issue.id]
  );
  const recentCount = burstRes.rows[0]?.recent_count || 0;
  if (recentCount >= 4) {
    triggers.push({
      rule: 'HIGH_VELOCITY_SUBMISSION_BURST',
      weight: 35,
      detail: `User submitted ${recentCount + 1} complaints within a 10-minute window.`,
    });
    riskScore += 35;
  }

  const identicalTextRes = await executor.query(
    `SELECT COUNT(*)::int AS same_text_count
     FROM issues
     WHERE user_id = $1
       AND id <> $2
       AND LOWER(TRIM(title)) = LOWER(TRIM($3))
       AND submitted_at >= CURRENT_TIMESTAMP - INTERVAL '24 hours'`,
    [issue.user_id, issue.id, issue.title || '']
  );
  const sameTextCount = identicalTextRes.rows[0]?.same_text_count || 0;
  if (sameTextCount >= 2) {
    triggers.push({
      rule: 'REPEATED_IDENTICAL_TITLE_24H',
      weight: 30,
      detail: `User submitted ${sameTextCount + 1} complaints with identical title in the last 24 hours.`,
    });
    riskScore += 30;
  }

  if (
    duplicateReport &&
    duplicateReport.hasPotentialDuplicates &&
    Array.isArray(duplicateReport.candidates)
  ) {
    const sameUserDup = duplicateReport.candidates.find(
      (c) => Number(c.user_id) === Number(issue.user_id) && Number(c.similarity_score) >= 0.75
    );
    if (sameUserDup) {
      triggers.push({
        rule: 'NEAR_IDENTICAL_SELF_DUPLICATE',
        weight: 25,
        detail: `High similarity (${sameUserDup.similarity_score}) to user's own recent complaint #${sameUserDup.id}.`,
      });
      riskScore += 25;
    }
  }

  if (riskScore < 30 || triggers.length === 0) {
    return null;
  }

  const boundedScore = Math.min(100, riskScore);
  const riskLevel =
    boundedScore >= 80
      ? 'Critical'
      : boundedScore >= 60
      ? 'High'
      : boundedScore >= 35
      ? 'Medium'
      : 'Low';

  const insertRes = await executor.query(
    `INSERT INTO fraud_flags (
       target_type,
       issue_id,
       flagged_user_id,
       risk_score,
       risk_level,
       rule_triggers,
       detection_source,
       status
     )
     VALUES ('issue', $1, $2, $3, $4, $5, 'deterministic_rules', 'flagged')
     RETURNING *`,
    [issue.id, issue.user_id, boundedScore, riskLevel, JSON.stringify(triggers)]
  );

  return insertRes.rows[0];
};

const evaluateAndFlagCommentSubmission = async (comment, executor = db) => {
  if (!comment || !comment.id || !comment.user_id) return null;

  const triggers = [];
  let riskScore = 0;
  const text = String(comment.content || '').trim();

  const repetitionRatio = calculateCharacterRepetitionRatio(text);
  if (repetitionRatio >= 0.6) {
    triggers.push({
      rule: 'LOW_ENTROPY_COMMENT_TEXT',
      weight: 40,
      detail: `High character repetition ratio (${(repetitionRatio * 100).toFixed(1)}%) in comment.`,
    });
    riskScore += 40;
  }

  if (/(https?:\/\/[^\s]+|buy cheap|free crypto|casino)/i.test(text)) {
    triggers.push({
      rule: 'SPAM_LINK_IN_COMMENT',
      weight: 45,
      detail: 'Suspicious external link or promotional spam phrase in comment.',
    });
    riskScore += 45;
  }

  const burstRes = await executor.query(
    `SELECT COUNT(*)::int AS recent_comments
     FROM issue_comments
     WHERE user_id = $1
       AND id <> $2
       AND created_at >= CURRENT_TIMESTAMP - INTERVAL '5 minutes'`,
    [comment.user_id, comment.id]
  );
  const recentComments = burstRes.rows[0]?.recent_comments || 0;
  if (recentComments >= 6) {
    triggers.push({
      rule: 'COMMENT_FLOOD_BURST',
      weight: 35,
      detail: `User posted ${recentComments + 1} comments within 5 minutes.`,
    });
    riskScore += 35;
  }

  if (riskScore < 35 || triggers.length === 0) {
    return null;
  }

  const boundedScore = Math.min(100, riskScore);
  const riskLevel =
    boundedScore >= 80
      ? 'Critical'
      : boundedScore >= 60
      ? 'High'
      : boundedScore >= 35
      ? 'Medium'
      : 'Low';

  const insertRes = await executor.query(
    `INSERT INTO fraud_flags (
       target_type,
       issue_id,
       comment_id,
       flagged_user_id,
       risk_score,
       risk_level,
       rule_triggers,
       detection_source,
       status
     )
     VALUES ('comment', $1, $2, $3, $4, $5, $6, 'deterministic_rules', 'flagged')
     RETURNING *`,
    [
      comment.issue_id,
      comment.id,
      comment.user_id,
      boundedScore,
      riskLevel,
      JSON.stringify(triggers),
    ]
  );

  return insertRes.rows[0];
};

const listFraudFlags = async (query = {}, executor = db) => {
  const conditions = [];
  const params = [];

  if (query.status) {
    params.push(String(query.status).trim());
    conditions.push(`ff.status = $${params.length}`);
  }
  if (query.risk_level) {
    params.push(String(query.risk_level).trim());
    conditions.push(`LOWER(ff.risk_level) = LOWER($${params.length})`);
  }
  if (query.target_type) {
    params.push(String(query.target_type).trim());
    conditions.push(`ff.target_type = $${params.length}`);
  }

  const whereClause = conditions.length > 0 ? `WHERE ${conditions.join(' AND ')}` : '';
  const res = await executor.query(
    `SELECT
       ff.*,
       u.name AS flagged_user_name,
       u.email AS flagged_user_email,
       i.complaint_reference,
       i.title AS issue_title,
       i.status AS issue_status,
       ic.content AS comment_text,
       rev.name AS reviewed_by_name
     FROM fraud_flags ff
     LEFT JOIN users u ON u.id = ff.flagged_user_id
     LEFT JOIN issues i ON i.id = ff.issue_id
     LEFT JOIN issue_comments ic ON ic.id = ff.comment_id
     LEFT JOIN users rev ON rev.id = ff.reviewed_by
     ${whereClause}
     ORDER BY
       CASE ff.status
         WHEN 'appealed' THEN 1
         WHEN 'flagged' THEN 2
         WHEN 'under_review' THEN 3
         ELSE 4
       END ASC,
       ff.risk_score DESC,
       ff.created_at DESC`,
    params
  );

  return res.rows;
};

const listMyFraudFlags = async (userId, executor = db) => {
  const res = await executor.query(
    `SELECT
       ff.id,
       ff.target_type,
       ff.issue_id,
       ff.comment_id,
       ff.risk_score,
       ff.risk_level,
       ff.rule_triggers,
       ff.status,
       ff.appeal_reason,
       ff.appealed_at,
       ff.review_notes,
       ff.reviewed_at,
       ff.created_at,
       i.complaint_reference,
       i.title AS issue_title
     FROM fraud_flags ff
     LEFT JOIN issues i ON i.id = ff.issue_id
     WHERE ff.flagged_user_id = $1
     ORDER BY ff.created_at DESC`,
    [userId]
  );
  return res.rows;
};

const submitFraudFlagAppeal = async (userId, flagId, { appeal_reason }, executor = db) => {
  const reason = String(appeal_reason || '').trim();
  if (!reason || reason.length < 10) {
    throw new AppError(
      'Please provide an appeal_reason of at least 10 characters.',
      400,
      'VALIDATION_ERROR'
    );
  }

  const existingRes = await executor.query(
    `SELECT * FROM fraud_flags WHERE id = $1 AND flagged_user_id = $2`,
    [Number(flagId), userId]
  );
  if (existingRes.rows.length === 0) {
    throw new AppError('Fraud flag record not found for your account.', 404, 'FRAUD_FLAG_NOT_FOUND');
  }
  const flag = existingRes.rows[0];
  if (flag.status === 'false_positive') {
    throw new AppError(
      'This flag has already been cleared as a false positive.',
      400,
      'FLAG_ALREADY_CLEARED'
    );
  }

  const updated = await executor.query(
    `UPDATE fraud_flags
     SET status = 'appealed',
         appeal_reason = $1,
         appealed_at = CURRENT_TIMESTAMP,
         updated_at = CURRENT_TIMESTAMP
     WHERE id = $2
     RETURNING *`,
    [reason, flag.id]
  );

  return {
    ...updated.rows[0],
    review_status: updated.rows[0].status,
  };
};

const ACTION_CODE_ALIASES = Object.freeze({
  ISSUE_VERIFIED: 'ISSUE_VERIFIED_BY_ADMIN',
  VERIFIED_ISSUE_REPORT: 'ISSUE_VERIFIED_BY_ADMIN',
  ISSUE_VERIFIED_BY_ADMIN: 'ISSUE_VERIFIED_BY_ADMIN',
  RESOLUTION_CONFIRMED: 'ISSUE_RESOLUTION_CONFIRMED',
  ISSUE_RESOLUTION_CONFIRMED: 'ISSUE_RESOLUTION_CONFIRMED',
  HELPFUL_SUPPORT: 'HELPFUL_ISSUE_SUPPORT',
  HELPFUL_ISSUE_SUPPORT: 'HELPFUL_ISSUE_SUPPORT',
  FEEDBACK_SUBMITTED: 'CONSTRUCTIVE_FEEDBACK_SUBMITTED',
  CONSTRUCTIVE_FEEDBACK_SUBMITTED: 'CONSTRUCTIVE_FEEDBACK_SUBMITTED',
});

const normalizeActionCode = (code) => {
  const upper = String(code || '').trim().toUpperCase();
  return ACTION_CODE_ALIASES[upper] || upper;
};

const awardContributionPoints = async (
  { userId, actionCode, issueId = null, referenceKey, reason = null, awardedBy = null },
  executor = db
) => {
  if (!userId || !actionCode || !referenceKey) return null;
  const resolvedCode = normalizeActionCode(actionCode);

  const existingRes = await executor.query(
    `SELECT * FROM contribution_points_ledger WHERE reference_key = $1`,
    [referenceKey]
  );
  if (existingRes.rows.length > 0) {
    return existingRes.rows[0];
  }

  const ruleRes = await executor.query(
    `SELECT * FROM contribution_rules WHERE action_code = $1 AND is_active = TRUE`,
    [resolvedCode]
  );
  if (ruleRes.rows.length === 0) {
    return null;
  }
  const rule = ruleRes.rows[0];

  // Zero-points guard: never award points for duplicates or confirmed-fraud reports/users
  if (issueId) {
    const eligibilityRes = await executor.query(
      `SELECT
         EXISTS(SELECT 1 FROM complaint_links WHERE linked_issue_id = $1 AND is_active = TRUE) AS is_duplicate_linked,
         EXISTS(SELECT 1 FROM fraud_flags WHERE (issue_id = $1 OR flagged_user_id = $2) AND status = 'confirmed_fraud') AS has_confirmed_fraud,
         EXISTS(SELECT 1 FROM complaint_fraud_assessments WHERE issue_id = $1 AND verification_status = 'fraudulent') AS marked_fraudulent`,
      [Number(issueId), Number(userId)]
    ).catch((err) => (err?.code === '42P01' ? { rows: [] } : Promise.reject(err)));
    const elig = eligibilityRes.rows[0];
    if (elig && (elig.is_duplicate_linked || elig.has_confirmed_fraud || elig.marked_fraudulent)) {
      return null;
    }
  }

  const dailyCountRes = await executor.query(
    `SELECT COUNT(*)::int AS today_count
     FROM contribution_points_ledger
     WHERE user_id = $1
       AND action_code = $2
       AND status = 'awarded'
       AND created_at >= CURRENT_DATE`,
    [userId, resolvedCode]
  );
  const todayCount = dailyCountRes.rows[0]?.today_count || 0;
  if (todayCount >= Number(rule.max_per_day)) {
    return null;
  }

  const insertRes = await executor.query(
    `INSERT INTO contribution_points_ledger (
       user_id,
       action_code,
       issue_id,
       points_delta,
       reference_key,
       status,
       reason,
       awarded_by
     )
     VALUES ($1, $2, $3, $4, $5, 'awarded', $6, $7)
     ON CONFLICT (reference_key) DO NOTHING
     RETURNING *`,
    [
      userId,
      resolvedCode,
      issueId,
      Number(rule.points_amount),
      referenceKey,
      reason || rule.display_name,
      awardedBy,
    ]
  );

  const inserted = insertRes.rows[0] || null;
  if (inserted) {
    // Non-blocking check for achievement unlocks after validated point award
    const { evaluateAndAwardUserAchievements } = require('./engagementAndIntelligenceService');
    await evaluateAndAwardUserAchievements(userId, executor).catch(() => {});
  }
  return inserted;
};

const reverseContributionPointsByReference = async (
  { referenceKey, issueId = null, userId = null, reversedBy = null, reversalReason = 'Action reversed or invalidated' },
  executor = db
) => {
  let targetQuery;
  let params;

  if (referenceKey) {
    targetQuery = `
      UPDATE contribution_points_ledger
      SET status = 'reversed',
          reversed_by = $1,
          reversal_reason = $2,
          reversed_at = CURRENT_TIMESTAMP
      WHERE reference_key = $3
        AND status = 'awarded'
      RETURNING *
    `;
    params = [reversedBy, reversalReason, referenceKey];
  } else if (issueId && userId) {
    targetQuery = `
      UPDATE contribution_points_ledger
      SET status = 'reversed',
          reversed_by = $1,
          reversal_reason = $2,
          reversed_at = CURRENT_TIMESTAMP
      WHERE issue_id = $3
        AND user_id = $4
        AND status = 'awarded'
      RETURNING *
    `;
    params = [reversedBy, reversalReason, Number(issueId), Number(userId)];
  } else {
    return [];
  }

  const res = await executor.query(targetQuery, params);
  return res.rows;
};

const reviewFraudFlag = async (
  superAdminUser,
  flagId,
  { status, review_notes },
  executor = db
) => {
  const decision = String(status || '').trim();
  if (!['under_review', 'confirmed_fraud', 'false_positive'].includes(decision)) {
    throw new AppError(
      'status must be one of: under_review, confirmed_fraud, false_positive.',
      400,
      'INVALID_FRAUD_REVIEW_STATUS'
    );
  }
  const notes = String(review_notes || '').trim();
  if (!notes || notes.length < 5) {
    throw new AppError(
      'review_notes (minimum 5 characters) are mandatory when reviewing a fraud flag.',
      400,
      'VALIDATION_ERROR'
    );
  }

  const existingRes = await executor.query(
    `SELECT * FROM fraud_flags WHERE id = $1`,
    [Number(flagId)]
  );
  if (existingRes.rows.length === 0) {
    throw new AppError('Fraud flag not found.', 404, 'FRAUD_FLAG_NOT_FOUND');
  }
  const flag = existingRes.rows[0];

  const updatedRes = await executor.query(
    `UPDATE fraud_flags
     SET status = $1,
         reviewed_by = $2,
         review_notes = $3,
         reviewed_at = CURRENT_TIMESTAMP,
         updated_at = CURRENT_TIMESTAMP
     WHERE id = $4
     RETURNING *`,
    [decision, superAdminUser.id, notes, flag.id]
  );

  const updatedFlag = updatedRes.rows[0];

  if (decision === 'confirmed_fraud') {
    if (flag.target_type === 'comment' && flag.comment_id) {
      await executor.query(
        `UPDATE issue_comments
         SET moderation_status = 'hidden',
             moderated_by = $1,
             moderation_reason = $2,
             moderated_at = CURRENT_TIMESTAMP,
             updated_at = CURRENT_TIMESTAMP
         WHERE id = $3`,
        [superAdminUser.id, `Confirmed fraud/spam flag #${flag.id}: ${notes}`, flag.comment_id]
      );
    }
    if (flag.issue_id && flag.flagged_user_id) {
      await reverseContributionPointsByReference(
        {
          issueId: flag.issue_id,
          userId: flag.flagged_user_id,
          reversedBy: superAdminUser.id,
          reversalReason: `Confirmed spam/fraud on flag #${flag.id}`,
        },
        executor
      );
    }
  }

  if (flag.flagged_user_id) {
    await notificationService.createNotification(
      {
        userId: flag.flagged_user_id,
        issueId: flag.issue_id,
        title:
          decision === 'false_positive'
            ? 'Content Review Cleared'
            : `Moderation Review Update (${decision.replace('_', ' ')})`,
        message:
          decision === 'false_positive'
            ? `Your flagged submission (#${flag.id}) was reviewed and cleared as a false positive.`
            : `Super Admin reviewed flag #${flag.id}: ${notes}`,
        type: 'moderation_alert',
      },
      executor
    );
  }

  await auditService.recordAuditLog(
    {
      actorUserId: superAdminUser.id,
      actorRole: superAdminUser.role,
      action: 'FRAUD_FLAG_REVIEWED',
      targetType: 'fraud_flag',
      targetId: flag.id,
      summary: `Reviewed fraud flag #${flag.id} as ${decision}`,
      metadata: {
        flag_id: flag.id,
        target_type: flag.target_type,
        issue_id: flag.issue_id,
        comment_id: flag.comment_id,
        previous_status: flag.status,
        new_status: decision,
        review_notes: notes,
      },
    },
    executor
  );

  return {
    ...updatedFlag,
    review_status: updatedFlag.status,
  };
};

const getCitizenContributionSummary = async (userId, executor = db) => {
  const totalRes = await executor.query(
    `SELECT
       COALESCE(SUM(points_delta) FILTER (WHERE status = 'awarded'), 0)::int AS active_points,
       COUNT(*) FILTER (WHERE status = 'awarded')::int AS awarded_actions_count,
       COUNT(*) FILTER (WHERE status = 'reversed')::int AS reversed_actions_count
     FROM contribution_points_ledger
     WHERE user_id = $1`,
    [userId]
  );

  const ledgerRes = await executor.query(
    `SELECT
       l.*,
       r.display_name AS action_display_name,
       i.complaint_reference,
       i.title AS issue_title
     FROM contribution_points_ledger l
     JOIN contribution_rules r ON r.action_code = l.action_code
     LEFT JOIN issues i ON i.id = l.issue_id
     WHERE l.user_id = $1
     ORDER BY l.created_at DESC
     LIMIT 50`,
    [userId]
  );

  const activePoints = totalRes.rows[0]?.active_points || 0;
  const tier =
    activePoints >= 250
      ? 'Civic Champion'
      : activePoints >= 100
      ? 'Active Steward'
      : activePoints >= 25
      ? 'Neighborhood Contributor'
      : 'Civic Member';

  return {
    user_id: userId,
    active_points: activePoints,
    total_points: activePoints,
    grants_admin_privileges: false,
    contribution_tier: tier,
    governance_notice:
      'Contribution points recognize verified civic participation and confer zero administrative or moderation authority.',
    awarded_actions_count: totalRes.rows[0]?.awarded_actions_count || 0,
    reversed_actions_count: totalRes.rows[0]?.reversed_actions_count || 0,
    recent_ledger: ledgerRes.rows,
  };
};

const getPublicContributionLeaderboard = async ({ limit = 20 } = {}, executor = db) => {
  const safeLimit = Math.max(1, Math.min(50, Number(limit) || 20));
  const res = await executor.query(
    `SELECT
       u.id AS user_id,
       u.name AS citizen_name,
       COALESCE(SUM(l.points_delta) FILTER (WHERE l.status = 'awarded'), 0)::int AS total_points,
       COUNT(l.id) FILTER (
         WHERE l.status = 'awarded' AND l.action_code IN ('ISSUE_VERIFIED_BY_ADMIN', 'ISSUE_VERIFIED')
       )::int AS verified_issues_count,
       COUNT(l.id) FILTER (
         WHERE l.status = 'awarded' AND l.action_code IN ('ISSUE_RESOLUTION_CONFIRMED', 'RESOLUTION_CONFIRMED')
       )::int AS confirmed_resolutions_count
     FROM users u
     JOIN contribution_points_ledger l ON l.user_id = u.id
     WHERE u.role = 'citizen'
       AND u.is_active = TRUE
     GROUP BY u.id, u.name
     HAVING COALESCE(SUM(l.points_delta) FILTER (WHERE l.status = 'awarded'), 0) > 0
     ORDER BY total_points DESC, verified_issues_count DESC, u.id ASC
     LIMIT $1`,
    [safeLimit]
  );

  return {
    governance_notice:
      'Community contributors hold citizen-only permissions; points never grant administrative privileges.',
    leaders: res.rows.map((row, idx) => ({
      rank: idx + 1,
      ...row,
    })),
  };
};

const listContributionRules = async (executor = db) => {
  const res = await executor.query(
    `SELECT * FROM contribution_rules ORDER BY points_amount DESC, action_code ASC`
  );
  return res.rows;
};

const updateContributionRule = async (
  superAdminUser,
  actionCode,
  payload = {},
  executor = db
) => {
  const code = String(actionCode || '').trim().toUpperCase();
  const existingRes = await executor.query(
    `SELECT * FROM contribution_rules WHERE action_code = $1 LIMIT 1`,
    [code]
  );
  if (existingRes.rows.length === 0) {
    throw new AppError('Contribution rule not found.', 404, 'CONTRIBUTION_RULE_NOT_FOUND');
  }
  const existing = existingRes.rows[0];

  const rawPoints = payload.points_amount ?? payload.points;
  const pointsAmount =
    rawPoints !== undefined && rawPoints !== null && rawPoints !== ''
      ? Number(rawPoints)
      : Number(existing.points_amount);
  const rawMaxPerDay = payload.max_per_day ?? payload.daily_cap;
  const maxPerDay =
    rawMaxPerDay !== undefined && rawMaxPerDay !== null && rawMaxPerDay !== ''
      ? Number(rawMaxPerDay)
      : Number(existing.max_per_day);
  const isActive = payload.is_active !== undefined ? Boolean(payload.is_active) : Boolean(existing.is_active);

  if (!Number.isInteger(pointsAmount) || pointsAmount < 0 || !Number.isInteger(maxPerDay) || maxPerDay < 1) {
    throw new AppError(
      'points_amount (>= 0) and max_per_day (>= 1) must be valid integers.',
      400,
      'VALIDATION_ERROR'
    );
  }

  const res = await executor.query(
    `UPDATE contribution_rules
     SET points_amount = $1,
         max_per_day = $2,
         is_active = $3,
         updated_at = CURRENT_TIMESTAMP
     WHERE action_code = $4
     RETURNING *`,
    [pointsAmount, maxPerDay, isActive, code]
  );

  await auditService.recordAuditLog(
    {
      actorUserId: superAdminUser.id,
      actorRole: superAdminUser.role,
      action: 'CONTRIBUTION_RULE_UPDATED',
      targetType: 'contribution_rule',
      targetId: res.rows[0].id,
      summary: `Updated contribution rule ${code} to ${pointsAmount} pts (max ${maxPerDay}/day)`,
      metadata: res.rows[0],
    },
    executor
  );

  return res.rows[0];
};

module.exports = {
  evaluateAndFlagIssueSubmission,
  evaluateAndFlagCommentSubmission,
  listFraudFlags,
  listMyFraudFlags,
  submitFraudFlagAppeal,
  reviewFraudFlag,
  awardContributionPoints,
  reverseContributionPointsByReference,
  getCitizenContributionSummary,
  getPublicContributionLeaderboard,
  listContributionRules,
  updateContributionRule,
};
