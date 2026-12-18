const express = require('express');
const aiController = require('../controllers/aiController');
const { authenticate } = require('../middleware/authMiddleware');
const { aiLimiter } = require('../middleware/rateLimitMiddleware');
const { uploadAiAnalysisImage } = require('../middleware/uploadMiddleware');
const { handleValidationErrors } = require('../middleware/validateMiddleware');
const { aiConfirmValidator } = require('../utils/validators');

const router = express.Router();

router.use(authenticate);

// Check whether Gemini vision integration is configured on the server (never exposes keys)
router.get('/status', aiController.getStatus);

// Analyze a civic issue photograph (never auto-submits a complaint)
router.post('/analyze-image', aiLimiter, uploadAiAnalysisImage, aiController.analyzeImage);

// List citizen's recent AI analyses
router.get('/analyses/my', aiController.getMyAnalyses);

// Record citizen confirmation, correction, or dismissal of an AI suggestion
router.post(
  '/analyses/:id/confirm',
  aiConfirmValidator,
  handleValidationErrors,
  aiController.confirmAnalysis
);

module.exports = router;
