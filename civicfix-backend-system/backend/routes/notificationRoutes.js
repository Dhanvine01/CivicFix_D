const express = require('express');
const notificationController = require('../controllers/notificationController');
const { authenticate } = require('../middleware/authMiddleware');
const { handleValidationErrors } = require('../middleware/validateMiddleware');
const {
  idParamValidator,
  notificationQueryValidator,
} = require('../utils/validators');

const router = express.Router();

// All notification routes require authentication
router.use(authenticate);

router.get(
  '/',
  notificationQueryValidator,
  handleValidationErrors,
  notificationController.getNotifications
);

// Static routes registered BEFORE /:id/read
router.get('/unread-count', notificationController.getUnreadCount);
router.put('/read-all', notificationController.markAllAsRead);

router.put(
  '/:id/read',
  idParamValidator,
  handleValidationErrors,
  notificationController.markAsRead
);

module.exports = router;
