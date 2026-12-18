const { testConnection, closePool } = require('../config/db');
const { initializeDatabase, SQL_SCRIPTS_IN_ORDER } = require('../config/initDb');

const run = async () => {
  try {
    console.log('[CivicFix DB Init] Testing PostgreSQL connection...');
    const dbTime = await testConnection();
    console.log(`[CivicFix DB Init] Connected (PostgreSQL time: ${dbTime.toISOString()}).`);

    console.log(
      `[CivicFix DB Init] Running idempotent scripts: ${SQL_SCRIPTS_IN_ORDER.join(' -> ')}`
    );
    await initializeDatabase();
    console.log('[CivicFix DB Init] Database initialized successfully without data loss.');
  } catch (err) {
    console.error('[CivicFix DB Init] Initialization failed:', err.message);
    process.exitCode = 1;
  } finally {
    await closePool();
  }
};

run();
