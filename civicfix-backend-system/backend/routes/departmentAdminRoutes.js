const express = require('express');
const departmentAdminController = require('../controllers/departmentAdminController');
const { authenticate } = require('../middleware/authMiddleware');
const { requireDepartmentAdmin } = require('../middleware/roleMiddleware');
const { uploadResolutionImage } = require('../middleware/uploadMiddleware');
const { handleValidationErrors } = require('../middleware/validateMiddleware');
const {
  idParamValidator,
  paginationAndIssueQueryValidator,
  departmentAdminEscalateValidator,
  auditLogQueryValidator,
} = require('../utils/validators');

const router = express.Router();

// Strictly restricted to active Department Administrators bound to an active department
router.use(authenticate, requireDepartmentAdmin);

// Department-scoped Dashboard & Analytics
router.get('/dashboard', departmentAdminController.getDashboard);
router.get('/analytics', departmentAdminController.getDepartmentAnalytics);

// Strictly Department-Scoped Complaints & Permitted Workflow Actions
router.get(
  '/issues',
  paginationAndIssueQueryValidator,
  handleValidationErrors,
  departmentAdminController.getDepartmentIssues
);
router.get(
  '/issues/:id',
  idParamValidator,
  handleValidationErrors,
  departmentAdminController.getDepartmentIssueDetail
);
router.patch(
  '/issues/:id/start',
  idParamValidator,
  handleValidationErrors,
  departmentAdminController.startWork
);
router.post(
  '/issues/:id/resolve',
  idParamValidator,
  handleValidationErrors,
  uploadResolutionImage,
  departmentAdminController.resolveIssueWithEvidence
);
router.patch(
  '/issues/:id/escalate',
  departmentAdminEscalateValidator,
  handleValidationErrors,
  departmentAdminController.escalateIssue
);
router.patch(
  '/issues/:id/status',
  idParamValidator,
  handleValidationErrors,
  departmentAdminController.updateIssueStatus
);
router.put(
  '/issues/:id/status',
  idParamValidator,
  handleValidationErrors,
  departmentAdminController.updateIssueStatus
);

// Department-scoped Administrative Audit History (read-only)
router.get(
  '/audit-logs',
  auditLogQueryValidator,
  handleValidationErrors,
  departmentAdminController.getDepartmentAuditLogs
);

module.exports = router;
