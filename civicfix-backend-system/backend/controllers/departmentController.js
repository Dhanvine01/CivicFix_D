const departmentService = require('../services/departmentService');
const { isSuperAdmin } = require('../utils/roles');
const { sendSuccess, sendCreated } = require('../utils/response');

const listDepartments = async (req, res, next) => {
  try {
    const includeInactive =
      isSuperAdmin(req.user) &&
      String(req.query.include_inactive).toLowerCase() === 'true';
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
    const metrics = await departmentService.getDepartmentPerformanceAnalytics({
      requester: req.user,
      departmentId: Number(req.params.id),
      dateFrom: req.query.date_from,
      dateTo: req.query.date_to,
    });
    return sendSuccess(res, metrics, 'Department analytics retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

module.exports = {
  listDepartments,
  createDepartment,
  updateDepartment,
  getDepartmentAnalytics,
};
