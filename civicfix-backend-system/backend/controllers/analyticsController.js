const departmentService = require('../services/departmentService');
const feedbackService = require('../services/feedbackService');
const { sendSuccess } = require('../utils/response');

const getDepartmentAnalyticsComparison = async (req, res, next) => {
  try {
    const data = await departmentService.getDepartmentPerformanceAnalytics({
      requester: req.user,
      jurisdiction: req.query.jurisdiction,
      dateFrom: req.query.date_from,
      dateTo: req.query.date_to,
    });
    return sendSuccess(res, data, 'Department performance analytics retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const getPublicAccountability = async (req, res, next) => {
  try {
    const stats = await feedbackService.getPublicAccountabilityStats();
    return sendSuccess(res, stats, 'Public accountability statistics retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

module.exports = {
  getDepartmentAnalyticsComparison,
  getPublicAccountability,
};
