const feedbackService = require('../services/feedbackService');
const { sendSuccess, sendCreated, sendPaginated } = require('../utils/response');

const submitFeedback = async (req, res, next) => {
  try {
    const issueId = Number(req.params.id || req.params.issueId || req.body.issue_id);
    const resolutionRating = Number(
      req.body.resolution_rating ?? req.body.rating ?? req.body.quality_rating
    );
    const rawServiceRating =
      req.body.service_rating ?? req.body.speed_rating ?? req.body.communication_rating;
    const serviceRating =
      rawServiceRating !== undefined && rawServiceRating !== null ? Number(rawServiceRating) : null;
    const feedbackComment =
      req.body.feedback_comment ?? req.body.comment ?? req.body.comments ?? null;
    const isPublicComment =
      req.body.is_public_comment !== undefined ? Boolean(req.body.is_public_comment) : true;

    const record = await feedbackService.submitFeedback({
      issueId,
      userId: req.user.id,
      resolutionRating,
      serviceRating,
      feedbackComment,
      isPublicComment,
    });

    return sendCreated(res, record, 'Resolution feedback submitted successfully.');
  } catch (err) {
    return next(err);
  }
};

const getMyFeedback = async (req, res, next) => {
  try {
    const page = req.query.page ? Number(req.query.page) : 1;
    const limit = req.query.limit ? Number(req.query.limit) : 20;
    const { items, pagination } = await feedbackService.getMyFeedback(req.user.id, { page, limit });
    return sendPaginated(res, items, pagination, 'Your submitted feedback retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const getIssueFeedback = async (req, res, next) => {
  try {
    const result = await feedbackService.getIssueFeedbackSummary({
      issueId: Number(req.params.issueId || req.params.id),
      requester: req.user,
    });
    return sendSuccess(res, result, 'Complaint feedback summary retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const getDepartmentFeedback = async (req, res, next) => {
  try {
    const ratings = await feedbackService.getAggregatedDepartmentFeedback();
    return sendSuccess(res, ratings, 'Aggregated department feedback retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

module.exports = {
  submitFeedback,
  getMyFeedback,
  getIssueFeedback,
  getDepartmentFeedback,
};
