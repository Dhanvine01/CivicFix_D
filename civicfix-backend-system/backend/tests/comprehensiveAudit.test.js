const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const fs = require('fs');
const fsp = require('fs/promises');
const path = require('path');
const jpeg = require('jpeg-js');
const app = require('../app');
const db = require('../config/db');
const env = require('../config/env');
const { ensureUploadsDirectory, toRelativeImagePath, deleteUploadSafely } = require('../services/fileService');
const {
  callAiStructuredJsonWithFallback,
  resetGeminiQuotaState,
  markGeminiQuotaExhausted,
  getAiStatus,
} = require('../services/aiService');
const { ensureRedactedImage, detectSensitiveRegionsHeuristic } = require('../services/privacyBlurService');
const {
  detectLanguageCode,
  normalizeKanglishToCivicEnglish,
  createVoiceComplaintDraft,
} = require('../services/multilingualService');
const { awardContributionPoints } = require('../services/fraudAndContributionService');
const { getPublicTransparencySummary } = require('../services/transparencyService');

async function reqJson(baseUrl, method, urlPath, token = null, body = null) {
  const headers = {};
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body !== null) headers['Content-Type'] = 'application/json';
  const res = await fetch(`${baseUrl}${urlPath}`, {
    method,
    headers,
    body: body !== null ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  let json = null;
  try {
    json = JSON.parse(text);
  } catch {}
  return { status: res.status, json, text };
}

test('PART 11 Audit: Groq fallback, Privacy Blurring, Kanglish voice, Anonymous Reporting, Community Verification & Demo Isolation', { skip: !require('node:fs').existsSync(path.join(__dirname, 'fixtures', 'real_audit', 'pr_multi_plates.jpg')) && 'Optional image fixtures are not included' }, async () => {
  const dbCheck = await db.query('SELECT current_database() AS db');
  assert.ok(dbCheck.rows[0].db.endsWith('_test'), `Must run on civicfix_test, got ${dbCheck.rows[0].db}`);

  await ensureUploadsDirectory();
  resetGeminiQuotaState();

  const server = http.createServer(app);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;

  const suffix = `audit_${Date.now()}`;
  const tempFiles = [];

  try {
    // 1. Groq secondary AI fallback when Gemini quota is exhausted
    markGeminiQuotaExhausted({ cooldownMs: 60000, code: 'AI_QUOTA_EXCEEDED' });
    let groqCalled = false;
    const mockGroqClient = {
      chat: {
        completions: {
          create: async (opts) => {
            groqCalled = true;
            assert.ok(opts.messages.some((m) => String(m.content).includes('CivicFix')));
            return {
              choices: [
                {
                  message: {
                    content: JSON.stringify({
                      improved_description: 'Deep pothole near SJEC main gate causing commuter hazard.',
                      preserved_facts_note: 'Clarified via Groq fallback.',
                    }),
                  },
                },
              ],
            };
          },
        },
      },
    };
    const fallbackRes = await callAiStructuredJsonWithFallback({
      taskName: 'unit_test_fallback',
      prompt: 'Clarify civic pothole report',
      geminiApiKey: 'fake_gemini_key_triggering_cooldown',
      groqClient: mockGroqClient,
      groqModel: 'llama-3.3-70b-versatile',
    });
    assert.equal(groqCalled, true);
    assert.equal(fallbackRes.provider_used, 'groq');
    assert.equal(fallbackRes.fallback_used, true);
    assert.equal(fallbackRes.primary_error_code, 'AI_QUOTA_EXCEEDED');
    resetGeminiQuotaState();

    const aiStatus = getAiStatus();
    assert.equal(typeof aiStatus.fallback_supported, 'boolean');
    assert.ok('fallback_configured' in aiStatus);

    // 2. Kannada & Kanglish speech normalization & review draft
    assert.equal(detectLanguageCode('ರಸ್ತೆ ಗುಂಡಿ ಇದೆ'), 'kn');
    const norm = normalizeKanglishToCivicEnglish('SJEC main gate hattira rasthe gundi ide saripadisi');
    assert.ok(norm.includes('road pothole'));
    assert.ok(norm.includes('near'));
    assert.ok(norm.includes('please repair'));

    // Register citizen A, citizen B, and verify existing admin
    const regA = await reqJson(baseUrl, 'POST', '/api/auth/register', null, {
      name: 'Audit Citizen A',
      email: `citA_${suffix}@example.test`,
      password: 'Password123!',
    });
    assert.equal(regA.status, 201);
    const tokenA = regA.json.data.token;
    const userAId = regA.json.data.user.id;

    const regB = await reqJson(baseUrl, 'POST', '/api/auth/register', null, {
      name: 'Audit Citizen B',
      email: `citB_${suffix}@example.test`,
      password: 'Password123!',
    });
    assert.equal(regB.status, 201);
    const tokenB = regB.json.data.token;

    const voiceDraft = await createVoiceComplaintDraft(userAId, {
      raw_transcript: 'Vamanjoor hattira kasa problem ide saripadisi',
      language_code: 'kn',
    });
    assert.equal(voiceDraft.requires_citizen_review, true);
    assert.equal(voiceDraft.suggested_category_hint, 'Waste Management');

    // 3. Privacy Redaction Derivative Engine (ONNX YuNet Face + YOLOv9 License Plate + EXIF strip, preserve original)
    const sampleStreetSrc = path.join(__dirname, 'fixtures', 'real_audit', 'pr_multi_plates.jpg');
    const origName = `privacy_${suffix}.jpg`;
    const origFull = path.resolve(env.uploadsDir, origName);
    await fsp.copyFile(sampleStreetSrc, origFull);
    tempFiles.push(origFull);
    const origBytesBefore = await fsp.readFile(origFull);

    const redacted = await ensureRedactedImage(toRelativeImagePath(origName), { forceRegenerate: true });
    assert.equal(fs.existsSync(origFull), true, 'Original evidence must stay intact');
    assert.deepEqual(await fsp.readFile(origFull), origBytesBefore, 'Original evidence bytes must remain untouched');
    assert.equal(fs.existsSync(redacted.resolvedPath), true, 'Redacted public image must be created');
    assert.notEqual(redacted.resolvedPath, origFull, 'Public derivative must be separate from original file');
    assert.equal(redacted.meta.privacy_redacted, true);
    assert.ok(redacted.meta.plates_detected >= 3, 'Must detect all 3 car license plates');
    assert.equal(redacted.meta.exif_stripped, true);

    // 4. Anonymous reporting privacy & Abuse-limited Community Verification
    const createAnon = await reqJson(baseUrl, 'POST', '/api/issues', tokenA, {
      category_id: 1,
      title: `Anonymous pothole report ${suffix}`,
      description: 'Deep dangerous pothole outside school lane needing urgent asphalt filling.',
      latitude: 12.912,
      longitude: 74.899,
      address: 'School Lane, Vamanjoor',
      locality: 'Vamanjoor',
      is_public: true,
      is_anonymous: true,
    });
    assert.equal(createAnon.status, 201);
    const anonIssueId = createAnon.json.data.id;

    // Public feed & another citizen view masks reporter identity
    const feedRes = await reqJson(baseUrl, 'GET', '/api/feed?limit=50', tokenB);
    assert.equal(feedRes.status, 200);
    const feedRows = Array.isArray(feedRes.json.data) ? feedRes.json.data : feedRes.json.data?.items || [];
    const anonFeedRow = feedRows.find((x) => x.id === anonIssueId);
    assert.ok(anonFeedRow);
    assert.equal(anonFeedRow.is_anonymous, true);
    assert.equal(anonFeedRow.reporter_display_name, 'Anonymous Citizen');

    const otherView = await reqJson(baseUrl, 'GET', `/api/issues/${anonIssueId}`, tokenB);
    assert.equal(otherView.status, 200);
    assert.equal(otherView.json.data.reporter_name, 'Anonymous Citizen');
    assert.equal(otherView.json.data.reporter_email, undefined);

    // Self peer-verification blocked
    const selfVerify = await reqJson(baseUrl, 'POST', `/api/issues/${anonIssueId}/community-verify`, tokenA, {
      vote_type: 'confirm_exists',
    });
    assert.equal(selfVerify.status, 400);

    // Peer citizen B verifies existence
    const peerVerify = await reqJson(baseUrl, 'POST', `/api/issues/${anonIssueId}/community-verify`, tokenB, {
      vote_type: 'confirm_exists',
      notes: 'Observed hazard on morning commute.',
    });
    assert.equal(peerVerify.status, 200);
    assert.equal(peerVerify.json.data.confirm_exists_count, 1);

    // 5. Gamification zero-points guard on duplicate-linked or confirmed-fraud reports
    const masterCreate = await reqJson(baseUrl, 'POST', '/api/issues', tokenB, {
      category_id: 2,
      title: `Master garbage pile ${suffix}`,
      description: 'Overflowing bin beside Vamanjoor corner junction.',
      latitude: 12.915,
      longitude: 74.902,
      address: 'Vamanjoor Corner',
      locality: 'Vamanjoor',
      is_public: true,
    });
    assert.equal(masterCreate.status, 201);
    const masterId = masterCreate.json.data.id;
    await db.query(
      `INSERT INTO complaint_links (master_issue_id, linked_issue_id, linked_by, link_reason, is_active)
       VALUES ($1, $2, $3, 'Confirmed duplicate in audit test', TRUE)`,
      [masterId, anonIssueId, userAId]
    );
    const deniedAward = await awardContributionPoints({
      userId: userAId,
      actionCode: 'ISSUE_VERIFIED_BY_ADMIN',
      issueId: anonIssueId,
      referenceKey: `audit_dup_${anonIssueId}`,
    });
    assert.equal(deniedAward, null, 'Duplicate complaint must receive zero points');

    // 6. Demo data isolation in official transparency stats
    await db.query(`UPDATE issues SET is_demo = TRUE WHERE id = $1`, [anonIssueId]);
    const statsBefore = await getPublicTransparencySummary();
    await db.query(
      `INSERT INTO issues (complaint_reference, user_id, category_id, title, description, latitude, longitude, address, status, is_public, share_token, is_demo)
       VALUES ($1, $2, 1, 'Demo-only invisible stat complaint', 'Demo isolation verification description.', 12.91, 74.89, 'Demo Ave', 'Resolved', TRUE, $3, TRUE)`,
      [`DEMO-ISO-${suffix}`, userAId, `demo_iso_${suffix}`]
    );
    const statsAfter = await getPublicTransparencySummary();
    assert.equal(
      statsAfter.summary.total_public_complaints,
      statsBefore.summary.total_public_complaints,
      'Demo records must never inflate official non-demo public statistics'
    );
  } finally {
    for (const fp of tempFiles) {
      await deleteUploadSafely(fp).catch(() => {});
    }
    await new Promise((resolve) => server.close(resolve));
  }
});
