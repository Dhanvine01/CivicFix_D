const adminService = require('../services/adminService');
const resolutionService = require('../services/resolutionService');
const departmentService = require('../services/departmentService');
const auditService = require('../services/auditService');
const { sendSuccess, sendCreated, sendPaginated } = require('../utils/response');

const getDashboard = async (req, res, next) => {
  try {
    const stats = await adminService.getDashboardStats(req.user);
    return sendSuccess(
      res,
      stats,
      'Department Administrator dashboard statistics retrieved successfully.'
    );
  } catch (err) {
    return next(err);
  }
};

const getDepartmentIssues = async (req, res, next) => {
  try {
    const { items, pagination } = await adminService.listAdminIssues(req.user, req.query);
    return sendPaginated(
      res,
      items,
      pagination,
      'Department complaints retrieved successfully.'
    );
  } catch (err) {
    return next(err);
  }
};

const getDepartmentIssueDetail = async (req, res, next) => {
  try {
    const detail = await adminService.getAdminIssueDetail(Number(req.params.id), req.user);
    return sendSuccess(res, detail, 'Department complaint details retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const startWork = async (req, res, next) => {
  try {
    const updated = await adminService.startDepartmentWork({
      issueId: Number(req.params.id),
      adminUser: req.user,
      remarks: req.body ? req.body.remarks : null,
      ipAddress: req.ip,
    });
    return sendSuccess(res, updated, 'Complaint transitioned to In Progress.');
  } catch (err) {
    return next(err);
  }
};

const resolveIssueWithEvidence = async (req, res, next) => {
  try {
    const issueId = Number(req.params.id);
    const clientUploadId =
      (req.body && req.body.client_upload_id) ||
      req.headers['idempotency-key'] ||
      req.headers['x-idempotency-key'] ||
      null;
    const evidence = await resolutionService.uploadResolutionEvidence({
      issueId,
      adminUser: req.user,
      uploadedFile: req.file,
      notes: req.body ? req.body.notes : null,
      markResolved: true,
      clientUploadId,
      ipAddress: req.ip,
    });
    const detail = await adminService.getAdminIssueDetail(issueId, req.user);
    const payload = {
      ...detail,
      latest_evidence: evidence,
      idempotent_replay: Boolean(evidence.idempotent_replay),
    };
    const statusCode = evidence.idempotent_replay ? 200 : 201;
    return sendSuccess(
      res,
      payload,
      evidence.idempotent_replay
        ? 'Resolution photographic evidence was already uploaded idempotently.'
        : 'Resolution photographic evidence uploaded and complaint marked as Resolved.',
      statusCode
    );
  } catch (err) {
    return next(err);
  }
};

const escalateIssue = async (req, res, next) => {
  try {
    const updated = await adminService.escalateAssignedIssue({
      issueId: Number(req.params.id),
      adminUser: req.user,
      reason: req.body.reason || req.body.remarks,
      ipAddress: req.ip,
    });
    return sendSuccess(
      res,
      updated,
      'Assigned complaint escalated to Super Administrator for review.'
    );
  } catch (err) {
    return next(err);
  }
};

const getDepartmentAnalytics = async (req, res, next) => {
  try {
    const metrics = await departmentService.getDepartmentPerformanceAnalytics({
      requester: req.user,
      departmentId: req.user.department_id,
      dateFrom: req.query.date_from,
      dateTo: req.query.date_to,
    });
    return sendSuccess(res, metrics, 'Department analytics retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const getDepartmentAuditLogs = async (req, res, next) => {
  try {
    const { items, pagination } = await auditService.listAuditLogs({
      requester: req.user,
      filters: req.query,
    });
    return sendPaginated(
      res,
      items,
      pagination,
      'Department administrative audit logs retrieved successfully.'
    );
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

module.exports = {
  getDashboard,
  getDepartmentIssues,
  getDepartmentIssueDetail,
  startWork,
  resolveIssueWithEvidence,
  escalateIssue,
  updateIssueStatus,
  getDepartmentAnalytics,
  getDepartmentAuditLogs,
};

