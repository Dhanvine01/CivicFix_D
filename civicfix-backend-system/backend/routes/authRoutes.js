const express = require('express');
const authController = require('../controllers/authController');
const { authenticate } = require('../middleware/authMiddleware');
const { authLimiter } = require('../middleware/rateLimitMiddleware');
const { handleValidationErrors } = require('../middleware/validateMiddleware');
const {
  registerValidator,
  loginValidator,
  updateProfileValidator,
} = require('../utils/validators');

const router = express.Router();

// Public authentication routes with brute-force rate limiting (no public admin signup)
router.post(
  '/register',
  authLimiter,
  registerValidator,
  handleValidationErrors,
  authController.register
);
router.post('/login', authLimiter, loginValidator, handleValidationErrors, authController.login);

// Authenticated profile routes
router.get('/me', authenticate, authController.getProfile);
router.get('/profile', authenticate, authController.getProfile);
router.put(
  '/profile',
  authenticate,
  updateProfileValidator,
  handleValidationErrors,
  authController.updateProfile
);

module.exports = router;
