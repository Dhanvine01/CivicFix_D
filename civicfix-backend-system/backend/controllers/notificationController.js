const notificationService = require('../services/notificationService');
const { sendSuccess, sendPaginated } = require('../utils/response');

const getNotifications = async (req, res, next) => {
  try {
    const page = req.query.page ? Number(req.query.page) : 1;
    const limit = req.query.limit ? Number(req.query.limit) : 20;
    const isRead =
      req.query.is_read !== undefined
        ? req.query.is_read === true || String(req.query.is_read).toLowerCase() === 'true'
        : undefined;

    const { items, pagination, unreadCount } =
      await notificationService.getUserNotifications(req.user.id, {
        page,
        limit,
        isRead,
      });

    return sendPaginated(res, items, pagination, 'Notifications retrieved successfully.', {
      unread_count: unreadCount,
    });
  } catch (err) {
    return next(err);
  }
};

const getUnreadCount = async (req, res, next) => {
  try {
    const unreadCount = await notificationService.getUnreadCount(req.user.id);
    return sendSuccess(
      res,
      { unread_count: unreadCount },
      'Unread notification count retrieved successfully.'
    );
  } catch (err) {
    return next(err);
  }
};

const markAsRead = async (req, res, next) => {
  try {
    const notification = await notificationService.markNotificationAsRead(
      req.user.id,
      Number(req.params.id)
    );
    return sendSuccess(res, notification, 'Notification marked as read.');
  } catch (err) {
    return next(err);
  }
};

const markAllAsRead = async (req, res, next) => {
  try {
    const result = await notificationService.markAllNotificationsAsRead(req.user.id);
    return sendSuccess(res, result, 'All notifications marked as read.');
  } catch (err) {
    return next(err);
  }
};

module.exports = {
  getNotifications,
  getUnreadCount,
  markAsRead,
  markAllAsRead,
};
