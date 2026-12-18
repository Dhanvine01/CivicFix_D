const env = require('../config/env');

const formatLog = (level, message, meta = {}) => {
  const timestamp = new Date().toISOString();
  const hasMeta = meta && typeof meta === 'object' && Object.keys(meta).length > 0;
  return hasMeta
    ? `[${timestamp}] [${level}] ${message} ${JSON.stringify(meta)}`
    : `[${timestamp}] [${level}] ${message}`;
};

const logger = {
  info(message, meta) {
    if (env.nodeEnv !== 'test') {
      console.log(formatLog('INFO', message, meta));
    }
  },
  warn(message, meta) {
    console.warn(formatLog('WARN', message, meta));
  },
  error(message, meta) {
    console.error(formatLog('ERROR', message, meta));
  },
  debug(message, meta) {
    if (env.nodeEnv === 'development') {
      console.debug(formatLog('DEBUG', message, meta));
    }
  },
};

module.exports = logger;
