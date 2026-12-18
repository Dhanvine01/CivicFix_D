const crypto = require('crypto');
const { query, withTransaction } = require('../config/db');
const { isDepartmentAdmin } = require('../utils/roles');

const GENESIS_HASH = '0'.repeat(64);
const AUDIT_CHAIN_LOCK_KEY = 'civicfix_admin_audit_logs_chain';

/**
 * Recursively produces a deterministic JSON string (with sorted object keys)
 * so SHA-256 verification matches identically after PostgreSQL JSONB round-trips.
 */
const canonicalStringify = (value) => {
  if (value === null || value === undefined) {
    return 'null';
  }
  if (value instanceof Date) {
    return JSON.stringify(value.toISOString());
  }
  if (Array.isArray(value)) {
    return `[${value.map((item) => canonicalStringify(item)).join(',')}]`;
  }
  if (typeof value === 'object') {
    const keys = Object.keys(value)
      .filter((k) => value[k] !== undefined)
      .sort();
    return `{${keys.map((k) => `${JSON.stringify(k)}:${canonicalStringify(value[k])}`).join(',')}}`;
  }
  return JSON.stringify(value);
};

/**
 * Computes the deterministic SHA-256 hex digest for a single audit chain entry.
 */
const computeAuditEntryHash = ({
  sequenceNo,
  createdAtIso,
  actorUserId = null,
  actorRole,
  action,
  targetType,
  targetId = null,
  departmentId = null,
  summary,
  metadata = {},
  ipAddress = null,
  previousHash,
}) => {
  const payload = [
    String(sequenceNo),
    String(createdAtIso),
    actorUserId !== null && actorUserId !== undefined ? String(actorUserId) : '',
    String(actorRole || ''),
    String(action || ''),
    String(targetType || ''),
    targetId !== null && targetId !== undefined ? String(targetId) : '',
    departmentId !== null && departmentId !== undefined ? String(departmentId) : '',
    String(summary || ''),
    canonicalStringify(metadata || {}),
    ipAddress ? String(ipAddress) : '',
    String(previousHash || GENESIS_HASH),
  ].join('|');

  return crypto.createHash('sha256').update(payload, 'utf8').digest('hex');
};

/**
 * Appends a single hash-chained audit record inside an advisory-locked transaction.
 * Accepts an optional pg PoolClient so audit records commit atomically with the
 * underlying administrative operation.
 */
const recordAuditLog = async (
  {
    actorUserId = null,
    actorRole,
    action,
    targetType,
    targetId = null,
    departmentId = null,
    summary,
    metadata = {},
    ipAddress = null,
  },
  client = null
) => {
  const executeInsert = async (txClient) => {
    // Serialize chain head reads + inserts across concurrent requests to prevent forks
    await txClient.query('SELECT pg_advisory_xact_lock(hashtext($1))', [AUDIT_CHAIN_LOCK_KEY]);

    const { rows: lastRows } = await txClient.query(
      `SELECT sequence_no, entry_hash
       FROM admin_audit_logs
       ORDER BY sequence_no DESC
       LIMIT 1`
    );

    const previousHash = lastRows.length > 0 ? lastRows[0].entry_hash : GENESIS_HASH;

    const { rows: seqRows } = await txClient.query(
      `SELECT nextval(pg_get_serial_sequence('admin_audit_logs', 'sequence_no'))::BIGINT AS seq`
    );
    const sequenceNo = Number(seqRows[0].seq);
    const createdAtIso = new Date().toISOString();
    const safeMetadata = metadata && typeof metadata === 'object' ? metadata : {};
    const cleanSummary = String(summary || action).trim();
    const cleanIp = ipAddress ? String(ipAddress).slice(0, 64) : null;

    const entryHash = computeAuditEntryHash({
      sequenceNo,
      createdAtIso,
      actorUserId,
      actorRole,
      action,
      targetType,
      targetId,
      departmentId,
      summary: cleanSummary,
      metadata: safeMetadata,
      ipAddress: cleanIp,
      previousHash,
    });

    const { rows } = await txClient.query(
      `INSERT INTO admin_audit_logs (
         sequence_no,
         actor_user_id,
         actor_role,
         action,
         target_type,
         target_id,
         department_id,
         summary,
         metadata,
         ip_address,
         previous_hash,
         entry_hash,
         created_at
       )
       VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9::jsonb, $10, $11, $12, $13::timestamptz)
       RETURNING *`,
      [
        sequenceNo,
        actorUserId,
        actorRole,
        action,
        targetType,
        targetId,
        departmentId,
        cleanSummary,
        JSON.stringify(safeMetadata),
        cleanIp,
        previousHash,
        entryHash,
        createdAtIso,
      ]
    );

    return rows[0];
  };

  if (client) {
    return executeInsert(client);
  }
  return withTransaction(executeInsert);
};

/**
 * Walks the entire admin_audit_logs SHA-256 chain from genesis to tip,
 * verifying both previous_hash linkage and recomputed entry_hash digests.
 */
const verifyAuditLogChain = async () => {
  const { rows } = await query(
    `SELECT
       id,
       sequence_no,
       actor_user_id,
       actor_role,
       action,
       target_type,
       target_id,
       department_id,
       summary,
       metadata,
       ip_address,
       previous_hash,
       entry_hash,
       created_at
     FROM admin_audit_logs
     ORDER BY sequence_no ASC`
  );

  let expectedPrevHash = GENESIS_HASH;
  let latestSequenceNo = null;
  let latestHash = GENESIS_HASH;
  const brokenEntries = [];

  for (const row of rows) {
    const seq = Number(row.sequence_no);
    const createdAtIso = new Date(row.created_at).toISOString();

    if (row.previous_hash !== expectedPrevHash) {
      brokenEntries.push({
        id: row.id,
        sequence_no: seq,
        reason: 'PREVIOUS_HASH_MISMATCH',
        expected_previous_hash: expectedPrevHash,
        actual_previous_hash: row.previous_hash,
      });
    }

    const recomputedHash = computeAuditEntryHash({
      sequenceNo: seq,
      createdAtIso,
      actorUserId: row.actor_user_id,
      actorRole: row.actor_role,
      action: row.action,
      targetType: row.target_type,
      targetId: row.target_id,
      departmentId: row.department_id,
      summary: row.summary,
      metadata: row.metadata || {},
      ipAddress: row.ip_address,
      previousHash: row.previous_hash,
    });

    if (row.entry_hash !== recomputedHash) {
      brokenEntries.push({
        id: row.id,
        sequence_no: seq,
        reason: 'ENTRY_HASH_MISMATCH',
        expected_entry_hash: recomputedHash,
        actual_entry_hash: row.entry_hash,
      });
    }

    expectedPrevHash = row.entry_hash;
    latestSequenceNo = seq;
    latestHash = row.entry_hash;
  }

  return {
    valid: brokenEntries.length === 0,
    integrity_valid: brokenEntries.length === 0,
    checked_count: rows.length,
    genesis_hash: GENESIS_HASH,
    latest_sequence_no: latestSequenceNo,
    latest_hash: rows.length > 0 ? latestHash : null,
    broken_entries: brokenEntries,
    threat_model_note:
      'Protected by PostgreSQL BEFORE UPDATE/DELETE immutability triggers and SHA-256 hash chaining. For defense against a malicious PostgreSQL superuser rewriting the full table, periodically anchor latest_hash externally.',
  };
};

/**
 * Lists administrative audit logs with strict SQL-level department isolation for department_admin.
 */
const listAuditLogs = async ({ requester, filters = {} }) => {
  const page = Number(filters.page) > 0 ? Number(filters.page) : 1;
  const limit = Number(filters.limit) > 0 ? Math.min(Number(filters.limit), 100) : 25;
  const offset = (page - 1) * limit;

  const conditions = [];
  const params = [];

  if (isDepartmentAdmin(requester)) {
    // Strictly lock department_admin to their own department_id in SQL
    params.push(Number(requester.department_id));
    conditions.push(`a.department_id = $${params.length}`);
  } else if (filters.department_id) {
    params.push(Number(filters.department_id));
    conditions.push(`a.department_id = $${params.length}`);
  }

  if (filters.actor_user_id) {
    params.push(Number(filters.actor_user_id));
    conditions.push(`a.actor_user_id = $${params.length}`);
  }

  if (filters.action) {
    params.push(String(filters.action).trim());
    conditions.push(`a.action = $${params.length}`);
  }

  if (filters.target_type) {
    params.push(String(filters.target_type).trim());
    conditions.push(`a.target_type = $${params.length}`);
  }

  if (filters.target_id) {
    params.push(Number(filters.target_id));
    conditions.push(`a.target_id = $${params.length}`);
  }

  if (filters.date_from) {
    params.push(filters.date_from);
    conditions.push(`a.created_at >= $${params.length}::timestamptz`);
  }

  if (filters.date_to) {
    params.push(filters.date_to);
    conditions.push(`a.created_at <= $${params.length}::timestamptz`);
  }

  const whereClause = conditions.length > 0 ? `WHERE ${conditions.join(' AND ')}` : '';

  const countRes = await query(
    `SELECT COUNT(*)::INTEGER AS total
     FROM admin_audit_logs a
     ${whereClause}`,
    params
  );

  const dataParams = [...params, limit, offset];
  const { rows } = await query(
    `SELECT
       a.id,
       a.sequence_no,
       a.actor_user_id,
       u.name AS actor_name,
       u.email AS actor_email,
       a.actor_role,
       a.action,
       a.target_type,
       a.target_id,
       a.department_id,
       d.name AS department_name,
       d.code AS department_code,
       a.summary,
       a.metadata,
       a.ip_address,
       a.previous_hash,
       a.entry_hash,
       a.created_at
     FROM admin_audit_logs a
     LEFT JOIN users u ON u.id = a.actor_user_id
     LEFT JOIN departments d ON d.id = a.department_id
     ${whereClause}
     ORDER BY a.sequence_no DESC
     LIMIT $${dataParams.length - 1}
     OFFSET $${dataParams.length}`,
    dataParams
  );

  return {
    items: rows.map((row) => ({
      ...row,
      sequence_no: Number(row.sequence_no),
    })),
    pagination: {
      page,
      limit,
      total: countRes.rows[0].total,
    },
  };
};

/**
 * Convenience wrapper normalizing both { actorUser, actionType, targetEntity, details }
 * and { actorUserId, actorRole, action, targetType, metadata } into recordAuditLog.
 */
const logAdminAction = async (params = {}, client = null) => {
  const actorUser = params.actorUser || null;
  const actorUserId =
    params.actorUserId !== undefined
      ? params.actorUserId
      : params.actorId !== undefined
      ? params.actorId
      : actorUser && actorUser.id
      ? Number(actorUser.id)
      : null;
  const actorRole =
    params.actorRole || (actorUser && actorUser.role) || 'super_admin';
  const action = params.action || params.actionType || 'ADMIN_ACTION';
  const targetType = params.targetType || params.targetEntity || 'system';
  const targetId =
    params.targetId !== undefined && params.targetId !== null
      ? Number(params.targetId)
      : null;
  const departmentId =
    params.departmentId !== undefined && params.departmentId !== null
      ? Number(params.departmentId)
      : actorUser && actorUser.department_id
      ? Number(actorUser.department_id)
      : null;
  const metadata = params.metadata || params.details || {};
  const summary =
    params.summary ||
    (metadata && metadata.summary) ||
    `${action} on ${targetType}${targetId ? ` #${targetId}` : ''}`;
  const ipAddress = params.ipAddress || null;

  return recordAuditLog(
    {
      actorUserId,
      actorRole,
      action,
      targetType,
      targetId,
      departmentId,
      summary,
      metadata,
      ipAddress,
    },
    client
  );
};

module.exports = {
  GENESIS_HASH,
  canonicalStringify,
  computeAuditEntryHash,
  recordAuditLog,
  logAdminAction,
  verifyAuditLogChain,
  listAuditLogs,
};

