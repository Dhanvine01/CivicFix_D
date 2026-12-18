const express = require('express');
const localityController = require('../controllers/localityController');
const { optionalAuthenticate } = require('../middleware/authMiddleware');
const { handleValidationErrors } = require('../middleware/validateMiddleware');
const { paginationAndIssueQueryValidator } = require('../utils/validators');

const router = express.Router();

router.use(optionalAuthenticate);

// List localities with historical complaint summaries
router.get('/', localityController.listLocalities);

// Detect recurring same-category geographic clusters (registered BEFORE /:locality/memory)
router.get(
  '/recurring',
  paginationAndIssueQueryValidator,
  handleValidationErrors,
  localityController.getRecurringIssues
);

// Full CivicMemory historical analytics for a locality
router.get('/:locality/memory', localityController.getLocalityMemory);

module.exports = router;
