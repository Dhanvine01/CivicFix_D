const PDFDocument = require('pdfkit');
const { pool, query } = require('../config/db');
const { AppError } = require('../utils/response');
const { ROLES, isSuperAdmin } = require('../utils/roles');
const { recordAuditLog } = require('./auditService');
const { createNotification, notifySuperAdmins } = require('./notificationService');

const TRUST_ACTIONS = Object.freeze({
  mark_trusted: { newStatus: 'trusted', historyAction: 'marked_trusted', label: 'Marked as Trusted Citizen' },
  revoke_trusted: { newStatus: 'revoked', historyAction: 'revoked_trusted', label: 'Trusted Status Revoked' },
  mark_for_review: { newStatus: 'under_review', historyAction: 'marked_for_review', label: 'Marked for Manual Review' },
  clear_review: { newStatus: 'unverified', historyAction: 'cleared_review', label: 'Manual Review Cleared' },
});

const RECOGNITION_STATUSES = Object.freeze(['Nominated', 'Under Review', 'Approved', 'Rejected', 'Awarded']);

const RECOGNITION_TRANSITIONS = Object.freeze({
  Nominated: ['Under Review', 'Approved', 'Rejected', 'Awarded'],
  'Under Review': ['Approved', 'Rejected', 'Awarded'],
  Approved: ['Awarded', 'Rejected'],
  Awarded: [],
  Rejected: [],
});

const SORT_COLUMNS = Object.freeze({
  verified_impact: 'verified_impact',
  name: 'LOWER(u.name)',
  points: 'civic_points',
  trust_status: 'u.manual_trust_status',
  created_at: 'u.created_at',
  locality: "COALESCE(NULLIF(TRIM(derived_locality), ''), 'zzz')",
});

const assertSuperAdminActor = (actor) => {
  if (!actor || !isSuperAdmin(actor)) {
    throw new AppError('Access denied: only Super Admins can manage citizen trust and recognition.', 403, 'FORBIDDEN');
  }
};

const getTimeframeClause = (timeframe, columnSql) => {
  const tf = String(timeframe || 'all').toLowerCase();
  if (tf === 'weekly') return `${columnSql} >= NOW() - INTERVAL '7 days'`;
  if (tf === 'monthly') return `${columnSql} >= NOW() - INTERVAL '30 days'`;
  if (tf === 'yearly') return `${columnSql} >= NOW() - INTERVAL '365 days'`;
  return null;
};

const buildSystemTrustSnapshot = async (userId, executor = { query }) => {
  const assessRes = await executor.query(
    `SELECT
       COUNT(ta.id)::int AS assessed_complaints_count,
       ROUND(COALESCE(AVG(ta.trust_score), 0), 2)::float AS avg_complaint_trust_score,
       MAX(ta.created_at) AS last_assessed_at
     FROM issues i
     JOIN complaint_trust_assessments ta ON ta.issue_id = i.id
     WHERE i.user_id = $1`,
    [Number(userId)]
  );
  const flagRes = await executor.query(
    `SELECT
       COUNT(*)::int AS total_flags,
       COUNT(*) FILTER (WHERE status IN ('open', 'under_review', 'appealed', 'escalated'))::int AS open_flags,
       COUNT(*) FILTER (WHERE risk_level IN ('high', 'critical'))::int AS high_risk_flags
     FROM fraud_flags
     WHERE flagged_user_id = $1`,
    [Number(userId)]
  );
  const a = assessRes.rows[0] || {};
  const f = flagRes.rows[0] || {};
  return {
    automated_only_notice: 'Automated system trust/risk metrics do not grant or revoke Super Admin Trusted Citizen status.',
    assessed_complaints_count: Number(a.assessed_complaints_count || 0),
    avg_complaint_trust_score: Number(a.avg_complaint_trust_score || 0),
    last_assessed_at: a.last_assessed_at || null,
    total_fraud_flags: Number(f.total_flags || 0),
    open_fraud_flags: Number(f.open_flags || 0),
    high_risk_flags: Number(f.high_risk_flags || 0),
  };
};

const sanitizeDirectoryUserRow = (r) => ({
  id: r.id,
  name: r.name,
  email: r.email,
  phone: r.phone || null,
  profile_photo_path: r.profile_photo_path || null,
  role: r.role,
  department_id: r.department_id || null,
  department_name: r.department_name || null,
  department_code: r.department_code || null,
  locality: r.derived_locality || null,
  is_active: Boolean(r.is_active),
  is_demo: Boolean(r.is_demo),
  created_at: r.created_at,
  updated_at: r.updated_at,
  manual_trust_status: r.manual_trust_status || 'unverified',
  is_manually_trusted: r.manual_trust_status === 'trusted',
  manual_trust_reason: r.manual_trust_reason || null,
  manual_trust_updated_at: r.manual_trust_updated_at || null,
  complaints_submitted_count: Number(r.complaints_submitted_count || 0),
  verified_complaints_count: Number(r.verified_complaints_count || 0),
  resolved_complaints_count: Number(r.resolved_complaints_count || 0),
  rejected_or_flagged_count: Number(r.rejected_or_flagged_count || 0),
  community_verifications_count: Number(r.community_verifications_count || 0),
  civic_points: Number(r.civic_points || 0),
  achievements_count: Number(r.achievements_count || 0),
  recognitions_count: Number(r.recognitions_count || 0),
  system_trust_score_avg: Number(r.system_trust_score_avg || 0),
  open_fraud_flags_count: Number(r.open_fraud_flags_count || 0),
  leaderboard_rank: r.leaderboard_rank ? Number(r.leaderboard_rank) : null,
  verified_impact_score: Number(r.verified_impact || 0),
});

const listDirectoryUsers = async ({
  role = null,
  citizenOnly = false,
  search = '',
  locality = null,
  trustStatus = null,
  sortBy = 'verified_impact',
  sortOrder = 'desc',
  page = 1,
  limit = 20,
} = {}) => {
  const safePage = Math.max(1, Number(page) || 1);
  const safeLimit = Math.max(1, Math.min(100, Number(limit) || 20));
  const offset = (safePage - 1) * safeLimit;

  const conds = ['1=1'];
  const params = [];

  if (citizenOnly || String(role).toLowerCase() === 'citizen') {
    conds.push(`u.role = 'citizen'`);
  } else if (role && ['citizen', 'department_admin', 'super_admin'].includes(String(role).toLowerCase())) {
    params.push(String(role).toLowerCase());
    conds.push(`u.role = $${params.length}`);
  }

  if (trustStatus && ['unverified', 'trusted', 'under_review', 'revoked'].includes(String(trustStatus).toLowerCase())) {
    params.push(String(trustStatus).toLowerCase());
    conds.push(`u.manual_trust_status = $${params.length}`);
  }

  if (search && String(search).trim().length > 0) {
    const trimmed = String(search).trim();
    const numericId = /^\d+$/.test(trimmed) ? Number(trimmed) : null;
    params.push(`%${trimmed}%`);
    const likeIdx = params.length;
    if (numericId) {
      params.push(numericId);
      conds.push(`(u.name ILIKE $${likeIdx} OR u.email ILIKE $${likeIdx} OR u.id = $${params.length})`);
    } else {
      conds.push(`(u.name ILIKE $${likeIdx} OR u.email ILIKE $${likeIdx})`);
    }
  }

  if (locality && String(locality).trim().length > 0) {
    params.push(`%${String(locality).trim()}%`);
    const locIdx = params.length;
    conds.push(`(
      u.locality ILIKE $${locIdx}
      OR d.jurisdiction ILIKE $${locIdx}
      OR EXISTS (SELECT 1 FROM issues il WHERE il.user_id = u.id AND (il.locality ILIKE $${locIdx} OR il.address ILIKE $${locIdx}))
    )`);
  }

  const sortCol = SORT_COLUMNS[String(sortBy || 'verified_impact')] || SORT_COLUMNS.verified_impact;
  const dir = String(sortOrder || 'desc').toLowerCase() === 'asc' ? 'ASC' : 'DESC';
  const whereClause = conds.join(' AND ');

  const baseCte = `
    WITH issue_stats AS (
      SELECT
        i.user_id,
        COUNT(*)::int AS complaints_submitted_count,
        COUNT(*) FILTER (WHERE i.status IN ('Verified', 'Assigned', 'In Progress', 'Resolved', 'Closed'))::int AS verified_complaints_count,
        COUNT(*) FILTER (WHERE i.status IN ('Resolved', 'Closed'))::int AS resolved_complaints_count,
        COUNT(*) FILTER (WHERE i.status = 'Rejected')::int AS rejected_complaints_count,
        (ARRAY_AGG(i.locality ORDER BY i.submitted_at DESC) FILTER (WHERE i.locality IS NOT NULL AND TRIM(i.locality) <> ''))[1] AS latest_issue_locality
      FROM issues i
      GROUP BY i.user_id
    ),
    cv_stats AS (
      SELECT user_id, COUNT(*)::int AS community_verifications_count
      FROM community_verifications
      GROUP BY user_id
    ),
    points_stats AS (
      SELECT user_id, COALESCE(SUM(points_delta) FILTER (WHERE status = 'awarded'), 0)::int AS civic_points
      FROM contribution_points_ledger
      GROUP BY user_id
    ),
    ach_stats AS (
      SELECT user_id, COUNT(*)::int AS achievements_count
      FROM user_achievements
      GROUP BY user_id
    ),
    rec_stats AS (
      SELECT citizen_id AS user_id, COUNT(*) FILTER (WHERE recognition_status IN ('Approved', 'Awarded'))::int AS recognitions_count
      FROM citizen_recognitions
      GROUP BY citizen_id
    ),
    fraud_stats AS (
      SELECT
        flagged_user_id AS user_id,
        COUNT(*) FILTER (WHERE status IN ('open', 'under_review', 'appealed', 'escalated'))::int AS open_fraud_flags_count,
        COUNT(*)::int AS total_fraud_flags_count
      FROM fraud_flags
      WHERE flagged_user_id IS NOT NULL
      GROUP BY flagged_user_id
    ),
    trust_stats AS (
      SELECT i.user_id, ROUND(COALESCE(AVG(ta.trust_score), 0), 1)::float AS system_trust_score_avg
      FROM issues i
      JOIN complaint_trust_assessments ta ON ta.issue_id = i.id
      GROUP BY i.user_id
    ),
    lb_ranks AS (
      SELECT
        u2.id AS user_id,
        DENSE_RANK() OVER (ORDER BY COALESCE(SUM(l.points_delta) FILTER (WHERE l.status = 'awarded'), 0) DESC, u2.id ASC)::int AS leaderboard_rank
      FROM users u2
      LEFT JOIN contribution_points_ledger l ON l.user_id = u2.id
      WHERE u2.role = 'citizen' AND u2.is_active = TRUE
      GROUP BY u2.id
      HAVING COALESCE(SUM(l.points_delta) FILTER (WHERE l.status = 'awarded'), 0) > 0
    ),
    directory_rows AS (
      SELECT
        u.id,
        u.name,
        u.email,
        u.phone,
        u.profile_photo_path,
        u.role,
        u.department_id,
        d.name AS department_name,
        d.code AS department_code,
        COALESCE(NULLIF(TRIM(u.locality), ''), ist.latest_issue_locality, d.jurisdiction) AS derived_locality,
        u.is_active,
        u.is_demo,
        u.created_at,
        u.updated_at,
        u.manual_trust_status,
        u.manual_trust_reason,
        u.manual_trust_updated_at,
        COALESCE(ist.complaints_submitted_count, 0) AS complaints_submitted_count,
        COALESCE(ist.verified_complaints_count, 0) AS verified_complaints_count,
        COALESCE(ist.resolved_complaints_count, 0) AS resolved_complaints_count,
        (COALESCE(ist.rejected_complaints_count, 0) + COALESCE(fs.open_fraud_flags_count, 0))::int AS rejected_or_flagged_count,
        COALESCE(cvs.community_verifications_count, 0) AS community_verifications_count,
        COALESCE(ps.civic_points, 0) AS civic_points,
        COALESCE(acs.achievements_count, 0) AS achievements_count,
        COALESCE(rs.recognitions_count, 0) AS recognitions_count,
        COALESCE(ts.system_trust_score_avg, 0) AS system_trust_score_avg,
        COALESCE(fs.open_fraud_flags_count, 0) AS open_fraud_flags_count,
        lr.leaderboard_rank,
        (
          COALESCE(ist.verified_complaints_count, 0) * 10 +
          COALESCE(ist.resolved_complaints_count, 0) * 15 +
          COALESCE(cvs.community_verifications_count, 0) * 3 +
          COALESCE(ps.civic_points, 0)
        )::int AS verified_impact
      FROM users u
      LEFT JOIN departments d ON d.id = u.department_id
      LEFT JOIN issue_stats ist ON ist.user_id = u.id
      LEFT JOIN cv_stats cvs ON cvs.user_id = u.id
      LEFT JOIN points_stats ps ON ps.user_id = u.id
      LEFT JOIN ach_stats acs ON acs.user_id = u.id
      LEFT JOIN rec_stats rs ON rs.user_id = u.id
      LEFT JOIN fraud_stats fs ON fs.user_id = u.id
      LEFT JOIN trust_stats ts ON ts.user_id = u.id
      LEFT JOIN lb_ranks lr ON lr.user_id = u.id
      WHERE ${whereClause}
    )
  `;

  const countRes = await query(`${baseCte} SELECT COUNT(*)::int AS total FROM directory_rows`, params);
  const total = Number(countRes.rows[0]?.total || 0);

  const pageParams = [...params, safeLimit, offset];
  const rowsRes = await query(
    `${baseCte}
     SELECT * FROM directory_rows u
     ORDER BY ${sortCol.replace('u.manual_trust_status', 'manual_trust_status').replace('u.created_at', 'created_at').replace('LOWER(u.name)', 'LOWER(name)')} ${dir}, id ASC
     LIMIT $${pageParams.length - 1} OFFSET $${pageParams.length}`,
    pageParams
  );

  const summaryRes = await query(
    `SELECT
       COUNT(*) FILTER (WHERE role = 'citizen')::int AS total_citizens,
       COUNT(*) FILTER (WHERE role = 'department_admin')::int AS total_department_admins,
       COUNT(*) FILTER (WHERE role = 'super_admin')::int AS total_super_admins,
       COUNT(*) FILTER (WHERE manual_trust_status = 'trusted')::int AS manually_trusted_users,
       COUNT(*) FILTER (WHERE manual_trust_status = 'under_review')::int AS under_review_users
     FROM users
     WHERE is_active = TRUE`
  );

  return {
    users: rowsRes.rows.map(sanitizeDirectoryUserRow),
    summary: summaryRes.rows[0] || {},
    pagination: {
      page: safePage,
      limit: safeLimit,
      total,
      total_pages: Math.max(1, Math.ceil(total / safeLimit)),
    },
  };
};

const computeEligibilityMetrics = ({
  verifiedCount,
  resolvedCount,
  communityVerificationsCount,
  civicPoints,
  openFraudFlagsCount,
  manualTrustStatus,
  categories,
  existingYearCategories = new Set(),
}) => {
  const rawScore =
    verifiedCount * 15 +
    resolvedCount * 20 +
    communityVerificationsCount * 5 +
    Math.min(100, Math.round(civicPoints / 10)) -
    openFraudFlagsCount * 25;
  const eligibilityScore = Math.max(0, Math.min(100, rawScore));

  const blockingReasons = [];
  if (openFraudFlagsCount > 0) blockingReasons.push(`${openFraudFlagsCount} open fraud flag(s)`);
  if (manualTrustStatus === 'revoked') blockingReasons.push('Manual trust status is revoked');
  if (verifiedCount < 1 && communityVerificationsCount < 1) {
    blockingReasons.push('Requires at least 1 verified complaint or community verification');
  }

  const eligibleCategories = (categories || []).filter((cat) => {
    if (!cat.is_active) return false;
    if (existingYearCategories.has(Number(cat.id))) return false;
    return (
      verifiedCount >= Number(cat.min_verified_complaints || 0) &&
      resolvedCount >= Number(cat.min_resolved_complaints || 0) &&
      openFraudFlagsCount === 0 &&
      manualTrustStatus !== 'revoked'
    );
  });

  return {
    eligibility_score: Number(eligibilityScore.toFixed(2)),
    is_eligible_overall: blockingReasons.length === 0 && eligibleCategories.length > 0,
    blocking_reasons: blockingReasons,
    eligible_categories: eligibleCategories.map((c) => ({
      id: c.id,
      code: c.code,
      title: c.title,
    })),
  };
};

const evaluateCitizenEligibility = async (userId, executor = { query }) => {
  const userRes = await executor.query(`SELECT id, role, manual_trust_status FROM users WHERE id = $1`, [Number(userId)]);
  const statsRes = await executor.query(
    `SELECT
       (SELECT COUNT(*)::int FROM issues WHERE user_id = $1 AND status IN ('Verified', 'Assigned', 'In Progress', 'Resolved', 'Closed')) AS verified_count,
       (SELECT COUNT(*)::int FROM issues WHERE user_id = $1 AND status IN ('Resolved', 'Closed')) AS resolved_count,
       (SELECT COUNT(*)::int FROM community_verifications WHERE user_id = $1) AS community_verifications_count,
       (SELECT COALESCE(SUM(points_delta) FILTER (WHERE status = 'awarded'), 0)::int FROM contribution_points_ledger WHERE user_id = $1) AS civic_points,
       (SELECT COUNT(*)::int FROM fraud_flags WHERE flagged_user_id = $1 AND status IN ('open', 'under_review', 'appealed', 'escalated')) AS open_fraud_flags_count`,
    [Number(userId)]
  );
  const categoriesRes = await executor.query(
    `SELECT id, code, title, min_verified_complaints, min_resolved_complaints, is_active FROM recognition_categories WHERE is_active = TRUE ORDER BY id ASC`
  );
  const activeRecRes = await executor.query(
    `SELECT category_id FROM citizen_recognitions
     WHERE citizen_id = $1 AND award_year = EXTRACT(YEAR FROM CURRENT_TIMESTAMP)::int
       AND recognition_status IN ('Nominated', 'Under Review', 'Approved', 'Awarded')`,
    [Number(userId)]
  );
  const user = userRes.rows[0];
  if (!user) throw new AppError('User not found.', 404, 'USER_NOT_FOUND');
  const s = statsRes.rows[0] || {};
  const existingSet = new Set(activeRecRes.rows.map((r) => Number(r.category_id)));
  return computeEligibilityMetrics({
    verifiedCount: Number(s.verified_count || 0),
    resolvedCount: Number(s.resolved_count || 0),
    communityVerificationsCount: Number(s.community_verifications_count || 0),
    civicPoints: Number(s.civic_points || 0),
    openFraudFlagsCount: Number(s.open_fraud_flags_count || 0),
    manualTrustStatus: user.manual_trust_status,
    categories: categoriesRes.rows,
    existingYearCategories: existingSet,
  });
};

const getCitizenFullProfile = async (citizenId) => {
  const id = Number(citizenId);
  if (!Number.isInteger(id) || id <= 0) {
    throw new AppError('Valid user ID is required.', 400, 'INVALID_USER_ID');
  }

  const userRes = await query(
    `SELECT
       u.id, u.name, u.email, u.phone, u.profile_photo_path, u.locality,
       u.role, u.department_id, d.name AS department_name, d.code AS department_code, d.jurisdiction AS department_jurisdiction,
       u.is_active, u.is_demo, u.manual_trust_status, u.manual_trust_reason,
       u.manual_trust_updated_by, updater.name AS manual_trust_updated_by_name, u.manual_trust_updated_at,
       u.created_at, u.updated_at
     FROM users u
     LEFT JOIN departments d ON d.id = u.department_id
     LEFT JOIN users updater ON updater.id = u.manual_trust_updated_by
     WHERE u.id = $1`,
    [id]
  );

  const user = userRes.rows[0];
  if (!user) {
    throw new AppError('User not found.', 404, 'USER_NOT_FOUND');
  }

  const [
    complaintsRes,
    verificationsRes,
    pointsRes,
    achievementsRes,
    trustAssessmentsRes,
    fraudFlagsRes,
    trustHistoryRes,
    recognitionsRes,
    recEventsRes,
    eligibility,
  ] = await Promise.all([
    query(
      `SELECT
         i.id, i.complaint_reference, i.title, i.description, i.status, i.severity_level,
         i.priority_level, i.category_id, c.category_name, i.department_id, d.name AS assigned_department_name,
         i.locality, i.address, i.latitude, i.longitude, i.image_path,
         i.admin_remarks, i.submitted_at, i.verified_at, i.resolved_at, i.closed_at,
         COALESCE(
           (SELECT json_agg(json_build_object('id', re.id, 'image_path', re.image_path, 'notes', re.notes, 'verification_status', re.verification_status, 'uploaded_at', re.uploaded_at) ORDER BY re.uploaded_at DESC)
            FROM issue_resolution_evidence re WHERE re.issue_id = i.id),
           '[]'::json
         ) AS resolution_evidence,
         COALESCE(
           (SELECT json_agg(json_build_object('previous_status', sh.previous_status, 'new_status', sh.new_status, 'remarks', sh.remarks, 'created_at', sh.created_at) ORDER BY sh.created_at DESC)
            FROM issue_status_history sh WHERE sh.issue_id = i.id),
           '[]'::json
         ) AS status_history
       FROM issues i
       LEFT JOIN categories c ON c.id = i.category_id
       LEFT JOIN departments d ON d.id = i.department_id
       WHERE i.user_id = $1
       ORDER BY i.submitted_at DESC`,
      [id]
    ),
    query(
      `SELECT cv.id, cv.issue_id, cv.vote_type, cv.notes, cv.created_at,
              i.complaint_reference, i.title AS issue_title, i.status AS issue_status, i.locality
       FROM community_verifications cv
       JOIN issues i ON i.id = cv.issue_id
       WHERE cv.user_id = $1
       ORDER BY cv.created_at DESC
       LIMIT 50`,
      [id]
    ),
    query(
      `SELECT
         COALESCE(SUM(points_delta) FILTER (WHERE status = 'awarded'), 0)::int AS total_points,
         COALESCE(SUM(points_delta) FILTER (WHERE status = 'awarded' AND created_at >= NOW() - INTERVAL '30 days'), 0)::int AS monthly_points,
         COALESCE(SUM(points_delta) FILTER (WHERE status = 'awarded' AND created_at >= NOW() - INTERVAL '365 days'), 0)::int AS yearly_points
       FROM contribution_points_ledger WHERE user_id = $1`,
      [id]
    ),
    query(
      `SELECT ua.id, ua.achievement_code, ua.unlocked_at, ad.title, ad.description, ad.category, ad.icon_name
       FROM user_achievements ua
       JOIN achievement_definitions ad ON ad.code = ua.achievement_code
       WHERE ua.user_id = $1
       ORDER BY ua.unlocked_at DESC`,
      [id]
    ),
    query(
      `SELECT ta.id, ta.issue_id, i.complaint_reference, ta.trust_score, ta.confidence_band, ta.verification_decision, ta.created_at
       FROM complaint_trust_assessments ta
       JOIN issues i ON i.id = ta.issue_id
       WHERE i.user_id = $1
       ORDER BY ta.created_at DESC
       LIMIT 10`,
      [id]
    ),
    query(
      `SELECT id, target_type, issue_id, risk_score, risk_level, detection_source, status, appeal_reason, review_notes, created_at
       FROM fraud_flags
       WHERE flagged_user_id = $1
       ORDER BY created_at DESC
       LIMIT 20`,
      [id]
    ),
    query(
      `SELECT h.id, h.action, h.previous_status, h.new_status, h.reason, h.private_admin_notes,
              h.actor_id, actor.name AS actor_name, h.actor_role, h.system_trust_snapshot, h.created_at
       FROM citizen_trust_history h
       LEFT JOIN users actor ON actor.id = h.actor_id
       WHERE h.user_id = $1
       ORDER BY h.created_at DESC`,
      [id]
    ),
    query(
      `SELECT cr.*, rc.code AS category_code, rc.title AS category_title,
              nom.name AS nominated_by_name, app.name AS approved_by_name, awd.name AS awarded_by_name
       FROM citizen_recognitions cr
       JOIN recognition_categories rc ON rc.id = cr.category_id
       LEFT JOIN users nom ON nom.id = cr.nominated_by
       LEFT JOIN users app ON app.id = cr.approved_by
       LEFT JOIN users awd ON awd.id = cr.awarded_by
       WHERE cr.citizen_id = $1
       ORDER BY cr.created_at DESC`,
      [id]
    ),
    query(
      `SELECT ev.*, actor.name AS actor_name
       FROM citizen_recognition_events ev
       LEFT JOIN users actor ON actor.id = ev.actor_id
       WHERE ev.citizen_id = $1
       ORDER BY ev.created_at DESC
       LIMIT 50`,
      [id]
    ),
    evaluateCitizenEligibility(id),
  ]);

  const complaints = complaintsRes.rows;
  const verifiedCount = complaints.filter((c) => ['Verified', 'Assigned', 'In Progress', 'Resolved', 'Closed'].includes(c.status)).length;
  const resolvedCount = complaints.filter((c) => ['Resolved', 'Closed'].includes(c.status)).length;
  const rejectedCount = complaints.filter((c) => c.status === 'Rejected').length;
  const derivedLocality =
    (user.locality && user.locality.trim()) ||
    complaints.find((c) => c.locality && c.locality.trim())?.locality ||
    user.department_jurisdiction ||
    null;

  // Locality stats breakdown
  const localityMap = new Map();
  for (const c of complaints) {
    const loc = (c.locality && c.locality.trim()) || 'Unspecified';
    if (!localityMap.has(loc)) {
      localityMap.set(loc, { locality: loc, total: 0, verified: 0, resolved: 0 });
    }
    const entry = localityMap.get(loc);
    entry.total += 1;
    if (['Verified', 'Assigned', 'In Progress', 'Resolved', 'Closed'].includes(c.status)) entry.verified += 1;
    if (['Resolved', 'Closed'].includes(c.status)) entry.resolved += 1;
  }

  // Leaderboard rank snapshot across timeframes
  const computeRank = async (intervalSql) => {
    const tfCond = intervalSql ? `AND l.created_at >= NOW() - INTERVAL '${intervalSql}'` : '';
    const r = await query(
      `WITH ranked AS (
         SELECT u2.id, COALESCE(SUM(l.points_delta) FILTER (WHERE l.status = 'awarded' ${tfCond}), 0)::int AS pts,
                DENSE_RANK() OVER (ORDER BY COALESCE(SUM(l.points_delta) FILTER (WHERE l.status = 'awarded' ${tfCond}), 0) DESC, u2.id ASC)::int AS rank
         FROM users u2
         LEFT JOIN contribution_points_ledger l ON l.user_id = u2.id
         WHERE u2.role = 'citizen' AND u2.is_active = TRUE
         GROUP BY u2.id
       )
       SELECT pts, rank FROM ranked WHERE id = $1`,
      [id]
    );
    return r.rows[0] && Number(r.rows[0].pts) > 0 ? Number(r.rows[0].rank) : null;
  };

  const [rankAll, rankMonthly, rankYearly] = await Promise.all([
    computeRank(null),
    computeRank('30 days'),
    computeRank('365 days'),
  ]);

  const systemSnapshot = await buildSystemTrustSnapshot(id);

  // Build unified chronological timeline
  const timeline = [];
  timeline.push({
    event_type: 'account_created',
    title: 'Account Registered',
    description: `Registered as ${user.role}`,
    timestamp: user.created_at,
  });
  for (const c of complaints) {
    timeline.push({
      event_type: 'complaint_submitted',
      title: `Complaint ${c.complaint_reference || `#${c.id}`}: ${c.title}`,
      description: `${c.category_name || 'Civic'} • Status: ${c.status}${c.locality ? ` • ${c.locality}` : ''}`,
      timestamp: c.submitted_at,
      ref_id: c.id,
    });
    if (c.resolved_at) {
      timeline.push({
        event_type: 'complaint_resolved',
        title: `Resolved: ${c.complaint_reference || `#${c.id}`}`,
        description: c.admin_remarks || 'Complaint marked resolved by department.',
        timestamp: c.resolved_at,
        ref_id: c.id,
      });
    }
  }
  for (const cv of verificationsRes.rows) {
    timeline.push({
      event_type: 'community_verification',
      title: `Community Verification (${cv.vote_type})`,
      description: `${cv.complaint_reference || `#${cv.issue_id}`} — ${cv.issue_title}`,
      timestamp: cv.created_at,
      ref_id: cv.issue_id,
    });
  }
  for (const h of trustHistoryRes.rows) {
    timeline.push({
      event_type: 'manual_trust_event',
      title: `Trust Update: ${h.previous_status} → ${h.new_status}`,
      description: h.reason,
      timestamp: h.created_at,
      actor_name: h.actor_name || null,
    });
  }
  for (const ev of recEventsRes.rows) {
    timeline.push({
      event_type: 'recognition_event',
      title: `Recognition Status → ${ev.new_status}`,
      description: ev.reason || 'Recognition lifecycle update',
      timestamp: ev.created_at,
      actor_name: ev.actor_name || null,
    });
  }
  timeline.sort((a, b) => new Date(b.timestamp).getTime() - new Date(a.timestamp).getTime());

  const pts = pointsRes.rows[0] || { total_points: 0, monthly_points: 0, yearly_points: 0 };

  return {
    user: {
      id: user.id,
      name: user.name,
      email: user.email,
      phone: user.phone || null,
      profile_photo_path: user.profile_photo_path || null,
      locality: derivedLocality,
      role: user.role,
      department_id: user.department_id || null,
      department_name: user.department_name || null,
      is_active: Boolean(user.is_active),
      is_demo: Boolean(user.is_demo),
      created_at: user.created_at,
      updated_at: user.updated_at,
    },
    manual_trust: {
      manual_trust_status: user.manual_trust_status || 'unverified',
      is_manually_trusted: user.manual_trust_status === 'trusted',
      manual_trust_reason: user.manual_trust_reason || null,
      manual_trust_updated_by: user.manual_trust_updated_by || null,
      manual_trust_updated_by_name: user.manual_trust_updated_by_name || null,
      manual_trust_updated_at: user.manual_trust_updated_at || null,
      note: 'Manual Trust Status can only be granted, held for review, or revoked by a Super Admin.',
    },
    metrics: {
      complaints_submitted: complaints.length,
      verified_complaints: verifiedCount,
      resolved_complaints: resolvedCount,
      rejected_complaints: rejectedCount,
      community_verifications: verificationsRes.rows.length,
      civic_points: Number(pts.total_points || 0),
      monthly_points: Number(pts.monthly_points || 0),
      yearly_points: Number(pts.yearly_points || 0),
      achievements_count: achievementsRes.rows.length,
      awards_count: recognitionsRes.rows.filter((r) => ['Approved', 'Awarded'].includes(r.recognition_status)).length,
      leaderboard_ranks: {
        all_time: rankAll,
        monthly: rankMonthly,
        yearly: rankYearly,
      },
    },
    locality_stats: Array.from(localityMap.values()),
    system_trust_assessment: {
      ...systemSnapshot,
      recent_complaint_assessments: trustAssessmentsRes.rows,
      fraud_flags: fraudFlagsRes.rows,
    },
    trust_history: trustHistoryRes.rows,
    achievements: achievementsRes.rows,
    community_verifications: verificationsRes.rows,
    recognitions: recognitionsRes.rows,
    eligibility,
    complaints,
    timeline: timeline.slice(0, 120),
  };
};

const updateManualTrustStatus = async (actor, targetUserId, { action, reason, private_admin_notes = null, ipAddress = null } = {}) => {
  assertSuperAdminActor(actor);

  const targetId = Number(targetUserId);
  if (!Number.isInteger(targetId) || targetId <= 0) {
    throw new AppError('Valid target user ID is required.', 400, 'INVALID_USER_ID');
  }
  if (Number(actor.id) === targetId) {
    throw new AppError('Super Admins cannot verify or approve their own account trust status.', 403, 'SELF_APPROVAL_FORBIDDEN');
  }

  const rule = TRUST_ACTIONS[String(action || '').trim()];
  if (!rule) {
    throw new AppError(
      `Invalid trust action. Expected one of: ${Object.keys(TRUST_ACTIONS).join(', ')}.`,
      400,
      'INVALID_TRUST_ACTION'
    );
  }

  const cleanReason = String(reason || '').trim();
  if (cleanReason.length < 3) {
    throw new AppError('A clear reason (at least 3 characters) is required for manual trust decisions.', 400, 'REASON_REQUIRED');
  }
  const cleanPrivateNotes = private_admin_notes ? String(private_admin_notes).trim() : null;

  const client = await pool.connect();
  try {
    await client.query('BEGIN');

    const userRes = await client.query(
      `SELECT id, name, email, role, manual_trust_status, is_active
       FROM users WHERE id = $1 FOR UPDATE`,
      [targetId]
    );
    const targetUser = userRes.rows[0];
    if (!targetUser) {
      throw new AppError('Target user not found.', 404, 'USER_NOT_FOUND');
    }

    const previousStatus = targetUser.manual_trust_status || 'unverified';
    const systemSnapshot = await buildSystemTrustSnapshot(targetId, client);

    await client.query(
      `UPDATE users
       SET manual_trust_status = $1,
           manual_trust_reason = $2,
           manual_trust_updated_by = $3,
           manual_trust_updated_at = NOW()
       WHERE id = $4`,
      [rule.newStatus, cleanReason, Number(actor.id), targetId]
    );

    const histRes = await client.query(
      `INSERT INTO citizen_trust_history
         (user_id, action, previous_status, new_status, reason, private_admin_notes, actor_id, actor_role, system_trust_snapshot)
       VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9::jsonb)
       RETURNING id, user_id, action, previous_status, new_status, reason, actor_id, actor_role, created_at`,
      [
        targetId,
        rule.historyAction,
        previousStatus,
        rule.newStatus,
        cleanReason,
        cleanPrivateNotes,
        Number(actor.id),
        actor.role || ROLES.SUPER_ADMIN,
        JSON.stringify(systemSnapshot),
      ]
    );

    await recordAuditLog(
      {
        actorUserId: Number(actor.id),
        actorRole: actor.role || ROLES.SUPER_ADMIN,
        action: `citizen_trust_${rule.historyAction}`,
        targetType: 'user',
        targetId,
        summary: `Super Admin set trust status of ${targetUser.name} (${targetUser.email}) from '${previousStatus}' to '${rule.newStatus}'.`,
        metadata: {
          previous_status: previousStatus,
          new_status: rule.newStatus,
          reason: cleanReason,
          system_trust_snapshot: systemSnapshot,
        },
        ipAddress,
      },
      client
    );

    const notifTitle =
      rule.newStatus === 'trusted'
        ? 'Verified Trusted Citizen Status Granted'
        : rule.newStatus === 'revoked'
        ? 'Trusted Citizen Status Revoked'
        : rule.newStatus === 'under_review'
        ? 'Account Marked for Trust Review'
        : 'Trust Review Cleared';

    // private_admin_notes are intentionally excluded from citizen-facing notifications.
    const notifMessage =
      rule.newStatus === 'trusted'
        ? `Your CivicFix profile has been verified as a Trusted Citizen. Reason: ${cleanReason}`
        : `Your CivicFix trust verification status changed to "${rule.newStatus}". Reason: ${cleanReason}. You may submit a trust review appeal from Community Hub if needed.`;

    await createNotification(
      {
        userId: targetId,
        title: notifTitle,
        message: notifMessage,
      },
      client
    );

    await client.query('COMMIT');

    return {
      user_id: targetId,
      previous_status: previousStatus,
      manual_trust_status: rule.newStatus,
      is_manually_trusted: rule.newStatus === 'trusted',
      reason: cleanReason,
      history_entry: histRes.rows[0],
      system_trust_snapshot: systemSnapshot,
    };
  } catch (err) {
    await client.query('ROLLBACK').catch(() => {});
    throw err;
  } finally {
    client.release();
  }
};

const submitCitizenTrustAppeal = async (citizenUser, { reason } = {}) => {
  const userId = Number(citizenUser?.id);
  if (!Number.isInteger(userId) || userId <= 0) {
    throw new AppError('Authentication required.', 401, 'UNAUTHORIZED');
  }
  const cleanReason = String(reason || '').trim();
  if (cleanReason.length < 5) {
    throw new AppError('Appeal explanation must be at least 5 characters.', 400, 'APPEAL_REASON_REQUIRED');
  }

  const client = await pool.connect();
  try {
    await client.query('BEGIN');
    const uRes = await client.query(
      `SELECT id, name, email, role, manual_trust_status FROM users WHERE id = $1 FOR UPDATE`,
      [userId]
    );
    const user = uRes.rows[0];
    if (!user) throw new AppError('User not found.', 404, 'USER_NOT_FOUND');

    const prevStatus = user.manual_trust_status || 'unverified';
    const nextStatus = prevStatus === 'trusted' ? 'trusted' : 'under_review';
    const systemSnapshot = await buildSystemTrustSnapshot(userId, client);

    if (nextStatus !== prevStatus) {
      await client.query(
        `UPDATE users SET manual_trust_status = $1, manual_trust_updated_at = NOW() WHERE id = $2`,
        [nextStatus, userId]
      );
    }

    const hist = await client.query(
      `INSERT INTO citizen_trust_history
         (user_id, action, previous_status, new_status, reason, actor_id, actor_role, system_trust_snapshot)
       VALUES ($1, 'citizen_appeal', $2, $3, $4, $5, $6, $7::jsonb)
       RETURNING id, action, previous_status, new_status, reason, created_at`,
      [userId, prevStatus, nextStatus, cleanReason, userId, user.role, JSON.stringify(systemSnapshot)]
    );

    await notifySuperAdmins(
      {
        title: `Citizen Trust Appeal from ${user.name}`,
        message: `${user.name} (${user.email}) submitted a trust verification appeal: ${cleanReason}`,
      },
      client
    );

    await client.query('COMMIT');
    return {
      user_id: userId,
      manual_trust_status: nextStatus,
      appeal: hist.rows[0],
    };
  } catch (err) {
    await client.query('ROLLBACK').catch(() => {});
    throw err;
  } finally {
    client.release();
  }
};

const getCitizenOwnTrustAndRecognitions = async (userId) => {
  const id = Number(userId);
  const [userRes, historyRes, recognitionsRes] = await Promise.all([
    query(
      `SELECT id, name, email, locality, manual_trust_status, manual_trust_reason, manual_trust_updated_at
       FROM users WHERE id = $1`,
      [id]
    ),
    query(
      `SELECT id, action, previous_status, new_status, reason, created_at
       FROM citizen_trust_history
       WHERE user_id = $1
       ORDER BY created_at DESC
       LIMIT 25`,
      [id]
    ),
    query(
      `SELECT cr.id, cr.citizen_id, cr.category_id, rc.code AS category_code, rc.title AS category_title,
              cr.award_title, cr.issuing_authority, cr.is_official_government_award, cr.award_year,
              cr.award_date, cr.reason, cr.recognition_status, cr.certificate_number,
              cr.approval_timestamp, cr.awarded_at, cr.created_at
       FROM citizen_recognitions cr
       JOIN recognition_categories rc ON rc.id = cr.category_id
       WHERE cr.citizen_id = $1
         AND cr.recognition_status IN ('Nominated', 'Under Review', 'Approved', 'Awarded')
       ORDER BY cr.created_at DESC`,
      [id]
    ),
  ]);

  const user = userRes.rows[0];
  if (!user) throw new AppError('User not found.', 404, 'USER_NOT_FOUND');

  return {
    user_id: user.id,
    manual_trust_status: user.manual_trust_status || 'unverified',
    is_manually_trusted: user.manual_trust_status === 'trusted',
    manual_trust_reason: user.manual_trust_reason || null,
    manual_trust_updated_at: user.manual_trust_updated_at || null,
    // Deliberately excludes private_admin_notes and internal fraud internals
    trust_history: historyRes.rows,
    recognitions: recognitionsRes.rows,
  };
};

// ============================================================================
// Recognition Categories, Candidate Evaluation, Nominations & PDF Certificates
// ============================================================================

const listRecognitionCategories = async ({ activeOnly = false } = {}) => {
  const where = activeOnly ? 'WHERE is_active = TRUE' : '';
  const { rows } = await query(
    `SELECT rc.*,
            (SELECT COUNT(*)::int FROM citizen_recognitions cr WHERE cr.category_id = rc.id AND cr.recognition_status IN ('Approved', 'Awarded')) AS awarded_count
     FROM recognition_categories rc
     ${where}
     ORDER BY rc.id ASC`
  );
  return rows;
};

const createRecognitionCategory = async (actor, payload = {}, ipAddress = null) => {
  assertSuperAdminActor(actor);
  const title = String(payload.title || '').trim();
  const description = String(payload.description || '').trim();
  if (title.length < 3 || description.length < 5) {
    throw new AppError('Category title and description are required.', 400, 'INVALID_CATEGORY');
  }
  const code = String(payload.code || title)
    .trim()
    .toUpperCase()
    .replace(/[^A-Z0-9]+/g, '_')
    .replace(/^_|_$/g, '')
    .slice(0, 64);
  if (!code) throw new AppError('Valid category code is required.', 400, 'INVALID_CATEGORY_CODE');

  const issuingAuthorityDefault =
    String(payload.issuing_authority_default || 'CivicFix Municipal Recognition Board').trim();
  const isGovernmentAuthorized = Boolean(payload.is_government_authorized);
  const minVerified = Math.max(0, Number(payload.min_verified_complaints ?? 1));
  const minResolved = Math.max(0, Number(payload.min_resolved_complaints ?? 0));

  try {
    const { rows } = await query(
      `INSERT INTO recognition_categories
         (code, title, description, issuing_authority_default, is_government_authorized, min_verified_complaints, min_resolved_complaints, created_by)
       VALUES ($1, $2, $3, $4, $5, $6, $7, $8)
       RETURNING *`,
      [code, title, description, issuingAuthorityDefault, isGovernmentAuthorized, minVerified, minResolved, Number(actor.id)]
    );

    await recordAuditLog({
      actorUserId: Number(actor.id),
      actorRole: actor.role || ROLES.SUPER_ADMIN,
      action: 'recognition_category_created',
      targetType: 'recognition_category',
      targetId: rows[0].id,
      summary: `Created recognition category "${title}" (${code}).`,
      metadata: { code, is_government_authorized: isGovernmentAuthorized },
      ipAddress,
    });

    return rows[0];
  } catch (err) {
    if (err?.code === '23505') {
      throw new AppError(`Recognition category with code "${code}" already exists.`, 409, 'CATEGORY_EXISTS');
    }
    throw err;
  }
};

const updateRecognitionCategory = async (actor, categoryId, payload = {}, ipAddress = null) => {
  assertSuperAdminActor(actor);
  const id = Number(categoryId);
  if (!Number.isInteger(id) || id <= 0) throw new AppError('Valid category ID is required.', 400, 'INVALID_CATEGORY_ID');

  const existing = await query(`SELECT * FROM recognition_categories WHERE id = $1`, [id]);
  if (!existing.rows[0]) throw new AppError('Recognition category not found.', 404, 'CATEGORY_NOT_FOUND');

  const fields = [];
  const params = [];
  const allowed = {
    title: 'title',
    description: 'description',
    issuing_authority_default: 'issuing_authority_default',
    is_government_authorized: 'is_government_authorized',
    is_active: 'is_active',
    min_verified_complaints: 'min_verified_complaints',
    min_resolved_complaints: 'min_resolved_complaints',
  };
  for (const [key, col] of Object.entries(allowed)) {
    if (payload[key] !== undefined) {
      params.push(payload[key]);
      fields.push(`${col} = $${params.length}`);
    }
  }
  if (fields.length === 0) return existing.rows[0];

  params.push(id);
  const { rows } = await query(
    `UPDATE recognition_categories SET ${fields.join(', ')} WHERE id = $${params.length} RETURNING *`,
    params
  );

  await recordAuditLog({
    actorUserId: Number(actor.id),
    actorRole: actor.role || ROLES.SUPER_ADMIN,
    action: 'recognition_category_updated',
    targetType: 'recognition_category',
    targetId: id,
    summary: `Updated recognition category "${rows[0].title}".`,
    metadata: payload,
    ipAddress,
  });

  return rows[0];
};

const compareRecognitionCandidates = async ({ timeframe = 'all', locality = null, categoryId = null, limit = 20 } = {}) => {
  const safeLimit = Math.max(1, Math.min(50, Number(limit) || 20));
  const issueTimeCond = getTimeframeClause(timeframe, 'i.submitted_at');
  const cvTimeCond = getTimeframeClause(timeframe, 'cv.created_at');
  const ptsTimeCond = getTimeframeClause(timeframe, 'l.created_at');

  const catRes = categoryId
    ? await query(`SELECT * FROM recognition_categories WHERE id = $1`, [Number(categoryId)])
    : await query(`SELECT * FROM recognition_categories WHERE is_active = TRUE ORDER BY id ASC`);

  const targetCategory = categoryId ? catRes.rows[0] : null;
  if (categoryId && !targetCategory) {
    throw new AppError('Recognition category not found.', 404, 'CATEGORY_NOT_FOUND');
  }

  const params = [];
  let localityFilterSql = '1=1';
  if (locality && String(locality).trim().length > 0) {
    params.push(`%${String(locality).trim()}%`);
    localityFilterSql = `(u.locality ILIKE $${params.length} OR latest_loc.latest_issue_locality ILIKE $${params.length})`;
  }
  params.push(safeLimit);

  const { rows } = await query(
    `WITH issue_agg AS (
       SELECT
         i.user_id,
         COUNT(*) FILTER (WHERE i.status IN ('Verified', 'Assigned', 'In Progress', 'Resolved', 'Closed') ${issueTimeCond ? `AND ${issueTimeCond}` : ''})::int AS verified_complaints,
         COUNT(*) FILTER (WHERE i.status IN ('Resolved', 'Closed') ${issueTimeCond ? `AND ${issueTimeCond}` : ''})::int AS resolved_complaints,
         COUNT(*) FILTER (WHERE ${issueTimeCond || 'TRUE'})::int AS submitted_complaints
       FROM issues i
       GROUP BY i.user_id
     ),
     latest_loc AS (
       SELECT DISTINCT ON (user_id) user_id, locality AS latest_issue_locality
       FROM issues
       WHERE locality IS NOT NULL AND TRIM(locality) <> ''
       ORDER BY user_id, submitted_at DESC
     ),
     cv_agg AS (
       SELECT cv.user_id, COUNT(*)::int AS community_verifications
       FROM community_verifications cv
       WHERE ${cvTimeCond || 'TRUE'}
       GROUP BY cv.user_id
     ),
     pts_agg AS (
       SELECT l.user_id, COALESCE(SUM(l.points_delta) FILTER (WHERE l.status = 'awarded'), 0)::int AS civic_points
       FROM contribution_points_ledger l
       WHERE ${ptsTimeCond || 'TRUE'}
       GROUP BY l.user_id
     ),
     fraud_agg AS (
       SELECT flagged_user_id AS user_id,
              COUNT(*) FILTER (WHERE status IN ('open', 'under_review', 'appealed', 'escalated'))::int AS open_fraud_flags
       FROM fraud_flags
       WHERE flagged_user_id IS NOT NULL
       GROUP BY flagged_user_id
     ),
     trust_agg AS (
       SELECT i.user_id, ROUND(COALESCE(AVG(ta.trust_score), 0), 1)::float AS system_trust_score_avg
       FROM issues i
       JOIN complaint_trust_assessments ta ON ta.issue_id = i.id
       GROUP BY i.user_id
     )
     SELECT
       u.id, u.name, u.email, u.manual_trust_status,
       COALESCE(NULLIF(TRIM(u.locality), ''), latest_loc.latest_issue_locality) AS locality,
       COALESCE(ia.submitted_complaints, 0) AS submitted_complaints,
       COALESCE(ia.verified_complaints, 0) AS verified_complaints,
       COALESCE(ia.resolved_complaints, 0) AS resolved_complaints,
       COALESCE(ca.community_verifications, 0) AS community_verifications,
       COALESCE(pa.civic_points, 0) AS civic_points,
       COALESCE(fa.open_fraud_flags, 0) AS open_fraud_flags,
       COALESCE(ta.system_trust_score_avg, 0) AS system_trust_score_avg
     FROM users u
     LEFT JOIN issue_agg ia ON ia.user_id = u.id
     LEFT JOIN latest_loc ON latest_loc.user_id = u.id
     LEFT JOIN cv_agg ca ON ca.user_id = u.id
     LEFT JOIN pts_agg pa ON pa.user_id = u.id
     LEFT JOIN fraud_agg fa ON fa.user_id = u.id
     LEFT JOIN trust_agg ta ON ta.user_id = u.id
     WHERE u.role = 'citizen' AND u.is_active = TRUE
       AND (${localityFilterSql})
     ORDER BY (
       COALESCE(ia.verified_complaints, 0) * 15 +
       COALESCE(ia.resolved_complaints, 0) * 20 +
       COALESCE(ca.community_verifications, 0) * 5 +
       LEAST(100, ROUND(COALESCE(pa.civic_points, 0) / 10.0)) -
       COALESCE(fa.open_fraud_flags, 0) * 25
     ) DESC, COALESCE(ia.verified_complaints, 0) DESC, u.id ASC
     LIMIT $${params.length}`,
    params
  );

  // Fetch existing recognitions this year so duplicate status is visible upfront
  const currentYear = new Date().getFullYear();
  const activeRecRes = await query(
    `SELECT citizen_id, category_id, recognition_status
     FROM citizen_recognitions
     WHERE award_year = $1 AND recognition_status IN ('Nominated', 'Under Review', 'Approved', 'Awarded')`,
    [currentYear]
  );
  const existingPairs = new Map();
  for (const ar of activeRecRes.rows) {
    if (!existingPairs.has(Number(ar.citizen_id))) existingPairs.set(Number(ar.citizen_id), new Map());
    existingPairs.get(Number(ar.citizen_id)).set(Number(ar.category_id), ar.recognition_status);
  }

  const categoriesToCheck = targetCategory ? [targetCategory] : catRes.rows;
  const candidates = rows.map((r, idx) => {
    const userPairs = existingPairs.get(Number(r.id)) || new Map();
    const evalRes = computeEligibilityMetrics({
      verifiedCount: Number(r.verified_complaints || 0),
      resolvedCount: Number(r.resolved_complaints || 0),
      communityVerificationsCount: Number(r.community_verifications || 0),
      civicPoints: Number(r.civic_points || 0),
      openFraudFlagsCount: Number(r.open_fraud_flags || 0),
      manualTrustStatus: r.manual_trust_status,
      categories: categoriesToCheck,
      existingYearCategories: new Set(userPairs.keys()),
    });

    const alreadyStatus = targetCategory ? userPairs.get(Number(targetCategory.id)) || null : null;

    return {
      rank: idx + 1,
      citizen_id: r.id,
      name: r.name,
      email: r.email,
      locality: r.locality || null,
      manual_trust_status: r.manual_trust_status || 'unverified',
      is_manually_trusted: r.manual_trust_status === 'trusted',
      submitted_complaints: Number(r.submitted_complaints || 0),
      verified_complaints: Number(r.verified_complaints || 0),
      resolved_complaints: Number(r.resolved_complaints || 0),
      community_verifications: Number(r.community_verifications || 0),
      civic_points: Number(r.civic_points || 0),
      open_fraud_flags: Number(r.open_fraud_flags || 0),
      system_trust_score_avg: Number(r.system_trust_score_avg || 0),
      eligibility_score: evalRes.eligibility_score,
      is_eligible: evalRes.is_eligible_overall && !alreadyStatus,
      already_recognized_status_this_year: alreadyStatus,
      blocking_reasons: alreadyStatus
        ? [`Already ${alreadyStatus} in this category for ${currentYear}`, ...evalRes.blocking_reasons]
        : evalRes.blocking_reasons,
      eligible_categories: evalRes.eligible_categories,
    };
  });

  return {
    timeframe,
    locality: locality || null,
    category: targetCategory || null,
    award_year: currentYear,
    candidates,
  };
};

const listRecognitions = async ({ status = null, categoryId = null, citizenId = null, year = null, page = 1, limit = 25 } = {}) => {
  const safePage = Math.max(1, Number(page) || 1);
  const safeLimit = Math.max(1, Math.min(100, Number(limit) || 25));
  const offset = (safePage - 1) * safeLimit;
  const conds = ['1=1'];
  const params = [];

  if (status && RECOGNITION_STATUSES.includes(status)) {
    params.push(status);
    conds.push(`cr.recognition_status = $${params.length}`);
  }
  if (categoryId) {
    params.push(Number(categoryId));
    conds.push(`cr.category_id = $${params.length}`);
  }
  if (citizenId) {
    params.push(Number(citizenId));
    conds.push(`cr.citizen_id = $${params.length}`);
  }
  if (year) {
    params.push(Number(year));
    conds.push(`cr.award_year = $${params.length}`);
  }

  const where = conds.join(' AND ');
  const countRes = await query(`SELECT COUNT(*)::int AS total FROM citizen_recognitions cr WHERE ${where}`, params);
  const total = Number(countRes.rows[0]?.total || 0);

  const listParams = [...params, safeLimit, offset];
  const { rows } = await query(
    `SELECT cr.*,
            u.name AS citizen_name, u.email AS citizen_email, u.manual_trust_status,
            rc.code AS category_code, rc.title AS category_title,
            nom.name AS nominated_by_name, app.name AS approved_by_name, awd.name AS awarded_by_name
     FROM citizen_recognitions cr
     JOIN users u ON u.id = cr.citizen_id
     JOIN recognition_categories rc ON rc.id = cr.category_id
     LEFT JOIN users nom ON nom.id = cr.nominated_by
     LEFT JOIN users app ON app.id = cr.approved_by
     LEFT JOIN users awd ON awd.id = cr.awarded_by
     WHERE ${where}
     ORDER BY cr.created_at DESC, cr.id DESC
     LIMIT $${listParams.length - 1} OFFSET $${listParams.length}`,
    listParams
  );

  return {
    recognitions: rows,
    pagination: {
      page: safePage,
      limit: safeLimit,
      total,
      total_pages: Math.max(1, Math.ceil(total / safeLimit)),
    },
  };
};

const nominateCitizen = async (
  actor,
  {
    citizen_id,
    category_id,
    award_title = null,
    issuing_authority = null,
    award_year = new Date().getFullYear(),
    reason,
    private_admin_notes = null,
    ipAddress = null,
  } = {}
) => {
  assertSuperAdminActor(actor);

  const citizenId = Number(citizen_id);
  const categoryId = Number(category_id);
  const yearNum = Number(award_year) || new Date().getFullYear();

  if (!Number.isInteger(citizenId) || citizenId <= 0 || !Number.isInteger(categoryId) || categoryId <= 0) {
    throw new AppError('Valid citizen_id and category_id are required.', 400, 'INVALID_NOMINATION_PARAMS');
  }
  if (Number(actor.id) === citizenId) {
    throw new AppError('Super Admins cannot nominate or award themselves.', 403, 'SELF_NOMINATION_FORBIDDEN');
  }

  const cleanReason = String(reason || '').trim();
  if (cleanReason.length < 5) {
    throw new AppError('Nomination reason must be at least 5 characters.', 400, 'REASON_REQUIRED');
  }

  const client = await pool.connect();
  try {
    await client.query('BEGIN');

    const citRes = await client.query(`SELECT id, name, email, role, is_active FROM users WHERE id = $1`, [citizenId]);
    const catRes = await client.query(`SELECT * FROM recognition_categories WHERE id = $1`, [categoryId]);
    const eligibility = await evaluateCitizenEligibility(citizenId, client);

    const citizen = citRes.rows[0];
    if (!citizen) throw new AppError('Citizen not found.', 404, 'CITIZEN_NOT_FOUND');
    if (citizen.role !== ROLES.CITIZEN) {
      throw new AppError('Only citizen accounts can be nominated for citizen recognition awards.', 400, 'INVALID_RECIPIENT_ROLE');
    }

    const category = catRes.rows[0];
    if (!category || !category.is_active) {
      throw new AppError('Selected recognition category does not exist or is inactive.', 404, 'CATEGORY_NOT_FOUND');
    }

    const title = String(award_title || category.title).trim();
    const authority = String(issuing_authority || category.issuing_authority_default).trim();
    const isOfficialGov = Boolean(category.is_government_authorized);

    const insRes = await client.query(
      `INSERT INTO citizen_recognitions
         (citizen_id, category_id, award_title, issuing_authority, is_official_government_award,
          award_year, reason, private_admin_notes, supporting_evidence, eligibility_score,
          recognition_status, nominated_by)
       VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9::jsonb, $10, 'Nominated', $11)
       RETURNING *`,
      [
        citizenId,
        categoryId,
        title,
        authority,
        isOfficialGov,
        yearNum,
        cleanReason,
        private_admin_notes ? String(private_admin_notes).trim() : null,
        JSON.stringify({ eligibility }),
        eligibility.eligibility_score,
        Number(actor.id),
      ]
    );
    const rec = insRes.rows[0];

    await client.query(
      `INSERT INTO citizen_recognition_events
         (recognition_id, citizen_id, previous_status, new_status, reason, private_admin_notes, actor_id, actor_role, metadata)
       VALUES ($1, $2, NULL, 'Nominated', $3, $4, $5, $6, $7::jsonb)`,
      [
        rec.id,
        citizenId,
        cleanReason,
        private_admin_notes ? String(private_admin_notes).trim() : null,
        Number(actor.id),
        actor.role || ROLES.SUPER_ADMIN,
        JSON.stringify({ category_code: category.code, award_year: yearNum }),
      ]
    );

    await recordAuditLog(
      {
        actorUserId: Number(actor.id),
        actorRole: actor.role || ROLES.SUPER_ADMIN,
        action: 'citizen_recognition_nominated',
        targetType: 'citizen_recognition',
        targetId: rec.id,
        summary: `Nominated ${citizen.name} for "${title}" (${yearNum}).`,
        metadata: { citizen_id: citizenId, category_id: categoryId, award_year: yearNum },
        ipAddress,
      },
      client
    );

    await client.query('COMMIT');
    return { ...rec, citizen_name: citizen.name, category_title: category.title, category_code: category.code };
  } catch (err) {
    await client.query('ROLLBACK').catch(() => {});
    if (err?.code === '23505') {
      throw new AppError(
        `Duplicate nomination blocked: citizen already has an active or awarded recognition in this category for ${yearNum}.`,
        409,
        'DUPLICATE_RECOGNITION'
      );
    }
    throw err;
  } finally {
    client.release();
  }
};

const decideOrAwardRecognition = async (
  actor,
  recognitionId,
  { status, reason = null, private_admin_notes = null, award_date = null, issuing_authority = null, ipAddress = null } = {}
) => {
  assertSuperAdminActor(actor);

  const id = Number(recognitionId);
  if (!Number.isInteger(id) || id <= 0) throw new AppError('Valid recognition ID is required.', 400, 'INVALID_RECOGNITION_ID');
  if (!RECOGNITION_STATUSES.includes(status)) {
    throw new AppError(`Invalid recognition status: ${status}`, 400, 'INVALID_RECOGNITION_STATUS');
  }

  const client = await pool.connect();
  try {
    await client.query('BEGIN');

    const existingRes = await client.query(
      `SELECT cr.*, u.name AS citizen_name, u.email AS citizen_email, rc.title AS category_title
       FROM citizen_recognitions cr
       JOIN users u ON u.id = cr.citizen_id
       JOIN recognition_categories rc ON rc.id = cr.category_id
       WHERE cr.id = $1 FOR UPDATE`,
      [id]
    );
    const existing = existingRes.rows[0];
    if (!existing) throw new AppError('Recognition record not found.', 404, 'RECOGNITION_NOT_FOUND');

    if (Number(actor.id) === Number(existing.citizen_id)) {
      throw new AppError('Super Admins cannot approve or award their own recognition.', 403, 'SELF_APPROVAL_FORBIDDEN');
    }

    const allowedNext = RECOGNITION_TRANSITIONS[existing.recognition_status] || [];
    if (!allowedNext.includes(status)) {
      throw new AppError(
        `Cannot transition recognition from "${existing.recognition_status}" to "${status}".`,
        400,
        'INVALID_STATE_TRANSITION'
      );
    }

    const cleanReason = String(reason || existing.reason || '').trim();
    if (!cleanReason) {
      throw new AppError('Decision reason is required.', 400, 'REASON_REQUIRED');
    }

    const needsCertificate = status === 'Approved' || status === 'Awarded';
    const certificateNumber =
      existing.certificate_number ||
      (needsCertificate ? `CFX-REC-${existing.award_year}-${String(existing.id).padStart(5, '0')}` : null);

    const parsedAwardDate =
      award_date || (status === 'Awarded' ? existing.award_date || new Date().toISOString().slice(0, 10) : existing.award_date);
    const finalAuthority = issuing_authority ? String(issuing_authority).trim() : existing.issuing_authority;

    const updatedRes = await client.query(
      `UPDATE citizen_recognitions
       SET recognition_status = $1::varchar(32),
           reason = $2,
           private_admin_notes = COALESCE($3, private_admin_notes),
           issuing_authority = $4,
           award_date = $5::date,
           certificate_number = $6,
           reviewed_by = CASE WHEN $1::varchar(32) IN ('Under Review', 'Approved', 'Rejected', 'Awarded') AND reviewed_by IS NULL THEN $7::int ELSE reviewed_by END,
           reviewed_at = CASE WHEN $1::varchar(32) IN ('Under Review', 'Approved', 'Rejected', 'Awarded') AND reviewed_at IS NULL THEN NOW() ELSE reviewed_at END,
           approved_by = CASE WHEN $1::varchar(32) IN ('Approved', 'Awarded') AND approved_by IS NULL THEN $7::int ELSE approved_by END,
           approval_timestamp = CASE WHEN $1::varchar(32) IN ('Approved', 'Awarded') AND approval_timestamp IS NULL THEN NOW() ELSE approval_timestamp END,
           awarded_by = CASE WHEN $1::varchar(32) = 'Awarded' THEN $7::int ELSE awarded_by END,
           awarded_at = CASE WHEN $1::varchar(32) = 'Awarded' THEN NOW() ELSE awarded_at END
       WHERE id = $8
       RETURNING *`,
      [
        status,
        cleanReason,
        private_admin_notes ? String(private_admin_notes).trim() : null,
        finalAuthority,
        parsedAwardDate,
        certificateNumber,
        Number(actor.id),
        id,
      ]
    );

    const updated = updatedRes.rows[0];

    await client.query(
      `INSERT INTO citizen_recognition_events
         (recognition_id, citizen_id, previous_status, new_status, reason, private_admin_notes, actor_id, actor_role, metadata)
       VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9::jsonb)`,
      [
        id,
        existing.citizen_id,
        existing.recognition_status,
        status,
        cleanReason,
        private_admin_notes ? String(private_admin_notes).trim() : null,
        Number(actor.id),
        actor.role || ROLES.SUPER_ADMIN,
        JSON.stringify({ certificate_number: certificateNumber }),
      ]
    );

    await recordAuditLog(
      {
        actorUserId: Number(actor.id),
        actorRole: actor.role || ROLES.SUPER_ADMIN,
        action: `citizen_recognition_${status.toLowerCase().replace(/\s+/g, '_')}`,
        targetType: 'citizen_recognition',
        targetId: id,
        summary: `Super Admin updated recognition "${existing.award_title}" for ${existing.citizen_name} (${existing.recognition_status} -> ${status}).`,
        metadata: {
          citizen_id: existing.citizen_id,
          previous_status: existing.recognition_status,
          new_status: status,
          certificate_number: certificateNumber,
        },
        ipAddress,
      },
      client
    );

    if (status === 'Approved' || status === 'Awarded') {
      await createNotification(
        {
          userId: existing.citizen_id,
          title: status === 'Awarded' ? `Recognition Awarded: ${existing.award_title}` : `Recognition Approved: ${existing.award_title}`,
          message: `Congratulations! Your CivicFix recognition "${existing.award_title}" (${existing.award_year}) has been ${status.toLowerCase()}. Certificate: ${certificateNumber}. You can view and download your certificate from Community Hub.`,
        },
        client
      );
    }

    await client.query('COMMIT');
    return updated;
  } catch (err) {
    await client.query('ROLLBACK').catch(() => {});
    throw err;
  } finally {
    client.release();
  }
};

const generateRecognitionCertificatePdf = async (recognitionId, requester) => {
  const id = Number(recognitionId);
  if (!Number.isInteger(id) || id <= 0) throw new AppError('Valid recognition ID is required.', 400, 'INVALID_RECOGNITION_ID');

  const { rows } = await query(
    `SELECT cr.*,
            u.name AS citizen_name, u.email AS citizen_email, u.locality AS citizen_locality,
            rc.code AS category_code, rc.title AS category_title, rc.description AS category_description,
            app.name AS approved_by_name, awd.name AS awarded_by_name,
            (SELECT COUNT(*)::int FROM issues WHERE user_id = u.id AND status IN ('Verified', 'Assigned', 'In Progress', 'Resolved', 'Closed')) AS verified_complaints,
            (SELECT COUNT(*)::int FROM issues WHERE user_id = u.id AND status IN ('Resolved', 'Closed')) AS resolved_complaints,
            (SELECT COUNT(*)::int FROM community_verifications WHERE user_id = u.id) AS community_verifications
     FROM citizen_recognitions cr
     JOIN users u ON u.id = cr.citizen_id
     JOIN recognition_categories rc ON rc.id = cr.category_id
     LEFT JOIN users app ON app.id = cr.approved_by
     LEFT JOIN users awd ON awd.id = cr.awarded_by
     WHERE cr.id = $1`,
    [id]
  );

  const rec = rows[0];
  if (!rec) throw new AppError('Recognition record not found.', 404, 'RECOGNITION_NOT_FOUND');

  const isSuper = isSuperAdmin(requester);
  const isOwner = requester && Number(requester.id) === Number(rec.citizen_id);
  if (!isSuper && !isOwner) {
    throw new AppError('Access denied for this recognition certificate.', 403, 'FORBIDDEN');
  }
  if (!['Approved', 'Awarded'].includes(rec.recognition_status)) {
    throw new AppError(
      'Certificates are only generated once a recognition is Approved or Awarded.',
      400,
      'CERTIFICATE_NOT_ISSUED'
    );
  }

  const certNumber = rec.certificate_number || `CFX-REC-${rec.award_year}-${String(rec.id).padStart(5, '0')}`;
  const issuedDate = rec.award_date
    ? new Date(rec.award_date).toISOString().slice(0, 10)
    : new Date(rec.approval_timestamp || rec.created_at).toISOString().slice(0, 10);

  return new Promise((resolve, reject) => {
    const doc = new PDFDocument({ size: 'A4', layout: 'landscape', margin: 48 });
    const chunks = [];
    doc.on('data', (c) => chunks.push(c));
    doc.on('end', () => {
      resolve({
        buffer: Buffer.concat(chunks),
        filename: `${certNumber}.pdf`,
        certificate_number: certNumber,
      });
    });
    doc.on('error', reject);

    const W = doc.page.width;
    const H = doc.page.height;

    // Decorative outer & inner border
    doc.lineWidth(4).strokeColor('#1E3A8A').rect(24, 24, W - 48, H - 48).stroke();
    doc.lineWidth(1.5).strokeColor('#D97706').rect(34, 34, W - 68, H - 68).stroke();

    // Header
    doc
      .font('Helvetica-Bold')
      .fontSize(13)
      .fillColor('#1E3A8A')
      .text('CIVICFIX MUNICIPAL CIVIC CONTRIBUTION PLATFORM', 48, 56, { align: 'center' });

    doc
      .font('Helvetica-Bold')
      .fontSize(28)
      .fillColor('#0F172A')
      .text('CERTIFICATE OF CIVIC RECOGNITION', 48, 84, { align: 'center' });

    doc
      .font('Helvetica')
      .fontSize(12)
      .fillColor('#475569')
      .text(`Award Category: ${rec.category_title}   |   Award Year: ${rec.award_year}`, 48, 124, { align: 'center' });

    doc
      .moveTo(140, 150)
      .lineTo(W - 140, 150)
      .lineWidth(1)
      .strokeColor('#CBD5E1')
      .stroke();

    // Recipient
    doc
      .font('Helvetica')
      .fontSize(13)
      .fillColor('#334155')
      .text('THIS RECOGNITION IS PROUDLY PRESENTED TO', 48, 172, { align: 'center' });

    doc
      .font('Helvetica-Bold')
      .fontSize(30)
      .fillColor('#1E3A8A')
      .text(rec.citizen_name, 48, 198, { align: 'center' });

    doc
      .font('Helvetica')
      .fontSize(11)
      .fillColor('#64748B')
      .text(
        `Citizen ID #${rec.citizen_id}${rec.citizen_locality ? `  •  Locality: ${rec.citizen_locality}` : ''}`,
        48,
        236,
        { align: 'center' }
      );

    // Award title & citation
    doc
      .font('Helvetica-Bold')
      .fontSize(17)
      .fillColor('#B45309')
      .text(rec.award_title, 48, 266, { align: 'center' });

    doc
      .font('Helvetica')
      .fontSize(12)
      .fillColor('#1E293B')
      .text(rec.reason, 90, 296, { width: W - 180, align: 'center', lineGap: 4 });

    // Verified contribution highlights box
    doc.roundedRect(90, 365, W - 180, 56, 8).fillAndStroke('#F8FAFC', '#E2E8F0');
    doc
      .font('Helvetica-Bold')
      .fontSize(10.5)
      .fillColor('#0F172A')
      .text(
        `Verified Impact Summary:   ${rec.verified_complaints || 0} Verified Reports   •   ${rec.resolved_complaints || 0} Resolved Civic Issues   •   ${rec.community_verifications || 0} Community Verifications`,
        96,
        388,
        { width: W - 192, align: 'center' }
      );

    // Signatures & metadata row
    doc
      .font('Helvetica')
      .fontSize(10)
      .fillColor('#334155')
      .text(`Issuing Authority: ${rec.issuing_authority}`, 60, 446)
      .text(`Certificate No: ${certNumber}`, 60, 464)
      .text(`Date Issued: ${issuedDate}   •   Status: ${rec.recognition_status}`, 60, 482);

    const approverLabel = rec.awarded_by_name || rec.approved_by_name || 'CivicFix Super Administrator';
    doc
      .font('Helvetica-Bold')
      .fontSize(11)
      .fillColor('#0F172A')
      .text(approverLabel, W - 290, 452, { width: 230, align: 'center' });
    doc.moveTo(W - 280, 472).lineTo(W - 70, 472).strokeColor('#475569').stroke();
    doc
      .font('Helvetica')
      .fontSize(9.5)
      .fillColor('#475569')
      .text('Authorized Super Admin Sign-off', W - 290, 478, { width: 230, align: 'center' });

    // Explicit statutory/platform distinction footer
    const disclaimer = rec.is_official_government_award
      ? 'Authorized Government / Municipal Recognition Record.'
      : 'Platform Distinction Notice: This certificate is issued by the CivicFix Municipal Recognition Board and represents verified platform civic recognition; it is not an independent statutory government medal unless countersigned by an authorized municipal authority.';

    doc
      .font('Helvetica-Oblique')
      .fontSize(8)
      .fillColor('#64748B')
      .text(disclaimer, 56, H - 62, { width: W - 112, align: 'center' });

    doc.end();
  });
};

module.exports = {
  TRUST_ACTIONS,
  RECOGNITION_STATUSES,
  listDirectoryUsers,
  getCitizenFullProfile,
  updateManualTrustStatus,
  submitCitizenTrustAppeal,
  getCitizenOwnTrustAndRecognitions,
  listRecognitionCategories,
  createRecognitionCategory,
  updateRecognitionCategory,
  evaluateCitizenEligibility,
  compareRecognitionCandidates,
  listRecognitions,
  nominateCitizen,
  decideOrAwardRecognition,
  generateRecognitionCertificatePdf,
};
