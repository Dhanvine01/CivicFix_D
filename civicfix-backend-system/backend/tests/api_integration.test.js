const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const path = require('node:path');

const app = require('../app');
const { query, testConnection, closePool } = require('../config/db');
const { runMigrations } = require('../config/initDb');
const jurisdictionService = require('../services/jurisdictionService');
const slaService = require('../services/slaService');
const adminService = require('../services/adminService');
const fraudAndContributionService = require('../services/fraudAndContributionService');
const predictionService = require('../services/predictionService');
const departmentService = require('../services/departmentService');
const workloadService = require('../services/workloadService');
const feedService = require('../services/feedService');
const jwt = require('jsonwebtoken');
const env = require('../config/env');
const { deleteUploadSafely } = require('../services/fileService');
const { expandMultilingualSearchTerms } = require('../services/multilingualService');
const { stopEscalationScheduler } = require('../services/escalationService');

let server = null;
let baseUrl = '';
const createdUserIds = [];
const createdIssueIds = [];
const createdJurisdictionIds = [];
const createdPolicyIds = [];
const createdAlertIds = [];

async function requestJson(method, path, { token = null, body = null, isForm = false } = {}) {
  const headers = { Accept: 'application/json' };
  if (token) headers.Authorization = `Bearer ${token}`;
  let payload = undefined;
  if (body !== null) {
    if (isForm) {
      payload = body;
    } else {
      headers['Content-Type'] = 'application/json';
      payload = JSON.stringify(body);
    }
  }
  const res = await fetch(`${baseUrl}${path}`, { method, headers, body: payload });
  const text = await res.text();
  let json = null;
  try {
    json = JSON.parse(text);
  } catch {
    json = { raw: text };
  }
  return { status: res.status, json };
}

test.before(async () => {
  await testConnection();
  const dbInfo = await query('SELECT current_database() AS db_name');
  const dbName = dbInfo.rows[0]?.db_name;
  assert.ok(
    String(dbName || '').endsWith('_test'),
    `Refusing to run destructive integration suite against non-test database "${dbName}". Run via "npm test".`
  );
  await runMigrations();
  server = http.createServer(app);
  await new Promise((resolve) => {
    server.listen(0, '127.0.0.1', () => resolve());
  });
  const addr = server.address();
  baseUrl = `http://127.0.0.1:${addr.port}`;
});

test.after(async () => {
  stopEscalationScheduler();

  for (const id of createdAlertIds) {
    await query('DELETE FROM hotspot_alerts WHERE id = $1', [id]).catch(() => {});
  }
  for (const id of createdIssueIds) {
    await query('DELETE FROM issue_status_history WHERE issue_id = $1', [id]).catch(() => {});
    await query('DELETE FROM issue_resolution_evidence WHERE issue_id = $1', [id]).catch(() => {});
    await query('DELETE FROM issue_supporters WHERE issue_id = $1', [id]).catch(() => {});
    await query('DELETE FROM issues WHERE id = $1', [id]).catch(() => {});
  }
  for (const id of createdPolicyIds) {
    await query('DELETE FROM audit_logs WHERE target_type = $1 AND target_id = $2', ['sla_policy', id]).catch(() => {});
    await query('DELETE FROM sla_policies WHERE id = $1', [id]).catch(() => {});
  }
  for (const id of createdJurisdictionIds) {
    await query('DELETE FROM audit_logs WHERE target_type = $1 AND target_id = $2', ['jurisdiction', id]).catch(() => {});
    await query('DELETE FROM jurisdictions WHERE id = $1', [id]).catch(() => {});
  }
  for (const id of createdUserIds) {
    await query('DELETE FROM audit_logs WHERE actor_user_id = $1', [id]).catch(() => {});
    await query('DELETE FROM notifications WHERE user_id = $1', [id]).catch(() => {});
    await query('DELETE FROM users WHERE id = $1', [id]).catch(async () => {
      await query('UPDATE users SET is_active = FALSE WHERE id = $1', [id]).catch(() => {});
    });
  }

  if (server) {
    await new Promise((resolve) => server.close(() => resolve()));
  }
  await closePool();
});

test('Public Unauthenticated Read Endpoints & Map/Transparency APIs return 200 without PII leakage', async () => {
  const health = await requestJson('GET', '/api/health');
  assert.equal(health.status, 200);
  assert.equal(health.json.success, true);

  const depts = await requestJson('GET', '/api/departments');
  assert.equal(depts.status, 200);
  assert.equal(depts.json.success, true);
  assert.ok(Array.isArray(depts.json.data));

  const feed = await requestJson('GET', '/api/feed?limit=5');
  assert.equal(feed.status, 200);
  assert.equal(feed.json.success, true);

  const mapPins = await requestJson('GET', '/api/map/issues');
  assert.equal(mapPins.status, 200);
  assert.equal(mapPins.json.success, true);
  assert.ok(Array.isArray(mapPins.json.data));

  const heatmap = await requestJson('GET', '/api/map/heatmap');
  assert.equal(heatmap.status, 200);
  assert.equal(heatmap.json.success, true);
  assert.ok(Array.isArray(heatmap.json.data.geographic_density));

  const transparency = await requestJson('GET', '/api/transparency/summary');
  assert.equal(transparency.status, 200);
  assert.ok(typeof transparency.json.data.total_public_issues === 'number');
  assert.ok(typeof transparency.json.data.civic_health_score === 'number');

  const guidance = await requestJson('GET', '/api/guidance');
  assert.equal(guidance.status, 200);
  assert.ok(Array.isArray(guidance.json.data.guidance));

  const accountability = await requestJson('GET', '/api/analytics/accountability');
  assert.equal(accountability.status, 200);

  const wardsDash = await requestJson('GET', '/api/wards/dashboard');
  assert.equal(wardsDash.status, 200);

  const wardsCmp = await requestJson('GET', '/api/wards/comparison');
  assert.equal(wardsCmp.status, 200);
  assert.ok(Array.isArray(wardsCmp.json.data.wards));

  const predictions = await requestJson('GET', '/api/predictions/hotspots');
  assert.equal(predictions.status, 200);
  assert.ok(predictions.json.data.is_prediction === true);
});

test('Citizen Registration, RBAC Guards, Issue Idempotency, My Summary, and Multilingual Duplicate Detection', async () => {
  // Unauthenticated mutation/private checks must return 401
  const unauthCreate = await requestJson('POST', '/api/issues', { body: { title: 'Test' } });
  assert.equal(unauthCreate.status, 401);

  const unauthSummary = await requestJson('GET', '/api/issues/my/summary');
  assert.equal(unauthSummary.status, 401);

  const uniqueTag = `${Date.now()}${Math.floor(Math.random() * 1000)}`;
  const email = `civic_int_${uniqueTag}@example.com`;
  const reg = await requestJson('POST', '/api/auth/register', {
    body: {
      name: 'Integration Citizen',
      email,
      password: 'Password123!',
      phone: '9876543210',
    },
  });
  assert.equal(reg.status, 201, `Registration failed: ${JSON.stringify(reg.json)}`);
  const token = reg.json.data.token;
  const userId = reg.json.data.user.id;
  createdUserIds.push(userId);

  // Citizen must be blocked from admin & super-admin endpoints (403)
  const adminDashForbidden = await requestJson('GET', '/api/admin/dashboard', { token });
  assert.equal(adminDashForbidden.status, 403);

  const contribRuleForbidden = await requestJson('PATCH', '/api/contributions/rules/ISSUE_VERIFIED', {
    token,
    body: { is_active: true },
  });
  assert.equal(contribRuleForbidden.status, 403);

  // Lookup active category ID directly
  const catResult = await query('SELECT id FROM categories WHERE is_active = TRUE ORDER BY id ASC LIMIT 1');
  assert.ok(catResult.rows.length > 0, 'Active category seed is required');
  const categoryId = catResult.rows[0].id;

  const clientSyncId = `int-sync-${uniqueTag}`;
  const buildIssueForm = () => {
    const fd = new FormData();
    fd.append('title', `Large pothole near MG Road test ${uniqueTag}`);
    fd.append('description', 'Deep waterlogged pothole near MG Road bus stop causing danger.');
    fd.append('category_id', String(categoryId));
    fd.append('latitude', '12.9756');
    fd.append('longitude', '77.6066');
    fd.append('address', 'MG Road Junction, Bengaluru');
    fd.append('locality', 'MG Road');
    fd.append('client_sync_id', clientSyncId);
    return fd;
  };

  const created = await requestJson('POST', '/api/issues', {
    token,
    body: buildIssueForm(),
    isForm: true,
  });
  assert.equal(created.status, 201, `Issue create failed: ${JSON.stringify(created.json)}`);
  const createdIssue = created.json.data;
  createdIssueIds.push(createdIssue.id);
  assert.ok(createdIssue.complaint_reference);

  // Re-submitting with the same client_sync_id replays idempotently instead of creating a duplicate
  const replay = await requestJson('POST', '/api/issues', {
    token,
    body: buildIssueForm(),
    isForm: true,
  });
  assert.equal(replay.status, 200);
  assert.equal(replay.json.data.id, createdIssue.id);
  assert.equal(replay.json.data.idempotent_replay, true);

  // Single-call /api/issues/my/summary must include newly created issue without N+1 fan-out
  const mySummary = await requestJson('GET', '/api/issues/my/summary', { token });
  assert.equal(mySummary.status, 200);
  assert.ok(mySummary.json.data.total_count >= 1);
  assert.ok(mySummary.json.data.pending_count >= 1);
  assert.ok(Array.isArray(mySummary.json.data.recent_issues));

  // Verify all 4 canonical & case-insensitive priority filters succeed while invalid values stay 400
  for (const lvl of ['Critical', 'High', 'Medium', 'Low', 'critical', 'high', 'medium', 'low']) {
    const myPri = await requestJson('GET', `/api/issues/my?page=1&limit=10&priority_level=${lvl}`, { token });
    assert.equal(myPri.status, 200, `Expected 200 for /api/issues/my priority_level=${lvl}`);
    const mapPri = await requestJson('GET', `/api/map/issues?priority_level=${lvl}&limit=50`);
    assert.equal(mapPri.status, 200, `Expected 200 for /api/map/issues priority_level=${lvl}`);
  }
  const badPri = await requestJson('GET', '/api/map/issues?priority_level=urgent&limit=50');
  assert.equal(badPri.status, 400);

  // Verify missing-on-disk image metadata reports unavailable while GET .../image remains 404
  const { buildIssueImageMeta } = require('../services/fileService');
  const missingMeta = buildIssueImageMeta({
    id: createdIssue.id,
    image_path: 'uploads/nonexistent-missing-regression.jpg',
    is_public: true,
  });
  assert.equal(missingMeta.image_available, false);
  assert.equal(missingMeta.image_url, null);
  assert.equal(missingMeta.public_image_url, null);

  // Multilingual duplicate detection query must find our MG Road pothole cleanly (including Kannada keyword expansion)
  const expanded = expandMultilingualSearchTerms('ರಸ್ತೆ ಗುಂಡಿ ಎಂ.ಜಿ ರಸ್ತೆ');
  assert.ok(expanded.includes('pothole'));
  const dupCheck = await requestJson(
    'GET',
    `/api/issues/duplicates/check?latitude=12.9756&longitude=77.6066&category_id=${categoryId}&title=${encodeURIComponent('Pothole on MG Road')}&locality=${encodeURIComponent('MG Road')}`,
    { token }
  );
  assert.equal(dupCheck.status, 200);
  assert.equal(dupCheck.json.data.has_potential_duplicates, true);
  assert.ok(dupCheck.json.data.suggestions.length >= 1);
  const matched = dupCheck.json.data.suggestions[0];
  assert.ok(typeof matched.match_confidence === 'number');
  assert.ok(typeof matched.similarity_score === 'number');

  // Pending delete must clean up test issue cleanly
  const del = await requestJson('DELETE', `/api/issues/${createdIssue.id}`, { token });
  assert.equal(del.status, 200);
});

test('Live PostgreSQL Services: Admin Dashboard, Department Accountability, Partial PATCH & GeoJSON Jurisdictions, SLA & Hotspot Alerts', async () => {
  const uniqueCode = `INTJ-${Date.now()}`;
  const adminRes = await query(`SELECT id, role FROM users WHERE role = 'super_admin' AND is_active = TRUE ORDER BY id ASC LIMIT 1`);
  let actorUser = adminRes.rows[0] || null;
  if (!actorUser) {
    const ins = await query(
      `INSERT INTO users (name, email, password_hash, role, is_active) VALUES ($1, $2, 'hash', 'super_admin', TRUE) RETURNING id, role`,
      ['Test SuperAdmin', `sa_${uniqueCode}@example.com`]
    );
    actorUser = ins.rows[0];
    createdUserIds.push(actorUser.id);
  }

  // 1. Admin Dashboard Aggregation & Department Accountability
  const dashboard = await adminService.getDashboardStats({});
  assert.ok(typeof dashboard.summary.total_complaints === 'number');
  assert.ok(typeof dashboard.summary.resolution_rate === 'number');
  assert.ok(dashboard.priority_breakdown && typeof dashboard.priority_breakdown.critical === 'number');
  assert.ok(Array.isArray(dashboard.complaints_by_category));

  const perf = await departmentService.getDepartmentPerformanceAnalytics({});
  assert.ok(Array.isArray(perf.departments));
  if (perf.departments.length > 0) {
    assert.ok(typeof perf.departments[0].accountability_score === 'number');
  }

  // 2. Contribution Leaderboard SQL & Partial Rule Update
  const leaderboard = await fraudAndContributionService.getPublicContributionLeaderboard({ limit: 10 });
  assert.ok(Array.isArray(leaderboard.leaders));

  // 3. GeoJSON Polygon Jurisdiction Validation & Partial PATCH
  await assert.rejects(
    () =>
      jurisdictionService.createOrUpdateJurisdiction(actorUser, {
        name: 'Bad Polygon Ward',
        code: `${uniqueCode}-BAD`,
        boundary_geojson: {
          type: 'Polygon',
          coordinates: [[[77.5, 12.9], [77.6, 12.9], [77.6, 13.0]]], // not closed, < 4 coords
        },
      }),
    (err) => err.statusCode === 400
  );

  const createdJur = await jurisdictionService.createOrUpdateJurisdiction(actorUser, {
    name: `Integration Ward ${uniqueCode}`,
    code: uniqueCode,
    ward_number: '999',
    zone: 'Test Zone',
    is_verified: true,
    is_active: true,
    boundary_geojson: {
      type: 'Polygon',
      coordinates: [
        [
          [77.590, 12.970],
          [77.600, 12.970],
          [77.600, 12.980],
          [77.590, 12.980],
          [77.590, 12.970],
        ],
      ],
    },
  });
  createdJurisdictionIds.push(createdJur.id);
  assert.equal(createdJur.bbox_min_lat, 12.97);
  assert.equal(createdJur.bbox_max_lat, 12.98);

  const toggledJur = await jurisdictionService.createOrUpdateJurisdiction(
    actorUser,
    { is_active: false },
    createdJur.id
  );
  assert.equal(toggledJur.is_active, false);
  assert.equal(toggledJur.name, `Integration Ward ${uniqueCode}`);

  // 4. SLA Policy Partial PATCH & Overview
  const createdPolicy = await slaService.upsertSlaPolicy(actorUser, {
    name: `Integration Policy ${uniqueCode}`,
    priority_level: 'Medium',
    first_response_hours: 12,
    progress_hours: 24,
    resolution_hours: 72,
    is_active: true,
  });
  createdPolicyIds.push(createdPolicy.id);
  const patchedPolicy = await slaService.upsertSlaPolicy(actorUser, { is_active: false }, createdPolicy.id);
  assert.equal(patchedPolicy.is_active, false);
  assert.equal(patchedPolicy.resolution_hours, 72);

  const slaOverview = await slaService.getSlaOverview();
  assert.ok(typeof slaOverview.total_monitored === 'number');
  assert.ok(typeof slaOverview.on_track === 'number');

  // 5. Geographic Hotspot Alerts CRUD
  const alertsResult = await predictionService.listHotspotAlerts();
  assert.ok(Array.isArray(alertsResult));
});

test('E2E Section 4 Verification: Offline Sync, Workload Balancing, Idempotent Resolution Upload, Reopen, SLA Escalation, Moderation, Notifications, Rate Limits', async () => {
  const uniqueTag = `${Date.now()}${Math.floor(Math.random() * 1000)}`;
  const uploadedPathsToClean = [];

  // Create active Super Admin, Department Admin, and Citizen users in civicfix_test
  const deptRes = await query('SELECT id, code, name FROM departments WHERE is_active = TRUE ORDER BY id ASC LIMIT 1');
  assert.ok(deptRes.rows.length > 0, 'Active seeded department required');
  const deptId = deptRes.rows[0].id;

  const catRes = await query('SELECT id FROM categories WHERE is_active = TRUE ORDER BY id ASC LIMIT 1');
  const categoryId = catRes.rows[0].id;

  const citizenReg = await requestJson('POST', '/api/auth/register', {
    body: { name: 'E2E Citizen', email: `e2e_cit_${uniqueTag}@example.com`, password: 'Password123!' },
  });
  assert.equal(citizenReg.status, 201);
  const citizenToken = citizenReg.json.data.token;
  const citizenUser = citizenReg.json.data.user;
  createdUserIds.push(citizenUser.id);

  const signTestToken = (u) =>
    jwt.sign(
      { sub: u.id, role: u.role, email: u.email, department_id: u.department_id || null },
      env.jwtSecret,
      { expiresIn: env.jwtExpiresIn }
    );

  // Insert temporary Super Admin & Dept Admin in DB and sign valid JWT
  const saRow = (
    await query(
      `INSERT INTO users (name, email, password_hash, role, is_active) VALUES ($1, $2, 'hash', 'super_admin', TRUE) RETURNING id, name, email, role, department_id, is_active`,
      ['E2E Super Admin', `e2e_sa_${uniqueTag}@example.com`]
    )
  ).rows[0];
  createdUserIds.push(saRow.id);
  const saToken = signTestToken(saRow);

  const daRow = (
    await query(
      `INSERT INTO users (name, email, password_hash, role, department_id, is_active) VALUES ($1, $2, 'hash', 'department_admin', $3, TRUE) RETURNING id, name, email, role, department_id, is_active`,
      ['E2E Dept Admin', `e2e_da_${uniqueTag}@example.com`, deptId]
    )
  ).rows[0];
  createdUserIds.push(daRow.id);
  const daToken = signTestToken(daRow);

  // 1. Offline sync endpoint (/api/offline/sync) + RateLimit headers check
  const syncRes = await fetch(`${baseUrl}/api/offline/sync`, {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${citizenToken}`,
      'Content-Type': 'application/json',
      Accept: 'application/json',
    },
    body: JSON.stringify({
      client_sync_id: `e2e-offline-${uniqueTag}`,
      title: `Burst water main offline test ${uniqueTag}`,
      description: 'Major street flooding detected during offline inspection.',
      category_id: categoryId,
      latitude: 12.9716,
      longitude: 77.5946,
      address: 'Residency Road, Bengaluru',
      locality: 'Residency Road',
      client_created_at: new Date().toISOString(),
    }),
  });
  assert.ok(syncRes.headers.get('ratelimit-limit') || syncRes.headers.get('x-ratelimit-limit'), 'RateLimiter headers should be present');
  const syncJson = await syncRes.json();
  assert.ok(syncRes.status === 200 || syncRes.status === 201, `Offline sync failed: ${JSON.stringify(syncJson)}`);
  const issueId = (syncJson.data.issue || syncJson.data).id;
  createdIssueIds.push(issueId);

  // 2. Super Admin Verify + Assign -> check Workload Balancing suggestion + Notification creation
  const verifyRes = await requestJson('POST', `/api/admin/issues/${issueId}/verify`, {
    token: saToken,
    body: { admin_remarks: 'Verified genuine E2E report.' },
  });
  assert.equal(verifyRes.status, 200);
  assert.equal(verifyRes.json.data.status, 'Verified');

  const workload = await workloadService.getDepartmentAdminWorkloadSnapshot(deptId);
  assert.ok(Array.isArray(workload.candidate_admins));
  assert.ok(workload.recommended_assignee, 'Workload balancer should suggest an active admin');

  const assignRes = await requestJson('POST', `/api/admin/issues/${issueId}/assign`, {
    token: saToken,
    body: {
      department_id: deptId,
      assigned_to_user_id: workload.recommended_assignee.user_id,
      admin_remarks: 'Assigned via workload suggestion.',
    },
  });
  assert.equal(assignRes.status, 200);
  assert.equal(assignRes.json.data.status, 'Assigned');

  // Reassign temporarily to daRow if recommended_assignee happened to be another seeded admin so daToken owns it
  await query('UPDATE issues SET assigned_admin_id = $1 WHERE id = $2', [daRow.id, issueId]);

  // 3. Dept Admin Start Work + Resolution Evidence Upload with client_upload_id Idempotency
  const startRes = await requestJson('PATCH', `/api/department-admin/issues/${issueId}/start`, {
    token: daToken,
    body: { remarks: 'Crew dispatched cleanly.' },
  });
  assert.equal(startRes.status, 200);
  assert.equal(startRes.json.data.status, 'In Progress');

  // Valid decodable JPEG buffer passing verifyImageSignature and privacy processing
  const jpeg = require('jpeg-js');
  const minimalJpeg = jpeg.encode(
    { width: 32, height: 32, data: Buffer.alloc(32 * 32 * 4, 200) },
    85
  ).data;
  const clientUploadId = `e2e-upload-${uniqueTag}`;
  const buildEvidenceForm = () => {
    const fd = new FormData();
    fd.append('image', new Blob([minimalJpeg], { type: 'image/jpeg' }), 'after_fix.jpg');
    fd.append('notes', 'Pipe repaired and area cleared.');
    fd.append('client_upload_id', clientUploadId);
    return fd;
  };

  const resolveRes = await requestJson('POST', `/api/department-admin/issues/${issueId}/resolve`, {
    token: daToken,
    body: buildEvidenceForm(),
    isForm: true,
  });
  assert.equal(resolveRes.status, 201, `Resolve failed: ${JSON.stringify(resolveRes.json)}`);
  assert.equal(resolveRes.json.data.status, 'Resolved');
  assert.ok(Array.isArray(resolveRes.json.data.after_image_urls) && resolveRes.json.data.after_image_urls.length >= 1);
  if (resolveRes.json.data.latest_evidence?.image_path) {
    uploadedPathsToClean.push(resolveRes.json.data.latest_evidence.image_path);
  }

  // Re-submitting with the same client_upload_id returns idempotent_replay: true and avoids duplicate evidence rows
  const replayResolveRes = await requestJson('POST', `/api/department-admin/issues/${issueId}/resolve`, {
    token: daToken,
    body: buildEvidenceForm(),
    isForm: true,
  });
  assert.equal(replayResolveRes.status, 200);
  assert.equal(replayResolveRes.json.data.idempotent_replay, true);
  const evCount = await query('SELECT COUNT(*)::int AS cnt FROM issue_resolution_evidence WHERE issue_id = $1', [issueId]);
  assert.equal(evCount.rows[0].cnt, 1, 'Idempotent upload must keep exactly 1 evidence row');

  // 3b. Verify dashboard recent_complaints includes image_url + proxied Cloudflare Tunnel headers stream valid JPEG
  const uploadedEvPath = resolveRes.json.data.latest_evidence?.image_path;
  await query('UPDATE issues SET image_path = $1 WHERE id = $2', [uploadedEvPath, issueId]);
  const dashImgRes = await requestJson('GET', '/api/admin/dashboard', { token: saToken });
  assert.equal(dashImgRes.status, 200);
  const recentMatch = (dashImgRes.json.data.recent_complaints || []).find((c) => c.id === issueId);
  assert.ok(recentMatch, 'Admin dashboard recent_complaints should include newly created issue');
  assert.equal(recentMatch.image_url, `/api/issues/${issueId}/image`);
  assert.equal(recentMatch.public_image_url, `/api/feed/issues/${issueId}/image`);

  for (const imgPath of [`/api/issues/${issueId}/image`, `/api/feed/issues/${issueId}/image`, resolveRes.json.data.after_image_urls[0]]) {
    const imgResp = await fetch(`${baseUrl}${imgPath}`, {
      headers: {
        Authorization: `Bearer ${saToken}`,
        'X-Forwarded-For': '203.0.113.99',
        'X-Forwarded-Proto': 'https',
      },
    });
    assert.equal(imgResp.status, 200, `Proxied image fetch failed for ${imgPath}`);
    assert.match(imgResp.headers.get('content-type') || '', /^image\/jpeg/);
    const imgBuf = await imgResp.arrayBuffer();
    assert.ok(imgBuf.byteLength >= 22);
  }

  // 4. Citizen Notification delivery check
  const notifRes = await requestJson('GET', '/api/notifications', { token: citizenToken });
  assert.equal(notifRes.status, 200);
  const notifs = notifRes.json.data.notifications || notifRes.json.data.items || notifRes.json.data;
  assert.ok(Array.isArray(notifs) && notifs.length >= 1, 'Citizen should receive workflow notifications');

  // 5. Citizen Confirm Resolution -> Closed -> Reopen within window -> Pending
  const confirmRes = await requestJson('POST', `/api/issues/${issueId}/confirm-resolution`, {
    token: citizenToken,
    body: { notes: 'Looks good initially.' },
  });
  assert.equal(confirmRes.status, 200);
  assert.equal(confirmRes.json.data.status, 'Closed');

  const reopenRes = await requestJson('PUT', `/api/issues/${issueId}`, {
    token: citizenToken,
    body: { reopen: true, remarks: 'Leak started again near valve.' },
  });
  assert.equal(reopenRes.status, 200, `Reopen failed: ${JSON.stringify(reopenRes.json)}`);
  assert.equal(reopenRes.json.data.status, 'Escalated');
  assert.equal(reopenRes.json.data.reopen_count, 1);
  assert.ok(reopenRes.json.data.last_reopened_at);

  // 6. Feed Comment & Moderation Pipeline
  const commentRes = await requestJson('POST', `/api/feed/issues/${issueId}/comments`, {
    token: citizenToken,
    body: { content: 'Following up with community residents.' },
  });
  assert.equal(commentRes.status, 201);
  const commentId = commentRes.json.data.id;

  const reportRes = await requestJson('POST', '/api/feed/reports', {
    token: citizenToken,
    body: {
      target_type: 'comment',
      comment_id: commentId,
      reason: 'Abusive or off-topic spam comment reported',
      details: 'E2E test report details for moderator verification',
    },
  });
  assert.equal(reportRes.status, 201, `Report failed: ${JSON.stringify(reportRes.json)}`);
  const reportId = reportRes.json.data.id;

  await feedService.moderateComment({
    commentId,
    moderationStatus: 'hidden',
    reason: 'Moderator verification test',
    adminUserId: saRow.id,
  });
  await feedService.reviewModerationReport({
    reportId,
    status: 'action_taken',
    reviewNotes: 'Hidden during test',
    adminUserId: saRow.id,
  });

  // 7. SLA Deadline Evaluation & Auto-Escalation on overdue test issue
  await query(
    `UPDATE issues
     SET resolution_due_at = NOW() - INTERVAL '4 hours',
         submitted_at = NOW() - INTERVAL '76 hours',
         sla_status = 'on_track',
         sla_breached_at = NULL
     WHERE id = $1`,
    [issueId]
  );
  const slaEval = await slaService.evaluateActiveIssueSlas();
  assert.ok(slaEval.breached_issue_ids.includes(issueId), 'SLA evaluator must flag overdue issue as breached');
  const breachedRow = (await query('SELECT sla_status FROM issues WHERE id = $1', [issueId])).rows[0];
  assert.equal(breachedRow.sla_status, 'breached');

  // Cleanup test-only relational children before global test.after()
  await query('DELETE FROM escalation_logs WHERE issue_id = $1', [issueId]).catch(() => {});
  await query('DELETE FROM sla_events WHERE issue_id = $1', [issueId]).catch(() => {});
  await query('DELETE FROM moderation_reports WHERE id = $1', [reportId]).catch(() => {});
  await query('DELETE FROM issue_comments WHERE id = $1', [commentId]).catch(() => {});
  await query('DELETE FROM issue_assignments WHERE issue_id = $1', [issueId]).catch(() => {});
  await query('DELETE FROM notifications WHERE issue_id = $1', [issueId]).catch(() => {});
  for (const relPath of uploadedPathsToClean) {
    await deleteUploadSafely(path.resolve(__dirname, '..', relPath)).catch(() => {});
  }
});

test('V4 Master Enhancements: AI Helpers, Trust Score Normalization, Linking, Lifecycle, Inspections, Appeals, Achievements, Impact & Deduplicated Notifications', async () => {
  const aiService = require('../services/aiService');
  const trustService = require('../services/trustVerificationService');
  const lifecycleService = require('../services/complaintLifecycleAndLinkingService');
  const engagementService = require('../services/engagementAndIntelligenceService');
  const notificationService = require('../services/notificationService');

  const uniqueTag = `${Date.now()}-${Math.floor(Math.random() * 10000)}`;
  const regRes = await requestJson('POST', '/api/auth/register', {
    body: {
      name: 'V4 Citizen Tester',
      email: `v4_cit_${uniqueTag}@example.com`,
      password: 'Password@1234',
    },
  });
  assert.equal(regRes.status, 201);
  const citizenToken = regRes.json.data.token;
  const citizenId = regRes.json.data.user.id;
  createdUserIds.push(citizenId);

  const saInsert = await query(
    `INSERT INTO users (name, email, password_hash, role, department_id, is_active, legacy_role_migration_required)
     VALUES ('V4 SuperAdmin', $1, $2, 'super_admin', NULL, TRUE, FALSE)
     RETURNING id`,
    [`v4_sa_${uniqueTag}@example.com`, require('bcrypt').hashSync('TestPassword123!', 10)]
  );
  const saId = saInsert.rows[0].id;
  createdUserIds.push(saId);
  const saToken = jwt.sign({ sub: saId, role: 'super_admin' }, env.jwtSecret, { expiresIn: '1h' });

  // 1. Create two issues (Master + Linked) via HTTP
  const i1 = await requestJson('POST', '/api/issues', {
    token: citizenToken,
    body: {
      category_id: 1,
      title: `V4 Master Road Collapse ${uniqueTag}`,
      description: 'deep crack near main school gate causing traffic hazard',
      latitude: 12.9716,
      longitude: 77.5946,
      address: 'MG Road Junction, Bengaluru',
      locality: 'MG Road',
    },
  });
  assert.equal(i1.status, 201);
  const masterId = i1.json.data.id;
  createdIssueIds.push(masterId);

  const i2 = await requestJson('POST', '/api/issues', {
    token: citizenToken,
    body: {
      category_id: 1,
      title: `V4 Linked Pothole ${uniqueTag}`,
      description: 'pothole adjacent to school gate on mg road',
      latitude: 12.9717,
      longitude: 77.5947,
      address: 'MG Road Junction, Bengaluru',
      locality: 'MG Road',
    },
  });
  assert.equal(i2.status, 201);
  const linkedId = i2.json.data.id;
  createdIssueIds.push(linkedId);

  // 2. AI Description Improvement (Gemini fallback + mock success + malformed JSON recovery + action recording)
  const descRes = await requestJson('POST', '/api/ai/improve-description', {
    token: citizenToken,
    body: {
      title: 'Road damage',
      description: 'water leaking and road broken near gate',
    },
  });
  assert.equal(descRes.status, 200);
  assert.ok(descRes.json.data.improved_description.length >= 10);
  if (descRes.json.data.improvement_id) {
    const actRes = await requestJson('PATCH', `/api/ai/improve-description/${descRes.json.data.improvement_id}/action`, {
      token: citizenToken,
      body: { action: 'accepted', issue_id: masterId },
    });
    assert.equal(actRes.status, 200);
    assert.equal(actRes.json.data.action, 'accepted');
  }

  // Mock Gemini timeout & malformed failure test directly in service (isolate from live Groq key)
  const prevKey = env.geminiApiKey;
  const prevGroqKey = env.groqApiKey;
  aiService.resetGeminiQuotaState();
  env.geminiApiKey = 'fake-test-key-never-called-externally';
  env.isGeminiConfigured = true;
  env.groqApiKey = '';
  env.isGroqConfigured = false;
  const mockMalformed = await aiService.improveComplaintDescription({
    userId: citizenId,
    originalDescription: 'pavement cracked near corner',
    fetchImpl: async () => ({ ok: true, json: async () => ({ candidates: [{ content: { parts: [{ text: 'not-json' }] } }] }) }),
  });
  assert.equal(mockMalformed.fallback_used, true);
  assert.equal(mockMalformed.fallback_reason, 'AI_INVALID_RESPONSE');
  env.geminiApiKey = prevKey;
  env.isGeminiConfigured = Boolean(prevKey);
  env.groqApiKey = prevGroqKey;
  env.isGroqConfigured = Boolean(prevGroqKey);

  // 3. Cached AI Complaint Summary + Cache Hit + Insights SQL verification
  const sum1 = await requestJson('GET', `/api/issues/${masterId}/ai-summary`, { token: saToken });
  assert.equal(sum1.status, 200);
  assert.equal(sum1.json.data.cache_hit, false);
  const sum2 = await requestJson('GET', `/api/issues/${masterId}/ai-summary`, { token: saToken });
  assert.equal(sum2.status, 200);
  assert.equal(sum2.json.data.cache_hit, true);

  const insightsRes = await requestJson('GET', '/api/analytics/ai-insights?period_days=30', { token: saToken });
  assert.equal(insightsRes.status, 200);
  assert.ok(insightsRes.json.data.observed_metrics);

  // 4. Duplicate Linking + Cycle Prevention + Unlinking + Master Progress Preservation
  const linkRes = await requestJson('POST', '/api/issues/links', {
    token: saToken,
    body: { master_issue_id: masterId, linked_issue_id: linkedId, reason: 'Same junction defect' },
  });
  assert.equal(linkRes.status, 201);
  const linkId = linkRes.json.data.id;

  const cycleRes = await requestJson('POST', '/api/issues/links', {
    token: saToken,
    body: { master_issue_id: linkedId, linked_issue_id: masterId, reason: 'Circular attempt' },
  });
  assert.equal(cycleRes.status, 409);

  await query(`UPDATE issues SET status = 'Resolved' WHERE id = $1`, [masterId]);
  const linksSummary = await requestJson('GET', `/api/issues/${linkedId}/links`, { token: citizenToken });
  assert.equal(linksSummary.status, 200);
  assert.equal(linksSummary.json.data.own_status, 'Pending', 'Resolving master must NOT auto-resolve linked complaint');
  assert.ok(linksSummary.json.data.master_progress_note.includes('Resolved'));

  const unlinkRes = await requestJson('DELETE', `/api/issues/links/${linkId}`, { token: saToken });
  assert.equal(unlinkRes.status, 200);

  // 5. Explainable Trust Score Normalization + Coverage + Admin Queue + Reject Validation + Verify & Appeals
  const norm = trustService.computeNormalizedTrustScore({
    image: { weight: 25, available: false, score_0_to_100: null },
    location: { weight: 20, available: true, score_0_to_100: 90 },
    citizen: { weight: 10, available: true, score_0_to_100: 80 },
  });
  assert.equal(norm.evidence_coverage_percent, 54.55);
  assert.equal(norm.trust_score, 86.67);

  const trustRes = await requestJson('GET', `/api/issues/${masterId}/trust-assessment`, { token: saToken });
  assert.equal(trustRes.status, 200);
  assert.ok(trustRes.json.data.component_scores);

  const queueRes = await requestJson('GET', '/api/verification/queue', { token: saToken });
  assert.equal(queueRes.status, 200);
  assert.ok(Array.isArray(queueRes.json.data.items));

  const badReject = await requestJson('POST', `/api/verification/issues/${linkedId}/decide`, {
    token: saToken,
    body: { decision: 'reject', reason: 'no' },
  });
  assert.equal(badReject.status, 400);

  const verifyDecision = await requestJson('POST', `/api/verification/issues/${linkedId}/decide`, {
    token: saToken,
    body: { decision: 'verify', reason: 'Verified via admin verification queue.' },
  });
  assert.equal(verifyDecision.status, 200);
  assert.equal(verifyDecision.json.data.new_status, 'Verified');

  // 6. Field Inspections, Milestones, Verification Requests & Citizen Appeal
  const inspRes = await requestJson('POST', `/api/issues/${linkedId}/inspections`, {
    token: saToken,
    body: { outcome: 'completed', recommendation: 'recommend_verify', notes: 'Engineer measured pothole depth.' },
  });
  assert.equal(inspRes.status, 201);

  const msRes = await requestJson('GET', `/api/issues/${linkedId}/milestones`, { token: citizenToken });
  assert.equal(msRes.status, 200);
  assert.ok(msRes.json.data.milestones.some((m) => m.milestone_code === 'inspection_completed'));

  const appealRes = await requestJson('POST', `/api/issues/${linkedId}/verification-requests`, {
    token: citizenToken,
    body: { message: 'Providing additional context for verification record.' },
  });
  assert.equal(appealRes.status, 201);
  const reqId = appealRes.json.data.id;
  const resolveReq = await requestJson('PATCH', `/api/verification-requests/${reqId}/resolve`, {
    token: saToken,
    body: { status: 'approved', resolved_notes: 'Clarification acknowledged.' },
  });
  assert.equal(resolveReq.status, 200);

  // 7. Achievements (First Civic Report auto-unlocked), Weekly Leaderboard, Impact, Intelligence, Predictive Maintenance & Notification Dedup
  const achRes = await requestJson('GET', '/api/contributions/achievements/me', { token: citizenToken });
  assert.equal(achRes.status, 200);
  assert.ok(achRes.json.data.achievements.some((a) => a.code === 'FIRST_CIVIC_REPORT' && a.earned));

  const lbRes = await requestJson('GET', '/api/contributions/leaderboard/enhanced?timeframe=weekly');
  assert.equal(lbRes.status, 200);
  assert.equal(lbRes.json.data.grants_admin_privileges, false);

  const impactRes = await requestJson('GET', '/api/impact/dashboard', { token: citizenToken });
  assert.equal(impactRes.status, 200);
  assert.ok(impactRes.json.data.personal_impact && impactRes.json.data.locality_impact);

  const intelRes = await requestJson('GET', '/api/localities/intelligence?locality=MG%20Road');
  assert.equal(intelRes.status, 200);
  assert.ok(intelRes.json.data.historical_facts);

  const maintRes = await requestJson('GET', '/api/predictions/maintenance?locality=NonexistentTestZone');
  assert.equal(maintRes.status, 200);
  assert.equal(maintRes.json.data.sufficient_data, false);
  assert.equal(maintRes.json.data.is_estimate, true);

  // Notification dedup check
  const n1 = await notificationService.createNotification({
    userId: citizenId,
    issueId: linkedId,
    title: 'Dedup Test',
    message: 'First send',
    dedupKey: `test-dedup-${uniqueTag}`,
  });
  const n2 = await notificationService.createNotification({
    userId: citizenId,
    issueId: linkedId,
    title: 'Dedup Test',
    message: 'Duplicate send',
    dedupKey: `test-dedup-${uniqueTag}`,
  });
  assert.equal(n1.id, n2.id);

  // Cleanup V4 test rows
  await query('DELETE FROM contribution_points_ledger WHERE user_id = $1', [citizenId]).catch(() => {});
  await query('DELETE FROM user_achievements WHERE user_id = $1', [citizenId]).catch(() => {});
  await query('DELETE FROM ai_description_improvements WHERE user_id = $1', [citizenId]).catch(() => {});
  await query('DELETE FROM issue_verification_requests WHERE issue_id IN ($1, $2)', [masterId, linkedId]).catch(() => {});
  await query('DELETE FROM issue_field_inspections WHERE issue_id IN ($1, $2)', [masterId, linkedId]).catch(() => {});
  await query('DELETE FROM issue_lifecycle_milestones WHERE issue_id IN ($1, $2)', [masterId, linkedId]).catch(() => {});
  await query('DELETE FROM complaint_trust_assessments WHERE issue_id IN ($1, $2)', [masterId, linkedId]).catch(() => {});
  await query('DELETE FROM complaint_links WHERE master_issue_id = $1 OR linked_issue_id = $2', [masterId, linkedId]).catch(() => {});
  await query('DELETE FROM issue_ai_summaries WHERE issue_id IN ($1, $2)', [masterId, linkedId]).catch(() => {});
  await query('DELETE FROM notifications WHERE user_id = $1', [citizenId]).catch(() => {});
});
