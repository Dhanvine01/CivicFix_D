const crypto = require('crypto');

/**
 * Generates a unique, readable complaint reference code such as:
 *   CF-20261126-A8F3K2
 */
const generateComplaintReference = () => {
  const now = new Date();
  const year = now.getUTCFullYear();
  const month = String(now.getUTCMonth() + 1).padStart(2, '0');
  const day = String(now.getUTCDate()).padStart(2, '0');
  const randomHex = crypto.randomBytes(3).toString('hex').toUpperCase();
  return `CF-${year}${month}${day}-${randomHex}`;
};

module.exports = {
  generateComplaintReference,
};
