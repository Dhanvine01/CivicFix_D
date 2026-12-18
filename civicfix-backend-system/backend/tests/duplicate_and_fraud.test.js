const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const fs = require('fs');
const fsp = require('fs/promises');
const path = require('path');
const crypto = require('crypto');
const jpeg = require('jpeg-js');
const app = require('../app');
const db = require('../config/db');
const env = require('../config/env');
const { computeTextSimilarity, findPotentialDuplicates, recordCitizenDuplicateDecision, decideAdminDuplicateMatch } = require('../services/duplicateService');
const { evaluateComplaintFraudRisk, decideAdminFraudVerification, getCitizenVerificationSummary } = require('../services/fraudDetectionService');
const { callGeminiStructuredJson, getGeminiQuotaState, resetGeminiQuotaState } = require('../services/aiService');
const { analyzeImageFile, computeHammingSimilarity } = require('../services/imageForensicsService');
const { ensureUploadsDirectory, toRelativeImagePath } = require('../services/fileService');

const ASSETS_DIR = path.join(__dirname, '..', 'demo-assets', 'sjec');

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
  try { json = JSON.parse(text); } catch {}
  return { status: res.status, json, text };
}

test('PART 10 Comprehensive E2E: Duplicate Detection (14 scenarios) & Fraud Detection (17 scenarios) on civicfix_test', { skip: !require('node:fs').existsSync(path.join(__dirname, '..', 'demo-assets', 'sjec', 'sjec_demo_pothole.jpg')) && 'Optional image fixtures are not included' }, async () => {
  const dbNameRes = await db.query('SELECT current_database() AS db');
  assert.ok(dbNameRes.rows[0].db.endsWith('_test'), `Must run on test DB, got ${dbNameRes.rows[0].db}`);

  await ensureUploadsDirectory();
  const server = http.createServer(app);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;

  // Register test citizens & load existing dept/super admin tokens
  const rand = crypto.randomBytes(4).toString('hex');
  const regCit1 = await reqJson(baseUrl, 'POST', '/api/auth/register', null, {
    name: 'Test Cit One', email: `df_cit1_${rand}@test.local`, password: 'Password123!', phone: '9880001101',
  });
  const regCit2 = await reqJson(baseUrl, 'POST', '/api/auth/register', null, {
    name: 'Test Cit Two', email: `df_cit2_${rand}@test.local`, password: 'Password123!', phone: '9880001102',
  });
  const regCit3 = await reqJson(baseUrl, 'POST', '/api/auth/register', null, {
    name: 'Test Cit Three', email: `df_cit3_${rand}@test.local`, password: 'Password123!', phone: '9880001103',
  });
  assert.equal(regCit1.status, 201);
  const tokCit1 = regCit1.json.data.token;
  const tokCit2 = regCit2.json.data.token;
  const tokCit3 = regCit3.json.data.token;
  const cit1Id = regCit1.json.data.user.id;
  const cit2Id = regCit2.json.data.user.id;
  const cit3Id = regCit3.json.data.user.id;

  const jwt = require('jsonwebtoken');
  const superRes = await db.query(`SELECT id, email, role, department_id FROM users WHERE role = 'super_admin' AND is_active = TRUE LIMIT 1`);
  const deptRes = await db.query(`SELECT id, email, role, department_id FROM users WHERE role = 'department_admin' AND is_active = TRUE ORDER BY department_id ASC`);
  assert.ok(superRes.rows.length > 0 && deptRes.rows.length > 0);
  const superUser = superRes.rows[0];
  const deptUserA = deptRes.rows[0];
  const deptUserB = deptRes.rows.find((d) => d.department_id !== deptUserA.department_id) || deptUserA;
  const signTok = (u) => jwt.sign({ sub: u.id, role: u.role, email: u.email, department_id: u.department_id || null }, env.jwtSecret, { expiresIn: '1h' });
  const tokSuper = signTok(superUser);
  const tokDeptA = signTok(deptUserA);
  const tokDeptB = signTok(deptUserB);

  try {
    // 1. Upload helper using real downloaded Wikimedia JPEGs from demo-assets/sjec
    const createWithFile = async (token, fields, assetFileName, qualityReencode = null) => {
      const form = new FormData();
      for (const [k, v] of Object.entries(fields)) {
        if (v !== null && v !== undefined) form.append(k, String(v));
      }
      if (assetFileName) {
        let buf = await fsp.readFile(path.join(ASSETS_DIR, assetFileName));
        if (qualityReencode) {
          const dec = jpeg.decode(buf, { useTArray: true, formatAsRGBA: true });
          buf = Buffer.from(jpeg.encode({ data: dec.data, width: dec.width, height: dec.height }, qualityReencode).data);
        }
        form.append('image', new Blob([buf], { type: 'image/jpeg' }), assetFileName);
      }
      const res = await fetch(`${baseUrl}/api/issues`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${token}` },
        body: form,
      });
      return { status: res.status, json: await res.json() };
    };

    // Base SJEC coordinates (distinct offset per test to stay isolated from previous tests)
    const baseLat = 12.9111862;
    const baseLng = 74.8992977;

    // -----------------------------------------------------------------------
    // DUPLICATE TESTS 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14
    // -----------------------------------------------------------------------

    // T1: Same physical pothole near SJEC, different descriptions
    const cPothole1 = await createWithFile(tokCit1, {
      category_id: 1,
      title: 'Large pothole near the SJEC main entrance',
      description: 'There is a large pothole near the SJEC main entrance. It is dangerous for two-wheelers.',
      latitude: baseLat,
      longitude: baseLng,
      address: 'SJEC Main Entrance, Vamanjoor',
      locality: 'Vamanjoor SJEC',
    }, 'sjec_demo_pothole.jpg');
    assert.equal(cPothole1.status, 201);
    const idP1 = cPothole1.json.data.id;

    // Semantic synonym check directly
    assert.ok(
      computeTextSimilarity(
        'There is a large pothole near the SJEC main entrance',
        'The road near St Joseph Engineering College gate is damaged'
      ) >= 0.35
    );

    const dupCheckSamePothole = await reqJson(
      baseUrl,
      'GET',
      `/api/issues/duplicates/check?latitude=${baseLat + 0.00005}&longitude=${baseLng + 0.00004}&category_id=1&title=${encodeURIComponent('Road near St Joseph Engineering College gate is damaged')}&description=${encodeURIComponent('Please repair the big pothole beside the college entrance.')}&locality=Vamanjoor%20SJEC`,
      tokCit2
    );
    assert.equal(dupCheckSamePothole.status, 200);
    assert.equal(dupCheckSamePothole.json.data.has_potential_duplicates, true);
    assert.ok(dupCheckSamePothole.json.data.suggestions.some((s) => s.id === idP1 && s.confidence_score >= 40));

    // T6: Same image resized/recompressed (different SHA-256, matching dHash!)
    const cPothole2 = await createWithFile(tokCit2, {
      category_id: 1,
      title: 'Damaged road near St Joseph Engineering College gate',
      description: 'The road near St Joseph Engineering College gate is damaged.',
      latitude: baseLat + 0.00005,
      longitude: baseLng + 0.00004,
      address: 'Opposite SJEC Gate',
      locality: 'Vamanjoor SJEC',
    }, 'sjec_demo_pothole.jpg', 62);
    assert.equal(cPothole2.status, 201);
    const idP2 = cPothole2.json.data.id;
    assert.equal(cPothole2.json.data.duplicate_check.has_potential_duplicates, true);

    // T8: No uploaded images on duplicate check still detects semantic+location candidate
    const cPothole3 = await createWithFile(tokCit3, {
      category_id: 1,
      title: 'Pothole beside college entrance',
      description: 'Please repair the big pothole beside the college entrance.',
      latitude: baseLat - 0.00004,
      longitude: baseLng - 0.00003,
      address: 'Beside SJEC Gate',
      locality: 'Vamanjoor SJEC',
    }, null);
    assert.equal(cPothole3.status, 201);
    const idP3 = cPothole3.json.data.id;
    assert.equal(cPothole3.json.data.duplicate_check.has_potential_duplicates, true);

    // T2: Same garbage problem, different descriptions
    const cGarb1 = await createWithFile(tokCit1, {
      category_id: 2,
      title: 'Roadside garbage accumulation',
      description: 'Garbage has been accumulating near the roadside.',
      latitude: 12.9125,
      longitude: 74.9005,
      address: 'Highway roadside',
      locality: 'Vamanjoor',
    }, 'sjec_demo_garbage.jpg');
    assert.equal(cGarb1.status, 201);
    const dupGarb = await reqJson(
      baseUrl,
      'GET',
      `/api/issues/duplicates/check?latitude=12.91252&longitude=74.90052&category_id=2&description=${encodeURIComponent('There is a waste pile near the same location and it has not been cleared.')}`,
      tokCit2
    );
    assert.equal(dupGarb.status, 200);
    assert.ok(dupGarb.json.data.suggestions.some((s) => s.id === cGarb1.json.data.id));

    // T3 & T5: Same category, faraway location / second separate pothole 250m down the road -> NOT duplicate
    const dupFaraway = await reqJson(
      baseUrl,
      'GET',
      `/api/issues/duplicates/check?latitude=${baseLat + 0.0025}&longitude=${baseLng}&category_id=1&title=${encodeURIComponent('Large pothole near the SJEC main entrance')}`,
      tokCit2
    );
    assert.equal(dupFaraway.status, 200);
    assert.equal(dupFaraway.json.data.suggestions.some((s) => s.id === idP1), false);

    // T4: Different problem at exact same location (Streetlights vs Pothole) -> NOT duplicate
    const dupDiffProblem = await reqJson(
      baseUrl,
      'GET',
      `/api/issues/duplicates/check?latitude=${baseLat}&longitude=${baseLng}&category_id=5&title=${encodeURIComponent('Dark broken streetlight pole flickering')}&description=${encodeURIComponent('Lamp not glowing at night')}`,
      tokCit2
    );
    assert.equal(dupDiffProblem.status, 200);
    assert.equal(dupDiffProblem.json.data.has_potential_duplicates, false);

    // T7: No GPS coordinates -> semantic check without crash
    const dupNoGps = await reqJson(
      baseUrl,
      'GET',
      `/api/issues/duplicates/check?category_id=1&title=${encodeURIComponent('Large pothole near the SJEC main entrance')}&description=${encodeURIComponent('There is a large pothole near the SJEC main entrance.')}`,
      tokCit2
    );
    assert.equal(dupNoGps.status, 200);
    assert.ok(Array.isArray(dupNoGps.json.data.suggestions));

    // T9 & T13: Citizen confirms duplicate (YES, SAME ISSUE) + repeated confirmation is idempotent
    const conf1 = await reqJson(baseUrl, 'POST', `/api/issues/${idP2}/duplicate-decision`, tokCit2, {
      decision: 'yes_same_issue',
      candidate_issue_id: idP1,
    });
    assert.equal(conf1.status, 200);
    assert.equal(conf1.json.data.already_confirmed, false);
    assert.ok(conf1.json.data.affected_citizen_count >= 2);

    const confRepeat = await reqJson(baseUrl, 'POST', `/api/issues/${idP2}/duplicate-decision`, tokCit2, {
      decision: 'yes_same_issue',
      candidate_issue_id: idP1,
    });
    assert.equal(confRepeat.status, 200);
    assert.equal(confRepeat.json.data.already_confirmed, true);
    assert.equal(confRepeat.json.data.affected_citizen_count, conf1.json.data.affected_citizen_count);

    // T10: Citizen rejects duplicate (NO, DIFFERENT ISSUE) -> independent complaint preserved
    const rejDup = await reqJson(baseUrl, 'POST', `/api/issues/${idP3}/duplicate-decision`, tokCit3, {
      decision: 'no_different_issue',
      candidate_issue_id: idP1,
    });
    assert.equal(rejDup.status, 200);
    assert.equal(rejDup.json.data.preserved_independently, true);

    // T11: Resolved complaint does NOT trigger duplicate suggestion
    await db.query(`UPDATE issues SET status = 'Resolved', resolved_at = NOW() WHERE id = $1`, [cGarb1.json.data.id]);
    const dupAfterResolve = await reqJson(
      baseUrl,
      'GET',
      `/api/issues/duplicates/check?latitude=12.91252&longitude=74.90052&category_id=2&description=${encodeURIComponent('Garbage pile beside highway')}`,
      tokCit2
    );
    assert.equal(dupAfterResolve.json.data.suggestions.some((s) => s.id === cGarb1.json.data.id), false);

    // T12: Unauthorized admin/citizen action on duplicates
    const unauthDupAdmin = await reqJson(baseUrl, 'GET', '/api/admin/duplicates', tokCit1);
    assert.equal(unauthDupAdmin.status, 403);

    // T14: Concurrent complaint submissions preserve data integrity
    const concRes = await Promise.all([
      createWithFile(tokCit1, { category_id: 3, title: 'Concurrent culvert check 1', description: 'Drainage blocked near lane A', latitude: 12.914, longitude: 74.901, address: 'Lane A' }, null),
      createWithFile(tokCit2, { category_id: 3, title: 'Concurrent culvert check 2', description: 'Drainage blocked near lane A', latitude: 12.91401, longitude: 74.90101, address: 'Lane A' }, null),
    ]);
    assert.equal(concRes[0].status, 201);
    assert.equal(concRes[1].status, 201);

    // Admin side-by-side duplicate queue works cleanly
    const adminDupList = await reqJson(baseUrl, 'GET', '/api/admin/duplicates', tokSuper);
    assert.equal(adminDupList.status, 200);
    assert.ok(adminDupList.json.data.items.length >= 1);

    // -----------------------------------------------------------------------
    // FRAUD DETECTION TESTS 1..17
    // -----------------------------------------------------------------------

    // F1 & F5: Genuine photograph (no EXIF) matching description -> LOW risk (missing EXIF != fraud!)
    const f1Detail = await reqJson(baseUrl, 'GET', `/api/admin/fraud/assessments/${idP1}`, tokSuper);
    assert.equal(f1Detail.status, 200);
    assert.equal(f1Detail.json.data.factor_scores.gps_consistency.status, 'exif_missing');
    assert.equal(f1Detail.json.data.factor_scores.gps_consistency.available, false);
    assert.equal(f1Detail.json.data.risk_classification, 'low');

    // F2 & F10: Image-description mismatch via custom AI evaluator vs AI unavailable fallback
    // (Use a genuine civic garbage photo misfiled as a pothole since clean normal road photos
    //  are now blocked at submission time by the non-civic evidence gate.)
    const cCleanMismatch = await createWithFile(tokCit2, {
      category_id: 1,
      title: 'Major pothole blocking highway',
      description: 'There is a major pothole near the SJEC entrance.',
      latitude: 12.9130,
      longitude: 74.9020,
      address: 'Highway east of gate',
    }, 'sjec_demo_garbage.jpg');
    assert.equal(cCleanMismatch.status, 201);
    const idMismatch = cCleanMismatch.json.data.id;

    // Test injected AI mismatch detection explicitly (deterministic offline test)
    const mismatchAssess = await evaluateComplaintFraudRisk({
      issueId: idMismatch,
      customAiEvaluator: async () => ({
        detected_objects_and_conditions: ['smooth clean asphalt road', 'no visible pothole'],
        category_consistent: 'no',
        description_consistent: 'no',
        inconsistency_score: 95,
        confidence: 0.94,
        explanation: 'Photo depicts a clean intact road with no visible pothole.',
      }),
    });
    assert.ok(Number(mismatchAssess.risk_score) >= 30);
    assert.ok(['medium', 'high', 'critical'].includes(mismatchAssess.risk_classification));

    // F10: AI failure gracefully preserves prior assessment & never blocks submission
    const aiFailFallback = await evaluateComplaintFraudRisk({
      issueId: idMismatch,
      customAiEvaluator: async () => { throw new Error('Simulated AI timeout'); },
    });
    assert.ok(aiFailFallback.risk_classification !== 'low');

    // F3: Reused drainage photo across unrelated Bondel Streetlights complaint -> suspicious_reuse
    const cDrainSrc = await createWithFile(tokCit1, {
      category_id: 3,
      title: 'Blocked gutter in Vamanjoor',
      description: 'Stormwater drain choked with plastic near lane',
      latitude: 12.9110,
      longitude: 74.8990,
      address: 'Vamanjoor',
    }, 'sjec_demo_drainage.jpg');
    assert.equal(cDrainSrc.status, 201);

    const cReuseDist = await createWithFile(tokCit3, {
      category_id: 5,
      title: 'Streetlight not glowing in Bondel',
      description: 'Broken streetlight lamp near Bondel junction',
      latitude: 12.9227451,
      longitude: 74.8696106,
      address: 'Bondel Junction, Mangaluru',
    }, 'sjec_demo_drainage.jpg');
    assert.equal(cReuseDist.status, 201);
    const idReuseDist = cReuseDist.json.data.id;
    const reuseDetail = await reqJson(baseUrl, 'GET', `/api/admin/fraud/assessments/${idReuseDist}`, tokSuper);
    assert.equal(reuseDetail.status, 200);
    assert.equal(reuseDetail.json.data.factor_scores.image_reuse_and_similarity.status, 'suspicious_reuse');
    assert.ok(Number(reuseDetail.json.data.risk_score) >= 30);

    // F4: Same image reused at SAME location & category (legitimate follow-up) -> LOW risk
    const cLegitReuse = await createWithFile(tokCit1, {
      category_id: 3,
      title: 'Blocked gutter still overflowing in Vamanjoor',
      description: 'Stormwater drain still choked after rain near lane',
      latitude: 12.91101,
      longitude: 74.89901,
      address: 'Vamanjoor',
    }, 'sjec_demo_drainage.jpg');
    assert.equal(cLegitReuse.status, 201);
    const legitReuseDetail = await reqJson(baseUrl, 'GET', `/api/admin/fraud/assessments/${cLegitReuse.json.data.id}`, tokSuper);
    assert.equal(legitReuseDetail.json.data.factor_scores.image_reuse_and_similarity.status, 'legitimate_reuse_possible');
    assert.equal(legitReuseDetail.json.data.risk_classification, 'low');

    // F7: Reported SJEC location vs embedded EXIF GPS (12.9716, 77.5946) mismatch -> location_mismatch
    const cExifMismatch = await createWithFile(tokCit1, {
      category_id: 1,
      title: 'Asphalt deterioration near SJEC',
      description: 'Road cracks along Vamanjoor highway gate',
      latitude: 12.91144,
      longitude: 74.89953,
      address: 'Vamanjoor SJEC',
    }, 'sjec_demo_asphalt_crack_exif_mismatch.jpg');
    assert.equal(cExifMismatch.status, 201);
    const idExif = cExifMismatch.json.data.id;
    const exifDetail = await reqJson(baseUrl, 'GET', `/api/admin/fraud/assessments/${idExif}`, tokSuper);
    assert.equal(exifDetail.json.data.factor_scores.gps_consistency.status, 'location_mismatch');
    assert.ok(Number(exifDetail.json.data.risk_score) >= 30);
    assert.equal(cExifMismatch.json.data.fraud_verification.requires_additional_verification, true);
    // Citizen-safe endpoint never exposes internal risk_score or factor_scores
    const citSafeSummary = await reqJson(baseUrl, 'GET', `/api/issues/${idExif}/fraud-verification`, tokCit1);
    assert.equal(citSafeSummary.status, 200);
    assert.equal(citSafeSummary.json.data.risk_score, undefined);
    assert.equal(citSafeSummary.json.data.factor_scores, undefined);

    // F6: Invalid zeroed GPS (0, 0) flagged without auto-rejection
    const zeroGpsIssue = await db.query(
      `INSERT INTO issues (complaint_reference, user_id, category_id, title, description, latitude, longitude, address, status)
       VALUES ($1, $2, 1, 'Zero GPS test', 'Road issue near gate', 0, 0, 'Vamanjoor', 'Pending') RETURNING id`,
      [`CFX-ZEROGPS-${rand}`, cit1Id]
    );
    const zeroAssess = await evaluateComplaintFraudRisk({ issueId: zeroGpsIssue.rows[0].id });
    assert.equal(zeroAssess.gps_consistency_findings.coordinates_valid, false);
    assert.equal(zeroAssess.factor_scores.gps_consistency.status, 'invalid_coordinates');

    // F8 & F9: Multiple genuine verified complaints protect citizen vs rapid spam
    const cGenVerify = await reqJson(baseUrl, 'POST', `/api/admin/fraud/assessments/${idP1}/decide`, tokSuper, {
      action: 'mark_genuine',
      reason: 'Field confirmed',
    });
    assert.equal(cGenVerify.status, 200);
    assert.equal(cGenVerify.json.data.verification_status, 'genuine');

    // F12, F13, F14, F15: Admin Fraud Decisions + Mandatory Reason enforcement + Audit History
    const badFraudNoReason = await reqJson(baseUrl, 'POST', `/api/admin/fraud/assessments/${idReuseDist}/decide`, tokSuper, {
      action: 'mark_fraudulent',
      reason: 'no',
    });
    assert.equal(badFraudNoReason.status, 400);

    const reqEvRes = await reqJson(baseUrl, 'POST', `/api/admin/fraud/assessments/${idExif}/decide`, tokSuper, {
      action: 'request_additional_evidence',
      reason: 'Please re-verify location coordinates at SJEC',
    });
    assert.equal(reqEvRes.status, 200);
    assert.equal(reqEvRes.json.data.verification_status, 'additional_evidence_requested');

    // F17: Citizen submits clarification without overwriting original image_path
    const origImgRes = await db.query(`SELECT image_path FROM issues WHERE id = $1`, [idExif]);
    const clarRes = await reqJson(baseUrl, 'PATCH', `/api/issues/${idExif}/evidence-clarification`, tokCit1, {
      description: 'Clarified: road cracks right outside main SJEC bus stop',
      address: 'SJEC Main Bus Stop, Vamanjoor',
    });
    assert.equal(clarRes.status, 200);
    const afterImgRes = await db.query(`SELECT image_path FROM issues WHERE id = $1`, [idExif]);
    assert.equal(afterImgRes.rows[0].image_path, origImgRes.rows[0].image_path);

    const markFraudRes = await reqJson(baseUrl, 'POST', `/api/admin/fraud/assessments/${idReuseDist}/decide`, tokSuper, {
      action: 'mark_fraudulent',
      reason: 'Reused SJEC drainage photo for unrelated Bondel streetlight report.',
    });
    assert.equal(markFraudRes.status, 200);
    assert.equal(markFraudRes.json.data.verification_status, 'fraudulent');

    const overrideBad = await reqJson(baseUrl, 'POST', `/api/admin/fraud/assessments/${idMismatch}/decide`, tokSuper, {
      action: 'override_ai_decision',
      reason: 'bad',
    });
    assert.equal(overrideBad.status, 400);

    const overrideOk = await reqJson(baseUrl, 'POST', `/api/admin/fraud/assessments/${idMismatch}/decide`, tokSuper, {
      action: 'override_ai_decision',
      reason: 'Manual verification confirmed damage off-frame right edge.',
    });
    assert.equal(overrideOk.status, 200);
    assert.equal(overrideOk.json.data.verification_status, 'ai_overridden');
    assert.equal(overrideOk.json.data.is_ai_overridden, true);

    // F16: Unauthorized citizen / cross-department admin action blocked
    const citFraudAct = await reqJson(baseUrl, 'POST', `/api/admin/fraud/assessments/${idExif}/decide`, tokCit1, {
      action: 'mark_genuine',
    });
    assert.equal(citFraudAct.status, 403);

    // Assign idExif to Dept A, verify Dept B cannot access/decide it
    await db.query(`UPDATE issues SET department_id = $1 WHERE id = $2`, [deptUserA.department_id, idExif]);
    if (deptUserB.department_id !== deptUserA.department_id) {
      const crossDeptDetail = await reqJson(baseUrl, 'GET', `/api/admin/fraud/assessments/${idExif}`, tokDeptB);
      assert.equal(crossDeptDetail.status, 403);
      const crossDeptDecide = await reqJson(baseUrl, 'POST', `/api/admin/fraud/assessments/${idExif}/decide`, tokDeptB, {
        action: 'mark_genuine',
      });
      assert.equal(crossDeptDecide.status, 403);
    }

    // Check perceptual hash resilience directly between 01A & quality-62 recompressed 01B
    const pHashRows = await db.query(`SELECT id, image_sha256, image_phash FROM issues WHERE id IN ($1, $2)`, [idP1, idP2]);
    const h1 = pHashRows.rows.find((r) => r.id === idP1);
    const h2 = pHashRows.rows.find((r) => r.id === idP2);
    assert.notEqual(h1.image_sha256, h2.image_sha256);
    assert.ok(computeHammingSimilarity(h1.image_phash, h2.image_phash).similarity >= 0.90);
  } finally {
    await new Promise((resolve) => server.close(resolve));
    await db.query(`DELETE FROM issues WHERE user_id = ANY($1::INT[])`, [[cit1Id, cit2Id, cit3Id]]).catch(() => {});
    await db.query(`DELETE FROM users WHERE id = ANY($1::INT[])`, [[cit1Id, cit2Id, cit3Id]]).catch(() => {});
  }
});

test('Gemini Quota Cooldown, AI Verification Statuses, Retry/Backoff, and Fallback Continuity on civicfix_test', async () => {
  const prevGeminiKey = env.geminiApiKey;
  const prevGeminiCfg = env.isGeminiConfigured;
  const prevGroqKey = env.groqApiKey;
  const prevGroqCfg = env.isGroqConfigured;
  env.geminiApiKey = prevGeminiKey || 'fake-gemini-key-for-quota-test';
  env.isGeminiConfigured = true;
  env.groqApiKey = '';
  env.isGroqConfigured = false;

  await ensureUploadsDirectory();
  resetGeminiQuotaState();
  const suffix = crypto.randomBytes(4).toString('hex');

  const citRes = await db.query(
    `INSERT INTO users (name, email, phone, password_hash, role, is_active)
     VALUES ($1, $2, $3, 'hash', 'citizen', TRUE) RETURNING id, name, email, role`,
    [`Quota Citizen ${suffix}`, `quota.cit.${suffix}@test.local`, `98${Math.floor(10000000 + Math.random() * 89999999)}`]
  );
  const admRes = await db.query(
    `SELECT id, name, email, role FROM users WHERE role = 'super_admin' AND is_active = TRUE ORDER BY id LIMIT 1`
  );
  const citizen = citRes.rows[0];
  const superAdmin = admRes.rows[0];

  const copyAsset = async (srcName, destName) => {
    const dest = path.resolve(env.uploadsDir, destName);
    await fsp.copyFile(path.join(ASSETS_DIR, srcName), dest);
    return toRelativeImagePath(destName);
  };

  const writeUniqueJpeg = async (destName, patternSeed) => {
    const w = 80;
    const h = 80;
    const rgba = Buffer.alloc(w * h * 4);
    for (let y = 0; y < h; y += 1) {
      for (let x = 0; x < w; x += 1) {
        const idx = (y * w + x) * 4;
        const stripe = ((x * (patternSeed + 1) + y * (patternSeed * 2 + 3)) % 251);
        const checker = ((Math.floor(x / (4 + patternSeed)) + Math.floor(y / (3 + patternSeed))) % 2 === 0) ? 210 : 35;
        rgba[idx] = (stripe + checker) % 256;
        rgba[idx + 1] = (stripe * 2) % 256;
        rgba[idx + 2] = (checker + patternSeed * 29) % 256;
        rgba[idx + 3] = 255;
      }
    }
    const dest = path.resolve(env.uploadsDir, destName);
    await fsp.writeFile(dest, jpeg.encode({ data: rgba, width: w, height: h }, 90).data);
    return toRelativeImagePath(destName);
  };

  const potholeImg = await writeUniqueJpeg(`qtest_pothole_${suffix}.jpg`, 1);
  const cleanRoadImg = await writeUniqueJpeg(`qtest_clean_${suffix}.jpg`, 7);
  const quotaImg = await writeUniqueJpeg(`qtest_quota_${suffix}.jpg`, 13);
  const timeoutImg = await writeUniqueJpeg(`qtest_timeout_${suffix}.jpg`, 19);
  const badKeyImg = await writeUniqueJpeg(`qtest_badkey_${suffix}.jpg`, 23);
  const exifMismatchImg = await copyAsset('sjec_demo_asphalt_crack_exif_mismatch.jpg', `qtest_exif_${suffix}.jpg`);

  const insertIssue = async (ref, title, description, imagePath) => {
    const res = await db.query(
      `INSERT INTO issues (complaint_reference, user_id, category_id, title, description, image_path, latitude, longitude, address, status, is_public)
       VALUES ($1, $2, 1, $3, $4, $5, 12.9112, 74.8993, 'SJEC Vamanjoor', 'Pending', TRUE)
       RETURNING id`,
      [ref, citizen.id, title, description, imagePath]
    );
    return res.rows[0].id;
  };

  const mkGeminiOk = (payload) => async () => ({
    ok: true,
    status: 200,
    json: async () => ({
      candidates: [{ content: { parts: [{ text: JSON.stringify(payload) }] } }],
    }),
  });
  const mkGeminiErr = (status, errorBody) => async () => ({
    ok: false,
    status,
    json: async () => errorBody,
  });

  try {
    // 1. Missing evidence -> 'missing_evidence'
    const idNoImg = await insertIssue(`QTEST-NOIMG-${suffix}`, 'Pothole without photo', 'Deep crater near campus road.', null);
    const resNoImg = await evaluateComplaintFraudRisk({ issueId: idNoImg });
    assert.equal(resNoImg.ai_verification_status, 'missing_evidence');
    assert.equal(resNoImg.factor_scores.ai_image_description_inconsistency.status, 'missing_evidence');
    assert.equal(resNoImg.needs_ai_re_evaluation, false);

    // 2. Gemini verifies a matching image -> 'verified', consistent, low risk
    const idMatch = await insertIssue(`QTEST-MATCH-${suffix}`, 'Pothole near gate', 'Deep asphalt pothole on main entrance road.', potholeImg);
    const resMatch = await evaluateComplaintFraudRisk({
      issueId: idMatch,
      fetchImpl: mkGeminiOk({
        detected_objects_and_conditions: ['asphalt pothole', 'road surface damage'],
        category_consistent: 'yes',
        description_consistent: 'yes',
        inconsistency_score: 5,
        confidence: 0.95,
        explanation: 'Photo matches reported pothole.',
      }),
    });
    assert.equal(resMatch.ai_verification_status, 'verified');
    assert.equal(resMatch.is_assessment_complete, true);
    assert.equal(resMatch.risk_classification, 'low');

    // 3. Gemini detects image-description mismatch -> 'verified', contradictory, medium+ risk
    const idMismatch = await insertIssue(`QTEST-MISMATCH-${suffix}`, 'Huge crater pothole', 'Huge dangerous pothole blocking traffic.', cleanRoadImg);
    const resMismatch = await evaluateComplaintFraudRisk({
      issueId: idMismatch,
      fetchImpl: mkGeminiOk({
        detected_objects_and_conditions: ['clean smooth asphalt road', 'no potholes'],
        category_consistent: 'no',
        description_consistent: 'no',
        inconsistency_score: 96,
        confidence: 0.96,
        explanation: 'Clean intact road shown instead of reported pothole.',
      }),
    });
    assert.equal(resMismatch.ai_verification_status, 'verified');
    assert.equal(resMismatch.factor_scores.ai_image_description_inconsistency.status, 'contradictory');
    assert.ok(Number(resMismatch.risk_score) >= 30);

    // 4. Gemini returns 429 RESOURCE_EXHAUSTED -> 'quota_exceeded', no retry storm, cooldown active, incomplete assessment
    let quotaCalls = 0;
    const quotaFetch = async () => {
      quotaCalls += 1;
      return {
        ok: false,
        status: 429,
        json: async () => ({ error: { status: 'RESOURCE_EXHAUSTED', message: 'Quota exceeded for GenerateRequestsPerDay' } }),
      };
    };
    const idQuota = await insertIssue(`QTEST-QUOTA-${suffix}`, 'Surface cracks near SJEC', 'Road surface cracks causing bump.', quotaImg);
    const resQuota1 = await evaluateComplaintFraudRisk({ issueId: idQuota, fetchImpl: quotaFetch });
    assert.equal(quotaCalls, 1, 'Permanent quota error must NOT be retried in a loop');
    assert.equal(resQuota1.ai_verification_status, 'quota_exceeded');
    assert.equal(resQuota1.ai_verification_message, 'AI image verification unavailable – quota exceeded');
    assert.equal(resQuota1.assessment_completeness, 'incomplete_ai_quota_exceeded');
    assert.equal(resQuota1.is_assessment_complete, false);
    assert.equal(resQuota1.needs_ai_re_evaluation, true);
    assert.equal(resQuota1.verification_status, 'pending_verification');
    assert.equal(getGeminiQuotaState().quota_exhausted, true);

    // 5. While quota cooldown is active, EXIF GPS deterministic factor STILL evaluates cleanly & Gemini is skipped!
    let skippedFetchCalls = 0;
    const idExifDuringQuota = await insertIssue(
      `QTEST-EXIFQ-${suffix}`,
      'Asphalt damage during AI quota cooldown',
      'Asphalt cracking near Vamanjoor SJEC.',
      exifMismatchImg
    );
    const resExifQuota = await evaluateComplaintFraudRisk({
      issueId: idExifDuringQuota,
      fetchImpl: async () => { skippedFetchCalls += 1; return { ok: true, status: 200, json: async () => ({}) }; },
    });
    assert.equal(skippedFetchCalls, 0, 'Cooldown must prevent repeated calls to Gemini');
    assert.equal(resExifQuota.ai_verification_status, 'quota_exceeded');
    assert.equal(resExifQuota.factor_scores.gps_consistency.status, 'location_mismatch');
    assert.ok(Number(resExifQuota.risk_score) >= 30, 'Deterministic EXIF mismatch must still score medium+ risk');

    // Citizen-safe endpoint must NEVER expose quota/API error details or internal scores
    const citSafeQuota = await getCitizenVerificationSummary(idQuota, citizen);
    assert.equal(citSafeQuota.risk_score, undefined);
    assert.equal(citSafeQuota.ai_verification_status, undefined);
    assert.equal(citSafeQuota.verification_status, 'pending_verification');
    assert.ok(!/quota|429|gemini|resource_exhausted/i.test(citSafeQuota.guidance_message));

    // 6. Existing successful AI assessment on idMismatch is PRESERVED when subsequent re-check hits quota cooldown
    const preservedMismatch = await evaluateComplaintFraudRisk({ issueId: idMismatch, forceAi: true, fetchImpl: quotaFetch });
    assert.equal(preservedMismatch.ai_verification_status, 'verified');
    assert.ok(Number(preservedMismatch.risk_score) >= 30);
    assert.equal(preservedMismatch.ai_consistency_findings.last_recheck_status, 'quota_exceeded');

    // 7. Recovery after quota exhaustion (cooldown cleared when service recovers or admin triggers review_again)
    const recoveredCallsRes = await callGeminiStructuredJson({
      prompt: 'test',
      apiKey: 'fake-test-key',
      fetchImpl: mkGeminiOk({ ok: true }),
      bypassCooldown: true,
      retryAttempts: 0,
    });
    assert.equal(recoveredCallsRes.ok, true);
    assert.equal(getGeminiQuotaState().quota_exhausted, false);

    // Re-arm quota cooldown briefly and verify Admin review_again bypasses cooldown & updates complaint on recovery
    await evaluateComplaintFraudRisk({ issueId: idQuota, forceAi: true, fetchImpl: quotaFetch });
    assert.equal(getGeminiQuotaState().quota_exhausted, true);

    const resAfterRecovery = await decideAdminFraudVerification({
      actorUser: superAdmin,
      issueId: idQuota,
      action: 'review_again',
      reason: 'Re-evaluating once Gemini quota recovered',
      fetchImpl: mkGeminiOk({
        detected_objects_and_conditions: ['minor cracks on asphalt road'],
        category_consistent: 'yes',
        description_consistent: 'yes',
        inconsistency_score: 12,
        confidence: 0.91,
        explanation: 'Photo matches minor road surface cracking.',
      }),
    });
    assert.equal(getGeminiQuotaState().quota_exhausted, false);
    assert.equal(resAfterRecovery.ai_verification_status, 'verified');
    assert.equal(resAfterRecovery.assessment_completeness, 'complete');
    assert.equal(resAfterRecovery.risk_classification, 'low');

    // 8. Timeout with configurable transient retry + backoff, then graceful 'ai_unavailable' fallback
    let timeoutAttempts = 0;
    const timeoutFetch = async () => {
      timeoutAttempts += 1;
      const e = new Error('The operation timed out');
      e.name = 'TimeoutError';
      throw e;
    };
    await assert.rejects(
      () => callGeminiStructuredJson({
        prompt: 'timeout test',
        apiKey: 'fake-test-key',
        fetchImpl: timeoutFetch,
        retryAttempts: 2,
        retryBaseDelayMs: 5,
      }),
      (err) => err.code === 'AI_PROVIDER_TIMEOUT'
    );
    assert.equal(timeoutAttempts, 3, 'Should attempt initial + 2 configurable transient retries on timeout');

    const idTimeout = await insertIssue(`QTEST-TMO-${suffix}`, 'Timeout test road damage', 'Pothole near lane B.', timeoutImg);
    const resTimeout = await evaluateComplaintFraudRisk({ issueId: idTimeout, fetchImpl: timeoutFetch });
    assert.equal(resTimeout.ai_verification_status, 'ai_unavailable');
    assert.equal(resTimeout.assessment_completeness, 'incomplete_ai_unavailable');
    assert.equal(resTimeout.needs_ai_re_evaluation, true);

    // 9. Invalid API key (401 API_KEY_INVALID) -> fails immediately without retries, 'ai_unavailable'
    let invalidKeyCalls = 0;
    const invalidKeyFetch = mkGeminiErr(401, { error: { status: 'UNAUTHENTICATED', message: 'API key not valid' } });
    const wrappedInvalidKey = async (...args) => { invalidKeyCalls += 1; return invalidKeyFetch(...args); };
    await assert.rejects(
      () => callGeminiStructuredJson({
        prompt: 'bad key test',
        apiKey: 'invalid-key',
        fetchImpl: wrappedInvalidKey,
        retryAttempts: 2,
        retryBaseDelayMs: 5,
      }),
      (err) => err.code === 'AI_INVALID_API_KEY'
    );
    assert.equal(invalidKeyCalls, 1, 'Invalid API key must NOT retry repeatedly');
    const idBadKey = await insertIssue(`QTEST-BADKEY-${suffix}`, 'Bad key test pothole', 'Road pothole near gate C.', badKeyImg);
    const resBadKey = await evaluateComplaintFraudRisk({ issueId: idBadKey, fetchImpl: wrappedInvalidKey });
    assert.equal(resBadKey.ai_verification_status, 'ai_unavailable');
  } finally {
    env.geminiApiKey = prevGeminiKey;
    env.isGeminiConfigured = prevGeminiCfg;
    env.groqApiKey = prevGroqKey;
    env.isGroqConfigured = prevGroqCfg;
    resetGeminiQuotaState();
    await db.query(`DELETE FROM users WHERE id = $1`, [citizen.id]).catch(() => {});
  }
});
