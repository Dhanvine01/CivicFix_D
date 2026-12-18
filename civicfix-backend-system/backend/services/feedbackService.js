const { query, withTransaction } = require('../config/db');
const { AppError } = require('../utils/response');
const { isAnyAdmin, canAccessIssueRecord } = require('../utils/roles');
const { awardContributionPoints } = require('./fraudAndContributionService');

/**
 * Allows the reporting citizen to submit or update their resolution & service rating (1..5)
 * once their complaint is Resolved or Closed.
 */
const submitFeedback = async ({
  issueId,
  userId,
  resolutionRating,
  serviceRating = null,
  feedbackComment = null,
  isPublicComment = false,
}) =>
  withTransaction(async (client) => {
    const issueRes = await client.query(
      'SELECT id, user_id, status, department_id, complaint_reference FROM issues WHERE id = $1 LIMIT 1',
      [issueId]
    );

    if (issueRes.rows.length === 0) {
      throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
    }

    const issue = issueRes.rows[0];
    if (Number(issue.user_id) !== Number(userId)) {
      throw new AppError(
        'Only the citizen who reported this complaint may submit resolution feedback.',
        403,
        'FORBIDDEN'
      );
    }

    if (!['Resolved', 'Closed'].includes(issue.status)) {
      throw new AppError(
        `Feedback can only be submitted once a complaint is Resolved or Closed (current status: "${issue.status}").`,
        400,
        'ISSUE_NOT_RESOLVED'
      );
    }

    const { rows } = await client.query(
      `INSERT INTO issue_feedback (
         issue_id,
         user_id,
         department_id,
         resolution_rating,
         service_rating,
         feedback_comment,
         is_public_comment
       )
       VALUES ($1, $2, $3, $4, $5, $6, $7)
       ON CONFLICT (issue_id, user_id)
       DO UPDATE SET
         department_id = EXCLUDED.department_id,
         resolution_rating = EXCLUDED.resolution_rating,
         service_rating = EXCLUDED.service_rating,
         feedback_comment = EXCLUDED.feedback_comment,
         is_public_comment = EXCLUDED.is_public_comment,
         updated_at = NOW()
       RETURNING *`,
      [
        issueId,
        userId,
        issue.department_id,
        resolutionRating,
        serviceRating || resolutionRating,
        feedbackComment ? feedbackComment.trim() : null,
        Boolean(isPublicComment),
      ]
    );

    await awardContributionPoints(
      {
        userId,
        actionCode: 'CONSTRUCTIVE_FEEDBACK',
        issueId,
        referenceKey: `issue_feedback:${issueId}:user:${userId}`,
        reason: `Submitted resolution feedback for complaint ${issue.complaint_reference}`,
        awardedBy: userId,
      },
      client
    );

    return rows[0];
  });

const getMyFeedback = async (userId, { page = 1, limit = 20 } = {}) => {
  const offset = (page - 1) * limit;
  const [countRes, listRes] = await Promise.all([
    query('SELECT COUNT(*)::INTEGER AS total FROM issue_feedback WHERE user_id = $1', [userId]),
    query(
      `SELECT
         f.*,
         i.complaint_reference,
         i.title AS issue_title,
         i.status AS issue_status,
         d.name AS department_name
       FROM issue_feedback f
       INNER JOIN issues i ON i.id = f.issue_id
       LEFT JOIN departments d ON d.id = f.department_id
       WHERE f.user_id = $1
       ORDER BY f.updated_at DESC
       LIMIT $2 OFFSET $3`,
      [userId, limit, offset]
    ),
  ]);

  return {
    items: listRes.rows,
    pagination: { page, limit, total: countRes.rows[0].total },
  };
};

const getIssueFeedbackSummary = async ({ issueId, requester }) => {
  const issueRes = await query(
    'SELECT id, user_id, department_id, is_public FROM issues WHERE id = $1 LIMIT 1',
    [issueId]
  );

  if (issueRes.rows.length === 0) {
    throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
  }

  const issue = issueRes.rows[0];
  if (!canAccessIssueRecord(requester, issue)) {
    throw new AppError('Access to feedback for this complaint is forbidden.', 403, 'FORBIDDEN');
  }

  const canSeePrivateComment =
    Boolean(requester) &&
    (Number(issue.user_id) === Number(requester.id) || isAnyAdmin(requester));

  const { rows } = await query(
    `SELECT
       f.id,
       f.issue_id,
       f.department_id,
       d.name AS department_name,
       f.resolution_rating,
       f.service_rating,
       CASE
         WHEN f.is_public_comment = TRUE OR $2 = TRUE THEN f.feedback_comment
         ELSE NULL
       END AS feedback_comment,
       f.is_public_comment,
       f.created_at,
       f.updated_at
     FROM issue_feedback f
     LEFT JOIN departments d ON d.id = f.department_id
     WHERE f.issue_id = $1
     ORDER BY f.created_at DESC`,
    [issueId, canSeePrivateComment]
  );

  const avgResolution =
    rows.length > 0
      ? Number(
          (
            rows.reduce((sum, r) => sum + Number(r.resolution_rating), 0) / rows.length
          ).toFixed(2)
        )
      : null;

  const avgService =
    rows.length > 0
      ? Number(
          (
            rows.reduce((sum, r) => sum + Number(r.service_rating || r.resolution_rating), 0) /
            rows.length
          ).toFixed(2)
        )
      : null;

  return {
    issue_id: issueId,
    count: rows.length,
    avg_resolution_rating: avgResolution,
    avg_service_rating: avgService,
    items: rows,
  };
};

const getAggregatedDepartmentFeedback = async () => {
  const { rows } = await query(
    `SELECT
       d.id AS department_id,
       d.name AS department_name,
       d.code AS department_code,
       COUNT(f.id)::INTEGER AS total_feedback,
       ROUND(AVG(f.resolution_rating)::NUMERIC, 2) AS avg_resolution_rating,
       ROUND(AVG(f.service_rating)::NUMERIC, 2) AS avg_service_rating
     FROM departments d
     LEFT JOIN issue_feedback f ON f.department_id = d.id
     WHERE d.is_active = TRUE
     GROUP BY d.id
     ORDER BY avg_resolution_rating DESC NULLS LAST, d.name ASC`
  );

  return rows.map((row) => ({
    ...row,
    avg_resolution_rating:
      row.avg_resolution_rating !== null ? Number(row.avg_resolution_rating) : null,
    avg_service_rating:
      row.avg_service_rating !== null ? Number(row.avg_service_rating) : null,
  }));
};

const getPublicAccountabilityStats = async () => {
  const [overallRes, deptRes] = await Promise.all([
    query(
      `SELECT
         COUNT(*)::INTEGER AS total_public_complaints,
         COUNT(*) FILTER (WHERE status IN ('Resolved', 'Closed'))::INTEGER AS resolved_complaints,
         COUNT(*) FILTER (WHERE status IN ('Pending', 'Verified', 'Assigned', 'In Progress'))::INTEGER AS open_complaints,
         COUNT(*) FILTER (WHERE status = 'Escalated')::INTEGER AS escalated_complaints,
         COALESCE(SUM(reopen_count), 0)::INTEGER AS reopened_count,
         ROUND(
           AVG(
             CASE
               WHEN resolved_at IS NOT NULL
               THEN EXTRACT(EPOCH FROM (resolved_at - submitted_at)) / 3600.0
               ELSE NULL
             END
           )::NUMERIC,
           2
         ) AS avg_resolution_hours
       FROM issues
       WHERE is_public = TRUE`
    ),
    getAggregatedDepartmentFeedback(),
  ]);

  const overall = overallRes.rows[0];
  const totalNonRejected = overall.total_public_complaints;
  const resolutionRate =
    totalNonRejected > 0
      ? Number(((overall.resolved_complaints / totalNonRejected) * 100).toFixed(2))
      : 0;

  return {
    overall: {
      total_public_complaints: overall.total_public_complaints,
      resolved_complaints: overall.resolved_complaints,
      open_complaints: overall.open_complaints,
      escalated_complaints: overall.escalated_complaints,
      reopened_count: overall.reopened_count,
      resolution_percentage: resolutionRate,
      avg_resolution_hours:
        overall.avg_resolution_hours !== null ? Number(overall.avg_resolution_hours) : null,
    },
    department_ratings: deptRes,
  };
};

module.exports = {
  submitFeedback,
  getMyFeedback,
  getIssueFeedbackSummary,
  getAggregatedDepartmentFeedback,
  getPublicAccountabilityStats,
};
