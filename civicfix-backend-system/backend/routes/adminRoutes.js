const express = require('express');
const adminController = require('../controllers/adminController');
const { authenticate } = require('../middleware/authMiddleware');
const { requireAnyAdmin, requireSuperAdmin } = require('../middleware/roleMiddleware');
const { uploadResolutionImage } = require('../middleware/uploadMiddleware');
const { handleValidationErrors } = require('../middleware/validateMiddleware');
const {
  idParamValidator,
  adminUpdateStatusValidator,
  adminAssignDepartmentValidator,
  superAdminReassignValidator,
  superAdminRejectValidator,
  adminPriorityFactorsValidator,
  paginationAndIssueQueryValidator,
  moderateCommentValidator,
  reviewReportValidator,
  auditLogQueryValidator,
} = require('../utils/validators');

const router = express.Router();

// Protect all /api/admin/* routes with live DB auth + either super_admin or department_admin role.
// Department Administrators are strictly SQL-isolated to req.user.department_id on all shared routes,
// while Super-Admin-only governance endpoints explicitly enforce requireSuperAdmin.
router.use(authenticate, requireAnyAdmin);

// Dashboard real-time PostgreSQL statistics (global for super_admin, own dept for department_admin)
router.get('/dashboard', adminController.getDashboard);

// Complaints listing (global for super_admin, strictly own dept for department_admin)
router.get(
  '/issues',
  paginationAndIssueQueryValidator,
  handleValidationErrors,
  adminController.getAllIssues
);

// Static sub-routes MUST be registered BEFORE /issues/:id
router.get(
  '/issues/overdue',
  paginationAndIssueQueryValidator,
  handleValidationErrors,
  adminController.getOverdueIssues
);

router.get(
  '/issues/escalated',
  paginationAndIssueQueryValidator,
  handleValidationErrors,
  adminController.getEscalatedIssues
);

// Single complaint full administrative detail (department-isolated for department_admin)
router.get(
  '/issues/:id',
  idParamValidator,
  handleValidationErrors,
  adminController.getIssueDetail
);

// Role-enforced workflow transitions (department_admin cannot bypass verification or assign)
router.put(
  '/issues/:id/status',
  adminUpdateStatusValidator,
  handleValidationErrors,
  adminController.updateIssueStatus
);

// Super-Admin-only triage: verify, assign, reassign, reject
router.post(
  '/issues/:id/verify',
  requireSuperAdmin,
  idParamValidator,
  handleValidationErrors,
  adminController.verifyIssue
);

router.post(
  '/issues/:id/assign',
  requireSuperAdmin,
  adminAssignDepartmentValidator,
  handleValidationErrors,
  adminController.assignDepartment
);

router.post(
  '/issues/:id/reassign',
  requireSuperAdmin,
  superAdminReassignValidator,
  handleValidationErrors,
  adminController.reassignDepartment
);

router.post(
  '/issues/:id/reject',
  requireSuperAdmin,
  superAdminRejectValidator,
  handleValidationErrors,
  adminController.rejectIssue
);

// After-resolution photographic evidence upload (department-isolated for department_admin)
router.post(
  '/issues/:id/evidence',
  idParamValidator,
  handleValidationErrors,
  uploadResolutionImage,
  adminController.uploadResolutionEvidence
);

// Super-Admin-only server-side priority factor adjustment
router.put(
  '/issues/:id/priority-factors',
  requireSuperAdmin,
  adminPriorityFactorsValidator,
  handleValidationErrors,
  adminController.updatePriorityFactors
);

// Super-Admin-only global CivicFeed comment & content moderation
router.get('/moderation/reports', requireSuperAdmin, adminController.getModerationReports);

router.put(
  '/moderation/comments/:commentId',
  requireSuperAdmin,
  moderateCommentValidator,
  handleValidationErrors,
  adminController.moderateComment
);

router.put(
  '/moderation/reports/:reportId',
  requireSuperAdmin,
  reviewReportValidator,
  handleValidationErrors,
  adminController.reviewModerationReport
);

// Administrative audit trail (department-scoped for department_admin; verify is super_admin-only)
router.get('/audit-logs/verify', requireSuperAdmin, adminController.verifyAuditChain);
router.get(
  '/audit-logs',
  auditLogQueryValidator,
  handleValidationErrors,
  adminController.getAuditLogs
);

module.exports = router;
