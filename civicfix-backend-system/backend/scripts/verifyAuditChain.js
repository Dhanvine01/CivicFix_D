const { closePool } = require('../config/db');
const { verifyAuditLogChain } = require('../services/auditService');

const run = async () => {
  try {
    const report = await verifyAuditLogChain();
    console.log(JSON.stringify(report, null, 2));
    if (!report.valid) {
      console.error(
        `[CivicFix Audit Verify] INTEGRITY FAILURE: ${report.broken_entries.length} broken entry(s) detected.`
      );
      process.exitCode = 1;
    } else {
      console.log(
        `[CivicFix Audit Verify] PASSED: ${report.checked_count} audit log entry(s) verified cleanly.`
      );
    }
  } catch (err) {
    console.error('[CivicFix Audit Verify] Failed:', err.message);
    process.exitCode = 1;
  } finally {
    await closePool();
  }
};

run();
