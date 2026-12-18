const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const { computeTextSimilarity } = require('../services/duplicateService');
const { getCategoryBaseline, computePriorityScore } = require('../services/priorityService');
const {
  ROLES,
  ACTIVE_ROLES,
  isCitizen,
  isDepartmentAdmin,
  isSuperAdmin,
  getRoleCapabilities,
  canAccessIssueRecord,
} = require('../utils/roles');
const {
  ISSUE_STATUSES,
  canRoleTransition,
  getAllowedTransitionsForRole,
} = require('../utils/statusWorkflow');
const { GENESIS_HASH, computeAuditEntryHash } = require('../services/auditService');
const {
  mapCategoryToDepartment,
  enrichCategoriesWithDepartments,
} = require('../services/departmentMappingService');
const {
  SUPPORTED_LANGUAGES,
  detectLanguageCode,
  dictionaryFallbackTranslateToEnglish,
  sanitizeVoiceTranscript,
  deriveSuggestedTitleFromTranscript,
} = require('../services/multilingualService');
const {
  classifyGeminiHttpError,
  validateGeminiPayload,
} = require('../services/aiService');

test('Duplicate Detection: Text similarity identifies matching complaint descriptions', () => {
  const simHigh = computeTextSimilarity(
    'Huge pothole near MG Road metro station causing traffic jam',
    'Large pothole near MG Road metro station causing accidents'
  );
  assert.ok(simHigh >= 0.45, `Expected similarity >= 0.45, got ${simHigh}`);

  const simLow = computeTextSimilarity(
    'Streetlight broken on 4th block',
    'Garbage pile overflowing near market'
  );
  assert.ok(simLow < 0.2, `Expected similarity < 0.2, got ${simLow}`);
});

test('Smart Priority Engine: Deterministically computes Critical, High, Medium, and Low priority scores', () => {
  const baseline = getCategoryBaseline('Roads and Potholes');
  assert.equal(baseline.severity, 'High');
  assert.equal(baseline.safetyImpact, 4);

  const criticalResult = computePriorityScore({
    severityLevel: 'Critical',
    supporterCount: 15,
    recurrenceCount: 3,
    reopenCount: 1,
    publicSafetyImpact: 5,
  });
  assert.equal(criticalResult.priorityLevel, 'Critical');
  assert.ok(criticalResult.priorityScore >= 75);

  const lowResult = computePriorityScore({
    severityLevel: 'Low',
    supporterCount: 0,
    recurrenceCount: 0,
    reopenCount: 0,
    publicSafetyImpact: 1,
  });
  assert.equal(lowResult.priorityLevel, 'Low');
  assert.ok(lowResult.priorityScore < 35);
});

test('Three-Level RBAC: Role checks and capability matrix enforce citizen, department_admin, and super_admin boundaries', () => {
  assert.deepEqual(ACTIVE_ROLES, ['citizen', 'department_admin', 'super_admin']);

  const citizenCaps = getRoleCapabilities(ROLES.CITIZEN);
  assert.equal(citizenCaps.role, 'citizen');
  assert.equal(citizenCaps.can_verify_issues, false);
  assert.equal(citizenCaps.can_assign_departments, false);
  assert.equal(citizenCaps.can_manage_sla_policies, false);

  const deptAdminCaps = getRoleCapabilities(ROLES.DEPARTMENT_ADMIN, 4);
  assert.equal(deptAdminCaps.role, 'department_admin');
  assert.equal(deptAdminCaps.department_id, 4);
  assert.equal(deptAdminCaps.can_verify_issues, false);
  assert.equal(deptAdminCaps.can_assign_departments, false);
  assert.equal(deptAdminCaps.can_update_assigned_department_issues, true);
  assert.equal(deptAdminCaps.can_upload_resolution_evidence, true);
  assert.equal(deptAdminCaps.can_escalate_to_super_admin, true);
  assert.equal(deptAdminCaps.can_view_global_analytics, false);

  const superAdminCaps = getRoleCapabilities(ROLES.SUPER_ADMIN);
  assert.equal(superAdminCaps.role, 'super_admin');
  assert.equal(superAdminCaps.can_verify_issues, true);
  assert.equal(superAdminCaps.can_assign_departments, true);
  assert.equal(superAdminCaps.can_reassign_issues, true);
  assert.equal(superAdminCaps.can_manage_departments, true);
  assert.equal(superAdminCaps.can_manage_department_admins, true);
  assert.equal(superAdminCaps.can_manage_sla_policies, true);
  assert.equal(superAdminCaps.can_manage_jurisdictions, true);
  assert.equal(superAdminCaps.can_manage_grievance_guidance, true);
  assert.equal(superAdminCaps.can_review_fraud_flags, true);
});

test('Three-Level RBAC: Cross-department access control blocks unauthorized department_admin', () => {
  const superAdmin = { id: 1, role: 'super_admin', department_id: null };
  const roadsAdmin = { id: 2, role: 'department_admin', department_id: 10 };
  const waterAdmin = { id: 3, role: 'department_admin', department_id: 20 };
  const citizenOwner = { id: 50, role: 'citizen', department_id: null };
  const otherCitizen = { id: 51, role: 'citizen', department_id: null };

  const privateRoadIssue = {
    id: 500,
    user_id: 50,
    department_id: 10,
    is_public: false,
  };

  assert.equal(isSuperAdmin(superAdmin), true);
  assert.equal(isDepartmentAdmin(roadsAdmin), true);
  assert.equal(isCitizen(citizenOwner), true);

  assert.equal(canAccessIssueRecord(superAdmin, privateRoadIssue), true);
  assert.equal(canAccessIssueRecord(roadsAdmin, privateRoadIssue), true);
  assert.equal(canAccessIssueRecord(waterAdmin, privateRoadIssue), false);
  assert.equal(canAccessIssueRecord(citizenOwner, privateRoadIssue), true);
  assert.equal(canAccessIssueRecord(otherCitizen, privateRoadIssue), false);
});

test('Three-Level RBAC: Role-aware status workflow state machine', () => {
  assert.equal(
    canRoleTransition(ROLES.DEPARTMENT_ADMIN, ISSUE_STATUSES.PENDING, ISSUE_STATUSES.VERIFIED),
    false
  );
  assert.equal(
    canRoleTransition(ROLES.SUPER_ADMIN, ISSUE_STATUSES.PENDING, ISSUE_STATUSES.VERIFIED),
    true
  );
  assert.equal(
    canRoleTransition(ROLES.DEPARTMENT_ADMIN, ISSUE_STATUSES.ASSIGNED, ISSUE_STATUSES.IN_PROGRESS),
    true
  );
  assert.equal(
    canRoleTransition(ROLES.DEPARTMENT_ADMIN, ISSUE_STATUSES.IN_PROGRESS, ISSUE_STATUSES.RESOLVED),
    true
  );
  assert.equal(
    canRoleTransition(ROLES.DEPARTMENT_ADMIN, ISSUE_STATUSES.IN_PROGRESS, ISSUE_STATUSES.ESCALATED),
    true
  );
  assert.equal(
    canRoleTransition(ROLES.DEPARTMENT_ADMIN, ISSUE_STATUSES.IN_PROGRESS, ISSUE_STATUSES.REJECTED),
    false
  );

  const deptAllowed = getAllowedTransitionsForRole(ROLES.DEPARTMENT_ADMIN, ISSUE_STATUSES.ASSIGNED);
  assert.deepEqual(deptAllowed, ['In Progress', 'Escalated']);
});

test('AI & Department Advisory Mapping: Matches every category to active department rows dynamically without hardcoded IDs', () => {
  const sampleDepartments = [
    { id: 42, code: 'PWD-ROADS', name: 'Public Works & Roads Department', is_active: true },
    { id: 77, code: 'SWM', name: 'Solid Waste Management', is_active: true },
    { id: 88, code: 'LIGHTING', name: 'Electrical & Street Lighting', is_active: true },
  ];

  const mappedRoads = mapCategoryToDepartment({
    categoryId: 1,
    categoryName: 'Roads and Potholes',
    departments: sampleDepartments,
  });
  assert.equal(mappedRoads.department_id, 42);
  assert.equal(mappedRoads.department_code, 'PWD-ROADS');
  assert.equal(mappedRoads.auto_assigned, false);
  assert.equal(mappedRoads.requires_super_admin_approval, true);

  const mappedWaste = mapCategoryToDepartment({
    categoryId: 2,
    categoryName: 'Waste Management',
    departments: sampleDepartments,
  });
  assert.equal(mappedWaste.department_id, 77);
  assert.equal(mappedWaste.department_code, 'SWM');

  const enriched = enrichCategoriesWithDepartments(
    [{ id: 3, category_name: 'Streetlights' }],
    sampleDepartments
  );
  assert.equal(enriched[0].suggested_department.department_id, 88);
});

test('AI Error Classification & Validation: Handles invalid API key, quota exhaustion, unavailable model, and low confidence', () => {
  const keyErr = classifyGeminiHttpError(400, {
    error: { status: 'INVALID_ARGUMENT', message: 'API key not valid. Please pass a valid API key.' },
  });
  assert.equal(keyErr.code, 'AI_INVALID_API_KEY');

  const quotaErr = classifyGeminiHttpError(429, {
    error: { status: 'RESOURCE_EXHAUSTED', message: 'Quota exceeded for metric' },
  });
  assert.equal(quotaErr.code, 'AI_QUOTA_EXCEEDED');

  const modelErr = classifyGeminiHttpError(404, {
    error: { status: 'NOT_FOUND', message: 'Model models/gemini-unknown is not found' },
  });
  assert.equal(modelErr.code, 'AI_MODEL_UNAVAILABLE');

  const categories = [{ id: 1, category_name: 'Roads and Potholes' }];
  const departments = [{ id: 11, code: 'PWD-ROADS', name: 'Public Works & Roads', is_active: true }];
  const validatedLowConf = validateGeminiPayload(
    {
      is_civic_issue: true,
      detected_issue_type: 'Potholes',
      suggested_category: 'Roads and Potholes',
      suggested_severity: 'High',
      confidence_score: 0.35,
      explanation: 'Blurry road surface with possible depression.',
    },
    categories,
    departments
  );
  assert.equal(validatedLowConf.low_confidence, true);
  assert.equal(validatedLowConf.requires_manual_review, true);
  assert.equal(validatedLowConf.suggested_department_id, 11);
});

test('Audit Hash Chain: Deterministic SHA-256 hash links previous_hash and payload', () => {
  const h1 = computeAuditEntryHash({
    sequenceNo: 1,
    createdAtIso: '2026-03-31T10:00:00.000Z',
    actorUserId: 1,
    actorRole: 'super_admin',
    action: 'ISSUE_VERIFIED',
    targetType: 'issue',
    targetId: 10,
    departmentId: null,
    summary: 'Verified genuine report',
    metadata: { previous_status: 'Pending', new_status: 'Verified' },
    ipAddress: '127.0.0.1',
    previousHash: GENESIS_HASH,
  });

  const h1Repeat = computeAuditEntryHash({
    sequenceNo: 1,
    createdAtIso: '2026-03-31T10:00:00.000Z',
    actorUserId: 1,
    actorRole: 'super_admin',
    action: 'ISSUE_VERIFIED',
    targetType: 'issue',
    targetId: 10,
    departmentId: null,
    summary: 'Verified genuine report',
    metadata: { new_status: 'Verified', previous_status: 'Pending' }, // key order difference
    ipAddress: '127.0.0.1',
    previousHash: GENESIS_HASH,
  });

  assert.equal(h1, h1Repeat);
  assert.equal(h1.length, 64);

  const h2Tampered = computeAuditEntryHash({
    sequenceNo: 1,
    createdAtIso: '2026-03-31T10:00:00.000Z',
    actorUserId: 1,
    actorRole: 'super_admin',
    action: 'ISSUE_VERIFIED',
    targetType: 'issue',
    targetId: 10,
    departmentId: null,
    summary: 'Verified genuine report',
    metadata: { previous_status: 'Pending', new_status: 'Rejected' },
    ipAddress: '127.0.0.1',
    previousHash: GENESIS_HASH,
  });

  assert.notEqual(h1, h2Tampered);
});

test('Features 11 & 12: Multilingual Kannada/English detection, lexicon fallback, and voice transcript sanitization', () => {
  assert.equal(SUPPORTED_LANGUAGES.length, 2);
  assert.ok(SUPPORTED_LANGUAGES.some((l) => l.code === 'en' && l.speech_locale === 'en-IN'));
  assert.ok(SUPPORTED_LANGUAGES.some((l) => l.code === 'kn' && l.speech_locale === 'kn-IN'));

  const knText = 'ಎಂ.ಜಿ ರಸ್ತೆಯಲ್ಲಿ ದೊಡ್ಡ ರಸ್ತೆ ಗುಂಡಿ ಮತ್ತು ಕಸ ಇದೆ';
  assert.equal(detectLanguageCode(knText), 'kn');
  assert.equal(detectLanguageCode('Large pothole on MG road'), 'en');

  const translated = dictionaryFallbackTranslateToEnglish(knText);
  assert.ok(translated.includes('road pothole'));
  assert.ok(translated.includes('garbage'));

  const cleanedTranscript = sanitizeVoiceTranscript(
    '   ಬೀದಿ ದೀಪ ಉರಿಯುತ್ತಿಲ್ಲ.   ದಯವಿಟ್ಟು ಸರಿಪಡಿಸಿ!  '
  );
  assert.equal(cleanedTranscript, 'ಬೀದಿ ದೀಪ ಉರಿಯುತ್ತಿಲ್ಲ. ದಯವಿಟ್ಟು ಸರಿಪಡಿಸಿ!');
  const derivedTitle = deriveSuggestedTitleFromTranscript(cleanedTranscript, 'kn');
  assert.equal(derivedTitle, 'ಬೀದಿ ದೀಪ ಉರಿಯುತ್ತಿಲ್ಲ');
});

test('Database Migrations: All 12 up and down SQL migration pairs exist and are non-empty', () => {
  const migrationsDir = path.join(__dirname, '..', 'migrations');
  const files = fs.readdirSync(migrationsDir);

  const expectedPrefixes = [
    '001_expand_workflow_and_issue_metadata',
    '002_departments_and_assignments',
    '003_ai_analysis_supporters_comments_moderation',
    '004_resolution_evidence_and_feedback',
    '005_three_level_rbac_and_audit_logs',
    '006_phase2_accessibility_and_jurisdictions',
    '007_phase3_workflow_sla_workload_subscriptions',
    '008_phase4_5_transparency_guidance_fraud_contributions',
    '009_audit_fixes_and_enhancements',
    '010_v4_ai_verification_engagement_lifecycle',
    '011_duplicate_and_fraud_verification_system',
    '012_anonymous_reporting_and_community_verification',
    '013_citizen_trust_and_government_recognition',
    '014_privacy_processing_and_non_civic_validation',
  ];

  for (const prefix of expectedPrefixes) {
    const upFile = `${prefix}.up.sql`;
    const downFile = `${prefix}.down.sql`;
    assert.ok(files.includes(upFile), `Missing up migration: ${upFile}`);
    assert.ok(files.includes(downFile), `Missing down migration: ${downFile}`);

    const upContent = fs.readFileSync(path.join(migrationsDir, upFile), 'utf8').trim();
    const downContent = fs.readFileSync(path.join(migrationsDir, downFile), 'utf8').trim();
    assert.ok(upContent.length > 50, `${upFile} should not be empty`);
    assert.ok(downContent.length > 20, `${downFile} should not be empty`);
  }
});

const {
  detectJurisdictionForCoordinates,
  updateIssueJurisdiction,
} = require('../services/jurisdictionService');
const {
  ensureUploadsDirectory,
  toRelativeImagePath,
  resolveSafeUploadPath,
  verifyImageSignature,
  deleteUploadSafely,
} = require('../services/fileService');
const env = require('../config/env');

const CHK_ISSUES_JURISDICTION_STATUS_ALLOWED = new Set([
  'unverified',
  'auto_detected',
  'citizen_selected',
  'manual_review_required',
  'super_admin_verified',
]);

test('Regression (Problems 1 & 2): Jurisdiction resolution with detected boundary, manual jurisdiction, and no jurisdiction strictly satisfies chk_issues_jurisdiction_status', async () => {
  // Case 1: No verified jurisdiction boundaries configured in the database
  const emptyExecutor = {
    query: async (sql) => {
      if (sql.includes('FROM jurisdictions')) {
        return { rows: [] };
      }
      return { rows: [] };
    },
  };

  const noJurisdictionResult = await detectJurisdictionForCoordinates(
    {
      latitude: 12.9716,
      longitude: 77.5946,
      manualJurisdictionId: null,
    },
    emptyExecutor
  );

  assert.equal(noJurisdictionResult.detected, false);
  assert.equal(noJurisdictionResult.jurisdiction_id, null);
  assert.equal(noJurisdictionResult.jurisdiction_status, 'unverified');
  assert.ok(
    CHK_ISSUES_JURISDICTION_STATUS_ALLOWED.has(noJurisdictionResult.jurisdiction_status),
    `Invalid status: ${noJurisdictionResult.jurisdiction_status}`
  );
  assert.equal(noJurisdictionResult.allow_submission_without_jurisdiction, true);
  assert.deepEqual(noJurisdictionResult.available_jurisdictions, []);

  // Case 2: No verified boundaries exist, but active unverified jurisdictions exist for manual selection
  const activeUnverifiedRow = {
    id: 5,
    code: 'WARD-05',
    name: 'Indiranagar Ward 5',
    name_kn: 'ಇಂದಿರಾನಗರ ವಾರ್ಡ್ 5',
    jurisdiction_type: 'ward',
    parent_jurisdiction_name: 'BBMP East',
    ward_number: 5,
    min_lat: null,
    max_lat: null,
    min_lng: null,
    max_lng: null,
    boundary_geojson: null,
    is_verified: false,
    is_active: true,
  };
  const unverifiedOnlyExecutor = {
    query: async (sql, params) => {
      if (sql.includes('WHERE id = $1 AND is_active = TRUE')) {
        return {
          rows: Number(params[0]) === 5 ? [activeUnverifiedRow] : [],
        };
      }
      return { rows: [activeUnverifiedRow] };
    },
  };

  const unverifiedAutoAttempt = await detectJurisdictionForCoordinates(
    {
      latitude: 12.9716,
      longitude: 77.5946,
      manualJurisdictionId: null,
    },
    unverifiedOnlyExecutor
  );
  // Must NEVER fabricate or auto-treat an unverified boundary as verified
  assert.equal(unverifiedAutoAttempt.detected, false);
  assert.equal(unverifiedAutoAttempt.jurisdiction_id, null);
  assert.equal(unverifiedAutoAttempt.jurisdiction_status, 'unverified');
  assert.equal(unverifiedAutoAttempt.available_jurisdictions.length, 1);
  assert.equal(unverifiedAutoAttempt.allow_submission_without_jurisdiction, true);

  // Citizen manually selects active unverified jurisdiction #5
  const manualUnverifiedSelection = await detectJurisdictionForCoordinates(
    {
      latitude: 12.9716,
      longitude: 77.5946,
      manualJurisdictionId: 5,
    },
    unverifiedOnlyExecutor
  );
  assert.equal(manualUnverifiedSelection.detected, true);
  assert.equal(manualUnverifiedSelection.jurisdiction_id, 5);
  assert.equal(manualUnverifiedSelection.jurisdiction_status, 'manual_review_required');
  assert.ok(
    CHK_ISSUES_JURISDICTION_STATUS_ALLOWED.has(manualUnverifiedSelection.jurisdiction_status)
  );

  // Case 3: Verified boundary exists -> automatic coordinate detection & manual citizen selection
  const verifiedWardRow = {
    id: 12,
    code: 'BBMP-WARD-12',
    name: 'MG Road Ward 12',
    name_kn: 'ಎಂ.ಜಿ. ರಸ್ತೆ ವಾರ್ಡ್ 12',
    jurisdiction_type: 'ward',
    parent_jurisdiction_name: 'BBMP Central',
    ward_number: 12,
    min_lat: 12.95,
    max_lat: 12.99,
    min_lng: 77.58,
    max_lng: 77.62,
    boundary_geojson: {
      type: 'Polygon',
      coordinates: [
        [
          [77.58, 12.95],
          [77.62, 12.95],
          [77.62, 12.99],
          [77.58, 12.99],
          [77.58, 12.95],
        ],
      ],
    },
    is_verified: true,
    is_active: true,
  };
  const verifiedExecutor = {
    query: async (sql, params) => {
      if (sql.includes('WHERE id = $1 AND is_active = TRUE')) {
        return {
          rows: Number(params[0]) === 12 ? [verifiedWardRow] : [],
        };
      }
      return { rows: [verifiedWardRow] };
    },
  };

  // 3a: Auto-detected inside verified GeoJSON polygon
  const autoDetected = await detectJurisdictionForCoordinates(
    {
      latitude: 12.9716,
      longitude: 77.5946,
      manualJurisdictionId: null,
    },
    verifiedExecutor
  );
  assert.equal(autoDetected.detected, true);
  assert.equal(autoDetected.jurisdiction_id, 12);
  assert.equal(autoDetected.jurisdiction_status, 'auto_detected');
  assert.equal(autoDetected.jurisdiction_detection_method, 'gps_polygon');
  assert.ok(CHK_ISSUES_JURISDICTION_STATUS_ALLOWED.has(autoDetected.jurisdiction_status));

  // 3b: Citizen manually selects verified jurisdiction #12
  const manualVerifiedSelection = await detectJurisdictionForCoordinates(
    {
      latitude: 12.9716,
      longitude: 77.5946,
      manualJurisdictionId: 12,
    },
    verifiedExecutor
  );
  assert.equal(manualVerifiedSelection.detected, true);
  assert.equal(manualVerifiedSelection.jurisdiction_id, 12);
  assert.equal(manualVerifiedSelection.jurisdiction_status, 'citizen_selected');
  assert.equal(manualVerifiedSelection.jurisdiction_manually_corrected, true);
  assert.ok(
    CHK_ISSUES_JURISDICTION_STATUS_ALLOWED.has(manualVerifiedSelection.jurisdiction_status)
  );

  // 3c: Coordinates outside verified boundary -> requires manual selection or submission without jurisdiction
  const outsideDetected = await detectJurisdictionForCoordinates(
    {
      latitude: 13.15,
      longitude: 77.75,
      manualJurisdictionId: null,
    },
    verifiedExecutor
  );
  assert.equal(outsideDetected.detected, false);
  assert.equal(outsideDetected.jurisdiction_id, null);
  assert.equal(outsideDetected.jurisdiction_status, 'manual_review_required');
  assert.equal(outsideDetected.allow_submission_without_jurisdiction, true);
  assert.ok(CHK_ISSUES_JURISDICTION_STATUS_ALLOWED.has(outsideDetected.jurisdiction_status));

  // Case 4: updateIssueJurisdiction uses 'citizen_selected' for citizen and 'super_admin_verified' for Super Admin
  let capturedStatuses = [];
  const updateExecutor = {
    query: async (sql, params) => {
      if (sql.includes('SELECT id, user_id, status, jurisdiction_id FROM issues')) {
        return {
          rows: [{ id: 101, user_id: 7, status: 'Pending', jurisdiction_id: null }],
        };
      }
      if (sql.includes('SELECT * FROM jurisdictions')) {
        return { rows: [verifiedWardRow] };
      }
      if (sql.includes('UPDATE issues')) {
        capturedStatuses.push(params[1]);
        return {
          rows: [{ id: 101, jurisdiction_id: params[0], jurisdiction_status: params[1] }],
        };
      }
      return { rows: [] };
    },
  };

  await updateIssueJurisdiction(
    101,
    { id: 7, role: 'citizen' },
    { jurisdiction_id: 12 },
    updateExecutor
  );
  assert.equal(capturedStatuses[0], 'citizen_selected');
  assert.ok(CHK_ISSUES_JURISDICTION_STATUS_ALLOWED.has(capturedStatuses[0]));
});

test('Regression (Image Upload & ENOENT Prevention): Stores, verifies, resolves, and returns 404 IMAGE_FILE_NOT_FOUND for missing files', async () => {
  ensureUploadsDirectory();
  assert.ok(fs.existsSync(env.uploadsDir), 'Uploads directory must exist');

  // Create a valid 1x1 PNG file in uploads directory
  const validPngBytes = Buffer.from(
    '89504e470d0a1a0a0000000d49484452000000010000000108060000001f15c4890000000a49444154789c63000100000500010d0a2db40000000049454e44ae426082',
    'hex'
  );
  const testFileName = `test-upload-${Date.now()}.png`;
  const testFilePath = path.join(env.uploadsDir, testFileName);
  fs.writeFileSync(testFilePath, validPngBytes);

  try {
    const signatureMime = await verifyImageSignature(testFilePath);
    assert.equal(signatureMime, 'image/png');

    const relPath = toRelativeImagePath(testFileName);
    assert.equal(relPath, `uploads/${testFileName}`);

    const resolved = resolveSafeUploadPath(relPath, { mustExist: true });
    assert.equal(resolved.exists, true);
    assert.equal(resolved.fileName, testFileName);
    assert.equal(resolved.contentType, 'image/png');
  } finally {
    await deleteUploadSafely(testFilePath);
  }

  // Verify deleted/missing file throws clean 404 IMAGE_FILE_NOT_FOUND when mustExist is true
  assert.throws(
    () => resolveSafeUploadPath(`uploads/${testFileName}`, { mustExist: true }),
    (err) => err.statusCode === 404 && err.code === 'IMAGE_FILE_NOT_FOUND'
  );
});

