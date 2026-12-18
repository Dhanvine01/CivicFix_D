const express = require('express');
const { optionalAuthenticate, authenticate } = require('../middleware/authMiddleware');
const { writeLimiter } = require('../middleware/rateLimitMiddleware');
const controller = require('../controllers/civicLensController');

const router = express.Router();
router.post('/analyze', optionalAuthenticate, writeLimiter, controller.analyzeArea);
router.post('/satisfaction', authenticate, writeLimiter, controller.submitSatisfaction);
module.exports = router;
