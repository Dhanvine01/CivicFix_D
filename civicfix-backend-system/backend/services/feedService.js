const { query, withTransaction } = require('../config/db');
const { AppError } = require('../utils/response');
const { isSuperAdmin, isAnyAdmin, canAccessIssueRecord } = require('../utils/roles');
const { resolveSafeUploadPath, buildIssueImageMeta } = require('./fileService');
const { ensureRedactedImage } = require('./privacyBlurService');
const { recalculateIssuePriority } = require('./priorityService');
const { createNotification } = require('./notificationService');
const { recordAuditLog } = require('./auditService');
const {
  evaluateAndFlagCommentSubmission,
  awardContributionPoints,
  reverseContributionPointsByReference,
} = require('./fraudAndContributionService');
const { expandMultilingualSearchTerms } = require('./multilingualService');

const sanitizePublicFeedRow = (row) => ({
  id: row.id,
  complaint_reference: row.complaint_reference,
  category_id: row.category_id,
  category_name: row.category_name,
  department_id: row.department_id,
  department_name: row.department_name || row.assigned_department || null,
  department_code: row.department_code || null,
  jurisdiction_id: row.jurisdiction_id || null,
  jurisdiction_name: row.jurisdiction_name || null,
  jurisdiction_code: row.jurisdiction_code || null,
  ward_number: row.ward_number || null,
  title: row.title,
  description: row.description,
  original_language: row.original_language || 'en',
  original_title: row.original_title || row.title,
  original_description: row.original_description || row.description,
  translated_language: row.translated_language || null,
  translated_title: row.translated_title || null,
  translated_description: row.translated_description || null,
  latitude: Number(row.latitude),
  longitude: Number(row.longitude),
  address: row.address,
  locality: row.locality,
  status: row.status,
  severity_level: row.severity_level,
  priority_score: Number(row.priority_score || 0),
  priority_level: row.priority_level,
  supporter_count: Number(row.supporter_count || 0),
  comment_count: Number(row.comment_count || 0),
  reopen_count: Number(row.reopen_count || 0),
  sla_status: row.sla_status || 'on_track',
  user_has_supported: Boolean(row.user_has_supported),
  is_anonymous: Boolean(row.is_anonymous),
  reporter_display_name: row.is_anonymous ? 'Anonymous Citizen' : (row.reporter_name || 'CivicFix Citizen'),
  ...buildIssueImageMeta(row),
  share_token: row.share_token,
  distance_km:
    row.distance_km !== undefined && row.distance_km !== null
      ? Number(Number(row.distance_km).toFixed(2))
      : null,
  submitted_at: row.submitted_at,
  updated_at: row.updated_at,
  resolved_at: row.resolved_at,
});

const getPublicFeed = async ({ requesterId = null, filters = {} }) => {
  const page = Math.max(1, Number(filters.page) || 1);
  const limit = Math.min(100, Math.max(1, Number(filters.limit) || 20));
  const offset = (page - 1) * limit;
  const tab = ['latest', 'nearby', 'trending', 'most_supported'].includes(filters.tab)
    ? filters.tab
    : 'latest';

  const conditions = ['i.is_public = TRUE'];
  const params = [];

  if (filters.status) {
    params.push(filters.status);
    conditions.push(`i.status = $${params.length}`);
  }
  if (filters.category_id) {
    params.push(Number(filters.category_id));
    conditions.push(`i.category_id = $${params.length}`);
  }
  if (filters.department_id) {
    params.push(Number(filters.department_id));
    conditions.push(`i.department_id = $${params.length}`);
  }
  if (filters.jurisdiction_id) {
    params.push(Number(filters.jurisdiction_id));
    conditions.push(`i.jurisdiction_id = $${params.length}`);
  }
  if (filters.priority_level) {
    params.push(filters.priority_level);
    conditions.push(`i.priority_level = $${params.length}`);
  }
  if (filters.locality) {
    params.push(`%${String(filters.locality).trim()}%`);
    conditions.push(`i.locality ILIKE $${params.length}`);
  }
  if (filters.search) {
    const terms = expandMultilingualSearchTerms(filters.search);
    if (terms.length > 0) {
      const termClauses = terms.map((term) => {
        params.push(`%${term}%`);
        const p = `$${params.length}`;
        return `(i.title ILIKE ${p} OR i.description ILIKE ${p} OR COALESCE(i.original_title, '') ILIKE ${p} OR COALESCE(i.original_description, '') ILIKE ${p} OR COALESCE(i.translated_title, '') ILIKE ${p} OR COALESCE(i.translated_description, '') ILIKE ${p} OR i.address ILIKE ${p} OR COALESCE(i.locality, '') ILIKE ${p} OR i.complaint_reference ILIKE ${p})`;
      });
      conditions.push(`(${termClauses.join(' OR ')})`);
    }
  }

  let distanceSelect = 'NULL::DOUBLE PRECISION AS distance_km';
  let orderByClause = 'ORDER BY i.submitted_at DESC';

  const hasCoords =
    filters.latitude !== undefined &&
    filters.longitude !== undefined &&
    filters.latitude !== '' &&
    filters.longitude !== '';

  if (hasCoords) {
    const lat = Number(filters.latitude);
    const lng = Number(filters.longitude);
    const radiusKm = Number(filters.radius_km) > 0 ? Number(filters.radius_km) : 10;

    params.push(lat);
    const latIdx = params.length;
    params.push(lng);
    const lngIdx = params.length;

    const haversineExpr = `(
      6371.0 * ACOS(
        LEAST(1.0, GREATEST(-1.0,
          COS(RADIANS($${latIdx})) * COS(RADIANS(i.latitude::DOUBLE PRECISION)) *
          COS(RADIANS(i.longitude::DOUBLE PRECISION) - RADIANS($${lngIdx})) +
          SIN(RADIANS($${latIdx})) * SIN(RADIANS(i.latitude::DOUBLE PRECISION))
        ))
      )
    )`;

    distanceSelect = `${haversineExpr} AS distance_km`;

    if (tab === 'nearby' || filters.radius_km !== undefined) {
      params.push(radiusKm);
      conditions.push(`${haversineExpr} <= $${params.length}`);
    }
  }

  if (tab === 'nearby' && hasCoords) {
    orderByClause = 'ORDER BY distance_km ASC, i.priority_score DESC, i.submitted_at DESC';
  } else if (tab === 'most_supported') {
    orderByClause = 'ORDER BY i.supporter_count DESC, i.priority_score DESC, i.submitted_at DESC';
  } else if (tab === 'trending') {
    orderByClause = `ORDER BY (
      (i.supporter_count * 4.0 + i.comment_count * 2.0 + i.priority_score * 0.5) /
      POWER(GREATEST(1.0, EXTRACT(EPOCH FROM (NOW() - i.submitted_at)) / 3600.0) + 2.0, 1.25)
    ) DESC, i.submitted_at DESC`;
  }

  const whereClause = `WHERE ${conditions.join(' AND ')}`;

  const countRes = await query(
    `SELECT COUNT(*)::INTEGER AS total FROM issues i ${whereClause}`,
    params
  );
  const total = countRes.rows[0].total;

  const listParams = [...params, requesterId || null, limit, offset];
  const reqIdx = params.length + 1;
  const limitIdx = params.length + 2;
  const offsetIdx = params.length + 3;

  const { rows } = await query(
    `SELECT
       i.*,
       c.category_name,
       d.name AS department_name,
       d.code AS department_code,
       j.name AS jurisdiction_name,
       j.code AS jurisdiction_code,
       j.ward_number,
       ${distanceSelect},
       CASE
         WHEN $${reqIdx}::INTEGER IS NOT NULL THEN EXISTS (
           SELECT 1 FROM issue_supporters s
           WHERE s.issue_id = i.id AND s.user_id = $${reqIdx}::INTEGER
         )
         ELSE FALSE
       END AS user_has_supported
     FROM issues i
     INNER JOIN categories c ON c.id = i.category_id
     LEFT JOIN departments d ON d.id = i.department_id
     LEFT JOIN jurisdictions j ON j.id = i.jurisdiction_id
     ${whereClause}
     ${orderByClause}
     LIMIT $${limitIdx} OFFSET $${offsetIdx}`,
    listParams
  );

  return {
    tab,
    items: rows.map(sanitizePublicFeedRow),
    pagination: { page, limit, total },
  };
};

const getPublicIssueDetail = async ({ issueId, requesterId = null }) => {
  const { rows } = await query(
    `SELECT
       i.*,
       c.category_name,
       d.name AS department_name,
       d.code AS department_code,
       j.name AS jurisdiction_name,
       j.code AS jurisdiction_code,
       j.ward_number,
       CASE
         WHEN $2::INTEGER IS NOT NULL THEN EXISTS (
           SELECT 1 FROM issue_supporters s
           WHERE s.issue_id = i.id AND s.user_id = $2::INTEGER
         )
         ELSE FALSE
       END AS user_has_supported
     FROM issues i
     INNER JOIN categories c ON c.id = i.category_id
     LEFT JOIN departments d ON d.id = i.department_id
     LEFT JOIN jurisdictions j ON j.id = i.jurisdiction_id
     WHERE i.id = $1 AND i.is_public = TRUE
     LIMIT 1`,
    [issueId, requesterId || null]
  );

  if (rows.length === 0) {
    throw new AppError('Public complaint not found.', 404, 'ISSUE_NOT_FOUND');
  }

  const issue = sanitizePublicFeedRow(rows[0]);

  const [historyRes, evidenceRes] = await Promise.all([
    query(
      `SELECT id, previous_status, new_status, remarks, created_at
       FROM issue_status_history
       WHERE issue_id = $1
       ORDER BY created_at ASC`,
      [issueId]
    ),
    query(
      `SELECT id, issue_id, notes, verification_status, citizen_verification_notes,
              citizen_verified_at, uploaded_at
       FROM issue_resolution_evidence
       WHERE issue_id = $1
       ORDER BY uploaded_at DESC`,
      [issueId]
    ),
  ]);

  return {
    ...issue,
    status_history: historyRes.rows,
    resolution_evidence: evidenceRes.rows.map((ev) => ({
      ...ev,
      created_at: ev.uploaded_at,
      image_url: `/api/issues/${issueId}/resolution-evidence/${ev.id}/image`,
    })),
  };
};

const getPublicIssueImageFile = async ({ issueId, requester = null }) => {
  const { rows } = await query(
    'SELECT id, user_id, department_id, image_path, privacy_status, is_public FROM issues WHERE id = $1 LIMIT 1',
    [issueId]
  );

  if (rows.length === 0) {
    throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
  }

  const issue = rows[0];
  if (!canAccessIssueRecord(requester, issue)) {
    throw new AppError('Access to this complaint image is forbidden.', 403, 'FORBIDDEN');
  }

  if (!issue.image_path) {
    throw new AppError('No image is attached to this complaint.', 404, 'IMAGE_NOT_FOUND');
  }

  const res = await ensureRedactedImage(issue.image_path);
  const meta = res.meta || {};
  const nextStatus = meta.processing_status === 'completed_redacted' ? 'completed_redacted' : 'completed_clean';
  if (issue.privacy_status !== nextStatus) {
    await query(
      `UPDATE issues
       SET privacy_status = $1,
           protected_image_path = $2,
           privacy_faces_detected = $3,
           privacy_plates_detected = $4,
           privacy_processed_at = NOW(),
           privacy_error = NULL
       WHERE id = $5`,
      [
        nextStatus,
        res.redactedRelativePath || null,
        Number(meta.faces_detected || 0),
        Number(meta.plates_detected || 0),
        issue.id,
      ]
    ).catch(() => {});
  }
  return res;
};

const supportIssue = async ({ issueId, userId }) =>
  withTransaction(async (client) => {
    const issueRes = await client.query(
      'SELECT id, user_id, complaint_reference, title, status, is_public FROM issues WHERE id = $1 LIMIT 1',
      [issueId]
    );

    if (issueRes.rows.length === 0) {
      throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
    }

    const issue = issueRes.rows[0];
    if (!issue.is_public && Number(issue.user_id) !== Number(userId)) {
      throw new AppError('Cannot support a private complaint.', 403, 'FORBIDDEN');
    }

    const insertRes = await client.query(
      `INSERT INTO issue_supporters (issue_id, user_id)
       VALUES ($1, $2)
       ON CONFLICT (issue_id, user_id) DO NOTHING
       RETURNING id`,
      [issueId, userId]
    );

    const newlySupported = insertRes.rows.length > 0;
    const priorityResult = await recalculateIssuePriority(issueId, client);

    if (newlySupported && Number(issue.user_id) !== Number(userId)) {
      await createNotification(
        {
          userId: issue.user_id,
          issueId: issue.id,
          title: 'Your Complaint Received Community Support',
          message: `A citizen supported your complaint ${issue.complaint_reference} ("${issue.title}"). Total supporters: ${priorityResult.supporter_count}.`,
          type: 'community_update',
        },
        client
      );

      if (!['Rejected', 'Closed'].includes(issue.status)) {
        await awardContributionPoints(
          {
            userId,
            actionCode: 'ISSUE_SUPPORTED',
            issueId: issue.id,
            referenceKey: `issue_support:${issue.id}:user:${userId}`,
            reason: `Supported community complaint ${issue.complaint_reference}`,
            awardedBy: userId,
          },
          client
        );
      }
    }

    return {
      issue_id: issueId,
      supported: true,
      newly_supported: newlySupported,
      already_supported: !newlySupported,
      supporter_count: priorityResult.supporter_count,
      priority_score: priorityResult.priority_score,
      priority_level: priorityResult.priority_level,
    };
  });

const unsupportIssue = async ({ issueId, userId }) =>
  withTransaction(async (client) => {
    const issueRes = await client.query('SELECT id FROM issues WHERE id = $1 LIMIT 1', [issueId]);
    if (issueRes.rows.length === 0) {
      throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
    }

    await client.query(
      'DELETE FROM issue_supporters WHERE issue_id = $1 AND user_id = $2',
      [issueId, userId]
    );

    await reverseContributionPointsByReference(
      {
        referenceKey: `issue_support:${issueId}:user:${userId}`,
        reversedBy: userId,
        reversalReason: 'Citizen removed support from complaint',
      },
      client
    );

    const priorityResult = await recalculateIssuePriority(issueId, client);

    return {
      issue_id: issueId,
      supported: false,
      supporter_count: priorityResult.supporter_count,
      priority_score: priorityResult.priority_score,
      priority_level: priorityResult.priority_level,
    };
  });

const listIssueComments = async ({ issueId, requester = null, page = 1, limit = 20 }) => {
  const issueRes = await query(
    'SELECT id, user_id, department_id, is_public FROM issues WHERE id = $1 LIMIT 1',
    [issueId]
  );

  if (issueRes.rows.length === 0) {
    throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
  }

  const issue = issueRes.rows[0];
  if (!canAccessIssueRecord(requester, issue)) {
    throw new AppError('Access to comments on this complaint is forbidden.', 403, 'FORBIDDEN');
  }

  const offset = (page - 1) * limit;
  const visibilityFilter = isSuperAdmin(requester)
    ? ''
    : "AND c.moderation_status IN ('visible', 'flagged')";

  const [countRes, listRes] = await Promise.all([
    query(
      `SELECT COUNT(*)::INTEGER AS total
       FROM issue_comments c
       WHERE c.issue_id = $1 ${visibilityFilter}`,
      [issueId]
    ),
    query(
      `SELECT
         c.id,
         c.issue_id,
         c.user_id,
         u.name AS author_name,
         u.role AS author_role,
         c.content,
         c.moderation_status,
         c.created_at,
         c.updated_at
       FROM issue_comments c
       INNER JOIN users u ON u.id = c.user_id
       WHERE c.issue_id = $1 ${visibilityFilter}
       ORDER BY c.created_at ASC
       LIMIT $2 OFFSET $3`,
      [issueId, limit, offset]
    ),
  ]);

  return {
    items: listRes.rows,
    pagination: { page, limit, total: countRes.rows[0].total },
  };
};

const addIssueComment = async ({ issueId, requester, content }) =>
  withTransaction(async (client) => {
    const issueRes = await client.query(
      'SELECT id, user_id, department_id, complaint_reference, title, is_public FROM issues WHERE id = $1 LIMIT 1',
      [issueId]
    );

    if (issueRes.rows.length === 0) {
      throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
    }

    const issue = issueRes.rows[0];
    if (!canAccessIssueRecord(requester, issue)) {
      throw new AppError('You cannot comment on a private complaint.', 403, 'FORBIDDEN');
    }

    const { rows } = await client.query(
      `INSERT INTO issue_comments (issue_id, user_id, content, moderation_status)
       VALUES ($1, $2, $3, 'visible')
       RETURNING id, issue_id, user_id, content, moderation_status, created_at, updated_at`,
      [issueId, requester.id, content.trim()]
    );

    await client.query(
      `UPDATE issues
       SET comment_count = (
         SELECT COUNT(*)::INTEGER
         FROM issue_comments
         WHERE issue_id = $1 AND moderation_status IN ('visible', 'flagged')
       ),
       updated_at = NOW()
       WHERE id = $1`,
      [issueId]
    );

    const createdComment = rows[0];

    await evaluateAndFlagCommentSubmission(createdComment, client);

    if (Number(issue.user_id) !== Number(requester.id)) {
      await createNotification(
        {
          userId: issue.user_id,
          issueId: issue.id,
          title: `New Comment on ${issue.complaint_reference}`,
          message: `${requester.name} commented on your complaint "${issue.title}".`,
          type: 'community_update',
        },
        client
      );
    }

    return {
      ...createdComment,
      author_name: requester.name,
      author_role: requester.role,
    };
  });

const deleteComment = async ({ commentId, requester }) =>
  withTransaction(async (client) => {
    const { rows } = await client.query(
      'SELECT * FROM issue_comments WHERE id = $1 LIMIT 1',
      [commentId]
    );

    if (rows.length === 0) {
      throw new AppError('Comment not found.', 404, 'COMMENT_NOT_FOUND');
    }

    const comment = rows[0];
    if (Number(comment.user_id) !== Number(requester.id) && !isSuperAdmin(requester)) {
      throw new AppError('You do not have permission to delete this comment.', 403, 'FORBIDDEN');
    }

    await client.query('DELETE FROM issue_comments WHERE id = $1', [commentId]);

    await client.query(
      `UPDATE issues
       SET comment_count = (
         SELECT COUNT(*)::INTEGER
         FROM issue_comments
         WHERE issue_id = $1 AND moderation_status IN ('visible', 'flagged')
       ),
       updated_at = NOW()
       WHERE id = $1`,
      [comment.issue_id]
    );

    return { deleted_comment_id: commentId, issue_id: comment.issue_id };
  });

const createModerationReport = async ({
  reporterUserId,
  targetType,
  issueId = null,
  commentId = null,
  reason,
  details = null,
}) => {
  if (targetType === 'issue') {
    const check = await query('SELECT id FROM issues WHERE id = $1 LIMIT 1', [issueId]);
    if (check.rows.length === 0) {
      throw new AppError('Reported complaint not found.', 404, 'ISSUE_NOT_FOUND');
    }
  } else if (targetType === 'comment') {
    const check = await query('SELECT id FROM issue_comments WHERE id = $1 LIMIT 1', [commentId]);
    if (check.rows.length === 0) {
      throw new AppError('Reported comment not found.', 404, 'COMMENT_NOT_FOUND');
    }
  }

  const { rows } = await query(
    `INSERT INTO moderation_reports (
       reporter_user_id, target_type, issue_id, comment_id, reason, details, status
     )
     VALUES ($1, $2, $3, $4, $5, $6, 'open')
     RETURNING *`,
    [
      reporterUserId,
      targetType,
      targetType === 'issue' ? issueId : null,
      targetType === 'comment' ? commentId : null,
      reason.trim(),
      details ? details.trim() : null,
    ]
  );

  return rows[0];
};

const listModerationReports = async ({ status = undefined, page = 1, limit = 20 } = {}) => {
  const offset = (page - 1) * limit;
  const params = [];
  let whereClause = '';

  if (status) {
    params.push(status);
    whereClause = `WHERE mr.status = $1`;
  }

  const countRes = await query(
    `SELECT COUNT(*)::INTEGER AS total FROM moderation_reports mr ${whereClause}`,
    params
  );

  const listParams = [...params, limit, offset];
  const { rows } = await query(
    `SELECT
       mr.*,
       u.name AS reporter_name,
       u.email AS reporter_email,
       i.complaint_reference,
       i.title AS issue_title,
       c.content AS comment_content,
       c.moderation_status AS comment_moderation_status
     FROM moderation_reports mr
     INNER JOIN users u ON u.id = mr.reporter_user_id
     LEFT JOIN issues i ON i.id = mr.issue_id
     LEFT JOIN issue_comments c ON c.id = mr.comment_id
     ${whereClause}
     ORDER BY mr.created_at DESC
     LIMIT $${params.length + 1} OFFSET $${params.length + 2}`,
    listParams
  );

  return {
    items: rows,
    pagination: { page, limit, total: countRes.rows[0].total },
  };
};

const moderateComment = async ({
  commentId,
  adminUserId,
  adminRole = 'super_admin',
  moderationStatus,
  reason = null,
  ipAddress = null,
}) =>
  withTransaction(async (client) => {
    const { rows } = await client.query(
      `UPDATE issue_comments
       SET moderation_status = $1,
           moderated_by = $2,
           moderation_reason = $3,
           moderated_at = NOW(),
           updated_at = NOW()
       WHERE id = $4
       RETURNING *`,
      [moderationStatus, adminUserId, reason ? reason.trim() : null, commentId]
    );

    if (rows.length === 0) {
      throw new AppError('Comment not found.', 404, 'COMMENT_NOT_FOUND');
    }

    const updated = rows[0];

    await client.query(
      `UPDATE issues
       SET comment_count = (
         SELECT COUNT(*)::INTEGER
         FROM issue_comments
         WHERE issue_id = $1 AND moderation_status IN ('visible', 'flagged')
       ),
       updated_at = NOW()
       WHERE id = $1`,
      [updated.issue_id]
    );

    await recordAuditLog(
      {
        actorUserId: adminUserId,
        actorRole: adminRole,
        action: 'COMMENT_MODERATED',
        targetType: 'comment',
        targetId: updated.id,
        summary: `Moderated comment #${updated.id} on complaint #${updated.issue_id} -> "${moderationStatus}".`,
        metadata: {
          issue_id: updated.issue_id,
          moderation_status: moderationStatus,
          reason: reason ? reason.trim() : null,
        },
        ipAddress,
      },
      client
    );

    return updated;
  });

const reviewModerationReport = async ({
  reportId,
  adminUserId,
  adminRole = 'super_admin',
  status,
  reviewNotes = null,
  ipAddress = null,
}) =>
  withTransaction(async (client) => {
    const { rows } = await client.query(
      `UPDATE moderation_reports
       SET status = $1,
           reviewed_by = $2,
           review_notes = $3,
           reviewed_at = NOW()
       WHERE id = $4
       RETURNING *`,
      [status, adminUserId, reviewNotes ? reviewNotes.trim() : null, reportId]
    );

    if (rows.length === 0) {
      throw new AppError('Moderation report not found.', 404, 'REPORT_NOT_FOUND');
    }

    const report = rows[0];

    await recordAuditLog(
      {
        actorUserId: adminUserId,
        actorRole: adminRole,
        action: 'MODERATION_REPORT_REVIEWED',
        targetType: 'moderation_report',
        targetId: report.id,
        summary: `Reviewed moderation report #${report.id} with decision "${status}".`,
        metadata: {
          target_type: report.target_type,
          issue_id: report.issue_id,
          comment_id: report.comment_id,
          status,
          review_notes: reviewNotes ? reviewNotes.trim() : null,
        },
        ipAddress,
      },
      client
    );

    return report;
  });

module.exports = {
  getPublicFeed,
  getPublicIssueDetail,
  getPublicIssueImageFile,
  supportIssue,
  unsupportIssue,
  listIssueComments,
  addIssueComment,
  deleteComment,
  createModerationReport,
  listModerationReports,
  moderateComment,
  reviewModerationReport,
};
