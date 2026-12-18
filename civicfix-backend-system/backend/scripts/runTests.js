const { execFileSync, spawnSync } = require('child_process');
const path = require('path');
const env = require('../config/env');

if (!env.databaseUrl) {
  console.error('[CivicFix Tests] DATABASE_URL / TEST_DATABASE_URL is not configured.');
  process.exit(1);
}

const rawTestUrl = (process.env.TEST_DATABASE_URL || '').trim();
let testUrlStr = rawTestUrl;
if (!testUrlStr) {
  const derived = new URL(env.databaseUrl);
  derived.pathname = '/civicfix_test';
  testUrlStr = derived.toString();
}

const parsedTestUrl = new URL(testUrlStr);
if (!parsedTestUrl.pathname.endsWith('_test')) {
  console.error(
    `[CivicFix Tests] Refusing to run tests against non-test database "${parsedTestUrl.pathname}". ` +
      'Configure TEST_DATABASE_URL pointing to civicfix_test.'
  );
  process.exit(1);
}

const testEnv = {
  ...process.env,
  NODE_ENV: 'test',
  DATABASE_URL: testUrlStr,
};

console.log(`[CivicFix Tests] Initializing isolated database "${parsedTestUrl.pathname.replace(/^\//, '')}"...`);
execFileSync(process.execPath, ['scripts/initDatabase.js'], {
  cwd: path.resolve(__dirname, '..'),
  env: testEnv,
  stdio: 'inherit',
});

console.log('[CivicFix Tests] Running unit and integration tests against civicfix_test...');
const result = spawnSync(
  process.execPath,
  ['--test', '--test-concurrency=1', 'tests/core.test.js', 'tests/api_integration.test.js', 'tests/duplicate_and_fraud.test.js', 'tests/comprehensiveAudit.test.js', 'tests/citizenTrustAndRecognition.test.js', 'tests/non_civic_and_privacy.test.js'],
  {
    cwd: path.resolve(__dirname, '..'),
    env: testEnv,
    stdio: 'inherit',
  }
);

process.exit(result.status ?? 1);
