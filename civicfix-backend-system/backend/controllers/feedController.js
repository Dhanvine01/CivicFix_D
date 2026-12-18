const feedService = require('../services/feedService');
const { sendSuccess, sendCreated, sendPaginated, AppError } = require('../utils/response');

const getFeed = async (req, res, next) => {
  try {
    const { items, pagination, tab } = await feedService.getPublicFeed({
      requesterId: req.user ? req.user.id : null,
      filters: req.query,
    });
    return sendPaginated(res, items, pagination, 'CivicFeed retrieved successfully.', { tab });
  } catch (err) {
    return next(err);
  }
};

const getFeedIssueDetail = async (req, res, next) => {
  try {
    const issue = await feedService.getPublicIssueDetail({
      issueId: Number(req.params.id),
      requesterId: req.user ? req.user.id : null,
    });
    return sendSuccess(res, issue, 'Public complaint details retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const getFeedIssueImage = async (req, res, next) => {
  try {
    const fileInfo = await feedService.getPublicIssueImageFile({
      issueId: Number(req.params.id),
      requester: req.user,
    });
    res.setHeader('Content-Type', fileInfo.contentType);
    res.setHeader('X-Content-Type-Options', 'nosniff');
    res.setHeader('Cache-Control', 'private, max-age=300');
    return res.sendFile(fileInfo.resolvedPath, (err) => {
      if (err && !res.headersSent) {
        if (err.code === 'ENOENT') {
          return next(
            new AppError(
              'The requested image file does not exist on the server.',
              404,
              'IMAGE_FILE_NOT_FOUND'
            )
          );
        }
        return next(err);
      }
      return undefined;
    });
  } catch (err) {
    return next(err);
  }
};

const supportIssue = async (req, res, next) => {
  try {
    const result = await feedService.supportIssue({
      issueId: Number(req.params.id),
      userId: req.user.id,
    });
    const statusCode = result.already_supported ? 200 : 201;
    return sendSuccess(
      res,
      result,
      result.already_supported
        ? 'You have already supported this complaint.'
        : 'Complaint supported successfully.',
      statusCode
    );
  } catch (err) {
    return next(err);
  }
};

const unsupportIssue = async (req, res, next) => {
  try {
    const result = await feedService.unsupportIssue({
      issueId: Number(req.params.id),
      userId: req.user.id,
    });
    return sendSuccess(res, result, 'Support removed successfully.');
  } catch (err) {
    return next(err);
  }
};

const getComments = async (req, res, next) => {
  try {
    const page = req.query.page ? Number(req.query.page) : 1;
    const limit = req.query.limit ? Number(req.query.limit) : 20;
    const { items, pagination } = await feedService.listIssueComments({
      issueId: Number(req.params.id),
      requester: req.user,
      page,
      limit,
    });
    return sendPaginated(res, items, pagination, 'Comments retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const addComment = async (req, res, next) => {
  try {
    const comment = await feedService.addIssueComment({
      issueId: Number(req.params.id),
      requester: req.user,
      content: req.body.content || req.body.comment_text || req.body.comment,
    });
    return sendCreated(res, comment, 'Comment added successfully.');
  } catch (err) {
    return next(err);
  }
};

const deleteComment = async (req, res, next) => {
  try {
    const deleted = await feedService.deleteComment({
      commentId: Number(req.params.commentId),
      requester: req.user,
    });
    return sendSuccess(res, deleted, 'Comment deleted successfully.');
  } catch (err) {
    return next(err);
  }
};

const reportContent = async (req, res, next) => {
  try {
    const report = await feedService.createModerationReport({
      reporterUserId: req.user.id,
      targetType: req.body.target_type,
      issueId: req.body.issue_id ? Number(req.body.issue_id) : null,
      commentId: req.body.comment_id ? Number(req.body.comment_id) : null,
      reason: req.body.reason,
      details: req.body.details,
    });
    return sendCreated(res, report, 'Content report submitted for moderation review.');
  } catch (err) {
    return next(err);
  }
};

module.exports = {
  getFeed,
  getFeedIssueDetail,
  getFeedIssueImage,
  supportIssue,
  unsupportIssue,
  getComments,
  addComment,
  deleteComment,
  reportContent,
};
