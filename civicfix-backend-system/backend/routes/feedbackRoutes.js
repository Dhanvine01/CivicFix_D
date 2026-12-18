const express = require('express');
const { param } = require('express-validator');
const feedbackController = require('../controllers/feedbackController');
const { authenticate, optionalAuthenticate } = require('../middleware/authMiddleware');
const { writeLimiter } = require('../middleware/rateLimitMiddleware');
const { handleValidationErrors } = require('../middleware/validateMiddleware');
const { feedbackSubmitValidator } = require('../utils/validators');

const router = express.Router();

// Aggregated public department feedback ratings (non-PII)
router.get('/departments', optionalAuthenticate, feedbackController.getDepartmentFeedback);

// Public-safe feedback summary for a specific complaint (hides private comments & enforces is_public)
router.get(
  '/issue/:issueId',
  optionalAuthenticate,
  [param('issueId').isInt({ min: 1 }).withMessage('issueId must be a positive integer.').toInt()],
  handleValidationErrors,
  feedbackController.getIssueFeedback
);

// Authenticated citizen feedback mutations & history
router.use(authenticate);

// Submit resolution & service rating/feedback for own Resolved/Closed complaint
router.post(
  '/',
  writeLimiter,
  feedbackSubmitValidator,
  handleValidationErrors,
  feedbackController.submitFeedback
);

// Citizen's own submitted feedback records
router.get('/my', feedbackController.getMyFeedback);

module.exports = router;
