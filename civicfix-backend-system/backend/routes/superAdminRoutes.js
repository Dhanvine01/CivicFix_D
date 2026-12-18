const express = require('express');
const superAdminController = require('../controllers/superAdminController');
const { authenticate } = require('../middleware/authMiddleware');
const { requireSuperAdmin } = require('../middleware/roleMiddleware');
const { handleValidationErrors } = require('../middleware/validateMiddleware');
const {
  idParamValidator,
  paginationAndIssueQueryValidator,
  superAdminAssignValidator,
  superAdminReassignValidator,
  superAdminRejectValidator,
  createDepartmentAdminValidator,
  updateDepartmentAdminValidator,
  departmentCreateValidator,
  departmentUpdateValidator,
  auditLogQueryValidator,
} = require('../utils/validators');

const router = express.Router();

// Strictly restricted to active Super Administrators
router.use(authenticate, requireSuperAdmin);

// Global Dashboard, Escalations, Overdue & Analytics
router.get('/dashboard', superAdminController.getDashboard);
router.get('/analytics/departments', superAdminController.getDepartmentAnalytics);
router.get(
  '/escalations',
  paginationAndIssueQueryValidator,
  handleValidationErrors,
  superAdminController.getEscalations
);
router.get(
  '/overdue',
  paginationAndIssueQueryValidator,
  handleValidationErrors,
  superAdminController.getOverdueIssues
);

// Unassigned Queue, Global Complaint Registry & Triage Workflow
router.get(
  '/issues/unassigned',
  paginationAndIssueQueryValidator,
  handleValidationErrors,
  superAdminController.getUnassignedIssues
);
router.get(
  '/issues',
  paginationAndIssueQueryValidator,
  handleValidationErrors,
  superAdminController.getAllIssues
);
router.get(
  '/issues/:id',
  idParamValidator,
  handleValidationErrors,
  superAdminController.getIssueDetail
);
router.post(
  '/issues/:id/verify',
  idParamValidator,
  handleValidationErrors,
  superAdminController.verifyIssue
);
router.post(
  '/issues/:id/assign',
  superAdminAssignValidator,
  handleValidationErrors,
  superAdminController.assignIssue
);
router.post(
  '/issues/:id/assign-department',
  superAdminAssignValidator,
  handleValidationErrors,
  superAdminController.assignIssue
);
router.patch(
  '/issues/:id/status',
  idParamValidator,
  handleValidationErrors,
  superAdminController.updateIssueStatus
);
router.put(
  '/issues/:id/status',
  idParamValidator,
  handleValidationErrors,
  superAdminController.updateIssueStatus
);
router.post(
  '/issues/:id/reassign',
  superAdminReassignValidator,
  handleValidationErrors,
  superAdminController.reassignIssue
);
router.post(
  '/issues/:id/reject',
  superAdminRejectValidator,
  handleValidationErrors,
  superAdminController.rejectIssue
);

// Department Administrator Account Lifecycle Management
router.get('/department-admins', superAdminController.listDepartmentAdmins);
router.post(
  '/department-admins',
  createDepartmentAdminValidator,
  handleValidationErrors,
  superAdminController.createDepartmentAdmin
);
router.get(
  '/department-admins/:id',
  idParamValidator,
  handleValidationErrors,
  superAdminController.getDepartmentAdmin
);
router.patch(
  '/department-admins/:id',
  updateDepartmentAdminValidator,
  handleValidationErrors,
  superAdminController.updateDepartmentAdmin
);
router.patch(
  '/department-admins/:id/activate',
  idParamValidator,
  handleValidationErrors,
  superAdminController.activateDepartmentAdmin
);
router.patch(
  '/department-admins/:id/deactivate',
  idParamValidator,
  handleValidationErrors,
  superAdminController.deactivateDepartmentAdmin
);

// Department Management
router.get('/departments', superAdminController.listDepartments);
router.post(
  '/departments',
  departmentCreateValidator,
  handleValidationErrors,
  superAdminController.createDepartment
);
router.patch(
  '/departments/:id',
  departmentUpdateValidator,
  handleValidationErrors,
  superAdminController.updateDepartment
);

// Global Moderation Queue
router.get('/moderation/reports', superAdminController.getModerationReports);

// Administrative Audit Trail & Hash-Chain Integrity Verification
router.get(
  '/audit-logs/verify',
  superAdminController.verifyAuditChain
);
router.get(
  '/audit-logs',
  auditLogQueryValidator,
  handleValidationErrors,
  superAdminController.getAuditLogs
);

// Citizen Management Directory & Manual Trust Verification (Super Admin only)
router.get('/users', superAdminController.listUsersDirectory);
router.get('/users/:id', idParamValidator, handleValidationErrors, superAdminController.getCitizenProfile);
router.post('/users/:id/trust', idParamValidator, handleValidationErrors, superAdminController.updateCitizenTrustStatus);

// Government Recognition Categories, Candidate Evaluation & Certificates (Super Admin only)
router.get('/recognition-categories', superAdminController.listRecognitionCategories);
router.post('/recognition-categories', superAdminController.createRecognitionCategory);
router.patch('/recognition-categories/:id', idParamValidator, handleValidationErrors, superAdminController.updateRecognitionCategory);

router.get('/recognitions/candidates/compare', superAdminController.compareRecognitionCandidates);
router.get('/recognitions', superAdminController.listRecognitions);
router.post('/recognitions/nominate', superAdminController.nominateCitizenForRecognition);
router.post('/recognitions/:id/decide', idParamValidator, handleValidationErrors, superAdminController.decideOrAwardRecognition);
router.get('/recognitions/:id/certificate.pdf', idParamValidator, handleValidationErrors, superAdminController.downloadRecognitionCertificate);

module.exports = router;
