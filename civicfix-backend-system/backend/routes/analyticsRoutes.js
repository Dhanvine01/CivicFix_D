const express = require('express');
const analyticsController = require('../controllers/analyticsController');
const { authenticate, optionalAuthenticate } = require('../middleware/authMiddleware');
const { requireAnyAdmin } = require('../middleware/roleMiddleware');

const router = express.Router();

// Public-safe citizen accountability statistics (and optional Civic Health Score)
router.get('/accountability', optionalAuthenticate, analyticsController.getPublicAccountability);

// Restricted department performance analytics:
// - super_admin: global cross-department leaderboard
// - department_admin: strictly isolated to own department_id in SQL
router.get(
  '/departments',
  authenticate,
  requireAnyAdmin,
  analyticsController.getDepartmentAnalyticsComparison
);

module.exports = router;
