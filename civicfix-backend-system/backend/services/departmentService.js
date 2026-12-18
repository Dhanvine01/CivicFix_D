const { query, withTransaction } = require('../config/db');
const { AppError } = require('../utils/response');
const { isDepartmentAdmin } = require('../utils/roles');
const { getEscalationHours } = require('./settingsService');
const { recordAuditLog } = require('./auditService');

const listDepartments = async ({ includeInactive = false, jurisdiction = undefined } = {}) => {
  const conditions = [];
  const params = [];

  if (!includeInactive) {
    conditions.push('d.is_active = TRUE');
  }

  if (jurisdiction) {
    params.push(`%${String(jurisdiction).trim()}%`);
    conditions.push(`d.jurisdiction ILIKE $${params.length}`);
  }

  const whereClause = conditions.length > 0 ? `WHERE ${conditions.join(' AND ')}` : '';

  const { rows } = await query(
    `SELECT
       d.id, d.name, d.code, d.description, d.jurisdiction,
       d.contact_email, d.contact_phone, d.sla_hours, d.is_active,
       d.created_at, d.updated_at,
       (
         SELECT COUNT(*)::INTEGER
         FROM users u
         WHERE u.department_id = d.id AND u.role = 'department_admin' AND u.is_active = TRUE
       ) AS active_admin_count
     FROM departments d
     ${whereClause}
     ORDER BY d.name ASC`,
    params
  );

  return rows;
};

const createDepartment = async (
  {
    name,
    code,
    description = null,
    jurisdiction = 'City-Wide',
    contact_email = null,
    contact_phone = null,
    sla_hours = 72,
  },
  actorUser = null,
  ipAddress = null
) =>
  withTransaction(async (client) => {
    const normalizedCode = String(code).trim().toUpperCase();
    const { rows } = await client.query(
      `INSERT INTO departments (
         name, code, description, jurisdiction, contact_email, contact_phone, sla_hours, is_active
       )
       VALUES ($1, $2, $3, $4, $5, $6, $7, TRUE)
       RETURNING *`,
      [
        name.trim(),
        normalizedCode,
        description ? description.trim() : null,
        jurisdiction ? jurisdiction.trim() : 'City-Wide',
        contact_email ? contact_email.trim().toLowerCase() : null,
        contact_phone ? contact_phone.trim() : null,
        Number(sla_hours) || 72,
      ]
    );

    const created = rows[0];

    if (actorUser) {
      await recordAuditLog(
        {
          actorUserId: actorUser.id,
          actorRole: actorUser.role,
          action: 'DEPARTMENT_CREATED',
          targetType: 'department',
          targetId: created.id,
          departmentId: created.id,
          summary: `Created department "${created.name}" (${created.code}).`,
          metadata: {
            code: created.code,
            jurisdiction: created.jurisdiction,
            sla_hours: created.sla_hours,
          },
          ipAddress,
        },
        client
      );
    }

    return created;
  });

const updateDepartment = async (departmentId, payload = {}, actorUser = null, ipAddress = null) =>
  withTransaction(async (client) => {
    const updates = [];
    const params = [];
    const changes = {};

    const fields = {
      name: (v) => String(v).trim(),
      code: (v) => String(v).trim().toUpperCase(),
      description: (v) => (v === null || v === '' ? null : String(v).trim()),
      jurisdiction: (v) => String(v).trim(),
      contact_email: (v) => (v === null || v === '' ? null : String(v).trim().toLowerCase()),
      contact_phone: (v) => (v === null || v === '' ? null : String(v).trim()),
      sla_hours: (v) => Number(v),
      is_active: (v) => Boolean(v),
    };

    for (const [key, transform] of Object.entries(fields)) {
      if (payload[key] !== undefined) {
        const val = transform(payload[key]);
        params.push(val);
        updates.push(`${key} = $${params.length}`);
        changes[key] = val;
      }
    }

    if (updates.length === 0) {
      throw new AppError('No valid fields provided to update department.', 400, 'NO_UPDATE_FIELDS');
    }

    params.push(departmentId);
    const { rows } = await client.query(
      `UPDATE departments
       SET ${updates.join(', ')}, updated_at = NOW()
       WHERE id = $${params.length}
       RETURNING *`,
      params
    );

    if (rows.length === 0) {
      throw new AppError('Department not found.', 404, 'DEPARTMENT_NOT_FOUND');
    }

    const updated = rows[0];

    if (actorUser) {
      await recordAuditLog(
        {
          actorUserId: actorUser.id,
          actorRole: actorUser.role,
          action:
            changes.is_active === false
              ? 'DEPARTMENT_DEACTIVATED'
              : changes.is_active === true
                ? 'DEPARTMENT_ACTIVATED'
                : 'DEPARTMENT_UPDATED',
          targetType: 'department',
          targetId: updated.id,
          departmentId: updated.id,
          summary: `Updated department "${updated.name}" (${updated.code}).`,
          metadata: changes,
          ipAddress,
        },
        client
      );
    }

    return updated;
  });

/**
 * Computes real-time PostgreSQL department performance analytics and comparisons.
 * Strictly enforces isolation for department_admin (may ONLY query their own department_id).
 */
const getDepartmentPerformanceAnalytics = async ({
  requester = null,
  departmentId = null,
  jurisdiction = undefined,
  dateFrom = undefined,
  dateTo = undefined,
} = {}) => {
  let effectiveDeptId = departmentId ? Number(departmentId) : null;

  if (requester && isDepartmentAdmin(requester)) {
    if (effectiveDeptId && effectiveDeptId !== Number(requester.department_id)) {
      throw new AppError(
        'Department administrators may only view analytics for their own assigned department.',
        403,
        'FORBIDDEN_DEPARTMENT_ACCESS'
      );
    }
    effectiveDeptId = Number(requester.department_id);
  }

  const defaultEscalationHours = await getEscalationHours();

  const deptConditions = [];
  const params = [defaultEscalationHours];

  if (effectiveDeptId) {
    params.push(effectiveDeptId);
    deptConditions.push(`d.id = $${params.length}`);
  }
  if (jurisdiction && (!requester || !isDepartmentAdmin(requester))) {
    params.push(`%${String(jurisdiction).trim()}%`);
    deptConditions.push(`d.jurisdiction ILIKE $${params.length}`);
  }

  const issueJoinConditions = [
    '(i.department_id = d.id OR (i.department_id IS NULL AND LOWER(i.assigned_department) = LOWER(d.name)))',
  ];
  if (dateFrom) {
    params.push(dateFrom);
    issueJoinConditions.push(`i.submitted_at >= $${params.length}::timestamptz`);
  }
  if (dateTo) {
    params.push(dateTo);
    issueJoinConditions.push(`i.submitted_at <= $${params.length}::timestamptz`);
  }

  const deptWhereClause = deptConditions.length > 0 ? `WHERE ${deptConditions.join(' AND ')}` : '';

  const { rows } = await query(
    `SELECT
       d.id AS department_id,
       d.name AS department_name,
       d.code AS department_code,
       d.jurisdiction,
       d.sla_hours,
       d.is_active,
       COUNT(i.id)::INTEGER AS total_complaints,
       COUNT(i.id) FILTER (WHERE i.status IN ('Pending', 'Verified', 'Assigned'))::INTEGER AS pending_complaints,
       COUNT(i.id) FILTER (WHERE i.status = 'Assigned')::INTEGER AS assigned_complaints,
       COUNT(i.id) FILTER (WHERE i.status = 'In Progress')::INTEGER AS in_progress_complaints,
       COUNT(i.id) FILTER (WHERE i.status IN ('Resolved', 'Closed'))::INTEGER AS resolved_complaints,
       COUNT(i.id) FILTER (WHERE i.status = 'Escalated')::INTEGER AS escalated_complaints,
       COUNT(i.id) FILTER (WHERE i.status = 'Rejected')::INTEGER AS rejected_complaints,
       COUNT(i.id) FILTER (
         WHERE i.status IN ('Pending', 'Verified', 'Assigned', 'In Progress')
           AND i.submitted_at <= NOW() - (COALESCE(d.sla_hours, $1) * INTERVAL '1 hour')
       )::INTEGER AS overdue_complaints,
       COALESCE(SUM(i.reopen_count), 0)::INTEGER AS total_reopens,
       ROUND(
         AVG(
           CASE
             WHEN i.resolved_at IS NOT NULL
             THEN EXTRACT(EPOCH FROM (i.resolved_at - i.submitted_at)) / 3600.0
             ELSE NULL
           END
         )::NUMERIC,
         2
       ) AS avg_resolution_hours,
       CASE
         WHEN COUNT(i.id) FILTER (WHERE i.status <> 'Rejected') > 0
         THEN ROUND(
           (
             COUNT(i.id) FILTER (WHERE i.status IN ('Resolved', 'Closed'))::NUMERIC /
             COUNT(i.id) FILTER (WHERE i.status <> 'Rejected')::NUMERIC
           ) * 100.0,
           2
         )
         ELSE 0.00
       END AS resolution_percentage,
       COALESCE(fb.rating_count, 0)::INTEGER AS feedback_count,
       fb.avg_resolution_rating,
       fb.avg_service_rating
     FROM departments d
     LEFT JOIN issues i ON ${issueJoinConditions.join(' AND ')}
     LEFT JOIN LATERAL (
       SELECT
         COUNT(*)::INTEGER AS rating_count,
         ROUND(AVG(f.resolution_rating)::NUMERIC, 2) AS avg_resolution_rating,
         ROUND(AVG(f.service_rating)::NUMERIC, 2) AS avg_service_rating
       FROM issue_feedback f
       WHERE f.department_id = d.id
     ) fb ON TRUE
     ${deptWhereClause}
     GROUP BY d.id, fb.rating_count, fb.avg_resolution_rating, fb.avg_service_rating
     ORDER BY resolution_percentage DESC, resolved_complaints DESC, d.name ASC`,
    params
  );

  if (effectiveDeptId && rows.length === 0) {
    throw new AppError('Department not found.', 404, 'DEPARTMENT_NOT_FOUND');
  }

  const formatted = rows.map((row) => {
    const totalNonRejected = Math.max(0, row.total_complaints - row.rejected_complaints);
    const resolutionRate = Number(row.resolution_percentage || 0);
    const onTimeRate =
      totalNonRejected > 0
        ? Math.max(0, 100 - (row.overdue_complaints / totalNonRejected) * 100)
        : 100;
    const reopenPenalty =
      row.resolved_complaints > 0
        ? Math.min(25, (row.total_reopens / Math.max(1, row.resolved_complaints)) * 25)
        : 0;
    const ratingScore =
      row.avg_resolution_rating !== null ? (Number(row.avg_resolution_rating) / 5.0) * 100 : 75;
    const accountabilityScore = Number(
      Math.max(
        0,
        Math.min(
          100,
          resolutionRate * 0.45 + onTimeRate * 0.30 + ratingScore * 0.25 - reopenPenalty
        )
      ).toFixed(1)
    );

    return {
      department_id: row.department_id,
      department_name: row.department_name,
      department_code: row.department_code,
      jurisdiction: row.jurisdiction,
      sla_hours: row.sla_hours,
      is_active: row.is_active,
      total_complaints: row.total_complaints,
      pending_complaints: row.pending_complaints,
      assigned_complaints: row.assigned_complaints,
      in_progress_complaints: row.in_progress_complaints,
      resolved_complaints: row.resolved_complaints,
      escalated_complaints: row.escalated_complaints,
      rejected_complaints: row.rejected_complaints,
      overdue_complaints: row.overdue_complaints,
      total_reopens: row.total_reopens,
      avg_resolution_hours:
        row.avg_resolution_hours !== null ? Number(row.avg_resolution_hours) : null,
      resolution_percentage: resolutionRate,
      accountability_score: accountabilityScore,
      feedback_count: row.feedback_count,
      avg_resolution_rating:
        row.avg_resolution_rating !== null ? Number(row.avg_resolution_rating) : null,
      avg_service_rating:
        row.avg_service_rating !== null ? Number(row.avg_service_rating) : null,
    };
  });

  if (effectiveDeptId) {
    return formatted[0];
  }

  const ranked = formatted.map((dept, index) => ({
    rank: index + 1,
    ...dept,
  }));

  return {
    departments: ranked,
    comparison: {
      total_departments: ranked.length,
      best_resolution_rate: ranked.find((d) => d.total_complaints > 0) || null,
      highest_overdue:
        [...ranked].sort((a, b) => b.overdue_complaints - a.overdue_complaints)[0] || null,
    },
  };
};

module.exports = {
  listDepartments,
  createDepartment,
  updateDepartment,
  getDepartmentPerformanceAnalytics,
};
