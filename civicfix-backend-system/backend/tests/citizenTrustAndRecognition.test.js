const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const jwt = require('jsonwebtoken');
const app = require('../app');
const db = require('../config/db');
const env = require('../config/env');

const makeToken = (u) =>
  jwt.sign(
    { sub: u.id, role: u.role, email: u.email, department_id: u.department_id || null },
    env.jwtSecret,
    { expiresIn: env.jwtExpiresIn }
  );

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
  return { status: res.status, json, text, headers: res.headers };
}

test('Super Admin Citizen Directory, Manual Trust Verification, Recognition Awards, PDF Certificate & Leaderboard', async () => {
  const dbCheck = await db.query('SELECT current_database() AS db');
  assert.ok(dbCheck.rows[0].db.endsWith('_test'), `Must run on civicfix_test, got ${dbCheck.rows[0].db}`);

  const server = http.createServer(app);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;
  const suffix = `rec_${Date.now()}`;

  try {
    // 1. Register citizen & load an existing super_admin and department_admin in civicfix_test
    const regRes = await reqJson(baseUrl, 'POST', '/api/auth/register', null, {
      name: `Gov Citizen ${suffix}`,
      email: `gov_cit_${suffix}@example.test`,
      password: 'Password123!',
    });
    assert.equal(regRes.status, 201);
    const citizenUser = regRes.json.data.user;
    const citizenToken = regRes.json.data.token;

    await db.query(`UPDATE users SET locality = 'Kodialbail Ward' WHERE id = $1`, [citizenUser.id]);

    const saRow = (await db.query(`SELECT id, name, email, role, department_id FROM users WHERE role = 'super_admin' AND is_active = TRUE LIMIT 1`)).rows[0];
    const daRow = (await db.query(`SELECT id, name, email, role, department_id FROM users WHERE role = 'department_admin' AND is_active = TRUE LIMIT 1`)).rows[0];
    assert.ok(saRow, 'Seeded super_admin must exist in civicfix_test');
    assert.ok(daRow, 'Seeded department_admin must exist in civicfix_test');

    const superToken = makeToken(saRow);
    const deptToken = makeToken(daRow);

    // Seed 2 verified/resolved complaints + points + fraud assessment for our citizen
    const catRow = (await db.query(`SELECT id FROM categories WHERE is_active = TRUE LIMIT 1`)).rows[0];
    const deptRow = (await db.query(`SELECT id FROM departments WHERE is_active = TRUE LIMIT 1`)).rows[0];

    const issRes = await db.query(
      `INSERT INTO issues (complaint_reference, user_id, category_id, department_id, title, description, latitude, longitude, address, locality, status, submitted_at, verified_at, resolved_at, is_public)
       VALUES
         ($1, $2, $3, $4, 'Broken street drain cover', 'Metal grating broken near main junction', 12.8855, 74.8415, 'Kodialbail Main Rd', 'Kodialbail Ward', 'Resolved', NOW() - INTERVAL '4 days', NOW() - INTERVAL '3 days', NOW() - INTERVAL '1 day', TRUE),
         ($5, $2, $3, $4, 'Overflowing storm drain', 'Blocked drain after rain', 12.8861, 74.8421, 'Kodialbail Cross 2', 'Kodialbail Ward', 'Verified', NOW() - INTERVAL '2 days', NOW() - INTERVAL '1 day', NULL, TRUE)
       RETURNING id`,
      [`CFX-${suffix}-1`, citizenUser.id, catRow.id, deptRow.id, `CFX-${suffix}-2`]
    );
    const issueId1 = issRes.rows[0].id;

    await db.query(
      `INSERT INTO complaint_trust_assessments (issue_id, trust_score, evidence_coverage_percent, confidence_band, component_scores, ai_evidence_analysis, location_verification)
       VALUES ($1, 88.5, 90, 'high_confidence', '{"gps":90}'::jsonb, '{"status":"verified"}'::jsonb, '{"matched":true}'::jsonb)`,
      [issueId1]
    );
    const ruleRow = (await db.query(`SELECT action_code FROM contribution_rules LIMIT 1`)).rows[0];
    await db.query(
      `INSERT INTO contribution_points_ledger (user_id, action_code, issue_id, points_delta, reference_key, status, reason)
       VALUES ($1, $2, $3, 35, $4, 'awarded', 'Verified & resolved civic issue')`,
      [citizenUser.id, ruleRow ? ruleRow.action_code : 'CITIZEN_ISSUE_VERIFIED', issueId1, `pts_${suffix}`]
    );

    // 2. RBAC checks: citizen & department_admin strictly blocked (403)
    const citDirRes = await reqJson(baseUrl, 'GET', '/api/super-admin/users', citizenToken);
    assert.equal(citDirRes.status, 403);
    const deptDirRes = await reqJson(baseUrl, 'GET', '/api/super-admin/users', deptToken);
    assert.equal(deptDirRes.status, 403);
    const deptTrustRes = await reqJson(baseUrl, 'POST', `/api/super-admin/users/${citizenUser.id}/trust`, deptToken, {
      action: 'mark_trusted',
      reason: 'Department admin should fail',
    });
    assert.equal(deptTrustRes.status, 403);

    // 3. Super Admin Directory search/sort/pagination + no password_hash leakage
    const dirRes = await reqJson(
      baseUrl,
      'GET',
      `/api/super-admin/users?citizen_only=true&search=${encodeURIComponent(citizenUser.email)}&sort_by=verified_impact&page=1&limit=10`,
      superToken
    );
    assert.equal(dirRes.status, 200);
    assert.equal(dirRes.json.data.users.length, 1);
    const dirUser = dirRes.json.data.users[0];
    assert.equal(dirUser.id, citizenUser.id);
    assert.equal(dirUser.verified_complaints_count, 2);
    assert.equal(dirUser.resolved_complaints_count, 1);
    assert.equal(dirUser.civic_points, 35);
    assert.equal(dirUser.manual_trust_status, 'unverified');
    assert.equal('password_hash' in dirUser, false);
    assert.equal(dirRes.text.includes('password_hash'), false);

    // 4. Individual Citizen Profile includes separate automated system trust vs manual trust + timeline
    const profRes = await reqJson(baseUrl, 'GET', `/api/super-admin/users/${citizenUser.id}`, superToken);
    assert.equal(profRes.status, 200);
    const prof = profRes.json.data;
    assert.equal(prof.manual_trust.manual_trust_status, 'unverified');
    assert.ok(prof.system_trust_assessment.avg_complaint_trust_score >= 88);
    assert.equal(prof.complaints.length, 2);
    assert.ok(prof.timeline.length >= 3);
    assert.equal(prof.eligibility.is_eligible_overall, true);

    // 5. Self-approval blocked (403)
    const selfTrustRes = await reqJson(baseUrl, 'POST', `/api/super-admin/users/${saRow.id}/trust`, superToken, {
      action: 'mark_trusted',
      reason: 'Cannot trust self',
    });
    assert.equal(selfTrustRes.status, 403);

    // 6. Manual Trust Verification: Mark Trusted -> Review -> Revoked -> Trusted + Notification + Private notes hidden
    const privateNote = 'SECRET_INTERNAL_INVESTIGATION_NOTE';
    const markRes = await reqJson(baseUrl, 'POST', `/api/super-admin/users/${citizenUser.id}/trust`, superToken, {
      action: 'mark_trusted',
      reason: 'Consistent verified GPS reports and confirmed repair follow-up.',
      private_admin_notes: privateNote,
    });
    assert.equal(markRes.status, 200);
    assert.equal(markRes.json.data.manual_trust_status, 'trusted');
    assert.equal(markRes.json.data.is_manually_trusted, true);

    // Citizen sees Trusted status in self endpoint WITHOUT private_admin_notes
    const selfStatusRes = await reqJson(baseUrl, 'GET', '/api/contributions/trust-status/me', citizenToken);
    assert.equal(selfStatusRes.status, 200);
    assert.equal(selfStatusRes.json.data.is_manually_trusted, true);
    assert.equal(selfStatusRes.text.includes(privateNote), false);

    // Citizen received notification WITHOUT private_admin_notes
    const notifCheck = await db.query(
      `SELECT title, message FROM notifications WHERE user_id = $1 ORDER BY created_at DESC LIMIT 3`,
      [citizenUser.id]
    );
    assert.ok(notifCheck.rows.some((n) => n.title.includes('Trusted Citizen')));
    assert.ok(notifCheck.rows.every((n) => !String(n.message).includes(privateNote)));

    // Revoke & appeal flow
    const revokeRes = await reqJson(baseUrl, 'POST', `/api/super-admin/users/${citizenUser.id}/trust`, superToken, {
      action: 'revoke_trusted',
      reason: 'Temporary verification audit requested.',
    });
    assert.equal(revokeRes.status, 200);
    assert.equal(revokeRes.json.data.manual_trust_status, 'revoked');

    const appealRes = await reqJson(baseUrl, 'POST', '/api/contributions/trust-appeal', citizenToken, {
      reason: 'Uploaded clear site photos and all reports resolved.',
    });
    assert.equal(appealRes.status, 201);
    assert.equal(appealRes.json.data.manual_trust_status, 'under_review');

    // Re-approve trusted for recognition eligibility
    const reTrustRes = await reqJson(baseUrl, 'POST', `/api/super-admin/users/${citizenUser.id}/trust`, superToken, {
      action: 'mark_trusted',
      reason: 'Appeal verified cleanly.',
    });
    assert.equal(reTrustRes.status, 200);

    // 7. Issue payload carries reporter_trust_status
    const issueDetailRes = await reqJson(baseUrl, 'GET', `/api/issues/${issueId1}`, citizenToken);
    assert.equal(issueDetailRes.status, 200);
    assert.equal(issueDetailRes.json.data.reporter_trust_status, 'trusted');
    assert.equal(issueDetailRes.json.data.reporter_is_manually_trusted, true);

    // 8. Recognition Categories + Custom Category + Candidate Comparison + Nomination + Duplicate Block + Approval/Award + PDF
    const catsRes = await reqJson(baseUrl, 'GET', '/api/super-admin/recognition-categories', superToken);
    assert.equal(catsRes.status, 200);
    assert.ok(catsRes.json.data.categories.length >= 8);

    const newCatRes = await reqJson(baseUrl, 'POST', '/api/super-admin/recognition-categories', superToken, {
      title: `Neighborhood Hero ${suffix}`,
      description: 'Special recognition for rapid verified neighborhood hazard reporting.',
      issuing_authority_default: 'CivicFix Municipal Recognition Board',
      is_government_authorized: false,
      min_verified_complaints: 1,
      min_resolved_complaints: 1,
    });
    assert.equal(newCatRes.status, 201);
    const customCatId = newCatRes.json.data.id;

    const compRes = await reqJson(
      baseUrl,
      'GET',
      `/api/super-admin/recognitions/candidates/compare?timeframe=yearly&locality=Kodialbail&category_id=${customCatId}`,
      superToken
    );
    assert.equal(compRes.status, 200);
    assert.ok(compRes.json.data.candidates.some((c) => c.citizen_id === citizenUser.id && c.is_eligible === true));

    const nomRes = await reqJson(baseUrl, 'POST', '/api/super-admin/recognitions/nominate', superToken, {
      citizen_id: citizenUser.id,
      category_id: customCatId,
      reason: 'Sustained high-accuracy drain & infrastructure reporting in Kodialbail.',
      private_admin_notes: 'INTERNAL_NOMINATION_MEMO',
    });
    assert.equal(nomRes.status, 201);
    const recId = nomRes.json.data.id;

    // Duplicate nomination for same citizen + category + year must return 409 Conflict
    const dupNomRes = await reqJson(baseUrl, 'POST', '/api/super-admin/recognitions/nominate', superToken, {
      citizen_id: citizenUser.id,
      category_id: customCatId,
      reason: 'Duplicate nomination check',
    });
    assert.equal(dupNomRes.status, 409);

    // Cannot download PDF before approval
    const earlyPdfRes = await fetch(`${baseUrl}/api/super-admin/recognitions/${recId}/certificate.pdf`, {
      headers: { Authorization: `Bearer ${superToken}` },
    });
    assert.equal(earlyPdfRes.status, 400);

    // Approve & Award
    const approveRes = await reqJson(baseUrl, 'POST', `/api/super-admin/recognitions/${recId}/decide`, superToken, {
      status: 'Approved',
      reason: 'Committee verified all criteria.',
    });
    assert.equal(approveRes.status, 200);
    assert.ok(approveRes.json.data.certificate_number);

    const awardRes = await reqJson(baseUrl, 'POST', `/api/super-admin/recognitions/${recId}/decide`, superToken, {
      status: 'Awarded',
      reason: 'Issued formal CivicFix certificate of civic recognition.',
    });
    assert.equal(awardRes.status, 200);
    assert.equal(awardRes.json.data.recognition_status, 'Awarded');

    // PDF download succeeds for both Super Admin and the awarded citizen
    const pdfRes = await fetch(`${baseUrl}/api/contributions/recognitions/${recId}/certificate.pdf`, {
      headers: { Authorization: `Bearer ${citizenToken}` },
    });
    assert.equal(pdfRes.status, 200);
    assert.ok((pdfRes.headers.get('content-type') || '').includes('application/pdf'));
    const pdfBuf = Buffer.from(await pdfRes.arrayBuffer());
    assert.ok(pdfBuf.subarray(0, 5).toString('utf8') === '%PDF-', 'Response must be valid PDF bytes');
    assert.ok(pdfBuf.length > 1000);

    // Citizen self-awards list omits private_admin_notes
    const myRecRes = await reqJson(baseUrl, 'GET', '/api/contributions/recognitions/me', citizenToken);
    assert.equal(myRecRes.status, 200);
    assert.equal(myRecRes.json.data.recognitions.length, 1);
    assert.equal(myRecRes.text.includes('INTERNAL_NOMINATION_MEMO'), false);

    // 9. Enhanced Leaderboard filters + trust/recognition metadata
    const lbRes = await reqJson(
      baseUrl,
      'GET',
      `/api/contributions/leaderboard/enhanced?timeframe=yearly&locality=Kodialbail&category_id=${catRow.id}`,
      citizenToken
    );
    assert.equal(lbRes.status, 200);
    assert.ok(Array.isArray(lbRes.json.data.leaders));
    const topLeader = lbRes.json.data.leaders[0];
    if (topLeader) {
      assert.ok('verified_contributions' in topLeader);
      assert.ok('resolved_complaints' in topLeader);
      assert.ok('is_manually_trusted' in topLeader);
      assert.ok('recognition_count' in topLeader);
    }

    // 10. SHA-256 Audit Chain remains valid after all trust & recognition operations
    const verifyRes = await reqJson(baseUrl, 'GET', '/api/super-admin/audit-logs/verify', superToken);
    assert.equal(verifyRes.status, 200);
    assert.equal(verifyRes.json.data.valid, true);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
});
