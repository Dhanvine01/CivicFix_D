const { testConnection, closePool } = require('../config/db');
const { runMigrations, rollbackLastMigration } = require('../config/initDb');

const run = async () => {
  const command = (process.argv[2] || 'up').toLowerCase();

  try {
    const dbTime = await testConnection();
    console.log(`[CivicFix Migrate] Connected to PostgreSQL (server time: ${dbTime.toISOString()}).`);

    if (command === 'up') {
      const { applied } = await runMigrations();
      if (applied.length === 0) {
        console.log('[CivicFix Migrate] All migrations are already up to date.');
      } else {
        console.log(`[CivicFix Migrate] Applied ${applied.length} migration(s):`);
        for (const version of applied) {
          console.log(`  - ${version}`);
        }
      }
    } else if (command === 'down') {
      const confirmBackupVerified =
        process.argv.includes('--confirm-backup-verified') ||
        String(process.env.ROLLBACK_BACKUP_VERIFIED || '').toLowerCase() === 'true';

      const { rolledBack } = await rollbackLastMigration({ confirmBackupVerified });
      if (!rolledBack) {
        console.log('[CivicFix Migrate] No applied migrations to roll back.');
      } else {
        console.log(`[CivicFix Migrate] Rolled back migration: ${rolledBack}`);
        if (rolledBack === '005_three_level_rbac_and_audit_logs') {
          console.log(
            '[CivicFix Migrate] Security notice: All administrative accounts have been set inactive, ' +
              'V3 metadata was archived to rbac_v3_rollback_archive, and admin_audit_logs was preserved in place.'
          );
        }
      }
    } else {
      throw new Error(`Unknown command "${command}". Use "up" or "down".`);
    }
  } catch (err) {
    console.error('[CivicFix Migrate] Failed:', err.message);
    process.exitCode = 1;
  } finally {
    await closePool();
  }
};

run();
