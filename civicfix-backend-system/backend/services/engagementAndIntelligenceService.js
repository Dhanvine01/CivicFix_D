const db = require('../config/db');
const env = require('../config/env');
const { AppError } = require('../utils/response');
const { createNotification } = require('./notificationService');
const { recordAuditLog } = require('./auditService');

async function evaluateAndAwardUserAchievements(userId, executor = db) {
  if (!userId) return [];
  const uid = Number(userId);
  try {
    const statsRes = await executor.query(
      `SELECT
         COUNT(i.id)::int AS total_reports,
         COUNT(i.id) FILTER (WHERE i.status IN ('Verified', 'Assigned', 'In Progress', 'Resolved', 'Closed'))::int AS verified_reports,
         COUNT(i.id) FILTER (WHERE i.status IN ('Verified', 'Assigned', 'In Progress', 'Resolved', 'Closed') AND c.category_name IN ('Waste Management', 'Public Sanitation', 'Drainage Problems', 'Waterlogging'))::int AS eco_reports,
         COUNT(i.id) FILTER (WHERE i.status = 'Closed')::int AS closed_reports,
         (SELECT COUNT(*)::int FROM issue_supporters s WHERE s.user_id = $1) AS supports_given,
         (SELECT COALESCE(SUM(points_delta) FILTER (WHERE status = 'awarded'), 0)::int FROM contribution_points_ledger WHERE user_id = $1) AS total_points,
         (SELECT COUNT(*)::int FROM contribution_points_ledger WHERE user_id = $1 AND status = 'awarded') AS awarded_actions,
         (SELECT COUNT(*)::int FROM fraud_flags WHERE flagged_user_id = $1 AND status = 'confirmed_fraud') AS confirmed_fraud
       FROM issues i
       JOIN categories c ON c.id = i.category_id
       WHERE i.user_id = $1`,
      [uid]
    );
    const s = statsRes.rows[0] || {};
    if ((s.confirmed_fraud || 0) > 0) {
      return [];
    }

    const checks = [
      { code: 'FIRST_CIVIC_REPORT', met: (s.total_reports || 0) >= 1, title: 'First Civic Report' },
      { code: 'COMMUNITY_CONTRIBUTOR', met: (s.total_points || 0) >= 25, title: 'Community Contributor' },
      { code: 'VERIFIED_REPORTER', met: (s.verified_reports || 0) >= 2, title: 'Verified Reporter' },
      { code: 'ENVIRONMENTAL_CHAMPION', met: (s.eco_reports || 0) >= 1, title: 'Environmental Champion' },
      { code: 'RESOLUTION_SUPPORTER', met: (s.supports_given || 0) >= 1 || (s.closed_reports || 0) >= 1, title: 'Resolution Supporter' },
      { code: 'LOCALITY_IMPROVEMENT_CHAMPION', met: (s.verified_reports || 0) >= 3, title: 'Locality Improvement Champion' },
      { code: 'CONSISTENT_CONTRIBUTOR', met: (s.awarded_actions || 0) >= 5, title: 'Consistent Contributor' },
    ];

    const newlyUnlocked = [];
    for (const chk of checks) {
      if (!chk.met) continue;
      const ins = await executor.query(
        `INSERT INTO user_achievements (user_id, achievement_code, reference_key)
         SELECT $1, code, $3
         FROM achievement_definitions
         WHERE code = $2 AND is_active = TRUE
         ON CONFLICT (user_id, achievement_code) DO NOTHING
         RETURNING *`,
        [uid, chk.code, `auto:${uid}:${chk.code}`]
      );
      if (ins.rows.length > 0) {
        newlyUnlocked.push(ins.rows[0]);
        await createNotification(
          {
            userId: uid,
            issueId: null,
            title: `Achievement Unlocked: ${chk.title}`,
            message: `You earned the "${chk.title}" civic badge through verified community participation.`,
            dedupKey: `badge:${uid}:${chk.code}`,
          },
          executor
        );
      }
    }
    return newlyUnlocked;
  } catch (err) {
    if (err?.code === '42P01') return [];
    throw err;
  }
}

async function getUserAchievements(userId, executor = db) {
  await evaluateAndAwardUserAchievements(userId, executor);
  try {
    const res = await executor.query(
      `SELECT d.code, d.title, d.description, d.category, d.threshold, d.icon_name,
              ua.unlocked_at, (ua.id IS NOT NULL) AS earned
       FROM achievement_definitions d
       LEFT JOIN user_achievements ua ON ua.achievement_code = d.code AND ua.user_id = $1
       WHERE d.is_active = TRUE
       ORDER BY (ua.id IS NOT NULL) DESC, d.id ASC`,
      [Number(userId)]
    );
    const earnedCount = res.rows.filter((r) => r.earned).length;
    return { earned_count: earnedCount, total_count: res.rows.length, achievements: res.rows };
  } catch (err) {
    if (err?.code === '42P01') return { earned_count: 0, total_count: 0, achievements: [] };
    throw err;
  }
}

async function getEnhancedLeaderboard({
  timeframe = 'all',
  locality = null,
  jurisdictionId = null,
  categoryId = null,
  limit = 25,
} = {}) {
  const safeLimit = Math.max(1, Math.min(50, Number(limit) || 25));
  const conds = [`u.role = 'citizen'`, `u.is_active = TRUE`, `l.status = 'awarded'`];
  const params = [];

  let issueIntervalSql = '';
  if (timeframe === 'weekly') {
    conds.push(`l.created_at >= NOW() - INTERVAL '7 days'`);
    issueIntervalSql = `AND ic.submitted_at >= NOW() - INTERVAL '7 days'`;
  } else if (timeframe === 'monthly') {
    conds.push(`l.created_at >= NOW() - INTERVAL '30 days'`);
    issueIntervalSql = `AND ic.submitted_at >= NOW() - INTERVAL '30 days'`;
  } else if (timeframe === 'yearly') {
    conds.push(`l.created_at >= NOW() - INTERVAL '365 days'`);
    issueIntervalSql = `AND ic.submitted_at >= NOW() - INTERVAL '365 days'`;
  }

  if (locality) {
    params.push(`%${String(locality).trim()}%`);
    conds.push(`(i.locality ILIKE $${params.length} OR i.address ILIKE $${params.length} OR u.locality ILIKE $${params.length})`);
  }
  if (jurisdictionId) {
    params.push(Number(jurisdictionId));
    conds.push(`i.jurisdiction_id = $${params.length}`);
  }
  if (categoryId) {
    params.push(Number(categoryId));
    conds.push(`i.category_id = $${params.length}`);
  }

  params.push(safeLimit);
  const res = await db.query(
    `SELECT
       u.id AS user_id,
       CONCAT(LEFT(u.name, 1), '*** ', COALESCE(SPLIT_PART(u.name, ' ', 2), '')) AS display_name,
       u.name AS citizen_name,
       u.locality AS user_locality,
       u.manual_trust_status,
       SUM(l.points_delta)::int AS total_points,
       COUNT(l.id)::int AS actions_count,
       (SELECT COUNT(*)::int FROM user_achievements ua WHERE ua.user_id = u.id) AS badges_count,
       (SELECT COUNT(*)::int FROM issues ic WHERE ic.user_id = u.id AND ic.status IN ('Verified', 'Assigned', 'In Progress', 'Resolved', 'Closed') ${issueIntervalSql}) AS verified_contributions,
       (SELECT COUNT(*)::int FROM issues ic WHERE ic.user_id = u.id AND ic.status IN ('Resolved', 'Closed') ${issueIntervalSql}) AS resolved_complaints,
       (SELECT COUNT(*)::int FROM community_verifications cv WHERE cv.user_id = u.id) AS community_verifications,
       (SELECT COUNT(*)::int FROM citizen_recognitions cr WHERE cr.citizen_id = u.id AND cr.recognition_status IN ('Approved', 'Awarded')) AS recognition_count
     FROM contribution_points_ledger l
     JOIN users u ON u.id = l.user_id
     LEFT JOIN issues i ON i.id = l.issue_id
     WHERE ${conds.join(' AND ')}
     GROUP BY u.id, u.name, u.locality, u.manual_trust_status
     HAVING SUM(l.points_delta) > 0
     ORDER BY total_points DESC, verified_contributions DESC, badges_count DESC, u.id ASC
     LIMIT $${params.length}`,
    params
  ).catch(async (err) => {
    if (err?.code !== '42P01') throw err;
    return { rows: [] };
  });

  const leaders = res.rows.map((r, idx) => ({
    rank: idx + 1,
    display_name: String(r.citizen_name || 'Citizen').trim().slice(0, 1) + '***',
    locality: r.user_locality || null,
    total_points: r.total_points,
    actions_count: r.actions_count,
    badges_count: r.badges_count || 0,
    verified_contributions: Number(r.verified_contributions || 0),
    resolved_complaints: Number(r.resolved_complaints || 0),
    community_verifications: Number(r.community_verifications || 0),
    trust_status: r.manual_trust_status || 'unverified',
    is_manually_trusted: r.manual_trust_status === 'trusted',
    recognition_count: Number(r.recognition_count || 0),
  }));

  return {
    timeframe,
    locality: locality || null,
    jurisdiction_id: jurisdictionId ? Number(jurisdictionId) : null,
    category_id: categoryId ? Number(categoryId) : null,
    grants_admin_privileges: false,
    privacy_note: 'Emails, phone numbers, and private identifiers are never exposed in community rankings.',
    empty_state_message: leaders.length === 0 ? 'No validated civic contribution entries match the selected period/locality yet.' : null,
    leaders,
  };
}

async function getCommunityImpactDashboard({ userId, locality = null, dateFrom = null, dateTo = null } = {}) {
  const [personalRes, ptsRes, badges] = await Promise.all([
    db.query(
      `SELECT
         COUNT(*)::int AS total_complaints_reported,
         COUNT(*) FILTER (WHERE status IN ('Verified', 'Assigned', 'In Progress', 'Resolved', 'Closed'))::int AS verified_complaints,
         COUNT(*) FILTER (WHERE status IN ('Resolved', 'Closed'))::int AS resolved_complaints,
         COUNT(*) FILTER (WHERE status IN ('Pending', 'Verified', 'Assigned', 'In Progress'))::int AS awaiting_action_complaints,
         COUNT(*) FILTER (WHERE status = 'Escalated' OR reopen_count > 0)::int AS disputed_or_reopened_complaints
       FROM issues WHERE user_id = $1`,
      [Number(userId)]
    ),
    db.query(
      `SELECT COALESCE(SUM(points_delta) FILTER (WHERE status = 'awarded'), 0)::int AS civic_points
       FROM contribution_points_ledger WHERE user_id = $1`,
      [Number(userId)]
    ),
    getUserAchievements(userId),
  ]);

  const locConds = [`i.is_public = TRUE`];
  const locParams = [];
  if (locality) {
    locParams.push(`%${String(locality).trim()}%`);
    locConds.push(`(i.locality ILIKE $${locParams.length} OR i.address ILIKE $${locParams.length})`);
  }
  if (dateFrom) {
    locParams.push(dateFrom);
    locConds.push(`i.submitted_at >= $${locParams.length}::timestamptz`);
  }
  if (dateTo) {
    locParams.push(dateTo);
    locConds.push(`i.submitted_at <= $${locParams.length}::timestamptz`);
  }
  const whereLoc = `WHERE ${locConds.join(' AND ')}`;

  const [locStatsRes, recentResolvedRes] = await Promise.all([
    db.query(
      `SELECT
         COUNT(*) FILTER (WHERE i.status IN ('Resolved', 'Closed'))::int AS total_resolved_issues,
         COUNT(*) FILTER (WHERE i.status IN ('Resolved', 'Closed') AND c.category_name = 'Roads and Potholes')::int AS roads_repaired,
         COUNT(*) FILTER (WHERE i.status IN ('Resolved', 'Closed') AND c.category_name IN ('Drainage Problems', 'Waterlogging'))::int AS drainage_problems_addressed,
         COUNT(*) FILTER (WHERE i.status IN ('Resolved', 'Closed') AND c.category_name = 'Waste Management')::int AS waste_problems_addressed,
         COUNT(*) FILTER (WHERE i.status IN ('Resolved', 'Closed') AND c.category_name = 'Water Supply')::int AS water_supply_improvements,
         COUNT(*) FILTER (WHERE i.status IN ('Resolved', 'Closed') AND c.category_name = 'Streetlights')::int AS streetlights_restored,
         COUNT(*) FILTER (WHERE i.status IN ('Resolved', 'Closed') AND c.category_name = 'Public Sanitation')::int AS sanitation_improvements,
         ROUND(AVG(EXTRACT(EPOCH FROM (COALESCE(i.resolved_at, i.closed_at) - i.submitted_at)) / 3600.0)
           FILTER (WHERE i.resolved_at IS NOT NULL)::numeric, 1)::float AS avg_resolution_hours
       FROM issues i
       JOIN categories c ON c.id = i.category_id
       ${whereLoc}`,
      locParams
    ),
    db.query(
      `SELECT i.id, i.complaint_reference, i.title, i.status, i.locality, c.category_name, i.resolved_at,
              i.image_path,
              (SELECT ev.id FROM issue_resolution_evidence ev WHERE ev.issue_id = i.id ORDER BY ev.uploaded_at DESC LIMIT 1) AS latest_evidence_id
       FROM issues i
       JOIN categories c ON c.id = i.category_id
       ${whereLoc} AND i.status IN ('Resolved', 'Closed')
       ORDER BY COALESCE(i.resolved_at, i.updated_at) DESC
       LIMIT 6`,
      locParams
    ),
  ]);

  const personal = personalRes.rows[0] || {};
  return {
    attribution_note: 'Personal impact reflects reports you submitted; physical municipal repairs are performed and verified by municipal departments.',
    personal_impact: {
      ...personal,
      civic_points: ptsRes.rows[0]?.civic_points || 0,
      earned_achievements_count: badges.earned_count,
      achievements: badges.achievements,
    },
    locality_impact: {
      locality_filter: locality || 'All Public Areas',
      ...locStatsRes.rows[0],
      recent_successful_resolutions: recentResolvedRes.rows.map((r) => ({
        ...r,
        before_image_url: r.image_path ? `/api/feed/issues/${r.id}/image` : null,
        after_image_url: r.latest_evidence_id ? `/api/issues/${r.id}/resolution-evidence/${r.latest_evidence_id}/image` : null,
      })),
    },
  };
}

async function getPredictiveMaintenance({ locality = null, categoryId = null, jurisdictionId = null, lookbackDays = 180 } = {}) {
  const safeDays = Math.max(30, Math.min(730, Number(lookbackDays) || 180));
  const minThreshold = Math.max(5, Number(env.predictionMinHistoricalIssues || 5));

  const conds = [`i.submitted_at >= NOW() - ($1::int * INTERVAL '1 day')`];
  const params = [safeDays];
  if (locality) {
    params.push(`%${String(locality).trim()}%`);
    conds.push(`(i.locality ILIKE $${params.length} OR i.address ILIKE $${params.length})`);
  }
  if (categoryId) {
    params.push(Number(categoryId));
    conds.push(`i.category_id = $${params.length}`);
  }
  if (jurisdictionId) {
    params.push(Number(jurisdictionId));
    conds.push(`i.jurisdiction_id = $${params.length}`);
  }

  const totalRes = await db.query(
    `SELECT COUNT(*)::int AS total_count FROM issues i WHERE ${conds.join(' AND ')}`,
    params
  );
  const totalCount = totalRes.rows[0]?.total_count || 0;
  if (totalCount < minThreshold) {
    return {
      is_estimate: true,
      sufficient_data: false,
      minimum_required_issues: minThreshold,
      observed_issues: totalCount,
      data_period_days: safeDays,
      message: `Insufficient historical data (${totalCount} reports observed; at least ${minThreshold} needed in ${safeDays} days) to produce preventive maintenance estimates.`,
      recommendations: [],
    };
  }

  const clusters = await db.query(
    `SELECT
       COALESCE(NULLIF(TRIM(i.locality), ''), 'Area') AS locality,
       i.category_id, c.category_name,
       ROUND(AVG(i.latitude)::numeric, 5)::float AS center_latitude,
       ROUND(AVG(i.longitude)::numeric, 5)::float AS center_longitude,
       COUNT(*)::int AS historical_count,
       SUM(COALESCE(i.reopen_count, 0))::int AS reopen_count,
       ROUND(AVG(EXTRACT(EPOCH FROM (COALESCE(i.resolved_at, NOW()) - i.submitted_at)) / 3600.0)::numeric, 1)::float AS avg_hours
     FROM issues i
     JOIN categories c ON c.id = i.category_id
     WHERE ${conds.join(' AND ')}
     GROUP BY 1, i.category_id, c.category_name
     HAVING COUNT(*) >= 3
     ORDER BY historical_count DESC, reopen_count DESC
     LIMIT 12`,
    params
  );

  if (clusters.rows.length === 0) {
    return {
      is_estimate: true,
      sufficient_data: false,
      minimum_required_issues: minThreshold,
      observed_issues: totalCount,
      data_period_days: safeDays,
      message: 'No localized category cluster had at least 3 recurring historical complaints for maintenance forecasting.',
      recommendations: [],
    };
  }

  const recommendations = clusters.rows.map((row) => {
    const score = Math.min(95, row.historical_count * 12 + row.reopen_count * 15);
    const riskLevel = score >= 75 ? 'High' : score >= 45 ? 'Medium' : 'Low';
    const confidence = Number(Math.min(0.85, 0.4 + row.historical_count * 0.06).toFixed(2));
    return {
      is_estimate: true,
      disclaimer: 'Statistical estimate based on historical recurrence; not a confirmed active defect.',
      risk_level: riskLevel,
      affected_category: row.category_name,
      affected_location: row.locality,
      center_latitude: row.center_latitude,
      center_longitude: row.center_longitude,
      supporting_historical_evidence: {
        complaint_count: row.historical_count,
        reopen_count: row.reopen_count,
        avg_handling_hours: row.avg_hours,
      },
      prediction_confidence: confidence,
      recommended_inspection: `Schedule preventive ${row.category_name.toLowerCase()} inspection in ${row.locality}.`,
      data_period_days: safeDays,
    };
  });

  return {
    is_estimate: true,
    sufficient_data: true,
    observed_issues: totalCount,
    data_period_days: safeDays,
    disclaimer: 'All preventive maintenance items are statistical estimates and require field verification.',
    recommendations,
  };
}

async function getLocalityIntelligence({ locality = null, jurisdictionId = null, categoryId = null } = {}) {
  const conds = [`i.is_public = TRUE`];
  const params = [];
  if (locality) {
    params.push(`%${String(locality).trim()}%`);
    conds.push(`(i.locality ILIKE $${params.length} OR i.address ILIKE $${params.length})`);
  }
  if (jurisdictionId) {
    params.push(Number(jurisdictionId));
    conds.push(`i.jurisdiction_id = $${params.length}`);
  }
  if (categoryId) {
    params.push(Number(categoryId));
    conds.push(`i.category_id = $${params.length}`);
  }
  const whereSql = `WHERE ${conds.join(' AND ')}`;

  const [recentRep, recentRes, catsRes, trendsRes, attentionRes, predictive] = await Promise.all([
    db.query(
      `SELECT i.id, i.complaint_reference, i.title, i.status, i.locality, i.latitude::float, i.longitude::float, c.category_name, i.submitted_at
       FROM issues i JOIN categories c ON c.id = i.category_id
       ${whereSql}
       ORDER BY i.submitted_at DESC LIMIT 8`,
      params
    ),
    db.query(
      `SELECT i.id, i.complaint_reference, i.title, i.locality, c.category_name, i.resolved_at
       FROM issues i JOIN categories c ON c.id = i.category_id
       ${whereSql} AND i.status IN ('Resolved', 'Closed')
       ORDER BY COALESCE(i.resolved_at, i.updated_at) DESC LIMIT 8`,
      params
    ),
    db.query(
      `SELECT c.id AS category_id, c.category_name, COUNT(*)::int AS count
       FROM issues i JOIN categories c ON c.id = i.category_id
       ${whereSql}
       GROUP BY c.id, c.category_name
       ORDER BY count DESC`,
      params
    ),
    db.query(
      `SELECT
         COUNT(*) FILTER (WHERE i.submitted_at >= NOW() - INTERVAL '30 days')::int AS last_30d,
         COUNT(*) FILTER (WHERE i.submitted_at >= NOW() - INTERVAL '60 days' AND i.submitted_at < NOW() - INTERVAL '30 days')::int AS prev_30d
       FROM issues i ${whereSql}`,
      params
    ),
    db.query(
      `SELECT COALESCE(NULLIF(TRIM(i.locality), ''), 'Area') AS locality, COUNT(*)::int AS open_high_priority
       FROM issues i
       ${whereSql} AND i.status NOT IN ('Resolved', 'Closed', 'Rejected') AND i.priority_level IN ('Critical', 'High')
       GROUP BY 1 ORDER BY open_high_priority DESC LIMIT 5`,
      params
    ),
    getPredictiveMaintenance({ locality, categoryId, jurisdictionId }),
  ]);

  return {
    privacy_note: 'Public locality statistics exclude citizen contact details and private complaints.',
    historical_facts: {
      recently_reported: recentRep.rows,
      recently_resolved: recentRes.rows,
      frequently_affected_categories: catsRes.rows,
      recurring_problems: catsRes.rows.filter((c) => c.count >= 2),
      trends: trendsRes.rows[0] || { last_30d: 0, prev_30d: 0 },
      areas_requiring_attention: attentionRes.rows,
    },
    predictive_estimates: predictive,
  };
}

async function adjustOrReverseContribution(superAdminUser, { userId, pointsDelta, reason, reverseLedgerId = null }) {
  if (reverseLedgerId) {
    const upd = await db.query(
      `UPDATE contribution_points_ledger
       SET status = 'reversed',
           reversed_by = $1,
           reversal_reason = $2,
           reversed_at = NOW()
       WHERE id = $3 AND status = 'awarded'
       RETURNING *`,
      [superAdminUser.id, String(reason || 'Reversed by Super Admin').trim(), Number(reverseLedgerId)]
    );
    if (upd.rows.length === 0) {
      throw new AppError('Awarded ledger entry not found.', 404, 'LEDGER_NOT_FOUND');
    }
    await recordAuditLog({
      actorUserId: superAdminUser.id,
      actorRole: superAdminUser.role,
      action: 'CONTRIBUTION_ENTRY_REVERSED',
      targetType: 'contribution_ledger',
      targetId: upd.rows[0].id,
      summary: `Reversed contribution entry #${upd.rows[0].id}`,
      metadata: { reason },
    });
    return upd.rows[0];
  }

  const delta = Number(pointsDelta);
  if (!Number.isInteger(delta) || delta === 0 || Math.abs(delta) > 500) {
    throw new AppError('points_delta must be a non-zero integer between -500 and 500.', 400, 'VALIDATION_ERROR');
  }
  const cleanReason = String(reason || '').trim();
  if (cleanReason.length < 5) {
    throw new AppError('Mandatory adjustment reason (min 5 chars) is required.', 400, 'VALIDATION_ERROR');
  }

  const ins = await db.query(
    `INSERT INTO contribution_points_ledger (
       user_id, action_code, points_delta, reference_key, status, reason, awarded_by
     )
     VALUES ($1, 'ISSUE_VERIFIED_BY_ADMIN', $2, $3, 'awarded', $4, $5)
     RETURNING *`,
    [
      Number(userId),
      delta,
      `manual_adj:${userId}:${Date.now()}`,
      `[Admin Adjustment] ${cleanReason}`,
      superAdminUser.id,
    ]
  );
  await recordAuditLog({
    actorUserId: superAdminUser.id,
    actorRole: superAdminUser.role,
    action: 'CONTRIBUTION_POINTS_ADJUSTED',
    targetType: 'user',
    targetId: Number(userId),
    summary: `Adjusted points by ${delta} for user #${userId}: ${cleanReason}`,
    metadata: { ledger_id: ins.rows[0].id, delta, reason: cleanReason },
  });
  return ins.rows[0];
}

async function listAchievementDefinitions() {
  const res = await db.query(`SELECT * FROM achievement_definitions ORDER BY id ASC`);
  return res.rows;
}

async function updateAchievementDefinition(superAdminUser, code, { title, description, threshold, is_active }) {
  const cleanCode = String(code || '').trim().toUpperCase();
  const res = await db.query(
    `UPDATE achievement_definitions
     SET title = COALESCE($1, title),
         description = COALESCE($2, description),
         threshold = COALESCE($3, threshold),
         is_active = COALESCE($4, is_active),
         updated_at = NOW()
     WHERE code = $5
     RETURNING *`,
    [
      title ? String(title).trim() : null,
      description ? String(description).trim() : null,
      threshold !== undefined ? Number(threshold) : null,
      is_active !== undefined ? Boolean(is_active) : null,
      cleanCode,
    ]
  );
  if (res.rows.length === 0) {
    throw new AppError('Achievement rule not found.', 404, 'ACHIEVEMENT_NOT_FOUND');
  }
  await recordAuditLog({
    actorUserId: superAdminUser.id,
    actorRole: superAdminUser.role,
    action: 'ACHIEVEMENT_RULE_UPDATED',
    targetType: 'achievement',
    targetId: res.rows[0].id,
    summary: `Updated achievement rule ${cleanCode}`,
    metadata: res.rows[0],
  });
  return res.rows[0];
}

const VALID_COMMUNITY_VOTE_TYPES = new Set(['confirm_exists', 'confirm_resolved', 'flag_inaccurate']);

async function getCommunityVerifications({ issueId, requesterId = null }, executor = db) {
  const id = Number(issueId);
  try {
    const countsRes = await executor.query(
      `SELECT
         COUNT(*) FILTER (WHERE vote_type = 'confirm_exists')::int AS confirm_exists_count,
         COUNT(*) FILTER (WHERE vote_type = 'confirm_resolved')::int AS confirm_resolved_count,
         COUNT(*) FILTER (WHERE vote_type = 'flag_inaccurate')::int AS flag_inaccurate_count,
         COUNT(*)::int AS total_votes
       FROM community_verifications
       WHERE issue_id = $1`,
      [id]
    );
    let userVote = null;
    if (requesterId) {
      const uv = await executor.query(
        `SELECT vote_type, notes, updated_at FROM community_verifications WHERE issue_id = $1 AND user_id = $2 LIMIT 1`,
        [id, Number(requesterId)]
      );
      userVote = uv.rows[0] || null;
    }
    const counts = countsRes.rows[0] || {
      confirm_exists_count: 0,
      confirm_resolved_count: 0,
      flag_inaccurate_count: 0,
      total_votes: 0,
    };
    return {
      issue_id: id,
      ...counts,
      user_vote: userVote,
      advisory_note: 'Community verifications assist municipal review and never automatically close or reject complaints.',
    };
  } catch (err) {
    if (err?.code === '42P01') {
      return {
        issue_id: id,
        confirm_exists_count: 0,
        confirm_resolved_count: 0,
        flag_inaccurate_count: 0,
        total_votes: 0,
        user_vote: null,
        advisory_note: 'Community verification migration not yet applied.',
      };
    }
    throw err;
  }
}

async function submitCommunityVerification({ issueId, userId, voteType, notes = null }, executor = db) {
  const id = Number(issueId);
  const uid = Number(userId);
  const cleanVote = String(voteType || '').trim();
  if (!VALID_COMMUNITY_VOTE_TYPES.has(cleanVote)) {
    throw new AppError(
      'vote_type must be one of: confirm_exists, confirm_resolved, flag_inaccurate.',
      400,
      'INVALID_VOTE_TYPE'
    );
  }

  const issueRes = await executor.query(
    `SELECT id, user_id, is_public, status FROM issues WHERE id = $1 LIMIT 1`,
    [id]
  );
  if (issueRes.rows.length === 0) {
    throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
  }
  const issue = issueRes.rows[0];
  if (!issue.is_public) {
    throw new AppError('Community verification is only allowed on public complaints.', 403, 'FORBIDDEN');
  }
  if (Number(issue.user_id) === uid) {
    throw new AppError('Citizens cannot peer-verify their own submitted complaint.', 400, 'SELF_VERIFICATION_NOT_ALLOWED');
  }

  const [fraudCheck, dailyRateCheck] = await Promise.all([
    executor.query(
      `SELECT 1 FROM fraud_flags WHERE flagged_user_id = $1 AND status = 'confirmed_fraud' LIMIT 1`,
      [uid]
    ).catch((e) => (e?.code === '42P01' ? { rows: [] } : Promise.reject(e))),
    executor.query(
      `SELECT COUNT(*)::int AS daily_cnt
       FROM community_verifications
       WHERE user_id = $1 AND created_at >= CURRENT_DATE`,
      [uid]
    ),
  ]);

  if (fraudCheck.rows.length > 0) {
    throw new AppError('Accounts with confirmed fraud restrictions cannot submit community verifications.', 403, 'ACCOUNT_RESTRICTED');
  }
  if ((dailyRateCheck.rows[0]?.daily_cnt || 0) >= 15) {
    throw new AppError('Daily community verification limit reached (15 votes/day).', 429, 'RATE_LIMIT_EXCEEDED');
  }

  const cleanNotes = notes ? String(notes).trim().slice(0, 400) : null;
  await executor.query(
    `INSERT INTO community_verifications (issue_id, user_id, vote_type, notes)
     VALUES ($1, $2, $3, $4)
     ON CONFLICT (issue_id, user_id)
     DO UPDATE SET vote_type = EXCLUDED.vote_type, notes = EXCLUDED.notes, updated_at = NOW()`,
    [id, uid, cleanVote, cleanNotes]
  );

  return getCommunityVerifications({ issueId: id, requesterId: uid }, executor);
}

module.exports = {
  evaluateAndAwardUserAchievements,
  getUserAchievements,
  getEnhancedLeaderboard,
  getCommunityImpactDashboard,
  getPredictiveMaintenance,
  getLocalityIntelligence,
  adjustOrReverseContribution,
  listAchievementDefinitions,
  updateAchievementDefinition,
  getCommunityVerifications,
  submitCommunityVerification,
};
