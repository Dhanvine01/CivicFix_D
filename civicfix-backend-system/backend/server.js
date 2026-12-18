const env = require('./config/env');
const app = require('./app');
const { testConnection, closePool } = require('./config/db');
const { initializeDatabase } = require('./config/initDb');
const { ensureUploadsDirectory } = require('./services/fileService');
const {
  startEscalationScheduler,
  stopEscalationScheduler,
  processOverdueComplaints,
} = require('./services/escalationService');
const { logNetworkAccessInfo } = require('./utils/network');

let server = null;

const bootstrap = async () => {
  ensureUploadsDirectory();

  if (env.usingEphemeralJwtSecret) {
    console.warn(
      '[CivicFix Security] JWT_SECRET is not set or uses the placeholder value. ' +
        'Generated an ephemeral in-memory secret for this session. Configure JWT_SECRET in backend/.env for persistent tokens.'
    );
  }

  let dbConnected = false;
  try {
    const dbTime = await testConnection();
    dbConnected = true;
    console.log(`[CivicFix DB] Connected to PostgreSQL (server time: ${dbTime.toISOString()}).`);

    if (env.autoInitDb) {
      await initializeDatabase();
      console.log('[CivicFix DB] Schema, constraints, indexes, and seed data verified safely.');
    }
  } catch (err) {
    console.error(`[CivicFix DB] Startup connection/initialization warning: ${err.message}`);
    console.error(
      '[CivicFix DB] Verify PostgreSQL is running and DATABASE_URL in backend/.env is configured.'
    );
  }

  server = app.listen(env.port, env.host, () => {
    logNetworkAccessInfo(env.port);
  });

  startEscalationScheduler();

  if (dbConnected) {
    // Perform an initial non-blocking check for overdue complaints at startup
    processOverdueComplaints().catch((err) => {
      console.error('[CivicFix Escalation] Initial startup check failed:', err.message);
    });
  }
};

const shutdown = async (signal) => {
  console.log(`\n[CivicFix] Received ${signal}. Shutting down gracefully...`);
  stopEscalationScheduler();

  if (server) {
    await new Promise((resolve) => {
      server.close(() => resolve());
    });
  }

  try {
    await closePool();
    console.log('[CivicFix DB] PostgreSQL connection pool closed.');
  } catch (err) {
    console.error('[CivicFix DB] Error closing pool:', err.message);
  }

  process.exit(0);
};

process.on('SIGINT', () => shutdown('SIGINT'));
process.on('SIGTERM', () => shutdown('SIGTERM'));

bootstrap().catch((err) => {
  console.error('[CivicFix] Fatal startup error:', err);
  process.exit(1);
});
