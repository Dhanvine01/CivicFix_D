const express = require('express');
const { param } = require('express-validator');
const issueController = require('../controllers/issueController');
const { authenticate, optionalAuthenticate } = require('../middleware/authMiddleware');
const { writeLimiter } = require('../middleware/rateLimitMiddleware');
const { uploadSingleImage, uploadOptionalEvidenceImage, validateUploadedImage } = require('../middleware/uploadMiddleware');
const { handleValidationErrors } = require('../middleware/validateMiddleware');
const {
  idParamValidator,
  createIssueValidator,
  updateIssueValidator,
  paginationAndIssueQueryValidator,
  duplicateCheckValidator,
  disputeResolutionValidator,
} = require('../utils/validators');

const router = express.Router();

// Public share link endpoint (only exposes sanitized public complaints)
router.get('/share/:shareToken', issueController.getSharedIssue);
router.get('/shared/:shareToken', issueController.getSharedIssue);

// Duplicate detection before submission (GET or POST, including /duplicates/check alias)
router.get(
  '/duplicate-check',
  authenticate,
  duplicateCheckValidator,
  handleValidationErrors,
  issueController.checkDuplicates
);
router.get(
  '/duplicates/check',
  authenticate,
  duplicateCheckValidator,
  handleValidationErrors,
  issueController.checkDuplicates
);
router.post(
  '/check-duplicate',
  authenticate,
  uploadOptionalEvidenceImage,
  issueController.checkDuplicates
);
router.post(
  '/duplicates/check',
  authenticate,
  uploadOptionalEvidenceImage,
  issueController.checkDuplicates
);

// Citizen's own submitted complaints & single-call summary
router.get('/my/summary', authenticate, issueController.getMyIssuesSummary);
router.get(
  '/my',
  authenticate,
  paginationAndIssueQueryValidator,
  handleValidationErrors,
  issueController.getMyIssues
);
router.get(
  '/my-issues',
  authenticate,
  paginationAndIssueQueryValidator,
  handleValidationErrors,
  issueController.getMyIssues
);

// List complaints (scoped by role)
router.get(
  '/',
  authenticate,
  paginationAndIssueQueryValidator,
  handleValidationErrors,
  issueController.getAllIssues
);

// Submit a new civic complaint (with optional image upload, multilingual, voice draft, offline sync, and jurisdiction resolution)
router.post(
  '/',
  authenticate,
  writeLimiter,
  uploadSingleImage,
  validateUploadedImage,
  createIssueValidator,
  handleValidationErrors,
  issueController.createIssue
);
router.post(
  '/report',
  authenticate,
  writeLimiter,
  uploadSingleImage,
  validateUploadedImage,
  createIssueValidator,
  handleValidationErrors,
  issueController.createIssue
);

// Feature 22: Unified Evidence Timeline & Status History for an issue
router.get(
  '/:id/timeline',
  optionalAuthenticate,
  idParamValidator,
  handleValidationErrors,
  issueController.getIssueTimeline
);
router.get(
  '/:id/history',
  authenticate,
  idParamValidator,
  handleValidationErrors,
  issueController.getIssueHistory
);

// Support / Unsupport on /api/issues/:id/support
router.post(
  '/:id/support',
  authenticate,
  idParamValidator,
  handleValidationErrors,
  issueController.supportIssue
);
router.delete(
  '/:id/support',
  authenticate,
  idParamValidator,
  handleValidationErrors,
  issueController.unsupportIssue
);

// Feature 14: Manual Jurisdiction Selection / Super Admin Jurisdiction Verification
router.patch(
  '/:id/jurisdiction',
  authenticate,
  writeLimiter,
  idParamValidator,
  handleValidationErrors,
  issueController.updateIssueJurisdiction
);

// Authenticated image streaming for a specific complaint
router.get(
  '/:id/image',
  authenticate,
  idParamValidator,
  handleValidationErrors,
  issueController.getIssueImage
);

// Before/after resolution evidence list & image streaming (plus /evidence aliases)
router.get(
  '/:id/resolution-evidence',
  authenticate,
  idParamValidator,
  handleValidationErrors,
  issueController.getResolutionEvidence
);
router.get(
  '/:id/evidence',
  authenticate,
  idParamValidator,
  handleValidationErrors,
  issueController.getResolutionEvidence
);

const evidenceImageValidators = [
  ...idParamValidator,
  param('evidenceId')
    .isInt({ min: 1 })
    .withMessage('evidenceId must be a positive integer.')
    .toInt(),
];

router.get(
  '/:id/resolution-evidence/:evidenceId/image',
  authenticate,
  evidenceImageValidators,
  handleValidationErrors,
  issueController.getResolutionEvidenceImage
);
router.get(
  '/:id/evidence/:evidenceId/image',
  authenticate,
  evidenceImageValidators,
  handleValidationErrors,
  issueController.getResolutionEvidenceImage
);

// Citizen confirmation or dispute of a Resolved complaint
router.post(
  '/:id/confirm-resolution',
  authenticate,
  writeLimiter,
  idParamValidator,
  handleValidationErrors,
  issueController.confirmResolution
);

router.post(
  '/:id/dispute-resolution',
  authenticate,
  writeLimiter,
  disputeResolutionValidator,
  handleValidationErrors,
  issueController.disputeResolution
);

// Citizen resolution feedback on /:id/feedback (aliases /api/feedback)
const feedbackController = require('../controllers/feedbackController');
router.post(
  '/:id/feedback',
  authenticate,
  writeLimiter,
  idParamValidator,
  handleValidationErrors,
  feedbackController.submitFeedback
);
router.get(
  '/:id/feedback',
  authenticate,
  idParamValidator,
  handleValidationErrors,
  feedbackController.getIssueFeedback
);

// Single complaint details
router.get(
  '/:id',
  authenticate,
  idParamValidator,
  handleValidationErrors,
  issueController.getIssueById
);

// Update own Pending complaint (or reopen a Resolved complaint)
router.put(
  '/:id',
  authenticate,
  writeLimiter,
  uploadSingleImage,
  validateUploadedImage,
  updateIssueValidator,
  handleValidationErrors,
  issueController.updateIssue
);

// Delete own Pending complaint (or Super Admin delete)
router.delete(
  '/:id',
  authenticate,
  writeLimiter,
  idParamValidator,
  handleValidationErrors,
  issueController.deleteIssue
);

module.exports = router;
