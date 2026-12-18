const fs = require('fs');
const path = require('path');
const env = require('./env');
const { query, withTransaction } = require('./db');

const SQL_SCRIPTS_IN_ORDER = [
  'schema.sql',
  'constraints.sql',
  'indexes.sql',
  'seed.sql',
];

const ensureMigrationsTable = async (client) => {
  await client.query(`
    CREATE TABLE IF NOT EXISTS schema_migrations (
      version VARCHAR(120) PRIMARY KEY,
      applied_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
    )
  `);
};

const getMigrationFiles = (direction = 'up') => {
  if (!fs.existsSync(env.migrationsDir)) {
    return [];
  }
  const suffix = `.${direction}.sql`;
  return fs
    .readdirSync(env.migrationsDir)
    .filter((file) => file.endsWith(suffix))
    .sort();
};

/**
 * Applies all pending versioned UP migrations from backend/migrations/ inside
 * individual transactions, tracking applied versions in schema_migrations.
 */
const runMigrations = async () => {
  const upFiles = getMigrationFiles('up');
  if (upFiles.length === 0) {
    return { applied: [] };
  }

  await query(`
    CREATE TABLE IF NOT EXISTS schema_migrations (
      version VARCHAR(120) PRIMARY KEY,
      applied_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
    )
  `);

  const { rows: appliedRows } = await query('SELECT version FROM schema_migrations');
  const appliedSet = new Set(appliedRows.map((row) => row.version));

  const newlyApplied = [];
  for (const filename of upFiles) {
    const version = filename.replace(/\.up\.sql$/, '');
    if (appliedSet.has(version)) {
      continue;
    }

    const fullPath = path.join(env.migrationsDir, filename);
    const sql = fs.readFileSync(fullPath, 'utf8');

    await withTransaction(async (client) => {
      await ensureMigrationsTable(client);
      await client.query(sql);
      await client.query(
        'INSERT INTO schema_migrations (version) VALUES ($1) ON CONFLICT (version) DO NOTHING',
        [version]
      );
    });

    newlyApplied.push(version);
  }

  return { applied: newlyApplied };
};

const BACKUP_REQUIRED_ROLLBACK_VERSIONS = new Set([
  '005_three_level_rbac_and_audit_logs',
]);

/**
 * Rolls back the most recently applied versioned migration using its matching
 * .down.sql file inside a transaction.
 *
 * For high-impact governance migrations (e.g. 005_three_level_rbac_and_audit_logs),
 * requires explicit operator confirmation that a verified database backup exists.
 */
const rollbackLastMigration = async ({ confirmBackupVerified = false } = {}) => {
  await query(`
    CREATE TABLE IF NOT EXISTS schema_migrations (
      version VARCHAR(120) PRIMARY KEY,
      applied_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
    )
  `);

  const { rows } = await query(
    'SELECT version FROM schema_migrations ORDER BY version DESC, applied_at DESC LIMIT 1'
  );

  if (rows.length === 0) {
    return { rolledBack: null };
  }

  const version = rows[0].version;

  if (BACKUP_REQUIRED_ROLLBACK_VERSIONS.has(version) && !confirmBackupVerified) {
    throw new Error(
      `Refusing to roll back "${version}" without verified backup confirmation. ` +
        'Rolling back three-level RBAC removes V3 live columns (after snapshotting to rbac_v3_rollback_archive) ' +
        'and forces ALL administrative accounts inactive to prevent privilege escalation. ' +
        'Create and verify a pg_dump backup first, then re-run with --confirm-backup-verified ' +
        '(or set ROLLBACK_BACKUP_VERIFIED=true).'
    );
  }

  const downPath = path.join(env.migrationsDir, `${version}.down.sql`);
  if (!fs.existsSync(downPath)) {
    throw new Error(`Rollback script not found for migration "${version}": ${downPath}`);
  }

  const sql = fs.readFileSync(downPath, 'utf8');
  await withTransaction(async (client) => {
    await client.query(sql);
    await client.query('DELETE FROM schema_migrations WHERE version = $1', [version]);
  });

  return { rolledBack: version };
};

/**
 * Safely and idempotently executes the base PostgreSQL schema scripts (if present)
 * followed by all pending versioned migrations without destroying existing records.
 */
const initializeDatabase = async () => {
  if (fs.existsSync(env.databaseDir)) {
    await withTransaction(async (client) => {
      for (const filename of SQL_SCRIPTS_IN_ORDER) {
        const fullPath = path.join(env.databaseDir, filename);
        if (!fs.existsSync(fullPath)) {
          throw new Error(`Required SQL initialization file missing: ${fullPath}`);
        }
        const sql = fs.readFileSync(fullPath, 'utf8');
        await client.query(sql);
      }
    });
  }

  const migrationResult = await runMigrations();
  return migrationResult;
};

module.exports = {
  initializeDatabase,
  runMigrations,
  rollbackLastMigration,
  SQL_SCRIPTS_IN_ORDER,
};
