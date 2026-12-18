const adminService = require('../services/adminService');
const departmentService = require('../services/departmentService');
const departmentAdminAccountService = require('../services/departmentAdminAccountService');
const feedService = require('../services/feedService');
const auditService = require('../services/auditService');
const citizenGovernanceService = require('../services/citizenGovernanceService');
const { sendSuccess, sendCreated, sendPaginated } = require('../utils/response');

const getDashboard = async (req, res, next) => {
  try {
    const stats = await adminService.getDashboardStats(req.user);
    return sendSuccess(res, stats, 'Super Administrator dashboard statistics retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const getUnassignedIssues = async (req, res, next) => {
  try {
    const { items, pagination } = await adminService.listUnassignedIssues(req.user, req.query);
    return sendPaginated(
      res,
      items,
      pagination,
      'Unassigned complaint queue retrieved successfully.'
    );
  } catch (err) {
    return next(err);
  }
};

const getAllIssues = async (req, res, next) => {
  try {
    const { items, pagination } = await adminService.listAdminIssues(req.user, req.query);
    return sendPaginated(res, items, pagination, 'All complaints retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const getIssueDetail = async (req, res, next) => {
  try {
    const detail = await adminService.getAdminIssueDetail(Number(req.params.id), req.user);
    return sendSuccess(res, detail, 'Complaint administrative details retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const verifyIssue = async (req, res, next) => {
  try {
    const updated = await adminService.verifyIssue({
      issueId: Number(req.params.id),
      adminUser: req.user,
      remarks: req.body.remarks,
      ipAddress: req.ip,
    });
    return sendSuccess(res, updated, 'Complaint verified successfully.');
  } catch (err) {
    return next(err);
  }
};

const assignIssue = async (req, res, next) => {
  try {
    const assignedAdminId = req.body.assigned_admin_id || req.body.assigned_to_user_id;
    const updated = await adminService.assignIssueToDepartment({
      issueId: Number(req.params.id),
      adminUser: req.user,
      departmentId: Number(req.body.department_id),
      assignedAdminId: assignedAdminId ? Number(assignedAdminId) : null,
      remarks: req.body.remarks,
      requireAdmin: true,
      ipAddress: req.ip,
    });
    return sendSuccess(
      res,
      updated,
      'Complaint assigned to department and department administrator successfully.'
    );
  } catch (err) {
    return next(err);
  }
};

const reassignIssue = async (req, res, next) => {
  try {
    const assignedAdminId = req.body.assigned_admin_id || req.body.assigned_to_user_id;
    const updated = await adminService.reassignIssue({
      issueId: Number(req.params.id),
      adminUser: req.user,
      departmentId: Number(req.body.department_id),
      assignedAdminId: Number(assignedAdminId),
      reason: req.body.reason,
      remarks: req.body.remarks,
      ipAddress: req.ip,
    });
    return sendSuccess(res, updated, 'Complaint reassigned atomically.');
  } catch (err) {
    return next(err);
  }
};

const rejectIssue = async (req, res, next) => {
  try {
    const updated = await adminService.rejectIssue({
      issueId: Number(req.params.id),
      adminUser: req.user,
      reason: req.body.reason || req.body.remarks,
      ipAddress: req.ip,
    });
    return sendSuccess(res, updated, 'Complaint rejected.');
  } catch (err) {
    return next(err);
  }
};

const updateIssueStatus = async (req, res, next) => {
  try {
    const updated = await adminService.updateIssueStatus({
      issueId: Number(req.params.id),
      adminUser: req.user,
      newStatus: req.body.status,
      remarks: req.body.remarks,
      ipAddress: req.ip,
    });
    return sendSuccess(res, updated, `Complaint status updated to ${req.body.status}.`);
  } catch (err) {
    return next(err);
  }
};

const getEscalations = async (req, res, next) => {
  try {
    const { items, pagination } = await adminService.getEscalatedIssues(req.user, req.query);
    return sendPaginated(res, items, pagination, 'Escalated complaints retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const getOverdueIssues = async (req, res, next) => {
  try {
    const { items, pagination, escalation_threshold_hours } = await adminService.getOverdueIssues(
      req.user,
      req.query
    );
    return sendPaginated(
      res,
      items,
      pagination,
      'Overdue complaints retrieved successfully.',
      { escalation_threshold_hours }
    );
  } catch (err) {
    return next(err);
  }
};

// Department Administrator Account Management
const listDepartmentAdmins = async (req, res, next) => {
  try {
    const { items, pagination } = await departmentAdminAccountService.listDepartmentAdmins({
      departmentId: req.query.department_id,
      isActive: req.query.is_active,
      search: req.query.search,
      page: req.query.page,
      limit: req.query.limit,
    });
    return sendPaginated(
      res,
      items,
      pagination,
      'Department administrator accounts retrieved successfully.'
    );
  } catch (err) {
    return next(err);
  }
};

const getDepartmentAdmin = async (req, res, next) => {
  try {
    const account = await departmentAdminAccountService.getDepartmentAdminById(
      Number(req.params.id)
    );
    return sendSuccess(res, account, 'Department administrator account retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const createDepartmentAdmin = async (req, res, next) => {
  try {
    const created = await departmentAdminAccountService.createDepartmentAdmin({
      actorUser: req.user,
      name: req.body.name,
      email: req.body.email,
      password: req.body.password,
      phone: req.body.phone,
      departmentId: Number(req.body.department_id),
      ipAddress: req.ip,
    });
    return sendCreated(res, created, 'Department administrator account created successfully.');
  } catch (err) {
    return next(err);
  }
};

const updateDepartmentAdmin = async (req, res, next) => {
  try {
    const updated = await departmentAdminAccountService.updateDepartmentAdmin({
      actorUser: req.user,
      adminId: Number(req.params.id),
      payload: req.body,
      ipAddress: req.ip,
    });
    return sendSuccess(res, updated, 'Department administrator account updated successfully.');
  } catch (err) {
    return next(err);
  }
};

const activateDepartmentAdmin = async (req, res, next) => {
  try {
    const updated = await departmentAdminAccountService.setDepartmentAdminActiveStatus({
      actorUser: req.user,
      adminId: Number(req.params.id),
      isActive: true,
      reason: req.body ? req.body.reason : null,
      ipAddress: req.ip,
    });
    return sendSuccess(res, updated, 'Department administrator account activated.');
  } catch (err) {
    return next(err);
  }
};

const deactivateDepartmentAdmin = async (req, res, next) => {
  try {
    const updated = await departmentAdminAccountService.setDepartmentAdminActiveStatus({
      actorUser: req.user,
      adminId: Number(req.params.id),
      isActive: false,
      reason: req.body ? req.body.reason : null,
      ipAddress: req.ip,
    });
    return sendSuccess(res, updated, 'Department administrator account deactivated.');
  } catch (err) {
    return next(err);
  }
};

// Department Management & Global Analytics
const listDepartments = async (req, res, next) => {
  try {
    const includeInactive =
      req.query.include_inactive === undefined
        ? true
        : String(req.query.include_inactive).toLowerCase() === 'true';
    const departments = await departmentService.listDepartments({
      includeInactive,
      jurisdiction: req.query.jurisdiction,
    });
    return sendSuccess(res, departments, 'Departments retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const createDepartment = async (req, res, next) => {
  try {
    const created = await departmentService.createDepartment(req.body, req.user, req.ip);
    return sendCreated(res, created, 'Department created successfully.');
  } catch (err) {
    return next(err);
  }
};

const updateDepartment = async (req, res, next) => {
  try {
    const updated = await departmentService.updateDepartment(
      Number(req.params.id),
      req.body,
      req.user,
      req.ip
    );
    return sendSuccess(res, updated, 'Department updated successfully.');
  } catch (err) {
    return next(err);
  }
};

const getDepartmentAnalytics = async (req, res, next) => {
  try {
    const data = await departmentService.getDepartmentPerformanceAnalytics({
      requester: req.user,
      jurisdiction: req.query.jurisdiction,
      dateFrom: req.query.date_from,
      dateTo: req.query.date_to,
    });
    return sendSuccess(res, data, 'Global department performance analytics retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

// Audit Logs & Cryptographic Chain Verification
const getAuditLogs = async (req, res, next) => {
  try {
    const { items, pagination } = await auditService.listAuditLogs({
      requester: req.user,
      filters: req.query,
    });
    return sendPaginated(res, items, pagination, 'Administrative audit logs retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const verifyAuditChain = async (req, res, next) => {
  try {
    const report = await auditService.verifyAuditLogChain();
    return sendSuccess(
      res,
      report,
      report.valid
        ? 'Audit log hash chain verified successfully.'
        : 'Audit log integrity verification detected broken chain entries.'
    );
  } catch (err) {
    return next(err);
  }
};

// Global Moderation
const getModerationReports = async (req, res, next) => {
  try {
    const { items, pagination } = await feedService.listModerationReports({
      status: req.query.status,
      page: req.query.page ? Number(req.query.page) : 1,
      limit: req.query.limit ? Number(req.query.limit) : 20,
    });
    return sendPaginated(res, items, pagination, 'Moderation reports retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

// Citizen Management Directory & Manual Trust Verification
const listUsersDirectory = async (req, res, next) => {
  try {
    const data = await citizenGovernanceService.listDirectoryUsers({
      role: req.query.role || null,
      citizenOnly: String(req.query.citizen_only).toLowerCase() === 'true',
      search: req.query.search || '',
      locality: req.query.locality || null,
      trustStatus: req.query.trust_status || null,
      sortBy: req.query.sort_by || 'verified_impact',
      sortOrder: req.query.sort_order || 'desc',
      page: req.query.page ? Number(req.query.page) : 1,
      limit: req.query.limit ? Number(req.query.limit) : 20,
    });
    return sendSuccess(res, data, 'User directory retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const getCitizenProfile = async (req, res, next) => {
  try {
    const data = await citizenGovernanceService.getCitizenFullProfile(req.params.id);
    return sendSuccess(res, data, 'Citizen profile retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const updateCitizenTrustStatus = async (req, res, next) => {
  try {
    const data = await citizenGovernanceService.updateManualTrustStatus(req.user, req.params.id, {
      action: req.body?.action,
      reason: req.body?.reason,
      private_admin_notes: req.body?.private_admin_notes || null,
      ipAddress: req.ip,
    });
    return sendSuccess(res, data, 'Citizen manual trust status updated successfully.');
  } catch (err) {
    return next(err);
  }
};

// Government Recognition & Medal Management
const listRecognitionCategories = async (req, res, next) => {
  try {
    const categories = await citizenGovernanceService.listRecognitionCategories({
      activeOnly: String(req.query.active_only).toLowerCase() === 'true',
    });
    return sendSuccess(res, { categories }, 'Recognition categories retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const createRecognitionCategory = async (req, res, next) => {
  try {
    const category = await citizenGovernanceService.createRecognitionCategory(req.user, req.body, req.ip);
    return sendCreated(res, category, 'Recognition category created successfully.');
  } catch (err) {
    return next(err);
  }
};

const updateRecognitionCategory = async (req, res, next) => {
  try {
    const category = await citizenGovernanceService.updateRecognitionCategory(req.user, req.params.id, req.body, req.ip);
    return sendSuccess(res, category, 'Recognition category updated successfully.');
  } catch (err) {
    return next(err);
  }
};

const compareRecognitionCandidates = async (req, res, next) => {
  try {
    const data = await citizenGovernanceService.compareRecognitionCandidates({
      timeframe: req.query.timeframe || 'all',
      locality: req.query.locality || null,
      categoryId: req.query.category_id ? Number(req.query.category_id) : null,
      limit: req.query.limit ? Number(req.query.limit) : 20,
    });
    return sendSuccess(res, data, 'Recognition candidates evaluated successfully.');
  } catch (err) {
    return next(err);
  }
};

const listRecognitions = async (req, res, next) => {
  try {
    const data = await citizenGovernanceService.listRecognitions({
      status: req.query.status || null,
      categoryId: req.query.category_id ? Number(req.query.category_id) : null,
      citizenId: req.query.citizen_id ? Number(req.query.citizen_id) : null,
      year: req.query.year ? Number(req.query.year) : null,
      page: req.query.page ? Number(req.query.page) : 1,
      limit: req.query.limit ? Number(req.query.limit) : 25,
    });
    return sendSuccess(res, data, 'Recognitions retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const nominateCitizenForRecognition = async (req, res, next) => {
  try {
    const created = await citizenGovernanceService.nominateCitizen(req.user, {
      ...req.body,
      ipAddress: req.ip,
    });
    return sendCreated(res, created, 'Citizen recognition nomination created successfully.');
  } catch (err) {
    return next(err);
  }
};

const decideOrAwardRecognition = async (req, res, next) => {
  try {
    const updated = await citizenGovernanceService.decideOrAwardRecognition(req.user, req.params.id, {
      ...req.body,
      ipAddress: req.ip,
    });
    return sendSuccess(res, updated, 'Recognition decision recorded successfully.');
  } catch (err) {
    return next(err);
  }
};

const downloadRecognitionCertificate = async (req, res, next) => {
  try {
    const { buffer, filename } = await citizenGovernanceService.generateRecognitionCertificatePdf(req.params.id, req.user);
    res.setHeader('Content-Type', 'application/pdf');
    res.setHeader('Content-Disposition', `attachment; filename="${filename}"`);
    return res.send(buffer);
  } catch (err) {
    return next(err);
  }
};

module.exports = {
  getDashboard,
  getUnassignedIssues,
  getAllIssues,
  getIssueDetail,
  verifyIssue,
  assignIssue,
  reassignIssue,
  rejectIssue,
  updateIssueStatus,
  getEscalations,
  getOverdueIssues,
  listDepartmentAdmins,
  getDepartmentAdmin,
  createDepartmentAdmin,
  updateDepartmentAdmin,
  activateDepartmentAdmin,
  deactivateDepartmentAdmin,
  listDepartments,
  createDepartment,
  updateDepartment,
  getDepartmentAnalytics,
  getAuditLogs,
  verifyAuditChain,
  getModerationReports,
  listUsersDirectory,
  getCitizenProfile,
  updateCitizenTrustStatus,
  listRecognitionCategories,
  createRecognitionCategory,
  updateRecognitionCategory,
  compareRecognitionCandidates,
  listRecognitions,
  nominateCitizenForRecognition,
  decideOrAwardRecognition,
  downloadRecognitionCertificate,
};
