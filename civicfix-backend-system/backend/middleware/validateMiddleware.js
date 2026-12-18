const { validationResult } = require('express-validator');
const { sendError } = require('../utils/response');
const { deleteUploadSafely } = require('../services/fileService');

/**
 * Checks express-validator results. If validation fails and Multer already
 * stored an image file on disk, deletes the file cleanly before returning 400.
 */
const handleValidationErrors = async (req, res, next) => {
  const result = validationResult(req);
  if (result.isEmpty()) {
    return next();
  }

  if (req.file && req.file.path) {
    await deleteUploadSafely(req.file.path);
  }

  const details = result.array().map((err) => ({
    field: err.path || err.param || 'unknown',
    message: err.msg,
  }));

  return sendError(res, 400, 'Validation failed. Please check your input.', 'VALIDATION_ERROR', details);
};

module.exports = {
  handleValidationErrors,
};
