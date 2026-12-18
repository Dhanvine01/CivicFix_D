const db = require('../config/db');
const { AppError } = require('../utils/response');
const { canAccessIssueRecord } = require('../utils/roles');
const notificationService = require('./notificationService');

const subscribeCitizen = async (user, payload = {}, executor = db) => {
  const subscriptionType = String(payload.subscription_type || '').trim().toLowerCase();
  if (!['issue', 'locality', 'department'].includes(subscriptionType)) {
    throw new AppError(
      'subscription_type must be one of: issue, locality, department.',
      400,
      'INVALID_SUBSCRIPTION_TYPE'
    );
  }

  let issueId = null;
  let locality = null;
  let departmentId = null;

  if (subscriptionType === 'issue') {
    issueId = Number(payload.issue_id);
    if (!Number.isInteger(issueId) || issueId <= 0) {
      throw new AppError('Valid issue_id is required for issue subscription.', 400, 'VALIDATION_ERROR');
    }
    const issueRes = await executor.query(
      `SELECT id, user_id, department_id, is_public, title, complaint_reference
       FROM issues
       WHERE id = $1`,
      [issueId]
    );
    if (issueRes.rows.length === 0) {
      throw new AppError('Issue not found.', 404, 'ISSUE_NOT_FOUND');
    }
    const issue = issueRes.rows[0];
    if (!canAccessIssueRecord(user, issue)) {
      throw new AppError(
        'You are not authorized to subscribe to this private complaint.',
        403,
        'FORBIDDEN'
      );
    }
  } else if (subscriptionType === 'locality') {
    locality = String(payload.locality || '').trim();
    if (!locality || locality.length < 2) {
      throw new AppError(
        'A valid locality name (at least 2 chars) is required for locality subscription.',
        400,
        'VALIDATION_ERROR'
      );
    }
  } else if (subscriptionType === 'department') {
    departmentId = Number(payload.department_id);
    if (!Number.isInteger(departmentId) || departmentId <= 0) {
      throw new AppError(
        'Valid department_id is required for department subscription.',
        400,
        'VALIDATION_ERROR'
      );
    }
    const deptRes = await executor.query(
      `SELECT id, name FROM departments WHERE id = $1 AND is_active = TRUE`,
      [departmentId]
    );
    if (deptRes.rows.length === 0) {
      throw new AppError('Department not found or inactive.', 404, 'DEPARTMENT_NOT_FOUND');
    }
  }

  const notifyOnStatusChange =
    payload.notify_on_status_change !== undefined ? Boolean(payload.notify_on_status_change) : true;
  const notifyOnResolution =
    payload.notify_on_resolution !== undefined ? Boolean(payload.notify_on_resolution) : true;
  const notifyOnNewIssues =
    payload.notify_on_new_issues !== undefined
      ? Boolean(payload.notify_on_new_issues)
      : payload.notify_on_new_issue !== undefined
      ? Boolean(payload.notify_on_new_issue)
      : true;

  const existingRes = await executor.query(
    `SELECT *
     FROM citizen_subscriptions
     WHERE user_id = $1
       AND subscription_type = $2
       AND (($2 = 'issue' AND issue_id = $3)
         OR ($2 = 'locality' AND LOWER(locality) = LOWER($4))
         OR ($2 = 'department' AND department_id = $5))
     LIMIT 1`,
    [user.id, subscriptionType, issueId, locality, departmentId]
  );

  if (existingRes.rows.length > 0) {
    const updated = await executor.query(
      `UPDATE citizen_subscriptions
       SET is_active = TRUE,
           notify_on_status_change = $1,
           notify_on_resolution = $2,
           notify_on_new_issues = $3,
           updated_at = CURRENT_TIMESTAMP
       WHERE id = $4
       RETURNING *`,
      [notifyOnStatusChange, notifyOnResolution, notifyOnNewIssues, existingRes.rows[0].id]
    );
    return updated.rows[0];
  }

  const inserted = await executor.query(
    `INSERT INTO citizen_subscriptions (
       user_id,
       subscription_type,
       issue_id,
       locality,
       department_id,
       notify_on_status_change,
       notify_on_resolution,
       notify_on_new_issues,
       is_active
     )
     VALUES ($1,$2,$3,$4,$5,$6,$7,$8,TRUE)
     RETURNING *`,
    [
      user.id,
      subscriptionType,
      issueId,
      locality,
      departmentId,
      notifyOnStatusChange,
      notifyOnResolution,
      notifyOnNewIssues,
    ]
  );

  return inserted.rows[0];
};

const unsubscribeCitizen = async (userId, subscriptionId, executor = db) => {
  const res = await executor.query(
    `UPDATE citizen_subscriptions
     SET is_active = FALSE,
         updated_at = CURRENT_TIMESTAMP
     WHERE id = $1 AND user_id = $2
     RETURNING *`,
    [Number(subscriptionId), userId]
  );
  if (res.rows.length === 0) {
    throw new AppError('Subscription not found.', 404, 'SUBSCRIPTION_NOT_FOUND');
  }
  return res.rows[0];
};

const listCitizenSubscriptions = async (userId, executor = db) => {
  const res = await executor.query(
    `SELECT
       cs.*,
       i.complaint_reference,
       i.title AS issue_title,
       i.status AS issue_status,
       d.name AS department_name,
       d.code AS department_code
     FROM citizen_subscriptions cs
     LEFT JOIN issues i ON i.id = cs.issue_id
     LEFT JOIN departments d ON d.id = cs.department_id
     WHERE cs.user_id = $1 AND cs.is_active = TRUE
     ORDER BY cs.updated_at DESC`,
    [userId]
  );
  return res.rows;
};

const notifySubscribersForIssueEvent = async (
  issue,
  { eventType = 'status_change', title, message, excludeUserIds = [] } = {},
  executor = db
) => {
  if (!issue || !issue.id) return { notified_count: 0 };

  const isPublic = Boolean(issue.is_public);
  const excluded = new Set(
    [issue.user_id, ...(Array.isArray(excludeUserIds) ? excludeUserIds : [])]
      .filter((id) => id !== null && id !== undefined)
      .map((id) => Number(id))
  );

  const conditions = [`(cs.subscription_type = 'issue' AND cs.issue_id = $1)`];
  const params = [issue.id];

  if (isPublic && issue.locality) {
    params.push(String(issue.locality).trim());
    conditions.push(`(cs.subscription_type = 'locality' AND LOWER(cs.locality) = LOWER($${params.length}))`);
  }
  if (isPublic && issue.department_id) {
    params.push(Number(issue.department_id));
    conditions.push(`(cs.subscription_type = 'department' AND cs.department_id = $${params.length})`);
  }

  let toggleFilter = '';
  if (eventType === 'new_issue') {
    toggleFilter = 'AND cs.notify_on_new_issues = TRUE';
  } else if (eventType === 'resolution') {
    toggleFilter = 'AND cs.notify_on_resolution = TRUE';
  } else {
    toggleFilter = 'AND cs.notify_on_status_change = TRUE';
  }

  const subsRes = await executor.query(
    `SELECT DISTINCT cs.user_id
     FROM citizen_subscriptions cs
     JOIN users u ON u.id = cs.user_id AND u.is_active = TRUE
     WHERE cs.is_active = TRUE
       ${toggleFilter}
       AND (${conditions.join(' OR ')})`,
    params
  );

  let notifiedCount = 0;
  for (const row of subsRes.rows) {
    const subscriberId = Number(row.user_id);
    if (excluded.has(subscriberId)) continue;
    if (!isPublic && subscriberId !== Number(issue.user_id)) continue;

    await notificationService.createNotification(
      {
        userId: subscriberId,
        issueId: issue.id,
        title: title || `CivicFix Update: ${issue.complaint_reference || `#${issue.id}`}`,
        message: message || `Status updated to ${issue.status} for "${issue.title}".`,
        type: 'status_update',
      },
      executor
    );
    notifiedCount += 1;
  }

  return { notified_count: notifiedCount };
};

module.exports = {
  subscribeCitizen,
  unsubscribeCitizen,
  listCitizenSubscriptions,
  notifySubscribersForIssueEvent,
};
