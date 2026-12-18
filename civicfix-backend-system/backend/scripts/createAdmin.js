const readline = require('readline');
const bcrypt = require('bcrypt');
const { withTransaction, closePool } = require('../config/db');
const { BCRYPT_SALT_ROUNDS } = require('../services/authService');
const { recordAuditLog } = require('../services/auditService');

const parseCliArgs = (argv) => {
  const args = {};
  for (let i = 0; i < argv.length; i += 1) {
    const token = argv[i];
    if (token.startsWith('--')) {
      const key = token.slice(2);
      const next = argv[i + 1];
      if (!next || next.startsWith('--')) {
        args[key] = true;
      } else {
        args[key] = next;
        i += 1;
      }
    }
  }
  return args;
};

const askQuestion = (rl, promptText) =>
  new Promise((resolve) => {
    rl.question(promptText, (answer) => resolve(answer.trim()));
  });

const provisionSuperAdmin = async ({ name, email, password, phone = null }) => {
  const normalizedEmail = String(email || '').trim().toLowerCase();
  if (!name || String(name).trim().length < 2) {
    throw new Error('Super Administrator name must be at least 2 characters.');
  }
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(normalizedEmail)) {
    throw new Error('Please provide a valid email address.');
  }
  if (!password || String(password).length < 8) {
    throw new Error('Super Administrator password must be at least 8 characters.');
  }

  const passwordHash = await bcrypt.hash(String(password), BCRYPT_SALT_ROUNDS);

  return withTransaction(async (client) => {
    const existing = await client.query(
      'SELECT id, role FROM users WHERE LOWER(email) = $1 LIMIT 1 FOR UPDATE',
      [normalizedEmail]
    );

    let saved;
    let action;

    if (existing.rows.length > 0) {
      const { rows } = await client.query(
        `UPDATE users
         SET name = $1,
             password_hash = $2,
             phone = COALESCE($3, phone),
             role = 'super_admin',
             department_id = NULL,
             is_active = TRUE,
             deactivated_at = NULL,
             deactivated_by = NULL,
             legacy_role_migration_required = FALSE,
             updated_at = NOW()
         WHERE id = $4
         RETURNING id, name, email, phone, role, department_id, is_active`,
        [String(name).trim(), passwordHash, phone ? String(phone).trim() : null, existing.rows[0].id]
      );
      saved = rows[0];
      action = 'SUPER_ADMIN_PROMOTED_CLI';
    } else {
      const { rows } = await client.query(
        `INSERT INTO users (
           name, email, password_hash, phone, role, department_id, is_active, legacy_role_migration_required
         )
         VALUES ($1, $2, $3, $4, 'super_admin', NULL, TRUE, FALSE)
         RETURNING id, name, email, phone, role, department_id, is_active`,
        [String(name).trim(), normalizedEmail, passwordHash, phone ? String(phone).trim() : null]
      );
      saved = rows[0];
      action = 'SUPER_ADMIN_CREATED_CLI';
    }

    await recordAuditLog(
      {
        actorUserId: saved.id,
        actorRole: 'super_admin',
        action,
        targetType: 'user',
        targetId: saved.id,
        summary: `Provisioned super_admin account "${saved.name}" (${saved.email}) via server CLI.`,
        metadata: {
          previous_role: existing.rows[0] ? existing.rows[0].role : null,
          new_role: 'super_admin',
        },
      },
      client
    );

    return { saved, action };
  });
};

const run = async () => {
  const args = parseCliArgs(process.argv.slice(2));
  let rl = null;

  try {
    let name = args.name || process.env.ADMIN_NAME || '';
    let email = args.email || process.env.ADMIN_EMAIL || '';
    let password = args.password || process.env.ADMIN_PASSWORD || '';
    let phone = args.phone || process.env.ADMIN_PHONE || '';

    if (!name || !email || !password) {
      rl = readline.createInterface({
        input: process.stdin,
        output: process.stdout,
      });

      if (!name) {
        name = await askQuestion(rl, 'Super Administrator full name: ');
      }
      if (!email) {
        email = await askQuestion(rl, 'Super Administrator email: ');
      }
      if (!password) {
        password = await askQuestion(rl, 'Super Administrator password (min 8 chars): ');
      }
      if (!phone && args.phone === undefined) {
        phone = await askQuestion(rl, 'Super Administrator phone (optional, press Enter to skip): ');
      }
    }

    const { saved, action } = await provisionSuperAdmin({ name, email, password, phone });
    console.log(`[CivicFix SuperAdmin] ${action} succeeded:`);
    console.log(JSON.stringify(saved, null, 2));
  } catch (err) {
    console.error('[CivicFix SuperAdmin] Provisioning failed:', err.message);
    process.exitCode = 1;
  } finally {
    if (rl) {
      rl.close();
    }
    await closePool();
  }
};

if (require.main === module) {
  run();
}

module.exports = {
  provisionSuperAdmin,
};
