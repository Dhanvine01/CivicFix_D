const express = require('express');
const departmentController = require('../controllers/departmentController');
const { authenticate, optionalAuthenticate } = require('../middleware/authMiddleware');
const { requireSuperAdmin, requireAnyAdmin } = require('../middleware/roleMiddleware');
const { handleValidationErrors } = require('../middleware/validateMiddleware');
const {
  idParamValidator,
  departmentCreateValidator,
  departmentUpdateValidator,
} = require('../utils/validators');

const router = express.Router();

// Public-safe active departments directory (super_admin may optionally pass include_inactive=true)
router.get('/', optionalAuthenticate, departmentController.listDepartments);

// Protected department administrative routes
router.use(authenticate);

// Super-Admin-only department creation & updates
router.post(
  '/',
  requireSuperAdmin,
  departmentCreateValidator,
  handleValidationErrors,
  departmentController.createDepartment
);

router.put(
  '/:id',
  requireSuperAdmin,
  departmentUpdateValidator,
  handleValidationErrors,
  departmentController.updateDepartment
);

// Department performance analytics (super_admin: any dept; department_admin: strictly own dept)
router.get(
  '/:id/analytics',
  requireAnyAdmin,
  idParamValidator,
  handleValidationErrors,
  departmentController.getDepartmentAnalytics
);

module.exports = router;
