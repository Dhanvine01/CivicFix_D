const env = require('../config/env');
const { sendError } = require('../utils/response');

const notFoundHandler = (req, res) =>
  sendError(
    res,
    404,
    `Route not found: ${req.method} ${req.originalUrl}`,
    'ROUTE_NOT_FOUND'
  );

// eslint-disable-next-line no-unused-vars
const errorHandler = (err, req, res, next) => {
  // Express emits ECONNABORTED when a client cancels a response (common when
  // scrolling away from an image or refreshing a screen). The socket is already
  // gone, so there is nothing to send and this is not an application failure.
  if (err?.code === 'ECONNABORTED' || req.aborted || res.destroyed) {
    return;
  }

  // Operational AppError
  if (err && err.isOperational) {
    return sendError(res, err.statusCode, err.message, err.code, err.details);
  }

  // Malformed JSON request body
  if (err && err.type === 'entity.parse.failed') {
    return sendError(res, 400, 'Malformed JSON in request body.', 'INVALID_JSON');
  }

  // PostgreSQL error codes
  if (err && err.code) {
    switch (err.code) {
      case '23505':
        return sendError(
          res,
          409,
          'A record with the provided unique value already exists.',
          'DUPLICATE_RECORD'
        );
      case '23503':
        return sendError(
          res,
          400,
          'Referenced record does not exist.',
          'FOREIGN_KEY_VIOLATION'
        );
      case '23514':
        return sendError(
          res,
          400,
          'Submitted data violates database constraints.',
          'CHECK_CONSTRAINT_VIOLATION'
        );
      case '22P02':
        return sendError(
          res,
          400,
          'Invalid input syntax for one or more parameters.',
          'INVALID_INPUT_SYNTAX'
        );
      case 'ECONNREFUSED':
      case '57P01':
      case '08006':
        return sendError(
          res,
          503,
          'Database service is currently unavailable. Please ensure PostgreSQL is running.',
          'DATABASE_UNAVAILABLE'
        );
      default:
        break;
    }
  }

  console.error('[CivicFix Error]', err);

  const message =
    env.nodeEnv === 'development' && err && err.message
      ? err.message
      : 'An unexpected internal server error occurred.';

  return sendError(res, 500, message, 'INTERNAL_SERVER_ERROR');
};

module.exports = {
  notFoundHandler,
  errorHandler,
};
