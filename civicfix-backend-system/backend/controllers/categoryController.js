const { sendSuccess } = require('../utils/response');
const {
  loadActiveDepartments,
  enrichCategoriesWithDepartments,
} = require('../services/departmentMappingService');
const {
  getCategoriesWithTranslations,
  SUPPORTED_LANGUAGES,
} = require('../services/multilingualService');

const getCategories = async (req, res, next) => {
  try {
    const requestedLang = req.query.lang || req.query.language || 'en';
    const [categories, departments] = await Promise.all([
      getCategoriesWithTranslations(requestedLang),
      loadActiveDepartments(),
    ]);

    const enriched = enrichCategoriesWithDepartments(categories, departments);
    return sendSuccess(
      res,
      enriched,
      'Complaint categories retrieved successfully.',
      200,
      {
        language: requestedLang,
        supported_languages: SUPPORTED_LANGUAGES,
      }
    );
  } catch (err) {
    return next(err);
  }
};

module.exports = {
  getCategories,
  getAllCategories: getCategories,
};
