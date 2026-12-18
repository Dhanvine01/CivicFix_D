const adminService = require('../services/adminService');
const resolutionService = require('../services/resolutionService');
const feedService = require('../services/feedService');
const auditService = require('../services/auditService');
const { sendSuccess, sendCreated, sendPaginated } = require('../utils/response');

const getDashboard = async (req, res, next) => {
  try {
    const stats = await adminService.getDashboardStats(req.user);
    return sendSuccess(res, stats, 'Administrator dashboard statistics retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const getAllIssues = async (req, res, next) => {
  try {
    const { items, pagination } = await adminService.listAdminIssues(req.user, req.query);
    return sendPaginated(res, items, pagination, 'Complaints retrieved successfully.');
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

const updateIssueStatus = async (req, res, next) => {
  try {
    const { status, remarks, assigned_department, department_id, assigned_admin_id } = req.body;
    const updated = await adminService.updateIssueStatus({
      issueId: Number(req.params.id),
      adminUser: req.user,
      newStatus: status,
      remarks,
      assignedDepartment: assigned_department,
      departmentId: department_id,
      assignedAdminId: assigned_admin_id,
      ipAddress: req.ip,
    });
    return sendSuccess(res, updated, `Complaint status updated to "${status}".`);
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

const assignDepartment = async (req, res, next) => {
  try {
    const assignedAdminId = req.body.assigned_admin_id || req.body.assigned_to_user_id;
    const updated = await adminService.assignIssueToDepartment({
      issueId: Number(req.params.id),
      adminUser: req.user,
      departmentId: Number(req.body.department_id),
      assignedAdminId: assignedAdminId ? Number(assignedAdminId) : null,
      remarks: req.body.remarks,
      requireAdmin: false,
      ipAddress: req.ip,
    });
    return sendSuccess(res, updated, 'Complaint assigned to department successfully.');
  } catch (err) {
    return next(err);
  }
};

const reassignDepartment = async (req, res, next) => {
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
    return sendSuccess(res, updated, 'Complaint reassigned successfully.');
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

const uploadResolutionEvidence = async (req, res, next) => {
  try {
    const markResolved =
      req.body.mark_resolved === true ||
      String(req.body.mark_resolved).toLowerCase() === 'true';

    const clientUploadId =
      (req.body && req.body.client_upload_id) ||
      req.headers['idempotency-key'] ||
      req.headers['x-idempotency-key'] ||
      null;

    const evidence = await resolutionService.uploadResolutionEvidence({
      issueId: Number(req.params.id),
      adminUser: req.user,
      uploadedFile: req.file,
      notes: req.body.notes,
      markResolved,
      clientUploadId,
      ipAddress: req.ip,
    });

    return sendSuccess(
      res,
      evidence,
      evidence.idempotent_replay
        ? 'After-resolution evidence was already uploaded idempotently.'
        : 'After-resolution evidence uploaded successfully.',
      evidence.idempotent_replay ? 200 : 201
    );
  } catch (err) {
    return next(err);
  }
};

const updatePriorityFactors = async (req, res, next) => {
  try {
    const result = await adminService.updateIssuePriorityFactors({
      issueId: Number(req.params.id),
      adminUser: req.user,
      severityLevel: req.body.severity_level,
      publicSafetyImpact: req.body.public_safety_impact,
      remarks: req.body.remarks,
      ipAddress: req.ip,
    });
    return sendSuccess(res, result, 'Complaint priority score recalculated successfully.');
  } catch (err) {
    return next(err);
  }
};

const getOverdueIssues = async (req, res, next) => {
  try {
    const { items, pagination, escalation_threshold_hours } =
      await adminService.getOverdueIssues(req.user, req.query);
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

const getEscalatedIssues = async (req, res, next) => {
  try {
    const { items, pagination } = await adminService.getEscalatedIssues(req.user, req.query);
    return sendPaginated(
      res,
      items,
      pagination,
      'Escalated complaints retrieved successfully.'
    );
  } catch (err) {
    return next(err);
  }
};

const getModerationReports = async (req, res, next) => {
  try {
    const page = req.query.page ? Number(req.query.page) : 1;
    const limit = req.query.limit ? Number(req.query.limit) : 20;
    const { items, pagination } = await feedService.listModerationReports({
      status: req.query.status,
      page,
      limit,
    });
    return sendPaginated(res, items, pagination, 'Moderation reports retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const moderateComment = async (req, res, next) => {
  try {
    const result = await feedService.moderateComment({
      commentId: Number(req.params.commentId),
      adminUserId: req.user.id,
      adminRole: req.user.role,
      moderationStatus: req.body.moderation_status,
      reason: req.body.reason,
      ipAddress: req.ip,
    });
    return sendSuccess(res, result, 'Comment moderation status updated.');
  } catch (err) {
    return next(err);
  }
};

const reviewModerationReport = async (req, res, next) => {
  try {
    const result = await feedService.reviewModerationReport({
      reportId: Number(req.params.reportId),
      adminUserId: req.user.id,
      adminRole: req.user.role,
      status: req.body.status,
      reviewNotes: req.body.review_notes,
      ipAddress: req.ip,
    });
    return sendSuccess(res, result, 'Moderation report updated.');
  } catch (err) {
    return next(err);
  }
};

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

module.exports = {
  getDashboard,
  getAllIssues,
  getIssueDetail,
  updateIssueStatus,
  verifyIssue,
  assignDepartment,
  reassignDepartment,
  rejectIssue,
  uploadResolutionEvidence,
  updatePriorityFactors,
  getOverdueIssues,
  getEscalatedIssues,
  getModerationReports,
  moderateComment,
  reviewModerationReport,
  getAuditLogs,
  verifyAuditChain,
};
