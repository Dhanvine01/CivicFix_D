const bcrypt = require('bcrypt');
const jwt = require('jsonwebtoken');
const env = require('../config/env');
const { query } = require('../config/db');
const { AppError } = require('../utils/response');
const { ROLES, ACTIVE_ROLES, getRoleCapabilities } = require('../utils/roles');

const BCRYPT_SALT_ROUNDS = 12;

const sanitizeUser = (row) => ({
  id: row.id,
  name: row.name,
  email: row.email,
  phone: row.phone,
  profile_photo_path: row.profile_photo_path || null,
  locality: row.locality || null,
  manual_trust_status: row.manual_trust_status || 'unverified',
  is_manually_trusted: row.manual_trust_status === 'trusted',
  manual_trust_reason: row.manual_trust_reason || null,
  manual_trust_updated_at: row.manual_trust_updated_at || null,
  role: row.role,
  department_id: row.department_id || null,
  department: row.department_id
    ? {
        id: row.department_id,
        name: row.department_name || null,
        code: row.department_code || null,
        jurisdiction: row.department_jurisdiction || null,
        is_active:
          row.department_is_active !== undefined ? Boolean(row.department_is_active) : true,
      }
    : null,
  capabilities: getRoleCapabilities(row.role),
  is_active: row.is_active,
  created_at: row.created_at,
  updated_at: row.updated_at,
});

const signAccessToken = (user) =>
  jwt.sign(
    {
      sub: user.id,
      role: user.role,
      email: user.email,
      department_id: user.department_id || null,
    },
    env.jwtSecret,
    {
      expiresIn: env.jwtExpiresIn,
    }
  );

const USER_WITH_DEPT_SELECT = `
  SELECT
    u.id,
    u.name,
    u.email,
    u.password_hash,
    u.phone,
    u.profile_photo_path,
    u.locality,
    u.manual_trust_status,
    u.manual_trust_reason,
    u.manual_trust_updated_at,
    u.role,
    u.department_id,
    u.is_active,
    u.legacy_role_migration_required,
    u.created_at,
    u.updated_at,
    d.name AS department_name,
    d.code AS department_code,
    d.jurisdiction AS department_jurisdiction,
    d.is_active AS department_is_active
  FROM users u
  LEFT JOIN departments d ON d.id = u.department_id
`;

/**
 * Registers a new citizen account. Public administrator registration is strictly
 * disallowed; role is always fixed to 'citizen' and department_id is NULL.
 */
const registerCitizen = async ({ name, email, password, phone = null }) => {
  const normalizedEmail = email.trim().toLowerCase();

  const existing = await query(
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

  const { rows } = await query(
    `INSERT INTO users (name, email, password_hash, phone, role, department_id, is_active)
     VALUES ($1, $2, $3, $4, 'citizen', NULL, TRUE)
     RETURNING id, name, email, phone, role, department_id, is_active, created_at, updated_at`,
    [name.trim(), normalizedEmail, passwordHash, phone ? phone.trim() : null]
  );

  const user = sanitizeUser(rows[0]);
  const token = signAccessToken(user);

  return {
    token,
    token_type: 'Bearer',
    expires_in: env.jwtExpiresIn,
    user,
  };
};

/**
 * Authenticates citizen, department_admin, or super_admin using email and password.
 * Strictly blocks quarantined legacy 'admin' accounts, inactive users, and
 * department administrators whose bound department is inactive.
 */
const loginUser = async ({ email, password }) => {
  const normalizedEmail = email.trim().toLowerCase();

  const { rows } = await query(
    `${USER_WITH_DEPT_SELECT}
     WHERE LOWER(u.email) = $1
     LIMIT 1`,
    [normalizedEmail]
  );

  if (rows.length === 0) {
    throw new AppError('Invalid email or password.', 401, 'INVALID_CREDENTIALS');
  }

  const record = rows[0];
  const passwordMatches = await bcrypt.compare(password, record.password_hash);
  if (!passwordMatches) {
    throw new AppError('Invalid email or password.', 401, 'INVALID_CREDENTIALS');
  }

  if (record.legacy_role_migration_required || record.role === 'admin') {
    throw new AppError(
      'This legacy administrator account is paused pending explicit role mapping. Run the server CLI (npm run migrate-admin) to assign it to super_admin or department_admin.',
      403,
      'LEGACY_ADMIN_MIGRATION_REQUIRED'
    );
  }

  if (!record.is_active) {
    throw new AppError(
      'This account is inactive. Please contact an administrator.',
      403,
      'ACCOUNT_INACTIVE'
    );
  }

  if (!ACTIVE_ROLES.includes(record.role)) {
    throw new AppError(
      'This account role is not authorized for login.',
      403,
      'INVALID_USER_ROLE'
    );
  }

  if (record.role === ROLES.DEPARTMENT_ADMIN) {
    if (!record.department_id || record.department_is_active !== true) {
      throw new AppError(
        'Your assigned department is missing or inactive. Please contact a Super Administrator.',
        403,
        'DEPARTMENT_INACTIVE'
      );
    }
  }

  const user = sanitizeUser(record);
  const token = signAccessToken(user);

  return {
    token,
    token_type: 'Bearer',
    expires_in: env.jwtExpiresIn,
    user,
  };
};

const getUserProfile = async (userId) => {
  const { rows } = await query(
    `${USER_WITH_DEPT_SELECT}
     WHERE u.id = $1
     LIMIT 1`,
    [userId]
  );

  if (rows.length === 0) {
    throw new AppError('User not found.', 404, 'USER_NOT_FOUND');
  }

  return sanitizeUser(rows[0]);
};

const updateUserProfile = async (userId, { name, phone, current_password, new_password }) => {
  const { rows: existingRows } = await query(
    `SELECT id, name, email, password_hash, phone, role, department_id, is_active
     FROM users
     WHERE id = $1
     LIMIT 1`,
    [userId]
  );

  if (existingRows.length === 0) {
    throw new AppError('User not found.', 404, 'USER_NOT_FOUND');
  }

  const currentUser = existingRows[0];
  const updates = [];
  const params = [];

  if (name !== undefined) {
    params.push(name.trim());
    updates.push(`name = $${params.length}`);
  }

  if (phone !== undefined) {
    params.push(phone === null || phone === '' ? null : phone.trim());
    updates.push(`phone = $${params.length}`);
  }

  if (new_password !== undefined) {
    if (!current_password) {
      throw new AppError(
        'current_password is required when changing your password.',
        400,
        'CURRENT_PASSWORD_REQUIRED'
      );
    }

    const matches = await bcrypt.compare(current_password, currentUser.password_hash);
    if (!matches) {
      throw new AppError('Current password is incorrect.', 400, 'INCORRECT_PASSWORD');
    }

    const nextHash = await bcrypt.hash(new_password, BCRYPT_SALT_ROUNDS);
    params.push(nextHash);
    updates.push(`password_hash = $${params.length}`);
  }

  if (updates.length === 0) {
    return getUserProfile(userId);
  }

  params.push(userId);
  await query(
    `UPDATE users
     SET ${updates.join(', ')}, updated_at = NOW()
     WHERE id = $${params.length}`,
    params
  );

  return getUserProfile(userId);
};

module.exports = {
  BCRYPT_SALT_ROUNDS,
  sanitizeUser,
  registerCitizen,
  loginUser,
  getUserProfile,
  updateUserProfile,
};
