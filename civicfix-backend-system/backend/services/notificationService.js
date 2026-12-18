const { query } = require('../config/db');
const { AppError } = require('../utils/response');

/**
 * Inserts a new in-app notification. Accepts an optional pg PoolClient
 * so notifications can participate in database transactions.
 */
const createNotification = async ({ userId, issueId = null, title, message, dedupKey = null }, client = null) => {
  const executor = client || { query };
  if (dedupKey) {
    try {
      const { rows } = await executor.query(
        `INSERT INTO notifications (user_id, issue_id, title, message, dedup_key)
         VALUES ($1, $2, $3, $4, $5)
         ON CONFLICT (user_id, dedup_key) WHERE dedup_key IS NOT NULL DO NOTHING
         RETURNING id, user_id, issue_id, title, message, is_read, created_at`,
        [userId, issueId, title, message, String(dedupKey).slice(0, 160)]
      );
      if (rows[0]) return rows[0];
      const existing = await executor.query(
        `SELECT id, user_id, issue_id, title, message, is_read, created_at
         FROM notifications WHERE user_id = $1 AND dedup_key = $2 LIMIT 1`,
        [userId, String(dedupKey).slice(0, 160)]
      );
      return existing.rows[0] || null;
    } catch (err) {
      if (err?.code !== '42703') throw err;
    }
  }
  const { rows } = await executor.query(
    `INSERT INTO notifications (user_id, issue_id, title, message)
     VALUES ($1, $2, $3, $4)
     RETURNING id, user_id, issue_id, title, message, is_read, created_at`,
    [userId, issueId, title, message]
  );
  return rows[0];
};

/**
 * Notifies all unique supporters of an issue (excluding specified user IDs such
 * as the issue owner who already received a primary notification) in a single SQL query.
 */
const notifyIssueSupporters = async (
  { issueId, title, message, excludeUserIds = [] },
  client = null
) => {
  const executor = client || { query };
  const excluded = excludeUserIds.filter((id) => Number.isInteger(Number(id))).map(Number);

  const { rowCount } = await executor.query(
    `INSERT INTO notifications (user_id, issue_id, title, message)
     SELECT DISTINCT s.user_id, $1::INTEGER, $2::VARCHAR, $3::TEXT
     FROM issue_supporters s
     INNER JOIN users u ON u.id = s.user_id AND u.is_active = TRUE
     WHERE s.issue_id = $1::INTEGER
       AND NOT (s.user_id = ANY($4::INTEGER[]))`,
    [issueId, title, message, excluded]
  );

  return rowCount;
};

/**
 * Notifies all active Super Administrators.
 */
const notifySuperAdmins = async (
  { issueId = null, title, message, excludeUserIds = [] },
  client = null
) => {
  const executor = client || { query };
  const excluded = excludeUserIds.filter((id) => Number.isInteger(Number(id))).map(Number);

  const { rowCount } = await executor.query(
    `INSERT INTO notifications (user_id, issue_id, title, message)
     SELECT u.id, $1::INTEGER, $2::VARCHAR, $3::TEXT
     FROM users u
     WHERE u.role = 'super_admin'
       AND u.is_active = TRUE
       AND NOT (u.id = ANY($4::INTEGER[]))`,
    [issueId, title, message, excluded]
  );

  return rowCount;
};

/**
 * Notifies all active Department Administrators bound to a specific active department.
 */
const notifyDepartmentAdmins = async (
  { departmentId, issueId = null, title, message, excludeUserIds = [] },
  client = null
) => {
  if (!departmentId) {
    return 0;
  }
  const executor = client || { query };
  const excluded = excludeUserIds.filter((id) => Number.isInteger(Number(id))).map(Number);

  const { rowCount } = await executor.query(
    `INSERT INTO notifications (user_id, issue_id, title, message)
     SELECT u.id, $1::INTEGER, $2::VARCHAR, $3::TEXT
     FROM users u
     INNER JOIN departments d ON d.id = u.department_id AND d.is_active = TRUE
     WHERE u.role = 'department_admin'
       AND u.department_id = $4::INTEGER
       AND u.is_active = TRUE
       AND NOT (u.id = ANY($5::INTEGER[]))`,
    [issueId, title, message, Number(departmentId), excluded]
  );

  return rowCount;
};

/**
 * Notifies all active Super Administrators, and if departmentId is provided,
 * also notifies active Department Administrators of that department.
 */
const notifyActiveAdmins = async (
  { issueId = null, departmentId = null, title, message, excludeUserIds = [] },
  client = null
) => {
  const superCount = await notifySuperAdmins(
    { issueId, title, message, excludeUserIds },
    client
  );
  const deptCount = departmentId
    ? await notifyDepartmentAdmins(
        { departmentId, issueId, title, message, excludeUserIds },
        client
      )
    : 0;
  return superCount + deptCount;
};

const getUnreadCount = async (userId) => {
  const { rows } = await query(
    `SELECT COUNT(*)::INTEGER AS unread_count
     FROM notifications
     WHERE user_id = $1 AND is_read = FALSE`,
    [userId]
  );
  return rows[0].unread_count;
};

const getUserNotifications = async (userId, { page = 1, limit = 20, isRead } = {}) => {
  const conditions = ['n.user_id = $1'];
  const params = [userId];

  if (typeof isRead === 'boolean') {
    params.push(isRead);
    conditions.push(`n.is_read = $${params.length}`);
  }

  const whereClause = `WHERE ${conditions.join(' AND ')}`;
  const offset = (page - 1) * limit;

  const countResult = await query(
    `SELECT COUNT(*)::INTEGER AS total
     FROM notifications n
     ${whereClause}`,
    params
  );
  const total = countResult.rows[0].total;

  const dataParams = [...params, limit, offset];
  const { rows } = await query(
    `SELECT
       n.id,
       n.user_id,
       n.issue_id,
       n.title,
       n.message,
       n.is_read,
       n.created_at,
       i.complaint_reference,
       i.status AS issue_status
     FROM notifications n
     LEFT JOIN issues i ON i.id = n.issue_id
     ${whereClause}
     ORDER BY n.created_at DESC, n.id DESC
     LIMIT $${dataParams.length - 1}
     OFFSET $${dataParams.length}`,
    dataParams
  );

  const unreadCount = await getUnreadCount(userId);

  return {
    items: rows,
    pagination: { page, limit, total },
    unreadCount,
  };
};

const markNotificationAsRead = async (userId, notificationId) => {
  const { rows } = await query(
    `UPDATE notifications
     SET is_read = TRUE
     WHERE id = $1 AND user_id = $2
     RETURNING id, user_id, issue_id, title, message, is_read, created_at`,
    [notificationId, userId]
  );

  if (rows.length === 0) {
    throw new AppError('Notification not found.', 404, 'NOTIFICATION_NOT_FOUND');
  }

  return rows[0];
};

const markAllNotificationsAsRead = async (userId) => {
  const result = await query(
    `UPDATE notifications
     SET is_read = TRUE
     WHERE user_id = $1 AND is_read = FALSE`,
    [userId]
  );
  return {
    updated_count: result.rowCount,
  };
};

module.exports = {
  createNotification,
  notifyIssueSupporters,
  notifySuperAdmins,
  notifyDepartmentAdmins,
  notifyActiveAdmins,
  getUnreadCount,
  getUserNotifications,
  markNotificationAsRead,
  markAllNotificationsAsRead,
};
