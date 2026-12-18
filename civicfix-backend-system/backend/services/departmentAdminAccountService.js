const bcrypt = require('bcrypt');
const { query, withTransaction } = require('../config/db');
const { AppError } = require('../utils/response');
const { ROLES } = require('../utils/roles');
const { BCRYPT_SALT_ROUNDS } = require('./authService');
const { recordAuditLog } = require('./auditService');

const formatDepartmentAdminRow = (row) => ({
  id: row.id,
  name: row.name,
  email: row.email,
  phone: row.phone,
  role: row.role,
  department_id: row.department_id,
  department: row.department_id
    ? {
        id: row.department_id,
        name: row.department_name,
        code: row.department_code,
        jurisdiction: row.department_jurisdiction,
        is_active: Boolean(row.department_is_active),
      }
    : null,
  is_active: row.is_active,
  created_by: row.created_by || null,
  deactivated_at: row.deactivated_at || null,
  deactivated_by: row.deactivated_by || null,
  open_assigned_issues_count:
    row.open_assigned_issues_count !== undefined
      ? Number(row.open_assigned_issues_count)
      : undefined,
  created_at: row.created_at,
  updated_at: row.updated_at,
});

const listDepartmentAdmins = async ({
  departmentId = undefined,
  isActive = undefined,
  search = undefined,
  page = 1,
  limit = 25,
} = {}) => {
  const safePage = Number(page) > 0 ? Number(page) : 1;
  const safeLimit = Number(limit) > 0 ? Math.min(Number(limit), 100) : 25;
  const offset = (safePage - 1) * safeLimit;

  const conditions = [`u.role = 'department_admin'`];
  const params = [];

  if (departmentId !== undefined && departmentId !== '') {
    params.push(Number(departmentId));
    conditions.push(`u.department_id = $${params.length}`);
  }

  if (isActive !== undefined && isActive !== '') {
    const activeBool = isActive === true || String(isActive).toLowerCase() === 'true';
    params.push(activeBool);
    conditions.push(`u.is_active = $${params.length}`);
  }

  if (search) {
    params.push(`%${String(search).trim()}%`);
    const p = `$${params.length}`;
    conditions.push(`(u.name ILIKE ${p} OR u.email ILIKE ${p} OR d.name ILIKE ${p})`);
  }

  const whereClause = `WHERE ${conditions.join(' AND ')}`;

  const countRes = await query(
    `SELECT COUNT(*)::INTEGER AS total
     FROM users u
     LEFT JOIN departments d ON d.id = u.department_id
     ${whereClause}`,
    params
  );

  const dataParams = [...params, safeLimit, offset];
  const { rows } = await query(
    `SELECT
       u.id,
       u.name,
       u.email,
       u.phone,
       u.role,
       u.department_id,
       u.is_active,
       u.created_by,
       u.deactivated_at,
       u.deactivated_by,
       u.created_at,
       u.updated_at,
       d.name AS department_name,
       d.code AS department_code,
       d.jurisdiction AS department_jurisdiction,
       d.is_active AS department_is_active,
       (
         SELECT COUNT(*)::INTEGER
         FROM issues i
         WHERE i.assigned_admin_id = u.id
           AND i.status IN ('Assigned', 'In Progress', 'Escalated')
       ) AS open_assigned_issues_count
     FROM users u
     INNER JOIN departments d ON d.id = u.department_id
     ${whereClause}
     ORDER BY u.is_active DESC, d.name ASC, u.name ASC
     LIMIT $${dataParams.length - 1}
     OFFSET $${dataParams.length}`,
    dataParams
  );

  return {
    items: rows.map(formatDepartmentAdminRow),
    pagination: {
      page: safePage,
      limit: safeLimit,
      total: countRes.rows[0].total,
    },
  };
};

const getDepartmentAdminById = async (adminId) => {
  const { rows } = await query(
    `SELECT
       u.id,
       u.name,
       u.email,
       u.phone,
       u.role,
       u.department_id,
       u.is_active,
       u.created_by,
       u.deactivated_at,
       u.deactivated_by,
       u.created_at,
       u.updated_at,
       d.name AS department_name,
       d.code AS department_code,
       d.jurisdiction AS department_jurisdiction,
       d.is_active AS department_is_active,
       (
         SELECT COUNT(*)::INTEGER
         FROM issues i
         WHERE i.assigned_admin_id = u.id
           AND i.status IN ('Assigned', 'In Progress', 'Escalated')
       ) AS open_assigned_issues_count
     FROM users u
     INNER JOIN departments d ON d.id = u.department_id
     WHERE u.id = $1 AND u.role = 'department_admin'
     LIMIT 1`,
    [adminId]
  );

  if (rows.length === 0) {
    throw new AppError('Department administrator account not found.', 404, 'DEPARTMENT_ADMIN_NOT_FOUND');
  }

  return formatDepartmentAdminRow(rows[0]);
};

/**
 * Super Administrator creates a new department_admin bound strictly to one active department.
 * Cannot create super_admin accounts through the API.
 */
const createDepartmentAdmin = async ({
  actorUser,
  name,
  email,
  password,
  phone = null,
  departmentId,
  ipAddress = null,
}) =>
  withTransaction(async (client) => {
    const normalizedEmail = String(email).trim().toLowerCase();

    const deptRes = await client.query(
      'SELECT id, name, code, jurisdiction, is_active FROM departments WHERE id = $1 LIMIT 1',
      [Number(departmentId)]
    );
    if (deptRes.rows.length === 0 || deptRes.rows[0].is_active !== true) {
      throw new AppError(
        'Selected department does not exist or is inactive.',
        400,
        'INVALID_DEPARTMENT'
      );
    }
    const department = deptRes.rows[0];

    const existing = await client.query(
      'SELECT id FROM users WHERE LOWER(email) = $1 LIMIT 1',
      [normalizedEmail]
    );
    if (existing.rows.length > 0) {
      throw new AppError(
        'An account with this email address already exists.',
        409,
        'EMAIL_ALREADY_REGISTERED'
      );
    }

    const passwordHash = await bcrypt.hash(password, BCRYPT_SALT_ROUNDS);

    const { rows } = await client.query(
      `INSERT INTO users (
         name, email, password_hash, phone, role, department_id, is_active, created_by
       )
       VALUES ($1, $2, $3, $4, 'department_admin', $5, TRUE, $6)
       RETURNING id, name, email, phone, role, department_id, is_active, created_by,
                 deactivated_at, deactivated_by, created_at, updated_at`,
      [
        name.trim(),
        normalizedEmail,
        passwordHash,
        phone ? phone.trim() : null,
        department.id,
        actorUser.id,
      ]
    );

    const created = rows[0];

    await recordAuditLog(
      {
        actorUserId: actorUser.id,
        actorRole: actorUser.role,
        action: 'DEPARTMENT_ADMIN_CREATED',
        targetType: 'user',
        targetId: created.id,
        departmentId: department.id,
        summary: `Created department administrator "${created.name}" (${created.email}) for ${department.name}.`,
        metadata: {
          email: created.email,
          department_id: department.id,
          department_code: department.code,
        },
        ipAddress,
      },
      client
    );

    return formatDepartmentAdminRow({
      ...created,
      department_name: department.name,
      department_code: department.code,
      department_jurisdiction: department.jurisdiction,
      department_is_active: department.is_active,
      open_assigned_issues_count: 0,
    });
  });

const updateDepartmentAdmin = async ({
  actorUser,
  adminId,
  payload = {},
  ipAddress = null,
}) =>
  withTransaction(async (client) => {
    const { rows: existingRows } = await client.query(
      `SELECT id, name, email, phone, role, department_id, is_active
       FROM users
       WHERE id = $1
       FOR UPDATE`,
      [adminId]
    );

    if (existingRows.length === 0 || existingRows[0].role !== ROLES.DEPARTMENT_ADMIN) {
      throw new AppError(
        'Department administrator account not found.',
        404,
        'DEPARTMENT_ADMIN_NOT_FOUND'
      );
    }

    const existing = existingRows[0];
    const updates = [];
    const params = [];
    const changedFields = {};
    let targetDepartmentId = existing.department_id;

    if (payload.name !== undefined) {
      params.push(String(payload.name).trim());
      updates.push(`name = $${params.length}`);
      changedFields.name = String(payload.name).trim();
    }

    if (payload.phone !== undefined) {
      const cleanPhone = payload.phone === null || payload.phone === '' ? null : String(payload.phone).trim();
      params.push(cleanPhone);
      updates.push(`phone = $${params.length}`);
      changedFields.phone = cleanPhone;
    }

    if (payload.email !== undefined) {
      const normalizedEmail = String(payload.email).trim().toLowerCase();
      if (normalizedEmail !== existing.email.toLowerCase()) {
        const dup = await client.query(
          'SELECT id FROM users WHERE LOWER(email) = $1 AND id <> $2 LIMIT 1',
          [normalizedEmail, adminId]
        );
        if (dup.rows.length > 0) {
          throw new AppError(
            'Another account is already registered with this email address.',
            409,
            'EMAIL_ALREADY_REGISTERED'
          );
        }
        params.push(normalizedEmail);
        updates.push(`email = $${params.length}`);
        changedFields.email = normalizedEmail;
      }
    }

    if (payload.password !== undefined && payload.password !== '') {
      const nextHash = await bcrypt.hash(String(payload.password), BCRYPT_SALT_ROUNDS);
      params.push(nextHash);
      updates.push(`password_hash = $${params.length}`);
      changedFields.password_reset = true;
    }

    if (payload.department_id !== undefined && Number(payload.department_id) !== existing.department_id) {
      const nextDeptId = Number(payload.department_id);
      const deptRes = await client.query(
        'SELECT id, name, is_active FROM departments WHERE id = $1 LIMIT 1',
        [nextDeptId]
      );
      if (deptRes.rows.length === 0 || deptRes.rows[0].is_active !== true) {
        throw new AppError(
          'Target department does not exist or is inactive.',
          400,
          'INVALID_DEPARTMENT'
        );
      }

      const openRes = await client.query(
        `SELECT id FROM issues
         WHERE assigned_admin_id = $1
           AND status IN ('Assigned', 'In Progress', 'Escalated')`,
        [adminId]
      );
      if (openRes.rows.length > 0) {
        throw new AppError(
          `Cannot move this department administrator to another department while they still have ${openRes.rows.length} open assigned complaint(s). Reassign those complaints first.`,
          409,
          'OPEN_ASSIGNMENTS_EXIST',
          { open_assigned_issue_ids: openRes.rows.map((r) => r.id) }
        );
      }

      params.push(nextDeptId);
      updates.push(`department_id = $${params.length}`);
      changedFields.previous_department_id = existing.department_id;
      changedFields.department_id = nextDeptId;
      targetDepartmentId = nextDeptId;
    }

    if (updates.length === 0) {
      throw new AppError('No valid fields provided to update.', 400, 'NO_UPDATE_FIELDS');
    }

    params.push(adminId);
    await client.query(
      `UPDATE users
       SET ${updates.join(', ')}, updated_at = NOW()
       WHERE id = $${params.length}`,
      params
    );

    await recordAuditLog(
      {
        actorUserId: actorUser.id,
        actorRole: actorUser.role,
        action: 'DEPARTMENT_ADMIN_UPDATED',
        targetType: 'user',
        targetId: adminId,
        departmentId: targetDepartmentId,
        summary: `Updated department administrator account #${adminId}.`,
        metadata: changedFields,
        ipAddress,
      },
      client
    );

    const { rows: fullRows } = await client.query(
      `SELECT
         u.id, u.name, u.email, u.phone, u.role, u.department_id, u.is_active,
         u.created_by, u.deactivated_at, u.deactivated_by, u.created_at, u.updated_at,
         d.name AS department_name, d.code AS department_code,
         d.jurisdiction AS department_jurisdiction, d.is_active AS department_is_active,
         (
           SELECT COUNT(*)::INTEGER FROM issues i
           WHERE i.assigned_admin_id = u.id
             AND i.status IN ('Assigned', 'In Progress', 'Escalated')
         ) AS open_assigned_issues_count
       FROM users u
       INNER JOIN departments d ON d.id = u.department_id
       WHERE u.id = $1`,
      [adminId]
    );

    return formatDepartmentAdminRow(fullRows[0]);
  });

const setDepartmentAdminActiveStatus = async ({
  actorUser,
  adminId,
  isActive,
  reason = null,
  ipAddress = null,
}) =>
  withTransaction(async (client) => {
    const { rows: existingRows } = await client.query(
      `SELECT u.id, u.name, u.email, u.role, u.department_id, u.is_active,
              d.name AS department_name, d.code AS department_code,
              d.jurisdiction AS department_jurisdiction, d.is_active AS department_is_active
       FROM users u
       INNER JOIN departments d ON d.id = u.department_id
       WHERE u.id = $1
       FOR UPDATE OF u`,
      [adminId]
    );

    if (existingRows.length === 0 || existingRows[0].role !== ROLES.DEPARTMENT_ADMIN) {
      throw new AppError(
        'Department administrator account not found.',
        404,
        'DEPARTMENT_ADMIN_NOT_FOUND'
      );
    }

    const existing = existingRows[0];

    if (isActive && existing.department_is_active !== true) {
      throw new AppError(
        'Cannot activate a department administrator whose assigned department is inactive. Activate the department first.',
        400,
        'DEPARTMENT_INACTIVE'
      );
    }

    const cleanReason = reason ? String(reason).trim() : null;

    const { rows: updatedRows } = await client.query(
      `UPDATE users
       SET is_active = $1::BOOLEAN,
           deactivated_at = CASE WHEN $1::BOOLEAN = FALSE THEN NOW() ELSE NULL END,
           deactivated_by = CASE WHEN $1::BOOLEAN = FALSE THEN $2::INTEGER ELSE NULL END,
           updated_at = NOW()
       WHERE id = $3::INTEGER
       RETURNING id, name, email, phone, role, department_id, is_active,
                 created_by, deactivated_at, deactivated_by, created_at, updated_at`,
      [Boolean(isActive), actorUser.id, adminId]
    );

    const openRes = await client.query(
      `SELECT id, complaint_reference, status
       FROM issues
       WHERE assigned_admin_id = $1
         AND status IN ('Assigned', 'In Progress', 'Escalated')
       ORDER BY id ASC`,
      [adminId]
    );

    await recordAuditLog(
      {
        actorUserId: actorUser.id,
        actorRole: actorUser.role,
        action: isActive ? 'DEPARTMENT_ADMIN_ACTIVATED' : 'DEPARTMENT_ADMIN_DEACTIVATED',
        targetType: 'user',
        targetId: adminId,
        departmentId: existing.department_id,
        summary: `${isActive ? 'Activated' : 'Deactivated'} department administrator "${existing.name}" (${existing.email}).`,
        metadata: {
          previous_is_active: existing.is_active,
          new_is_active: Boolean(isActive),
          reason: cleanReason,
          open_assigned_issues_count: openRes.rows.length,
        },
        ipAddress,
      },
      client
    );

    return {
      ...formatDepartmentAdminRow({
        ...updatedRows[0],
        department_name: existing.department_name,
        department_code: existing.department_code,
        department_jurisdiction: existing.department_jurisdiction,
        department_is_active: existing.department_is_active,
        open_assigned_issues_count: openRes.rows.length,
      }),
      open_assigned_issues: openRes.rows,
    };
  });

module.exports = {
  listDepartmentAdmins,
  getDepartmentAdminById,
  createDepartmentAdmin,
  updateDepartmentAdmin,
  setDepartmentAdminActiveStatus,
};
