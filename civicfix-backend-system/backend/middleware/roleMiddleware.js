const { AppError } = require('../utils/response');
const { ROLES, ADMIN_ROLES } = require('../utils/roles');

/**
 * Role-based access control middleware.
 * Example: authorize(ROLES.SUPER_ADMIN) or authorize(ROLES.SUPER_ADMIN, ROLES.DEPARTMENT_ADMIN)
 */
const authorize = (...allowedRoles) => (req, res, next) => {
  if (!req.user) {
    return next(new AppError('Authentication required.', 401, 'UNAUTHORIZED'));
  }

  if (!allowedRoles.includes(req.user.role)) {
    return next(
      new AppError(
        'You do not have permission to access this resource.',
        403,
        'FORBIDDEN'
      )
    );
  }

  if (req.user.role === ROLES.DEPARTMENT_ADMIN) {
    if (!req.user.department_id || !req.user.department || !req.user.department.is_active) {
      return next(
        new AppError(
          'Department administrator must be bound to an active department.',
          403,
          'DEPARTMENT_INACTIVE'
        )
      );
    }
  }

  return next();
};

const requireSuperAdmin = authorize(ROLES.SUPER_ADMIN);
const requireDepartmentAdmin = authorize(ROLES.DEPARTMENT_ADMIN);
const requireAnyAdmin = authorize(...ADMIN_ROLES);
const requireCitizen = authorize(ROLES.CITIZEN);

module.exports = {
  authorize,
  requireSuperAdmin,
  requireDepartmentAdmin,
  requireAnyAdmin,
  requireCitizen,
};
