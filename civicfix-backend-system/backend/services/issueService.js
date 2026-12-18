const crypto = require('crypto');
const { query, withTransaction } = require('../config/db');
const { AppError } = require('../utils/response');
const { isSuperAdmin, isDepartmentAdmin, canAccessIssueRecord } = require('../utils/roles');
const { ISSUE_STATUSES } = require('../utils/statusWorkflow');
const {
  toRelativeImagePath,
  resolveSafeUploadPath,
  deleteUploadSafely,
  buildIssueImageMeta,
} = require('./fileService');
const { ensureRedactedImage } = require('./privacyBlurService');
const { validateEvidenceForIssueSubmission } = require('./aiService');
const {
  getCategoryBaseline,
  computePriorityScore,
  recalculateIssuePriority,
} = require('./priorityService');
const { createNotification } = require('./notificationService');
const { suggestDepartmentForCategory } = require('./departmentMappingService');
const {
  findPotentialDuplicates,
  recordDuplicateCandidatesForIssue,
} = require('./duplicateService');
const { analyzeImageFile } = require('./imageForensicsService');
const {
  evaluateComplaintFraudRisk,
  getCitizenVerificationSummary,
} = require('./fraudDetectionService');
const {
  detectLanguageCode,
  translateTextWithGeminiOrLexicon,
  expandMultilingualSearchTerms,
  getVoiceComplaintDraftById,
} = require('./multilingualService');
const { getReopenWindowDays, getMaxReopenCount } = require('./settingsService');
const { detectJurisdictionForCoordinates } = require('./jurisdictionService');
const { attachOrUpdateIssueSla } = require('./slaService');
const { notifySubscribersForIssueEvent } = require('./subscriptionService');
const { evaluateAndFlagIssueSubmission } = require('./fraudAndContributionService');

const generateComplaintReference = () => {
  const datePart = new Date().toISOString().slice(0, 10).replace(/-/g, '');
  const randPart = crypto.randomBytes(3).toString('hex').toUpperCase();
  return `CFX-${datePart}-${randPart}`;
};

const generateShareToken = () => crypto.randomBytes(12).toString('hex');

const formatIssueRow = (row) => {
  if (!row) return null;
  return {
    ...row,
    latitude: row.latitude !== null ? Number(row.latitude) : null,
    longitude: row.longitude !== null ? Number(row.longitude) : null,
    priority_score: row.priority_score !== null ? Number(row.priority_score) : 0,
    supporter_count: Number(row.supporter_count || 0),
    supporters_count: Number(row.supporter_count || 0),
    comment_count: Number(row.comment_count || 0),
    comments_count: Number(row.comment_count || 0),
    reopen_count: Number(row.reopen_count || 0),
    user_has_supported: Boolean(row.user_has_supported),
    ...buildIssueImageMeta(row),
    original_language: row.original_language || 'en',
    input_mode: row.input_mode || 'text',
    jurisdiction_status: row.jurisdiction_status || 'unverified',
    sla_status: row.sla_status || 'on_track',
    sla_response_due_at: row.first_response_due_at || null,
    sla_resolution_due_at: row.resolution_due_at || null,
    is_escalated: Boolean(
      row.is_escalated ||
        row.status === 'Escalated' ||
        row.sla_status === 'breached' ||
        Number(row.escalation_count || 0) > 0
    ),
    reporter_trust_status: row.reporter_trust_status || 'unverified',
    reporter_is_manually_trusted: row.reporter_trust_status === 'trusted',
    privacy_status: row.privacy_status || (row.image_path ? 'pending' : 'completed_clean'),
    privacy_redacted: row.privacy_status === 'completed_redacted',
    protected_image_available: Boolean(
      row.protected_image_path || (row.privacy_status && row.privacy_status.startsWith('completed'))
    ),
    privacy_faces_detected: Number(row.privacy_faces_detected || 0),
    privacy_plates_detected: Number(row.privacy_plates_detected || 0),
    distance_km:
      row.distance_km !== undefined && row.distance_km !== null
        ? Number(Number(row.distance_km).toFixed(2))
        : undefined,
  };
};

const BASE_ISSUE_SELECT = `
  i.*,
  u.name AS reporter_name,
  u.email AS reporter_email,
  u.phone AS reporter_phone,
  u.manual_trust_status AS reporter_trust_status,
  c.category_name,
  d.name AS department_name,
  d.code AS department_code,
  j.name AS jurisdiction_name,
  j.name_kn AS jurisdiction_name_kn,
  j.code AS jurisdiction_code,
  j.jurisdiction_type,
  j.ward_number,
  au.name AS assigned_admin_name,
  au.email AS assigned_admin_email
`;

const buildIssueFilterWhere = ({
  requester = null,
  filters = {},
  forceUserId = null,
}) => {
  const conditions = [];
  const params = [];

  if (forceUserId) {
    params.push(Number(forceUserId));
    conditions.push(`i.user_id = $${params.length}`);
  } else if (requester && isSuperAdmin(requester)) {
    if (filters.user_id) {
      params.push(Number(filters.user_id));
      conditions.push(`i.user_id = $${params.length}`);
    }
  } else if (requester && isDepartmentAdmin(requester)) {
    params.push(Number(requester.department_id));
    conditions.push(`i.department_id = $${params.length}`);
  } else if (requester && requester.id) {
    params.push(Number(requester.id));
    conditions.push(`i.user_id = $${params.length}`);
  } else {
    conditions.push('i.is_public = TRUE');
  }

  if (filters.status) {
    params.push(filters.status);
    conditions.push(`i.status = $${params.length}`);
  }
  if (filters.priority_level) {
    params.push(filters.priority_level);
    conditions.push(`i.priority_level = $${params.length}`);
  }
  if (filters.category_id) {
    params.push(Number(filters.category_id));
    conditions.push(`i.category_id = $${params.length}`);
  }
  if (filters.department_id) {
    params.push(Number(filters.department_id));
    conditions.push(`i.department_id = $${params.length}`);
  }
  if (filters.jurisdiction_id) {
    params.push(Number(filters.jurisdiction_id));
    conditions.push(`i.jurisdiction_id = $${params.length}`);
  }
  if (filters.locality) {
    params.push(`%${String(filters.locality).trim()}%`);
    conditions.push(`i.locality ILIKE $${params.length}`);
  }
  if (filters.date_from) {
    params.push(filters.date_from);
    conditions.push(`i.submitted_at >= $${params.length}::timestamptz`);
  }
  if (filters.date_to) {
    params.push(filters.date_to);
    conditions.push(`i.submitted_at <= $${params.length}::timestamptz`);
  }
  if (filters.search) {
    const terms = expandMultilingualSearchTerms(filters.search);
    if (terms.length > 0) {
      const termClauses = terms.map((term) => {
        params.push(`%${term}%`);
        const p = `$${params.length}`;
        return `(i.title ILIKE ${p} OR i.description ILIKE ${p} OR COALESCE(i.original_title, '') ILIKE ${p} OR COALESCE(i.original_description, '') ILIKE ${p} OR COALESCE(i.translated_title, '') ILIKE ${p} OR COALESCE(i.translated_description, '') ILIKE ${p} OR i.address ILIKE ${p} OR COALESCE(i.locality, '') ILIKE ${p} OR i.complaint_reference ILIKE ${p})`;
      });
      conditions.push(`(${termClauses.join(' OR ')})`);
    }
  }

  let distanceSelect = 'NULL::DOUBLE PRECISION AS distance_km';
  if (
    filters.latitude !== undefined &&
    filters.longitude !== undefined &&
    filters.latitude !== '' &&
    filters.longitude !== ''
  ) {
    const lat = Number(filters.latitude);
    const lng = Number(filters.longitude);
    params.push(lat);
    const latIdx = params.length;
    params.push(lng);
    const lngIdx = params.length;

    const haversineExpr = `(
      6371.0 * ACOS(
        LEAST(1.0, GREATEST(-1.0,
          COS(RADIANS($${latIdx})) * COS(RADIANS(i.latitude::DOUBLE PRECISION)) *
          COS(RADIANS(i.longitude::DOUBLE PRECISION) - RADIANS($${lngIdx})) +
          SIN(RADIANS($${latIdx})) * SIN(RADIANS(i.latitude::DOUBLE PRECISION))
        ))
      )
    )`;
    distanceSelect = `${haversineExpr} AS distance_km`;

    if (filters.radius_km !== undefined && Number(filters.radius_km) > 0) {
      params.push(Number(filters.radius_km));
      conditions.push(`${haversineExpr} <= $${params.length}`);
    }
  }

  const whereClause = conditions.length > 0 ? `WHERE ${conditions.join(' AND ')}` : '';
  return { whereClause, params, distanceSelect };
};

/**
 * Creates a new civic complaint in Pending, unassigned state while executing:
 * - Feature 11: Multilingual detection & original/translated text storage
 * - Feature 12: Voice draft linking
 * - Feature 13: Idempotent client_sync_id offline synchronization
 * - Feature 14: Verified database jurisdiction resolution (or manual selection)
 * - Feature 15: Initial SLA policy & due date attachment
 * - Feature 18: Locality subscriber notifications
 * - Feature 24: Fraud/spam heuristic flagging for Super Admin review
 */
const VALID_ISSUE_INPUT_MODES = new Set([
  'text',
  'voice',
  'offline_sync',
  'multilingual_text',
]);

const VALID_ISSUE_JURISDICTION_STATUSES = new Set([
  'unverified',
  'auto_detected',
  'citizen_selected',
  'manual_review_required',
  'super_admin_verified',
]);

const parseOptionalPositiveInt = (val) => {
  if (
    val === undefined ||
    val === null ||
    val === '' ||
    String(val).toLowerCase() === 'null' ||
    String(val).toLowerCase() === 'undefined'
  ) {
    return null;
  }
  const n = Number(val);
  return Number.isInteger(n) && n > 0 ? n : null;
};

const createIssue = async ({ user, payload, uploadedFile = null }) => {
  const userId = typeof user === 'object' ? user.id : Number(user);
  const categoryId = Number(payload.category_id);
  const latitude = Number(payload.latitude);
  const longitude = Number(payload.longitude);
  const locality = payload.locality ? String(payload.locality).trim() : null;
  const address =
    String(payload.address || '').trim() ||
    locality ||
    `${latitude.toFixed(5)}, ${longitude.toFixed(5)}`;
  const isPublic =
    payload.is_public === undefined
      ? true
      : payload.is_public === true || String(payload.is_public).toLowerCase() === 'true';
  const aiAnalysisId = parseOptionalPositiveInt(payload.ai_analysis_id);
  const voiceDraftId = parseOptionalPositiveInt(payload.voice_draft_id);
  const clientSyncId =
    payload.client_sync_id &&
    String(payload.client_sync_id).trim() &&
    String(payload.client_sync_id).toLowerCase() !== 'null'
      ? String(payload.client_sync_id).trim()
      : null;
  const rawClientCreatedAt = payload.client_created_at || payload.offline_captured_at || null;
  const parsedClientCreatedAt =
    rawClientCreatedAt && !Number.isNaN(new Date(rawClientCreatedAt).getTime())
      ? new Date(rawClientCreatedAt).toISOString()
      : null;
  const manualJurisdictionId = parseOptionalPositiveInt(payload.jurisdiction_id);

  let title = String(payload.title || '').trim();
  let description = String(payload.description || '').trim();
  let rawVoiceTranscript = payload.raw_voice_transcript || payload.voice_transcript || null;
  let inputMode = VALID_ISSUE_INPUT_MODES.has(payload.input_mode)
    ? payload.input_mode
    : clientSyncId
      ? 'offline_sync'
      : voiceDraftId
        ? 'voice'
        : 'text';

  let relativeImagePath = uploadedFile ? toRelativeImagePath(uploadedFile.filename) : null;

  try {
    // 0. Feature 13: Idempotent check for client_sync_id
    if (clientSyncId) {
      const existingSync = await query(
        `SELECT id FROM issues WHERE user_id = $1 AND client_sync_id = $2 LIMIT 1`,
        [userId, clientSyncId]
      );
      if (existingSync.rows.length > 0) {
        if (uploadedFile) {
          await deleteUploadSafely(uploadedFile.path);
        }
        const existingIssue = await getIssueById(existingSync.rows[0].id, {
          id: userId,
          role: 'citizen',
        });
        return {
          ...existingIssue,
          already_synced: true,
          idempotent_replay: true,
        };
      }
    }

    // 1. Validate category
    const catRes = await query(
      'SELECT id, category_name FROM categories WHERE id = $1 AND is_active = TRUE LIMIT 1',
      [categoryId]
    );
    if (catRes.rows.length === 0) {
      throw new AppError('Selected complaint category does not exist.', 400, 'INVALID_CATEGORY');
    }
    const category = catRes.rows[0];

    // 2. If linked to a voice draft, load & verify ownership
    if (voiceDraftId) {
      const draft = await getVoiceComplaintDraftById(userId, voiceDraftId);
      if (!title) title = draft.reviewed_title;
      if (!description) description = draft.reviewed_description;
      if (!rawVoiceTranscript) rawVoiceTranscript = draft.raw_transcript;
      inputMode = 'voice';
    }

    // 3. If linked to an AI analysis record without a new uploaded file, reuse the AI analysis image path if it exists on disk
    let aiRecord = null;
    if (aiAnalysisId) {
      const aiRes = await query(
        'SELECT * FROM issue_ai_analysis WHERE id = $1 AND user_id = $2 LIMIT 1',
        [aiAnalysisId, userId]
      );
      if (aiRes.rows.length > 0) {
        aiRecord = aiRes.rows[0];
        if (!relativeImagePath && aiRecord.image_path) {
          try {
            const resolvedAiImage = resolveSafeUploadPath(aiRecord.image_path);
            if (resolvedAiImage.exists) {
              relativeImagePath = aiRecord.image_path;
            }
          } catch (_ignore) {
            // If stored AI image path is invalid, leave relativeImagePath null
          }
        }
      }
    }

    // 3b. Mandatory server-side Non-Civic & Consistency Validation before persisting issue
    // Never trusts client-supplied AI flags; blocks confident non-civic photographs (HTTP 422).
    let evidenceValidation = null;
    if (uploadedFile?.path || relativeImagePath) {
      evidenceValidation = await validateEvidenceForIssueSubmission({
        uploadedFile,
        relativeImagePath,
        userId,
        title,
        description,
        selectedCategoryName: category.category_name,
        locality,
        existingAiRecord: aiRecord,
      });
    }

    // 4. Feature 11: Multilingual detection & separate original/translated storage
    const originalLanguage = detectLanguageCode(
      `${title} ${description}`,
      payload.original_language || payload.language_code
    );
    const translation = await translateTextWithGeminiOrLexicon({
      title,
      description,
      sourceLanguage: originalLanguage,
      targetLanguage: 'en',
    });

    // 5. Feature 14: Verified database jurisdiction detection or manual selection
    const jurisdictionResult = await detectJurisdictionForCoordinates({
      latitude,
      longitude,
      locality,
      manualJurisdictionId,
    });
    const safeJurisdictionStatus = VALID_ISSUE_JURISDICTION_STATUSES.has(
      jurisdictionResult.jurisdiction_status
    )
      ? jurisdictionResult.jurisdiction_status
      : 'unverified';

    // 6. Advisory department suggestion (never auto-assigned before Super Admin verification)
    const suggestedDepartment = await suggestDepartmentForCategory({
      categoryId: category.id,
      categoryName: category.category_name,
    });

    // 7. Server-derived baseline severity & initial priority calculation
    const baseline = getCategoryBaseline(category.category_name);
    const initialPriority = computePriorityScore({
      severityLevel: baseline.severity,
      supporterCount: 0,
      recurrenceCount: 0,
      reopenCount: 0,
      publicSafetyImpact: baseline.safetyImpact,
    });

    // 7b. Extract forensic hashes and EXIF GPS from uploaded/reused image if available
    let imageForensics = null;
    if (uploadedFile && uploadedFile.path) {
      imageForensics = await analyzeImageFile(uploadedFile.path).catch(() => null);
    } else if (relativeImagePath) {
      try {
        const resolved = resolveSafeUploadPath(relativeImagePath);
        if (resolved.exists) {
          imageForensics = await analyzeImageFile(resolved.resolvedPath).catch(() => null);
        }
      } catch (_ignore) {}
    }

    // 8. Check potential duplicates using multi-factor matching (never auto-merges)
    const duplicateReport = await findPotentialDuplicates({
      latitude,
      longitude,
      categoryId: category.id,
      title,
      description,
      locality,
      imagePhash: imageForensics?.phash || null,
      imageSha256: imageForensics?.sha256 || null,
      requesterId: userId,
    });

    const isDemoIssue = Boolean(payload.is_demo === true || String(payload.is_demo).toLowerCase() === 'true');
    const demoGroup = isDemoIssue && payload.demo_group ? String(payload.demo_group).trim().slice(0, 80) : null;
    const isAnonymous = Boolean(payload.is_anonymous === true || String(payload.is_anonymous).toLowerCase() === 'true');

    const txResult = await withTransaction(async (client) => {
      let insertedRow = null;
      for (let attempt = 0; attempt < 5; attempt += 1) {
        const ref = isDemoIssue && payload.complaint_reference ? String(payload.complaint_reference).trim() : generateComplaintReference();
        const shareToken = generateShareToken();
        try {
          const { rows } = await client.query(
            `INSERT INTO issues (
               complaint_reference,
               user_id,
               category_id,
               title,
               description,
               original_language,
               original_title,
               original_description,
               translated_language,
               translated_title,
               translated_description,
               translation_provider,
               input_mode,
               voice_draft_id,
               raw_voice_transcript,
               client_sync_id,
               client_created_at,
               synced_at,
               jurisdiction_id,
               jurisdiction_status,
               jurisdiction_detection_method,
               jurisdiction_manually_corrected,
               image_path,
               image_phash,
               image_sha256,
               exif_latitude,
               exif_longitude,
               exif_captured_at,
               exif_present,
               latitude,
               longitude,
               address,
               locality,
               status,
               severity_level,
               public_safety_impact,
               priority_score,
               priority_level,
               is_public,
               share_token,
               is_demo,
               demo_group,
               is_anonymous,
               department_id,
               assigned_department
             )
             VALUES (
               $1, $2, $3, $4, $5,
               $6, $7, $8,
               $9, $10, $11, $12,
               $13, $14, $15,
               $16, $17, $18,
               $19, $20, $21, $22,
               $23, $24, $25, $26, $27, $28, $29,
               $30, $31, $32, $33,
               $34, $35, $36, $37, $38,
               $39, $40, $41, $42, $43, NULL, NULL
             )
             RETURNING *`,
            [
              ref,
              userId,
              category.id,
              title,
              description,
              translation.original_language,
              translation.original_title,
              translation.original_description,
              translation.translated_language,
              translation.translated_title,
              translation.translated_description,
              translation.translation_provider,
              inputMode,
              voiceDraftId,
              rawVoiceTranscript,
              clientSyncId,
              parsedClientCreatedAt,
              clientSyncId ? new Date().toISOString() : null,
              jurisdictionResult.jurisdiction_id,
              safeJurisdictionStatus,
              jurisdictionResult.jurisdiction_detection_method,
              Boolean(jurisdictionResult.jurisdiction_manually_corrected),
              relativeImagePath,
              imageForensics?.phash || null,
              imageForensics?.sha256 || null,
              imageForensics?.exif?.latitude ?? null,
              imageForensics?.exif?.longitude ?? null,
              imageForensics?.exif?.capturedAt || null,
              Boolean(imageForensics?.exif?.present),
              latitude,
              longitude,
              address,
              locality,
              ISSUE_STATUSES.PENDING,
              baseline.severity,
              baseline.safetyImpact,
              initialPriority.priorityScore,
              initialPriority.priorityLevel,
              isPublic,
              shareToken,
              isDemoIssue,
              demoGroup,
              isAnonymous,
            ]
          );
          insertedRow = rows[0];
          break;
        } catch (insertErr) {
          if (insertErr.code === '23505' && attempt < 4 && !clientSyncId) {
            continue;
          }
          throw insertErr;
        }
      }

      await client.query(
        `INSERT INTO issue_status_history (
           issue_id, previous_status, new_status, updated_by, remarks
         )
         VALUES ($1, NULL, $2, $3, $4)`,
        [
          insertedRow.id,
          ISSUE_STATUSES.PENDING,
          userId,
          'Complaint submitted by citizen.',
        ]
      );

      if (aiRecord) {
        await client.query(
          `UPDATE issue_ai_analysis
           SET issue_id = $1,
               final_category_id = COALESCE(final_category_id, $2),
               citizen_action = CASE
                 WHEN citizen_action = 'pending' AND suggested_category_id = $2 THEN 'confirmed'
                 WHEN citizen_action = 'pending' AND suggested_category_id IS DISTINCT FROM $2 THEN 'corrected'
                 ELSE citizen_action
               END,
                updated_at = NOW()
           WHERE id = $3`,
          [insertedRow.id, category.id, aiRecord.id]
        );
      }

      if (voiceDraftId) {
        await client.query(
          `UPDATE voice_complaint_drafts
           SET issue_id = $1,
               status = 'submitted',
               updated_at = CURRENT_TIMESTAMP
           WHERE id = $2 AND user_id = $3`,
          [insertedRow.id, voiceDraftId, userId]
        );
      }

      if (clientSyncId) {
        await client.query(
          `UPDATE offline_issue_drafts
           SET sync_status = 'synced',
               synced_issue_id = $1,
               synced_at = CURRENT_TIMESTAMP,
               updated_at = CURRENT_TIMESTAMP
           WHERE user_id = $2 AND client_sync_id = $3`,
          [insertedRow.id, userId, clientSyncId]
        );
      }

      // Recalculate priority with nearby recurrence
      await recalculateIssuePriority(insertedRow.id, client);

      // Attach initial SLA policy and deadlines
      await attachOrUpdateIssueSla(
        insertedRow.id,
        {
          departmentId: null,
          categoryId: category.id,
          severityLevel: baseline.severity,
          referenceTimestamp: insertedRow.submitted_at,
        },
        client
      );

      // Persist detected duplicate candidate suggestions for citizen/admin review (never auto-merges)
      await recordDuplicateCandidatesForIssue(insertedRow.id, duplicateReport, client).catch(() => {});

      // Multi-factor Fraud Detection engine (never auto-rejects or exposes internal weights to citizen)
      let fraudAssessment = null;
      try {
        fraudAssessment = await evaluateComplaintFraudRisk(
          {
            issueId: insertedRow.id,
            actorUser: typeof user === 'object' ? user : null,
            precomputedAiResult: evidenceValidation?.precomputed_fraud_ai || null,
          },
          client
        );
      } catch (_fraudErr) {
        // Fallback legacy heuristic if migration 011 tables unavailable
        await evaluateAndFlagIssueSubmission(
          insertedRow,
          {
            duplicateReport: {
              hasPotentialDuplicates: duplicateReport.has_potential_duplicates,
              candidates: duplicateReport.suggestions,
            },
          },
          client
        );
      }

      if (!isDemoIssue) {
        await createNotification(
          {
            userId,
            issueId: insertedRow.id,
            title: `Complaint Submitted: ${insertedRow.complaint_reference}`,
            message: `Your complaint "${insertedRow.title}" (${insertedRow.complaint_reference}) has been registered and is awaiting Super Administrator verification.`,
            type: 'issue_submitted',
          },
          client
        );

        await notifySubscribersForIssueEvent(
          insertedRow,
          {
            eventType: 'new_issue',
            title: `New Complaint in ${insertedRow.locality || 'Your Subscribed Locality'}`,
            message: `New complaint ${insertedRow.complaint_reference} ("${insertedRow.title}") reported in ${insertedRow.locality || address}.`,
            excludeUserIds: [userId],
          },
          client
        );
      }

      return { id: insertedRow.id, fraudAssessment };
    });

    const createdIssueId = txResult.id;
    if (relativeImagePath) {
      try {
        await processAndPersistIssuePrivacy(createdIssueId, relativeImagePath);
      } catch (_privacyErr) {
        // Recorded cleanly as privacy_status='failed'; unprocessed original is never exposed publicly.
      }
    }
    const requesterObj = {
      id: userId,
      role: typeof user === 'object' ? user.role : 'citizen',
    };
    const fullIssue = await getIssueById(createdIssueId, requesterObj);
    const fraudVerification = await getCitizenVerificationSummary(createdIssueId, requesterObj).catch(() => ({
      issue_id: createdIssueId,
      verification_status: 'pending_verification',
      requires_additional_verification: false,
      guidance_message: 'Your complaint has been submitted for standard verification.',
    }));

    return {
      ...fullIssue,
      already_synced: false,
      suggested_department: suggestedDepartment,
      jurisdiction_detection: jurisdictionResult,
      potential_duplicates: duplicateReport.suggestions,
      duplicate_check: duplicateReport,
      fraud_verification: fraudVerification,
    };
  } catch (err) {
    if (uploadedFile && uploadedFile.path) {
      await deleteUploadSafely(uploadedFile.path);
    }
    throw err;
  }
};

const getMyIssues = async (userId, queryParams = {}) => {
  const page = Math.max(1, Number(queryParams.page) || 1);
  const limit = Math.min(100, Math.max(1, Number(queryParams.limit) || 20));
  const offset = (page - 1) * limit;

  const { whereClause, params, distanceSelect } = buildIssueFilterWhere({
    requester: { id: userId, role: 'citizen' },
    filters: queryParams,
    forceUserId: userId,
  });

  const sortOrder =
    String(queryParams.sort_order || 'desc').toUpperCase() === 'ASC' ? 'ASC' : 'DESC';

  const countRes = await query(
    `SELECT COUNT(*)::INTEGER AS total FROM issues i ${whereClause}`,
    params
  );
  const total = countRes.rows[0].total;

  const listParams = [...params, userId, limit, offset];
  const reqIdx = params.length + 1;
  const limitIdx = params.length + 2;
  const offsetIdx = params.length + 3;

  const { rows } = await query(
    `SELECT
       ${BASE_ISSUE_SELECT},
       ${distanceSelect},
       EXISTS (
         SELECT 1 FROM issue_supporters s
         WHERE s.issue_id = i.id AND s.user_id = $${reqIdx}
       ) AS user_has_supported
     FROM issues i
     INNER JOIN users u ON u.id = i.user_id
     INNER JOIN categories c ON c.id = i.category_id
     LEFT JOIN departments d ON d.id = i.department_id
     LEFT JOIN jurisdictions j ON j.id = i.jurisdiction_id
     LEFT JOIN users au ON au.id = i.assigned_admin_id
     ${whereClause}
     ORDER BY i.submitted_at ${sortOrder}
     LIMIT $${limitIdx} OFFSET $${offsetIdx}`,
    listParams
  );

  return {
    items: rows.map(formatIssueRow),
    pagination: { page, limit, total },
  };
};

/**
 * Single-call citizen dashboard summary (Feature 25 optimization):
 * replaces 10 parallel per-status HTTP requests with one aggregated SQL query + recent 5 + unread count.
 */
const getMyIssuesSummary = async (userId) => {
  const [countsRes, recentRes, unreadRes] = await Promise.all([
    query(
      `SELECT
         COUNT(*)::INTEGER AS total,
         COUNT(*) FILTER (WHERE status = 'Pending')::INTEGER AS pending,
         COUNT(*) FILTER (WHERE status = 'Verified')::INTEGER AS verified,
         COUNT(*) FILTER (WHERE status = 'Assigned')::INTEGER AS assigned,
         COUNT(*) FILTER (WHERE status = 'In Progress')::INTEGER AS in_progress,
         COUNT(*) FILTER (WHERE status = 'Resolved')::INTEGER AS resolved,
         COUNT(*) FILTER (WHERE status = 'Closed')::INTEGER AS closed,
         COUNT(*) FILTER (WHERE status = 'Rejected')::INTEGER AS rejected,
         COUNT(*) FILTER (WHERE status = 'Escalated')::INTEGER AS escalated
       FROM issues
       WHERE user_id = $1`,
      [userId]
    ),
    query(
      `SELECT
         ${BASE_ISSUE_SELECT},
         EXISTS (
           SELECT 1 FROM issue_supporters s
           WHERE s.issue_id = i.id AND s.user_id = $1
         ) AS user_has_supported
       FROM issues i
       INNER JOIN users u ON u.id = i.user_id
       INNER JOIN categories c ON c.id = i.category_id
       LEFT JOIN departments d ON d.id = i.department_id
       LEFT JOIN jurisdictions j ON j.id = i.jurisdiction_id
       LEFT JOIN users au ON au.id = i.assigned_admin_id
       WHERE i.user_id = $1
       ORDER BY i.submitted_at DESC
       LIMIT 5`,
      [userId]
    ),
    query(
      `SELECT COUNT(*)::INTEGER AS unread_count
       FROM notifications
       WHERE user_id = $1 AND is_read = FALSE`,
      [userId]
    ),
  ]);

  const counts = countsRes.rows[0] || {};
  return {
    total_count: counts.total || 0,
    pending_count: counts.pending || 0,
    verified_count: counts.verified || 0,
    assigned_count: counts.assigned || 0,
    in_progress_count: counts.in_progress || 0,
    resolved_count: counts.resolved || 0,
    closed_count: counts.closed || 0,
    rejected_count: counts.rejected || 0,
    escalated_count: counts.escalated || 0,
    unread_notifications: unreadRes.rows[0]?.unread_count || 0,
    recent_issues: recentRes.rows.map(formatIssueRow),
  };
};

const getAllIssues = async (requester, queryParams = {}) => {
  const page = Math.max(1, Number(queryParams.page) || 1);
  const limit = Math.min(100, Math.max(1, Number(queryParams.limit) || 20));
  const offset = (page - 1) * limit;

  const { whereClause, params, distanceSelect } = buildIssueFilterWhere({
    requester,
    filters: queryParams,
  });

  const sortOrder =
    String(queryParams.sort_order || 'desc').toUpperCase() === 'ASC' ? 'ASC' : 'DESC';

  const countRes = await query(
    `SELECT COUNT(*)::INTEGER AS total FROM issues i ${whereClause}`,
    params
  );
  const total = countRes.rows[0].total;

  const requesterId = requester ? requester.id : null;
  const listParams = [...params, requesterId, limit, offset];
  const reqIdx = params.length + 1;
  const limitIdx = params.length + 2;
  const offsetIdx = params.length + 3;

  const { rows } = await query(
    `SELECT
       ${BASE_ISSUE_SELECT},
       ${distanceSelect},
       CASE
         WHEN $${reqIdx}::INTEGER IS NOT NULL THEN EXISTS (
           SELECT 1 FROM issue_supporters s
           WHERE s.issue_id = i.id AND s.user_id = $${reqIdx}::INTEGER
         )
         ELSE FALSE
       END AS user_has_supported
     FROM issues i
     INNER JOIN users u ON u.id = i.user_id
     INNER JOIN categories c ON c.id = i.category_id
     LEFT JOIN departments d ON d.id = i.department_id
     LEFT JOIN jurisdictions j ON j.id = i.jurisdiction_id
     LEFT JOIN users au ON au.id = i.assigned_admin_id
     ${whereClause}
     ORDER BY i.priority_score DESC, i.submitted_at ${sortOrder}
     LIMIT $${limitIdx} OFFSET $${offsetIdx}`,
    listParams
  );

  return {
    items: rows.map(formatIssueRow),
    pagination: { page, limit, total },
  };
};

const getIssueById = async (issueId, requester = null) => {
  const requesterId =
    requester && typeof requester === 'object'
      ? requester.id
      : Number.isInteger(Number(requester))
        ? Number(requester)
        : null;

  const { rows } = await query(
    `SELECT
       ${BASE_ISSUE_SELECT},
       CASE
         WHEN $2::INTEGER IS NOT NULL THEN EXISTS (
           SELECT 1 FROM issue_supporters s
           WHERE s.issue_id = i.id AND s.user_id = $2::INTEGER
         )
         ELSE FALSE
       END AS user_has_supported
     FROM issues i
     INNER JOIN users u ON u.id = i.user_id
     INNER JOIN categories c ON c.id = i.category_id
     LEFT JOIN departments d ON d.id = i.department_id
     LEFT JOIN jurisdictions j ON j.id = i.jurisdiction_id
     LEFT JOIN users au ON au.id = i.assigned_admin_id
     WHERE i.id = $1
     LIMIT 1`,
    [issueId, requesterId]
  );

  if (rows.length === 0) {
    throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
  }

  const issue = rows[0];
  if (requester && typeof requester === 'object' && !canAccessIssueRecord(requester, issue)) {
    throw new AppError(
      'You do not have permission to view this complaint.',
      403,
      isDepartmentAdmin(requester) ? 'FORBIDDEN_DEPARTMENT_ACCESS' : 'FORBIDDEN'
    );
  }

  const [historyRes, escalationsRes, evidenceRes, suggestedDepartment] = await Promise.all([
    query(
      `SELECT
         h.id,
         h.issue_id,
         h.previous_status,
         h.new_status,
         h.updated_by,
         u.name AS updated_by_name,
         u.role AS updated_by_role,
         h.remarks,
         h.created_at
       FROM issue_status_history h
       LEFT JOIN users u ON u.id = h.updated_by
       WHERE h.issue_id = $1
       ORDER BY h.created_at ASC`,
      [issueId]
    ),
    query(
      `SELECT id, issue_id, escalation_reason, escalation_level, escalated_at
       FROM escalation_logs
       WHERE issue_id = $1
       ORDER BY escalated_at DESC`,
      [issueId]
    ),
    query(
      `SELECT
         e.*,
         u.name AS uploaded_by_name
       FROM issue_resolution_evidence e
       LEFT JOIN users u ON u.id = e.uploaded_by
       WHERE e.issue_id = $1
       ORDER BY e.uploaded_at DESC`,
      [issueId]
    ),
    suggestDepartmentForCategory({
      categoryId: issue.category_id,
      categoryName: issue.category_name,
    }),
  ]);

  const isOwner = requesterId && Number(requesterId) === Number(issue.user_id);
  const isAdminViewer =
    requester &&
    typeof requester === 'object' &&
    (isSuperAdmin(requester) || isDepartmentAdmin(requester));

  if (!isOwner && !isAdminViewer) {
    delete issue.reporter_email;
    delete issue.reporter_phone;
    if (issue.is_anonymous) {
      issue.reporter_name = 'Anonymous Citizen';
      issue.reporter_trust_status = 'unverified';
    }
  }

  const formatted = formatIssueRow(issue);
  formatted.is_anonymous = Boolean(issue.is_anonymous);
  return {
    ...formatted,
    suggested_department: suggestedDepartment,
    before_image_url: formatted.image_url,
    after_image_urls: evidenceRes.rows.map(
      (ev) => `/api/issues/${issueId}/resolution-evidence/${ev.id}/image`
    ),
    status_history: historyRes.rows,
    escalation_logs: escalationsRes.rows,
    resolution_evidence: evidenceRes.rows.map((ev) => ({
      ...ev,
      created_at: ev.uploaded_at,
      image_url: `/api/issues/${issueId}/resolution-evidence/${ev.id}/image`,
    })),
  };
};

const updateIssue = async ({ issueId, user, payload = {}, uploadedFile = null }) => {
  const newRelativePath = uploadedFile ? toRelativeImagePath(uploadedFile.filename) : null;

  try {
    await withTransaction(async (client) => {
      const existingRes = await client.query(
        'SELECT * FROM issues WHERE id = $1 LIMIT 1',
        [issueId]
      );

      if (existingRes.rows.length === 0) {
        throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
      }

      const existing = existingRes.rows[0];
      if (Number(existing.user_id) !== Number(user.id)) {
        throw new AppError(
          'You can only modify complaints that you submitted.',
          403,
          'FORBIDDEN'
        );
      }

      const wantsReopen =
        payload.reopen === true || String(payload.reopen).toLowerCase() === 'true';

      if (wantsReopen) {
        if (![ISSUE_STATUSES.RESOLVED, ISSUE_STATUSES.CLOSED].includes(existing.status)) {
          throw new AppError(
            'Only complaints in "Resolved" or "Closed" status can be reopened by the citizen.',
            400,
            'INVALID_REOPEN_STATE'
          );
        }

        const reopenWindowDays = await getReopenWindowDays(client);
        const maxReopenCount = await getMaxReopenCount(client);

        if (Number(existing.reopen_count || 0) >= maxReopenCount) {
          throw new AppError(
            `This complaint has reached the maximum allowed reopens (${maxReopenCount}).`,
            400,
            'REOPEN_LIMIT_REACHED'
          );
        }

        const referenceTimestamp = existing.resolved_at || existing.closed_at || existing.updated_at;
        if (referenceTimestamp) {
          const daysElapsed =
            (Date.now() - new Date(referenceTimestamp).getTime()) / (1000 * 3600 * 24);
          if (daysElapsed > reopenWindowDays) {
            throw new AppError(
              `The ${reopenWindowDays}-day resolution reopening window has expired for this complaint.`,
              400,
              'REOPEN_WINDOW_EXPIRED'
            );
          }
        }

        const remarks = payload.remarks
          ? String(payload.remarks).trim()
          : 'Citizen reopened the resolved complaint.';

        await client.query(
          `UPDATE issues
           SET status = $1,
               reopen_count = reopen_count + 1,
               last_reopened_at = NOW(),
               last_reopened_reason = $3,
               resolved_at = NULL,
               closed_at = NULL,
               updated_at = NOW()
           WHERE id = $2`,
          [ISSUE_STATUSES.ESCALATED, issueId, remarks]
        );

        await client.query(
          `INSERT INTO issue_status_history (
             issue_id, previous_status, new_status, updated_by, remarks
           )
           VALUES ($1, $2, $3, $4, $5)`,
          [issueId, existing.status, ISSUE_STATUSES.ESCALATED, user.id, remarks]
        );

        await recalculateIssuePriority(issueId, client);
        return;
      }

      if (existing.status !== ISSUE_STATUSES.PENDING) {
        throw new AppError(
          `Complaints can only be edited while in "Pending" status (current status: "${existing.status}").`,
          400,
          'ISSUE_NOT_EDITABLE'
        );
      }

      const nextCategoryId = payload.category_id
        ? Number(payload.category_id)
        : existing.category_id;
      const nextTitle = payload.title ? String(payload.title).trim() : existing.title;
      const nextDescription = payload.description
        ? String(payload.description).trim()
        : existing.description;
      const nextLat =
        payload.latitude !== undefined ? Number(payload.latitude) : Number(existing.latitude);
      const nextLng =
        payload.longitude !== undefined ? Number(payload.longitude) : Number(existing.longitude);
      const nextAddress = payload.address ? String(payload.address).trim() : existing.address;
      const nextLocality =
        payload.locality !== undefined
          ? payload.locality
            ? String(payload.locality).trim()
            : null
          : existing.locality;
      const nextIsPublic =
        payload.is_public !== undefined
          ? payload.is_public === true || String(payload.is_public).toLowerCase() === 'true'
          : existing.is_public;
      const nextImagePath = newRelativePath || existing.image_path;

      if (uploadedFile?.path) {
        await validateEvidenceForIssueSubmission({
          uploadedFile,
          relativeImagePath: newRelativePath,
          userId: user.id,
          title: nextTitle,
          description: nextDescription,
          locality: nextLocality,
        });
      }

      const originalLanguage = detectLanguageCode(
        `${nextTitle} ${nextDescription}`,
        payload.original_language || existing.original_language
      );
      const translation = await translateTextWithGeminiOrLexicon({
        title: nextTitle,
        description: nextDescription,
        sourceLanguage: originalLanguage,
        targetLanguage: 'en',
      });

      await client.query(
        `UPDATE issues
         SET category_id = $1,
             title = $2,
             description = $3,
             original_language = $4,
             original_title = $5,
             original_description = $6,
             translated_language = $7,
             translated_title = $8,
             translated_description = $9,
             translation_provider = $10,
             latitude = $11,
             longitude = $12,
             address = $13,
             locality = $14,
             is_public = $15,
             image_path = $16,
             updated_at = NOW()
         WHERE id = $17`,
        [
          nextCategoryId,
          nextTitle,
          nextDescription,
          translation.original_language,
          translation.original_title,
          translation.original_description,
          translation.translated_language,
          translation.translated_title,
          translation.translated_description,
          translation.translation_provider,
          nextLat,
          nextLng,
          nextAddress,
          nextLocality,
          nextIsPublic,
          nextImagePath,
          issueId,
        ]
      );

      await recalculateIssuePriority(issueId, client);

      if (newRelativePath && existing.image_path && existing.image_path !== newRelativePath) {
        await deleteUploadSafely(existing.image_path);
      }
    });
    if (newRelativePath) {
      await processAndPersistIssuePrivacy(issueId, newRelativePath, { forceRegenerate: true }).catch(() => {});
    }
    return getIssueById(issueId, user);
  } catch (err) {
    if (uploadedFile && uploadedFile.path) {
      await deleteUploadSafely(uploadedFile.path);
    }
    throw err;
  }
};

const deleteIssue = async ({ issueId, user }) => {
  const existingRes = await query('SELECT * FROM issues WHERE id = $1 LIMIT 1', [issueId]);
  if (existingRes.rows.length === 0) {
    throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
  }

  const existing = existingRes.rows[0];
  if (Number(existing.user_id) !== Number(user.id) && !isSuperAdmin(user)) {
    throw new AppError('You do not have permission to delete this complaint.', 403, 'FORBIDDEN');
  }

  if (existing.status !== ISSUE_STATUSES.PENDING && !isSuperAdmin(user)) {
    throw new AppError(
      'Citizens can only delete complaints that are still in "Pending" status.',
      400,
      'ISSUE_NOT_DELETABLE'
    );
  }

  await query('DELETE FROM issues WHERE id = $1', [issueId]);

  if (existing.image_path) {
    await deleteUploadSafely(existing.image_path);
  }

  return {
    deleted_issue_id: issueId,
    complaint_reference: existing.complaint_reference,
  };
};

const processAndPersistIssuePrivacy = async (issueId, imagePath, { forceRegenerate = false } = {}) => {
  if (!imagePath) return null;
  await query(
    `UPDATE issues SET privacy_status = 'processing', privacy_error = NULL WHERE id = $1`,
    [issueId]
  ).catch(() => {});

  try {
    const res = await ensureRedactedImage(imagePath, { forceRegenerate });
    const meta = res.meta || {};
    const nextStatus = meta.processing_status === 'completed_redacted' ? 'completed_redacted' : 'completed_clean';
    await query(
      `UPDATE issues
       SET privacy_status = $1,
           protected_image_path = $2,
           privacy_faces_detected = $3,
           privacy_plates_detected = $4,
           privacy_metadata = $5::jsonb,
           privacy_processed_at = NOW(),
           privacy_error = NULL
       WHERE id = $6`,
      [
        nextStatus,
        res.redactedRelativePath || null,
        Number(meta.faces_detected || 0),
        Number(meta.plates_detected || 0),
        JSON.stringify({
          detector_version: meta.detector_version || null,
          method: meta.method || null,
          regions: Array.isArray(meta.regions) ? meta.regions : [],
          exif_stripped: Boolean(meta.exif_stripped),
        }),
        issueId,
      ]
    ).catch(() => {});
    return res;
  } catch (err) {
    await query(
      `UPDATE issues
       SET privacy_status = 'failed',
           protected_image_path = NULL,
           privacy_error = $1,
           privacy_processed_at = NOW()
       WHERE id = $2`,
      [String(err?.message || 'Privacy processing failed').slice(0, 500), issueId]
    ).catch(() => {});
    throw err;
  }
};

const getIssueImageFile = async ({ issueId, requester, variant = null }) => {
  const { rows } = await query(
    'SELECT id, user_id, department_id, image_path, protected_image_path, privacy_status, is_public FROM issues WHERE id = $1 LIMIT 1',
    [issueId]
  );

  if (rows.length === 0) {
    throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
  }

  const issue = rows[0];
  if (!canAccessIssueRecord(requester, issue)) {
    throw new AppError('Access to this complaint image is forbidden.', 403, 'FORBIDDEN');
  }

  if (!issue.image_path) {
    throw new AppError('No image is attached to this complaint.', 404, 'IMAGE_NOT_FOUND');
  }

  const isAuthorizedAdmin =
    requester &&
    (isSuperAdmin(requester) ||
      (isDepartmentAdmin(requester) && Number(requester.department_id) === Number(issue.department_id)));

  // Strictly restrict untouched original evidence to authorized administrators only
  if (variant === 'original') {
    if (!isAuthorizedAdmin) {
      throw new AppError(
        'Access to original unblurred evidence is restricted to authorized administrators.',
        403,
        'ORIGINAL_IMAGE_FORBIDDEN'
      );
    }
    return resolveSafeUploadPath(issue.image_path, { mustExist: true });
  }

  // All public feeds, map previews, citizen-facing details (including owner), and default image
  // requests receive ONLY the verified privacy-protected derivative. Never fall back to original.
  return processAndPersistIssuePrivacy(issue.id, issue.image_path);
};

const getSharedIssueByToken = async (shareToken) => {
  const { rows } = await query(
    `SELECT
       i.*,
       c.category_name,
       d.name AS department_name,
       d.code AS department_code,
       j.name AS jurisdiction_name,
       j.code AS jurisdiction_code
     FROM issues i
     INNER JOIN categories c ON c.id = i.category_id
     LEFT JOIN departments d ON d.id = i.department_id
     LEFT JOIN jurisdictions j ON j.id = i.jurisdiction_id
     WHERE i.share_token = $1 AND i.is_public = TRUE
     LIMIT 1`,
    [String(shareToken || '').trim()]
  );

  if (rows.length === 0) {
    throw new AppError('Shared public complaint not found.', 404, 'SHARED_ISSUE_NOT_FOUND');
  }

  const row = rows[0];
  return {
    id: row.id,
    complaint_reference: row.complaint_reference,
    category_id: row.category_id,
    category_name: row.category_name,
    department_id: row.department_id,
    department_name: row.department_name || row.assigned_department || null,
    jurisdiction_id: row.jurisdiction_id,
    jurisdiction_name: row.jurisdiction_name,
    jurisdiction_code: row.jurisdiction_code,
    title: row.title,
    description: row.description,
    original_language: row.original_language || 'en',
    translated_title: row.translated_title,
    translated_description: row.translated_description,
    latitude: Number(row.latitude),
    longitude: Number(row.longitude),
    address: row.address,
    locality: row.locality,
    status: row.status,
    priority_level: row.priority_level,
    priority_score: Number(row.priority_score),
    supporter_count: row.supporter_count,
    comment_count: row.comment_count,
    submitted_at: row.submitted_at,
    resolved_at: row.resolved_at,
  };
};

module.exports = {
  createIssue,
  getMyIssues,
  getMyIssuesSummary,
  getAllIssues,
  getIssueById,
  updateIssue,
  deleteIssue,
  getIssueImageFile,
  getSharedIssueByToken,
  formatIssueRow,
};
