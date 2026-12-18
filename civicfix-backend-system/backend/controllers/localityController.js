const memoryService = require('../services/memoryService');
const { sendSuccess, sendPaginated } = require('../utils/response');

const listLocalities = async (req, res, next) => {
  try {
    const page = req.query.page ? Number(req.query.page) : 1;
    const limit = req.query.limit ? Number(req.query.limit) : 30;
    const { items, pagination } = await memoryService.listLocalities({
      search: req.query.search,
      page,
      limit,
    });
    return sendPaginated(res, items, pagination, 'Localities retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const getLocalityMemory = async (req, res, next) => {
  try {
    const locality = decodeURIComponent(req.params.locality || '');
    const months = req.query.months ? Number(req.query.months) : 12;
    const report = await memoryService.getLocalityMemory({ locality, months });
    return sendSuccess(res, report, 'Locality CivicMemory analytics retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const getRecurringIssues = async (req, res, next) => {
  try {
    const result = await memoryService.findRecurringIssueClusters({
      locality: req.query.locality,
      categoryId: req.query.category_id ? Number(req.query.category_id) : undefined,
      latitude: req.query.latitude,
      longitude: req.query.longitude,
      radiusKm: req.query.radius_km,
    });
    return sendSuccess(res, result, 'Recurring issue clusters retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

module.exports = {
  listLocalities,
  getLocalityMemory,
  getRecurringIssues,
};
