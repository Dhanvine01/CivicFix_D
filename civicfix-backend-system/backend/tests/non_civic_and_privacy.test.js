const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const fsp = require('fs/promises');
const http = require('node:http');
const path = require('path');
const crypto = require('crypto');
const jwt = require('jsonwebtoken');
const app = require('../app');
const db = require('../config/db');
const env = require('../config/env');
const aiService = require('../services/aiService');
const { ensureRedactedImage, shutdownPrivacyWorker } = require('../services/privacyBlurService');
const { toRelativeImagePath, deleteUploadSafely } = require('../services/fileService');

const FIXTURES_DIR = path.join(__dirname, 'fixtures', 'real_audit');

async function postMultipart(baseUrl, urlPath, token, fields = {}, filePath = null, fileName = 'photo.jpg') {
  const form = new FormData();
  for (const [k, v] of Object.entries(fields)) {
    if (v !== null && v !== undefined) form.append(k, String(v));
  }
  if (filePath) {
    const buf = await fsp.readFile(filePath);
    form.append('image', new Blob([buf], { type: 'image/jpeg' }), fileName);
  }
  const headers = {};
  if (token) headers.Authorization = `Bearer ${token}`;
  const res = await fetch(`${baseUrl}${urlPath}`, { method: 'POST', headers, body: form });
  const text = await res.text();
  let json = null;
  try {
    json = JSON.parse(text);
  } catch {}
  return { status: res.status, json, text };
}

test('PART 12A Audit: Non-Civic Blocking (Gemini + Groq + Spoof Bypass), Real CV Face/Plate Privacy Blurring, Admin Original RBAC & Fail-Closed', { skip: !require('node:fs').existsSync(path.join(__dirname, 'fixtures', 'real_audit', 'pr_multi_plates.jpg')) && 'Optional image fixtures are not included' }, async () => {
  const dbCheck = await db.query('SELECT current_database() AS db');
  assert.ok(dbCheck.rows[0].db.endsWith('_test'), `Must run on civicfix_test, got ${dbCheck.rows[0].db}`);

  const server = http.createServer(app);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;
  const suffix = `p12a_${Date.now()}`;
  const cleanupFiles = [];

  try {
    const reg = await fetch(`${baseUrl}/api/auth/register`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        name: `Audit Citizen ${suffix}`,
        email: `p12a_cit_${suffix}@example.test`,
        password: 'Password123!',
      }),
    });
    const regJson = await reg.json();
    assert.equal(reg.status, 201);
    const citToken = regJson.data.token;
    const citId = regJson.data.user.id;

    const saRow = (await db.query(`SELECT id, email, role FROM users WHERE role = 'super_admin' AND is_active = TRUE LIMIT 1`)).rows[0];
    const saToken = jwt.sign({ sub: saRow.id, role: saRow.role, email: saRow.email }, env.jwtSecret, { expiresIn: '1h' });

    const bottlePath = path.join(FIXTURES_DIR, 'nc_water_bottle.jpg');
    const bottleUploadCopy = path.resolve(env.uploadsDir, `bottle_p12a_${suffix}.jpg`);
    await fsp.copyFile(bottlePath, bottleUploadCopy);
    cleanupFiles.push(bottleUploadCopy);

    // 1. Gemini Primary Non-Civic detection + Groq Secondary Fallback parity
    aiService.resetGeminiQuotaState();
    const geminiMockFetch = async () =>
      new Response(
        JSON.stringify({
          candidates: [
            {
              content: {
                parts: [
                  {
                    text: JSON.stringify({
                      is_civic_issue: false,
                      validation_status: 'NON_CIVIC',
                      detected_issue_type: 'Other',
                      suggested_category: 'Other',
                      suggested_severity: 'low',
                      confidence_score: 0.99,
                      explanation: 'Personal water bottle indoors with no municipal issue.',
                    }),
                  },
                ],
              },
            },
          ],
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      );

    const gemNonCivic = await aiService.analyzeIssueImage({
      userId: citId,
      uploadedFile: { path: bottleUploadCopy, filename: path.basename(bottleUploadCopy), mimetype: 'image/jpeg' },
      fetchImpl: geminiMockFetch,
    });
    assert.equal(gemNonCivic.validation_status, 'NON_CIVIC');
    assert.equal(gemNonCivic.is_civic_issue, false);
    assert.equal(gemNonCivic.allow_accept_suggestion, false);
    assert.equal(gemNonCivic.allow_submission, false);
    assert.match(gemNonCivic.user_warning || '', /does not appear to show a civic issue/i);

    aiService.resetGeminiQuotaState();
    const groqMockClient = {
      chat: {
        completions: {
          create: async () => ({
            choices: [
              {
                message: {
                  content: JSON.stringify({
                    is_civic_issue: false,
                    validation_status: 'NON_CIVIC',
                    detected_issue_type: 'Other',
                    suggested_category: 'Other',
                    suggested_severity: 'low',
                    confidence_score: 0.98,
                    explanation: 'Indoor personal bottle detected by Groq fallback.',
                  }),
                },
              },
            ],
          }),
        },
      },
    };

    const groqNonCivic = await aiService.analyzeIssueImage({
      userId: citId,
      uploadedFile: { path: bottleUploadCopy, filename: path.basename(bottleUploadCopy), mimetype: 'image/jpeg' },
      fetchImpl: async () =>
        new Response(JSON.stringify({ error: { status: 'RESOURCE_EXHAUSTED', message: 'Quota' } }), { status: 429 }),
      groqClient: groqMockClient,
    });
    aiService.resetGeminiQuotaState();
    assert.equal(groqNonCivic.fallback_used, true);
    assert.equal(groqNonCivic.provider, 'groq');
    assert.equal(groqNonCivic.validation_status, 'NON_CIVIC');
    assert.equal(groqNonCivic.allow_accept_suggestion, false);
    assert.equal(groqNonCivic.allow_submission, false);

    // 2. HTTP POST /api/issues MUST reject non-civic photo with 422 even when citizen sends spoofed civic text & flags
    const spoofAttempt = await postMultipart(
      baseUrl,
      '/api/issues',
      citToken,
      {
        category_id: 1,
        title: 'Dangerous highway pothole',
        description: 'Huge deep pothole near main college gate blocking traffic.',
        latitude: 12.9115,
        longitude: 74.8995,
        address: 'Main Highway, Vamanjoor',
        locality: 'Vamanjoor',
        ai_analysis_id: gemNonCivic.analysis_id,
        is_civic_issue: true,
      },
      bottlePath,
      'spoof_bottle.jpg'
    );
    assert.equal(spoofAttempt.status, 422, `Expected 422 non-civic rejection, got ${spoofAttempt.status}: ${spoofAttempt.text}`);
    assert.equal(spoofAttempt.json.error.code, 'NON_CIVIC_IMAGE_REJECTED');

    // 3. Direct validateEvidenceForIssueSubmission blocks non-civic photo WITH misleading civic text without prior analyze-image
    await assert.rejects(
      () =>
        aiService.validateEvidenceForIssueSubmission({
          uploadedFile: { path: bottlePath, mimetype: 'image/jpeg' },
          userId: citId,
          title: 'Severe broken streetlight sparking',
          description: 'Streetlight pole fallen on road causing outage.',
          selectedCategoryName: 'Streetlights',
          fetchImpl: async () =>
            new Response(JSON.stringify({ error: { status: 'RESOURCE_EXHAUSTED' } }), { status: 429 }),
          groqClient: groqMockClient,
        }),
      (err) => err.code === 'NON_CIVIC_IMAGE_REJECTED' && err.statusCode === 422
    );

    // 4. Genuine unusual civic issue under "Other" is NOT falsely blocked (allows submission)
    aiService.resetGeminiQuotaState();
    const benchRes = await aiService.validateEvidenceForIssueSubmission({
      uploadedFile: { path: path.join(FIXTURES_DIR, 'cv_broken_bench.jpg'), mimetype: 'image/jpeg' },
      userId: citId,
      title: 'Broken public park bench',
      description: 'Wooden slats snapped on municipal park bench.',
      selectedCategoryName: 'Other',
      fetchImpl: async () =>
        new Response(
          JSON.stringify({
            candidates: [
              {
                content: {
                  parts: [
                    {
                      text: JSON.stringify({
                        is_civic_issue: true,
                        validation_status: 'CIVIC',
                        consistency_status: 'CONSISTENT',
                        clarification_needed: false,
                        confidence_score: 0.94,
                        explanation: 'Damaged public park bench in outdoor park.',
                      }),
                    },
                  ],
                },
              },
            ],
          }),
          { status: 200 }
        ),
    });
    assert.equal(benchRes.validation_status, 'CIVIC');
    assert.equal(benchRes.is_civic_issue, true);

    // 5. Privacy-Protected Street Issue (Multiple Plates & Background Faces) E2E RBAC + Original Preservation
    const multiPlatePath = path.join(FIXTURES_DIR, 'pr_multi_plates.jpg');
    const origSha256 = crypto.createHash('sha256').update(await fsp.readFile(multiPlatePath)).digest('hex');

    const streetSubmit = await postMultipart(
      baseUrl,
      '/api/issues',
      citToken,
      {
        category_id: 1,
        title: 'Deep road pothole beside parked vehicles',
        description: 'Severe broken asphalt pothole beside three parked cars.',
        latitude: 12.9119,
        longitude: 74.8999,
        address: 'Market Street, Kodialbail',
        locality: 'Kodialbail',
        is_public: true,
      },
      multiPlatePath,
      'street_pothole_plates.jpg'
    );
    assert.equal(streetSubmit.status, 201, `Street pothole with cars must submit cleanly: ${streetSubmit.text}`);
    const streetIssue = streetSubmit.json.data;
    if (streetIssue.image_path) cleanupFiles.push(streetIssue.image_path);
    assert.equal(streetIssue.privacy_status, 'completed_redacted');
    assert.equal(streetIssue.privacy_redacted, true);
    assert.ok(streetIssue.privacy_plates_detected >= 3, `Expected >=3 plates blurred, got ${streetIssue.privacy_plates_detected}`);

    const citImgRes = await fetch(`${baseUrl}/api/issues/${streetIssue.id}/image`, {
      headers: { Authorization: `Bearer ${citToken}` },
    });
    assert.equal(citImgRes.status, 200);
    const citBuf = Buffer.from(await citImgRes.arrayBuffer());
    const citSha256 = crypto.createHash('sha256').update(citBuf).digest('hex');
    assert.notEqual(citSha256, origSha256, 'Citizen image endpoint MUST serve blurred derivative, never original');

    const feedImgRes = await fetch(`${baseUrl}/api/feed/issues/${streetIssue.id}/image`);
    assert.equal(feedImgRes.status, 200);
    const feedBuf = Buffer.from(await feedImgRes.arrayBuffer());
    assert.equal(crypto.createHash('sha256').update(feedBuf).digest('hex'), citSha256);

    const citOrigRes = await fetch(`${baseUrl}/api/issues/${streetIssue.id}/image?variant=original`, {
      headers: { Authorization: `Bearer ${citToken}` },
    });
    assert.equal(citOrigRes.status, 403);

    const saOrigRes = await fetch(`${baseUrl}/api/issues/${streetIssue.id}/image?variant=original`, {
      headers: { Authorization: `Bearer ${saToken}` },
    });
    assert.equal(saOrigRes.status, 200);
    const saOrigBuf = Buffer.from(await saOrigRes.arrayBuffer());
    assert.equal(crypto.createHash('sha256').update(saOrigBuf).digest('hex'), origSha256, 'Original evidence must remain bit-for-bit intact');

    // 6. Fail-closed guarantee: corrupt/unreadable JPEG must NEVER serve unprocessed original!
    const badName = `corrupt_${suffix}.jpg`;
    const badFull = path.resolve(env.uploadsDir, badName);
    await fsp.writeFile(badFull, Buffer.from([0xff, 0xd8, 0xff, 0xe0, 0x00, 0x10, 0x4a, 0x46, 0x00, 0x00, 0xff, 0xd9]));
    cleanupFiles.push(badFull);
    await assert.rejects(
      () => ensureRedactedImage(toRelativeImagePath(badName), { forceRegenerate: true }),
      (err) => err.code === 'PRIVACY_PROCESSING_FAILED' && err.statusCode === 503
    );
  } finally {
    aiService.resetGeminiQuotaState();
    for (const f of cleanupFiles) {
      await deleteUploadSafely(f).catch(() => {});
    }
    server.closeAllConnections?.();
    await new Promise((resolve) => server.close(resolve));
    await shutdownPrivacyWorker();
    await db.pool?.end?.();
  }
});
