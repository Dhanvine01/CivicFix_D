class AppError extends Error {
  /**
   * @param {string} message Human-readable error message
   * @param {number} [statusCode=500] HTTP status code
   * @param {string} [code='INTERNAL_ERROR'] Machine-readable error code
   * @param {Array|Object|null} [details=null] Optional validation or context details
   */
  constructor(message, statusCode = 500, code = 'INTERNAL_ERROR', details = null) {
    super(message);
    this.name = 'AppError';
    this.statusCode = statusCode;
    this.code = code;
    this.details = details;
    this.isOperational = true;
    Error.captureStackTrace(this, this.constructor);
  }
}

const sendSuccess = (res, data = null, message = 'Success', statusCode = 200, meta = undefined) => {
  const payload = {
    success: true,
    message,
    data,
  };
  if (meta !== undefined) {
    payload.meta = meta;
  }
  return res.status(statusCode).json(payload);
};

const sendCreated = (res, data, message = 'Resource created successfully') =>
  sendSuccess(res, data, message, 201);

const sendPaginated = (res, items, pagination, message = 'Success', extraMeta = {}) => {
  const { page, limit, total } = pagination;
  const totalPages = total === 0 ? 0 : Math.ceil(total / limit);
  return sendSuccess(res, items, message, 200, {
    pagination: {
      page,
      limit,
      total,
      total_pages: totalPages,
      has_next: page < totalPages,
      has_prev: page > 1,
    },
    ...extraMeta,
  });
};

const sendError = (res, statusCode, message, code = 'ERROR', details = undefined) => {
  const payload = {
    success: false,
    message,
    error: {
      code,
    },
  };
  if (details !== undefined && details !== null) {
    payload.error.details = details;
  }
  return res.status(statusCode).json(payload);
};

module.exports = {
  AppError,
  sendSuccess,
  sendCreated,
  sendPaginated,
  sendError,
};
