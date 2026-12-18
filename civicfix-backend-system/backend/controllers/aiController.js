const aiService = require('../services/aiService');
const { sendSuccess, sendPaginated } = require('../utils/response');

const getStatus = (req, res) =>
  sendSuccess(res, aiService.getAiStatus(), 'AI service status retrieved successfully.');

const analyzeImage = async (req, res, next) => {
  try {
    const result = await aiService.analyzeIssueImage({
      userId: req.user.id,
      uploadedFile: req.file,
    });
    let message;
    if (result.fallback_to_manual) {
      message =
        result.error_message ||
        'AI analysis could not complete; please select a category manually.';
    } else if (result.requires_manual_review) {
      message =
        result.error_message ||
        'AI provided a low-confidence suggestion. Please manually verify the category and suggested department before submitting.';
    } else {
      message =
        'Image analyzed successfully. Please confirm or correct the suggested category and department before submitting.';
    }
    return sendSuccess(res, result, message);
  } catch (err) {
    return next(err);
  }
};

const confirmAnalysis = async (req, res, next) => {
  try {
    const { action, final_category_id } = req.body;
    const updated = await aiService.confirmAiAnalysis({
      analysisId: Number(req.params.id),
      userId: req.user.id,
      action,
      finalCategoryId: final_category_id ? Number(final_category_id) : null,
    });
    return sendSuccess(res, updated, 'AI analysis confirmation recorded.');
  } catch (err) {
    return next(err);
  }
};

const getMyAnalyses = async (req, res, next) => {
  try {
    const page = req.query.page ? Number(req.query.page) : 1;
    const limit = req.query.limit ? Number(req.query.limit) : 20;
    const { items, pagination } = await aiService.getUserAiAnalyses(req.user.id, { page, limit });
    return sendPaginated(res, items, pagination, 'AI analysis history retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

module.exports = {
  getStatus,
  analyzeImage,
  confirmAnalysis,
  getMyAnalyses,
};
