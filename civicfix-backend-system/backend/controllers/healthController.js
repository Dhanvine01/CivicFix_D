const { testConnection } = require('../config/db');
const { sendSuccess, sendError } = require('../utils/response');

const getHealth = async (req, res) => {
  try {
    const dbTime = await testConnection();
    return sendSuccess(
      res,
      {
        status: 'ok',
        service: 'CivicFix Backend API',
        uptime_seconds: Math.round(process.uptime()),
        database: {
          connected: true,
          server_time: dbTime,
        },
        timestamp: new Date().toISOString(),
      },
      'Service and PostgreSQL database are healthy.'
    );
  } catch (err) {
    return sendError(
      res,
      503,
      'Service is running, but PostgreSQL database connection failed.',
      'DATABASE_CONNECTION_FAILED',
      {
        database_connected: false,
        reason: err.message,
      }
    );
  }
};

module.exports = {
  getHealth,
};
