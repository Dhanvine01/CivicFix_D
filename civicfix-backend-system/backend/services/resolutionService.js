const { query, withTransaction } = require('../config/db');
const { AppError } = require('../utils/response');
const { isSuperAdmin, isDepartmentAdmin, canAccessIssueRecord } = require('../utils/roles');
const { ISSUE_STATUSES, buildStatusNotification } = require('../utils/statusWorkflow');
const {
  toRelativeImagePath,
  resolveSafeUploadPath,
  deleteUploadSafely,
} = require('./fileService');
const { ensureRedactedImage } = require('./privacyBlurService');
const { createNotification } = require('./notificationService');
const { recalculateIssuePriority } = require('./priorityService');
const { recordAuditLog } = require('./auditService');
const { notifySubscribersForIssueEvent } = require('./subscriptionService');
const { awardContributionPoints } = require('./fraudAndContributionService');

/**
 * Allows an authorized administrator to upload after-resolution photographic evidence.
 * Department administrators may ONLY upload evidence for complaints assigned to their department.
 */
const uploadResolutionEvidence = async ({
  issueId,
  adminUser,
  uploadedFile,
  notes = null,
  markResolved = false,
  clientUploadId = null,
  ipAddress = null,
}) => {
  const adminUserId = typeof adminUser === 'object' ? adminUser.id : Number(adminUser);

  if (!uploadedFile || !uploadedFile.filename) {
    throw new AppError(
      'A valid resolution evidence image under field "image" is required.',
      400,
      'EVIDENCE_IMAGE_REQUIRED'
    );
  }

  const normalizedClientUploadId =
    clientUploadId && String(clientUploadId).trim()
      ? String(clientUploadId).trim().slice(0, 120)
      : null;

  const relativePath = toRelativeImagePath(uploadedFile.filename);

  try {
    return await withTransaction(async (client) => {
      const issueRes = await client.query('SELECT * FROM issues WHERE id = $1 LIMIT 1', [issueId]);
      if (issueRes.rows.length === 0) {
        throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
      }

      const issue = issueRes.rows[0];

      if (typeof adminUser === 'object' && isDepartmentAdmin(adminUser)) {
        if (Number(issue.department_id) !== Number(adminUser.department_id)) {
          throw new AppError(
            'Department administrators may only upload resolution evidence for their own assigned department.',
            403,
            'FORBIDDEN_DEPARTMENT_ACCESS'
          );
        }
      }

      if (normalizedClientUploadId) {
        const existingEvRes = await client.query(
          `SELECT * FROM issue_resolution_evidence
           WHERE issue_id = $1 AND client_upload_id = $2
           LIMIT 1`,
          [issueId, normalizedClientUploadId]
        );
        if (existingEvRes.rows.length > 0) {
          await deleteUploadSafely(uploadedFile.path);
          const ev = existingEvRes.rows[0];
          return {
            ...ev,
            created_at: ev.uploaded_at,
            issue_status: issue.status,
            idempotent_replay: true,
            image_url: `/api/issues/${issueId}/resolution-evidence/${ev.id}/image`,
          };
        }
      }

      const { rows: evRows } = await client.query(
        `INSERT INTO issue_resolution_evidence (
           issue_id, uploaded_by, image_path, notes, verification_status, client_upload_id
         )
         VALUES ($1, $2, $3, $4, 'pending_confirmation', $5)
         RETURNING *`,
        [issueId, adminUserId, relativePath, notes ? notes.trim() : null, normalizedClientUploadId]
      );

      let updatedStatus = issue.status;
      if (
        markResolved &&
        ![ISSUE_STATUSES.RESOLVED, ISSUE_STATUSES.CLOSED, ISSUE_STATUSES.REJECTED].includes(
          issue.status
        )
      ) {
        if (
          typeof adminUser === 'object' &&
          isDepartmentAdmin(adminUser) &&
          issue.status !== ISSUE_STATUSES.IN_PROGRESS &&
          issue.status !== ISSUE_STATUSES.ASSIGNED
        ) {
          throw new AppError(
            `Department administrator can only resolve a complaint from "Assigned" or "In Progress" status (current status: "${issue.status}").`,
            400,
            'INVALID_STATUS_TRANSITION'
          );
        }

        updatedStatus = ISSUE_STATUSES.RESOLVED;
        const now = new Date();
        const dueAt = issue.resolution_due_at ? new Date(issue.resolution_due_at) : null;
        const nextSlaStatus =
          (dueAt && now > dueAt) || issue.sla_status === 'breached'
            ? 'resolved_late'
            : 'met';

        await client.query(
          `UPDATE issues
           SET status = $1,
               admin_remarks = COALESCE($2, admin_remarks),
               resolved_at = COALESCE(resolved_at, NOW()),
               first_response_at = COALESCE(first_response_at, NOW()),
               sla_status = $3,
               updated_at = NOW()
           WHERE id = $4`,
          [ISSUE_STATUSES.RESOLVED, notes ? notes.trim() : null, nextSlaStatus, issueId]
        );

        await client.query(
          `INSERT INTO issue_status_history (
             issue_id, previous_status, new_status, updated_by, remarks
           )
           VALUES ($1, $2, $3, $4, $5)`,
          [
            issueId,
            issue.status,
            ISSUE_STATUSES.RESOLVED,
            adminUserId,
            notes ? notes.trim() : 'After-resolution photographic evidence uploaded.',
          ]
        );

        const notif = buildStatusNotification(
          issue,
          ISSUE_STATUSES.RESOLVED,
          notes ? notes.trim() : null,
          issue.assigned_department
        );

        await createNotification(
          {
            userId: issue.user_id,
            issueId: issue.id,
            title: notif.title,
            message: notif.message,
            type: 'status_update',
          },
          client
        );

        await notifySubscribersForIssueEvent(
          issue,
          {
            eventType: 'resolution',
            title: `Complaint Resolved: ${issue.complaint_reference}`,
            message: `Complaint "${issue.title}" has been marked Resolved with photographic evidence.`,
            excludeUserIds: [issue.user_id, adminUserId],
          },
          client
        );
      } else {
        await createNotification(
          {
            userId: issue.user_id,
            issueId: issue.id,
            title: `Resolution Evidence Added: ${issue.complaint_reference}`,
            message: `Photographic resolution evidence has been uploaded for your complaint "${issue.title}". Please review and confirm or dispute the resolution.`,
            type: 'status_update',
          },
          client
        );
      }

      if (typeof adminUser === 'object') {
        await recordAuditLog(
          {
            actorUserId: adminUser.id,
            actorRole: adminUser.role,
            action: markResolved
              ? 'ISSUE_RESOLVED_WITH_EVIDENCE'
              : 'RESOLUTION_EVIDENCE_UPLOADED',
            targetType: 'issue',
            targetId: issueId,
            departmentId: issue.department_id,
            summary: `Uploaded resolution evidence #${evRows[0].id} for complaint ${issue.complaint_reference}${markResolved ? ' and marked Resolved' : ''}.`,
            metadata: {
              evidence_id: evRows[0].id,
              previous_status: issue.status,
              new_status: updatedStatus,
              notes: notes ? notes.trim() : null,
            },
            ipAddress,
          },
          client
        );
      }

      const ev = evRows[0];
      return {
        ...ev,
        created_at: ev.uploaded_at,
        issue_status: updatedStatus,
        idempotent_replay: false,
        image_url: `/api/issues/${issueId}/resolution-evidence/${ev.id}/image`,
      };
    });
  } catch (err) {
    await deleteUploadSafely(uploadedFile.path);
    throw err;
  }
};

const getIssueResolutionEvidence = async ({ issueId, requester }) => {
  const issueRes = await query(
    'SELECT id, user_id, department_id, is_public, image_path FROM issues WHERE id = $1 LIMIT 1',
    [issueId]
  );

  if (issueRes.rows.length === 0) {
    throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
  }

  const issue = issueRes.rows[0];
  if (!canAccessIssueRecord(requester, issue)) {
    throw new AppError('Access to resolution evidence for this complaint is forbidden.', 403, 'FORBIDDEN');
  }

  const { rows } = await query(
    `SELECT
       e.*,
       u.name AS uploaded_by_name,
       u.role AS uploaded_by_role
     FROM issue_resolution_evidence e
     LEFT JOIN users u ON u.id = e.uploaded_by
     WHERE e.issue_id = $1
     ORDER BY e.uploaded_at DESC`,
    [issueId]
  );

  return {
    issue_id: issueId,
    before_image_url: issue.image_path ? `/api/issues/${issueId}/image` : null,
    evidence: rows.map((ev) => ({
      ...ev,
      created_at: ev.uploaded_at,
      image_url: `/api/issues/${issueId}/resolution-evidence/${ev.id}/image`,
    })),
  };
};

const getResolutionEvidenceImageFile = async ({ issueId, evidenceId, requester, variant = null }) => {
  const issueRes = await query(
    'SELECT id, user_id, department_id, is_public FROM issues WHERE id = $1 LIMIT 1',
    [issueId]
  );

  if (issueRes.rows.length === 0) {
    throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
  }

  const issue = issueRes.rows[0];
  if (!canAccessIssueRecord(requester, issue)) {
    throw new AppError('Access to resolution evidence is forbidden.', 403, 'FORBIDDEN');
  }

  const evRes = await query(
    'SELECT id, image_path FROM issue_resolution_evidence WHERE id = $1 AND issue_id = $2 LIMIT 1',
    [evidenceId, issueId]
  );

  if (evRes.rows.length === 0) {
    throw new AppError('Resolution evidence not found.', 404, 'EVIDENCE_NOT_FOUND');
  }

  const isAuthorizedAdmin =
    requester &&
    (isSuperAdmin(requester) ||
      (isDepartmentAdmin(requester) && Number(requester.department_id) === Number(issue.department_id)));

  if (variant === 'original') {
    if (!isAuthorizedAdmin) {
      throw new AppError(
        'Access to original unblurred resolution evidence is restricted to authorized administrators.',
        403,
        'ORIGINAL_IMAGE_FORBIDDEN'
      );
    }
    return resolveSafeUploadPath(evRes.rows[0].image_path, { mustExist: true });
  }

  return ensureRedactedImage(evRes.rows[0].image_path);
};

/**
 * Citizen confirms that a Resolved complaint is genuinely fixed -> transitions to Closed
 * and awards `RESOLUTION_CONFIRMED` contribution points.
 */
const confirmResolution = async ({ issueId, userId, notes = null }) =>
  withTransaction(async (client) => {
    const issueRes = await client.query('SELECT * FROM issues WHERE id = $1 LIMIT 1', [issueId]);
    if (issueRes.rows.length === 0) {
      throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
    }

    const issue = issueRes.rows[0];
    if (Number(issue.user_id) !== Number(userId)) {
      throw new AppError(
        'Only the citizen who reported this complaint can confirm its resolution.',
        403,
        'FORBIDDEN'
      );
    }

    if (issue.status !== ISSUE_STATUSES.RESOLVED) {
      throw new AppError(
        `Only complaints in "Resolved" status can be confirmed (current status: "${issue.status}").`,
        400,
        'INVALID_CONFIRMATION_STATE'
      );
    }

    await client.query(
      `UPDATE issue_resolution_evidence
       SET verification_status = 'confirmed',
           citizen_verified_by = $1,
           citizen_verification_notes = $2,
           citizen_verified_at = NOW()
       WHERE issue_id = $3`,
      [userId, notes ? notes.trim() : 'Confirmed resolved by citizen.', issueId]
    );

    const { rows } = await client.query(
      `UPDATE issues
       SET status = $1,
           closed_at = NOW(),
           updated_at = NOW()
       WHERE id = $2
       RETURNING id, complaint_reference, status, resolved_at, closed_at, updated_at`,
      [ISSUE_STATUSES.CLOSED, issueId]
    );

    await client.query(
      `INSERT INTO issue_status_history (
         issue_id, previous_status, new_status, updated_by, remarks
       )
       VALUES ($1, $2, $3, $4, $5)`,
      [
        issueId,
        ISSUE_STATUSES.RESOLVED,
        ISSUE_STATUSES.CLOSED,
        userId,
        notes ? notes.trim() : 'Citizen confirmed the issue resolution and closed the complaint.',
      ]
    );

    await awardContributionPoints(
      {
        userId,
        actionCode: 'RESOLUTION_CONFIRMED',
        issueId,
        referenceKey: `resolution_confirmed:${issueId}`,
        reason: `Citizen confirmed resolution of complaint ${issue.complaint_reference}`,
        awardedBy: userId,
      },
      client
    );

    return rows[0];
  });

/**
 * Citizen disputes a Resolved complaint -> transitions to Escalated for Super Admin review,
 * increments reopen_count, logs escalation, and notifies admins.
 */
const disputeResolution = async ({ issueId, userId, reason }) =>
  withTransaction(async (client) => {
    const issueRes = await client.query('SELECT * FROM issues WHERE id = $1 LIMIT 1', [issueId]);
    if (issueRes.rows.length === 0) {
      throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
    }

    const issue = issueRes.rows[0];
    if (Number(issue.user_id) !== Number(userId)) {
      throw new AppError(
        'Only the citizen who reported this complaint can dispute its resolution.',
        403,
        'FORBIDDEN'
      );
    }

    if (issue.status !== ISSUE_STATUSES.RESOLVED) {
      throw new AppError(
        `Only complaints in "Resolved" status can be disputed (current status: "${issue.status}").`,
        400,
        'INVALID_DISPUTE_STATE'
      );
    }

    await client.query(
      `UPDATE issue_resolution_evidence
       SET verification_status = 'disputed',
           citizen_verified_by = $1,
           citizen_verification_notes = $2,
           citizen_verified_at = NOW()
       WHERE issue_id = $3`,
      [userId, reason.trim(), issueId]
    );

    const { rows } = await client.query(
      `UPDATE issues
       SET status = $1,
           reopen_count = reopen_count + 1,
           last_reopened_at = NOW(),
           last_reopened_reason = $3,
           resolved_at = NULL,
           closed_at = NULL,
           updated_at = NOW()
       WHERE id = $2
       RETURNING id, complaint_reference, status, reopen_count, last_reopened_at, last_reopened_reason, updated_at`,
      [ISSUE_STATUSES.ESCALATED, issueId, reason.trim()]
    );

    await client.query(
      `INSERT INTO issue_status_history (
         issue_id, previous_status, new_status, updated_by, remarks
       )
       VALUES ($1, $2, $3, $4, $5)`,
      [
        issueId,
        ISSUE_STATUSES.RESOLVED,
        ISSUE_STATUSES.ESCALATED,
        userId,
        `Citizen disputed resolution and escalated complaint to Super Administrator: ${reason.trim()}`,
      ]
    );

    const maxLevelRes = await client.query(
      'SELECT COALESCE(MAX(escalation_level), 0)::INTEGER AS max_lvl FROM escalation_logs WHERE issue_id = $1',
      [issueId]
    );
    const nextLevel = maxLevelRes.rows[0].max_lvl + 1;

    await client.query(
      `INSERT INTO escalation_logs (issue_id, escalation_reason, escalation_level)
       VALUES ($1, $2, $3)`,
      [
        issueId,
        `Citizen disputed resolution of ${issue.complaint_reference}: ${reason.trim()}`,
        nextLevel,
      ]
    );

    const priorityResult = await recalculateIssuePriority(issueId, client);

    const superAdminsRes = await client.query(
      `SELECT id FROM users WHERE role = 'super_admin' AND is_active = TRUE`
    );

    const recipients = new Set(superAdminsRes.rows.map((a) => a.id));
    if (issue.assigned_admin_id) {
      recipients.add(issue.assigned_admin_id);
    }

    for (const adminId of recipients) {
      await createNotification(
        {
          userId: adminId,
          issueId: issue.id,
          title: `Resolution Disputed & Escalated: ${issue.complaint_reference}`,
          message: `Citizen disputed the resolution for "${issue.title}" and escalated to Level ${nextLevel}: ${reason.trim()}`,
          type: 'escalation_alert',
        },
        client
      );
    }

    return {
      ...rows[0],
      priority_score: priorityResult.priority_score,
      priority_level: priorityResult.priority_level,
    };
  });

module.exports = {
  uploadResolutionEvidence,
  getIssueResolutionEvidence,
  getResolutionEvidenceImageFile,
  confirmResolution,
  disputeResolution,
};
