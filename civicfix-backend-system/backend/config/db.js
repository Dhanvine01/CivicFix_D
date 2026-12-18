const { Pool } = require('pg');
const env = require('./env');

if (!env.databaseUrl) {
  console.warn(
    '[CivicFix DB] DATABASE_URL is not set. Copy backend/.env.example to backend/.env and configure PostgreSQL.'
  );
}

const pool = new Pool({
  connectionString: env.databaseUrl || undefined,
  max: 20,
  idleTimeoutMillis: 30000,
  connectionTimeoutMillis: 10000,
});

pool.on('error', (err) => {
  console.error('[CivicFix DB] Unexpected PostgreSQL pool error:', err.message);
});

/**
 * Execute a parameterized SQL query against the connection pool.
 * @param {string} text SQL statement with $1, $2... placeholders
 * @param {Array} [params] Parameter values
 */
const query = (text, params = []) => pool.query(text, params);

/**
 * Execute multiple SQL operations inside a single PostgreSQL transaction.
 * Automatically commits on success and rolls back on any thrown error.
 * @param {(client: import('pg').PoolClient) => Promise<T>} callback
 * @returns {Promise<T>}
 */
const withTransaction = async (callback) => {
  const client = await pool.connect();
  try {
    await client.query('BEGIN');
    const result = await callback(client);
    await client.query('COMMIT');
    return result;
  } catch (error) {
    try {
      await client.query('ROLLBACK');
    } catch (rollbackError) {
      console.error('[CivicFix DB] Failed to rollback transaction:', rollbackError.message);
    }
    throw error;
  } finally {
    client.release();
  }
};

/**
 * Test database connectivity using SELECT NOW().
 */
const testConnection = async () => {
  const { rows } = await pool.query('SELECT NOW() AS db_time');
  return rows[0].db_time;
};

/**
 * Gracefully close the PostgreSQL pool.
 */
const closePool = async () => {
  await pool.end();
};

module.exports = {
  pool,
  query,
  withTransaction,
  testConnection,
  closePool,
};
