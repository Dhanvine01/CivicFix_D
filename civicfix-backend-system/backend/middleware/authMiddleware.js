const jwt = require('jsonwebtoken');
const env = require('../config/env');
const { query } = require('../config/db');
const { AppError } = require('../utils/response');
const { ACTIVE_ROLES, ROLES } = require('../utils/roles');
const { authorize } = require('./roleMiddleware');

const loadAuthenticatedUserFromToken = async (token) => {
  let decoded;
  try {
    decoded = jwt.verify(token, env.jwtSecret);
  } catch (jwtErr) {
    const code = jwtErr.name === 'TokenExpiredError' ? 'TOKEN_EXPIRED' : 'INVALID_TOKEN';
    const message =
      jwtErr.name === 'TokenExpiredError'
        ? 'Authentication token has expired. Please log in again.'
        : 'Invalid authentication token.';
    throw new AppError(message, 401, code);
  }

  const userId = Number(decoded.sub || decoded.id);
  if (!Number.isInteger(userId) || userId <= 0) {
    throw new AppError('Invalid authentication token payload.', 401, 'INVALID_TOKEN');
  }

  const { rows } = await query(
    `SELECT
       u.id,
       u.name,
       u.email,
       u.phone,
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
     WHERE u.id = $1
     LIMIT 1`,
    [userId]
  );

  if (rows.length === 0) {
    throw new AppError('User account no longer exists.', 401, 'UNAUTHORIZED');
  }

  const record = rows[0];

  if (record.legacy_role_migration_required || record.role === 'admin') {
    throw new AppError(
      'This legacy administrator account is paused pending explicit role mapping via the server CLI (npm run migrate-admin).',
      403,
      'LEGACY_ADMIN_MIGRATION_REQUIRED'
    );
  }

  if (!record.is_active) {
    throw new AppError(
      'Your account has been deactivated. Please contact an administrator.',
      403,
      'ACCOUNT_INACTIVE'
    );
  }

  if (!ACTIVE_ROLES.includes(record.role)) {
    throw new AppError(
      'Account role is not authorized for active access.',
      403,
      'INVALID_USER_ROLE'
    );
  }

  if (record.role === ROLES.DEPARTMENT_ADMIN) {
    if (!record.department_id || record.department_is_active !== true) {
      throw new AppError(
        'Your assigned department is missing or inactive. Access has been suspended.',
        403,
        'DEPARTMENT_INACTIVE'
      );
    }
  }

  return {
    id: record.id,
    name: record.name,
    email: record.email,
    phone: record.phone,
    role: record.role,
    department_id: record.department_id || null,
    department: record.department_id
      ? {
          id: record.department_id,
          name: record.department_name,
          code: record.department_code,
          jurisdiction: record.department_jurisdiction,
          is_active: Boolean(record.department_is_active),
        }
      : null,
    is_active: record.is_active,
    created_at: record.created_at,
    updated_at: record.updated_at,
  };
};

/**
 * Verifies the Bearer JWT token and loads live user + department status directly
 * from PostgreSQL on every request.
 */
const authenticate = async (req, res, next) => {
  try {
    const authHeader = req.headers.authorization;
    if (!authHeader || !authHeader.startsWith('Bearer ')) {
      return next(new AppError('Authentication token is required.', 401, 'UNAUTHORIZED'));
    }

    const token = authHeader.slice(7).trim();
    if (!token) {
      return next(new AppError('Authentication token is missing.', 401, 'UNAUTHORIZED'));
    }

    req.user = await loadAuthenticatedUserFromToken(token);
    return next();
  } catch (err) {
    return next(err);
  }
};

/**
 * Optional authentication for public endpoints that enrich responses or authorize private records
 * when a valid Bearer token is present.
 */
const optionalAuthenticate = async (req, res, next) => {
  try {
    const authHeader = req.headers.authorization;
    if (!authHeader || !authHeader.startsWith('Bearer ')) {
      req.user = null;
      return next();
    }
    const token = authHeader.slice(7).trim();
    if (!token) {
      req.user = null;
      return next();
    }
    req.user = await loadAuthenticatedUserFromToken(token);
    return next();
  } catch (_err) {
    req.user = null;
    return next();
  }
};

module.exports = {
  authenticate,
  optionalAuthenticate,
  authorize,
};
