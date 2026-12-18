const express = require('express');
const mapController = require('../controllers/mapController');
const { optionalAuthenticate } = require('../middleware/authMiddleware');
const { handleValidationErrors } = require('../middleware/validateMiddleware');
const { mapQueryValidator } = require('../utils/validators');

const router = express.Router();

router.use(optionalAuthenticate);

// Interactive civic map pins with geographic, category, locality, status & priority filtering
router.get(
  '/issues',
  mapQueryValidator,
  handleValidationErrors,
  mapController.getMapIssues
);

// Aggregated civic heatmap & density statistics
router.get(
  '/heatmap',
  mapQueryValidator,
  handleValidationErrors,
  mapController.getHeatmap
);

module.exports = router;
