const express = require('express');
const { param } = require('express-validator');
const feedController = require('../controllers/feedController');
const { authenticate, optionalAuthenticate } = require('../middleware/authMiddleware');
const { writeLimiter } = require('../middleware/rateLimitMiddleware');
const { handleValidationErrors } = require('../middleware/validateMiddleware');
const {
  idParamValidator,
  feedQueryValidator,
  commentValidator,
  reportContentValidator,
} = require('../utils/validators');

const router = express.Router();

// Public CivicFeed (tab=latest|nearby|trending|most_supported; supports optional JWT for user_has_supported)
router.get('/', optionalAuthenticate, feedQueryValidator, handleValidationErrors, feedController.getFeed);

// Report inappropriate issue or comment (authenticated)
router.post(
  '/reports',
  authenticate,
  writeLimiter,
  reportContentValidator,
  handleValidationErrors,
  feedController.reportContent
);

// Delete own comment (or admin delete)
router.delete(
  '/comments/:commentId',
  authenticate,
  [param('commentId').isInt({ min: 1 }).withMessage('commentId must be a positive integer.').toInt()],
  handleValidationErrors,
  feedController.deleteComment
);

// Public issue view & image (is_public = TRUE strictly enforced in SQL)
router.get('/issues/:id', optionalAuthenticate, idParamValidator, handleValidationErrors, feedController.getFeedIssueDetail);
router.get(
  '/issues/:id/image',
  optionalAuthenticate,
  idParamValidator,
  handleValidationErrors,
  feedController.getFeedIssueImage
);

// Support / Unsupport (authenticated)
router.post(
  '/issues/:id/support',
  authenticate,
  idParamValidator,
  handleValidationErrors,
  feedController.supportIssue
);
router.delete(
  '/issues/:id/support',
  authenticate,
  idParamValidator,
  handleValidationErrors,
  feedController.unsupportIssue
);

// Comments (public GET on visible public issue comments, authenticated POST)
router.get(
  '/issues/:id/comments',
  optionalAuthenticate,
  idParamValidator,
  handleValidationErrors,
  feedController.getComments
);
router.post(
  '/issues/:id/comments',
  authenticate,
  writeLimiter,
  commentValidator,
  handleValidationErrors,
  feedController.addComment
);

// Direct /:id/... aliases for Android client compatibility
router.post(
  '/:id/support',
  authenticate,
  idParamValidator,
  handleValidationErrors,
  feedController.supportIssue
);
router.delete(
  '/:id/support',
  authenticate,
  idParamValidator,
  handleValidationErrors,
  feedController.unsupportIssue
);
router.get(
  '/:id/comments',
  optionalAuthenticate,
  idParamValidator,
  handleValidationErrors,
  feedController.getComments
);
router.post(
  '/:id/comments',
  authenticate,
  writeLimiter,
  commentValidator,
  handleValidationErrors,
  feedController.addComment
);
router.get(
  '/:id/image',
  optionalAuthenticate,
  idParamValidator,
  handleValidationErrors,
  feedController.getFeedIssueImage
);
router.get(
  '/:id',
  optionalAuthenticate,
  idParamValidator,
  handleValidationErrors,
  feedController.getFeedIssueDetail
);

module.exports = router;

