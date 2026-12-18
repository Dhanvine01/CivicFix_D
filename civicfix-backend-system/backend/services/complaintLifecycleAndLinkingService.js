const db = require('../config/db');
const { AppError } = require('../utils/response');
const { isSuperAdmin, isDepartmentAdmin, canAccessIssueRecord } = require('../utils/roles');
const { recordAuditLog } = require('./auditService');
const { createNotification } = require('./notificationService');

const MILESTONE_LABELS = Object.freeze({
  submitted: 'Complaint Submitted',
  under_verification: 'Under Verification',
  verified: 'Verified by Administrator',
  assigned_to_department: 'Assigned to Department',
  officer_assigned: 'Officer Assigned',
  inspection_scheduled: 'Field Inspection Scheduled',
  inspection_completed: 'Field Inspection Completed',
  work_started: 'Field Work Started',
  work_in_progress: 'Work in Progress',
  resolution_evidence_uploaded: 'Resolution Evidence Uploaded',
  awaiting_citizen_confirmation: 'Awaiting Citizen Confirmation',
  resolved: 'Marked Resolved',
  disputed: 'Resolution Disputed',
  reopened: 'Complaint Reopened',
  closed: 'Confirmed & Closed',
});

const AUTHORIZED_ADMIN_MILESTONES = new Set([
  'under_verification',
  'verified',
  'assigned_to_department',
  'officer_assigned',
  'inspection_scheduled',
  'inspection_completed',
  'work_started',
  'work_in_progress',
  'resolution_evidence_uploaded',
  'awaiting_citizen_confirmation',
  'resolved',
]);

async function assertAdminIssueScope(actorUser, issueId, executor = db) {
  const res = await executor.query(
    `SELECT i.*, d.name AS department_name
     FROM issues i
     LEFT JOIN departments d ON d.id = i.department_id
     WHERE i.id = $1 LIMIT 1`,
    [Number(issueId)]
  );
  if (res.rows.length === 0) {
    throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
  }
  const issue = res.rows[0];
  if (isSuperAdmin(actorUser)) return issue;
  if (isDepartmentAdmin(actorUser) && Number(issue.department_id) === Number(actorUser.department_id)) {
    return issue;
  }
  throw new AppError('You are not authorized to manage this complaint.', 403, 'FORBIDDEN');
}

const recordLifecycleMilestone = async (
  { issueId, milestoneCode, actorUser = null, actorRole = null, notes = null, metadata = {} },
  executor = db
) => {
  if (!MILESTONE_LABELS[milestoneCode]) {
    throw new AppError(`Unsupported lifecycle milestone "${milestoneCode}".`, 400, 'INVALID_MILESTONE');
  }
  try {
    const res = await executor.query(
      `INSERT INTO issue_lifecycle_milestones (issue_id, milestone_code, actor_id, actor_role, notes, metadata)
       VALUES ($1, $2, $3, $4, $5, $6)
       RETURNING *`,
      [
        Number(issueId),
        milestoneCode,
        actorUser?.id || null,
        actorRole || actorUser?.role || 'system',
        notes ? String(notes).trim().slice(0, 1000) : null,
        JSON.stringify(metadata || {}),
      ]
    );
    return res.rows[0];
  } catch (err) {
    // Graceful no-op when schema migration 010 is not yet applied
    if (err?.code === '42P01') return null;
    throw err;
  }
};

const getIssueMilestones = async ({ issueId, requester }) => {
  const issueRes = await db.query(
    `SELECT id, complaint_reference, user_id, department_id, is_public, status,
            submitted_at, verified_at, assigned_at, in_progress_at, resolved_at, closed_at, last_reopened_at
     FROM issues WHERE id = $1 LIMIT 1`,
    [Number(issueId)]
  );
  if (issueRes.rows.length === 0) {
    throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
  }
  const issue = issueRes.rows[0];
  if (!canAccessIssueRecord(requester, issue)) {
    throw new AppError('Access to this complaint is forbidden.', 403, 'FORBIDDEN');
  }

  let explicitRows = [];
  try {
    const msRes = await db.query(
      `SELECT m.*, u.name AS actor_name
       FROM issue_lifecycle_milestones m
       LEFT JOIN users u ON u.id = m.actor_id
       WHERE m.issue_id = $1
       ORDER BY m.occurred_at ASC, m.id ASC`,
      [issue.id]
    );
    explicitRows = msRes.rows;
  } catch (err) {
    if (err?.code !== '42P01') throw err;
  }

  const histRes = await db.query(
    `SELECT sh.*, u.name AS actor_name, u.role AS actor_role
     FROM issue_status_history sh
     LEFT JOIN users u ON u.id = sh.updated_by
     WHERE sh.issue_id = $1
     ORDER BY sh.created_at ASC, sh.id ASC`,
    [issue.id]
  );

  const combined = [];
  for (const m of explicitRows) {
    combined.push({
      id: `ms-${m.id}`,
      milestone_code: m.milestone_code,
      label: MILESTONE_LABELS[m.milestone_code] || m.milestone_code,
      actor_name: isSuperAdmin(requester) || isDepartmentAdmin(requester) ? m.actor_name : undefined,
      actor_role: m.actor_role,
      notes: m.notes,
      metadata: m.metadata || {},
      occurred_at: m.occurred_at,
    });
  }

  // Ensure baseline milestones from core status history appear even for historical complaints
  const seenCodes = new Set(combined.map((c) => c.milestone_code));
  const statusToCode = {
    Pending: 'submitted',
    Verified: 'verified',
    Assigned: 'assigned_to_department',
    'In Progress': 'work_in_progress',
    Resolved: 'resolved',
    Closed: 'closed',
    Escalated: issue.last_reopened_at ? 'reopened' : 'disputed',
  };
  for (const h of histRes.rows) {
    const mapped = statusToCode[h.new_status];
    if (mapped && !seenCodes.has(mapped)) {
      seenCodes.add(mapped);
      combined.push({
        id: `hist-${h.id}`,
        milestone_code: mapped,
        label: MILESTONE_LABELS[mapped] || h.new_status,
        actor_name: isSuperAdmin(requester) || isDepartmentAdmin(requester) ? h.actor_name : undefined,
        actor_role: h.actor_role || 'system',
        notes: h.remarks,
        metadata: { source: 'status_history', status: h.new_status },
        occurred_at: h.created_at,
      });
    }
  }

  combined.sort((a, b) => new Date(a.occurred_at) - new Date(b.occurred_at));
  return {
    issue_id: issue.id,
    complaint_reference: issue.complaint_reference,
    current_status: issue.status,
    milestones: combined,
    supported_milestones: Object.entries(MILESTONE_LABELS).map(([code, label]) => ({ code, label })),
  };
};

const addAdminMilestoneUpdate = async ({ actorUser, issueId, milestoneCode, notes }) => {
  if (!AUTHORIZED_ADMIN_MILESTONES.has(milestoneCode)) {
    throw new AppError(
      'Invalid or unauthorized milestone_code for administrator update.',
      400,
      'INVALID_MILESTONE'
    );
  }
  return db.withTransaction(async (client) => {
    const issue = await assertAdminIssueScope(actorUser, issueId, client);
    const created = await recordLifecycleMilestone(
      {
        issueId: issue.id,
        milestoneCode,
        actorUser,
        notes: notes || MILESTONE_LABELS[milestoneCode],
        metadata: { manual_admin_update: true },
      },
      client
    );
    await createNotification(
      {
        userId: issue.user_id,
        issueId: issue.id,
        title: `${issue.complaint_reference}: ${MILESTONE_LABELS[milestoneCode]}`,
        message: notes ? `${MILESTONE_LABELS[milestoneCode]} — ${notes}` : `Progress update: ${MILESTONE_LABELS[milestoneCode]}`,
        dedupKey: `ms:${issue.id}:${milestoneCode}:${Math.floor(Date.now() / 60000)}`,
      },
      client
    );
    await recordAuditLog(
      {
        actorUserId: actorUser.id,
        actorRole: actorUser.role,
        action: 'LIFECYCLE_MILESTONE_RECORDED',
        targetType: 'issue',
        targetId: issue.id,
        summary: `Recorded milestone ${milestoneCode} on ${issue.complaint_reference}`,
        metadata: { milestone_code: milestoneCode, notes },
      },
      client
    );
    return created;
  });
};

// ============================================================================
// Duplicate Complaint Linking & Unlinking (Section 8)
// ============================================================================

async function detectLinkCycle(masterId, linkedId, executor) {
  // Adding edge masterId -> linkedId creates a cycle if linkedId can reach masterId as an ancestor
  let current = Number(masterId);
  const visited = new Set([Number(linkedId)]);
  for (let hop = 0; hop < 30; hop += 1) {
    if (visited.has(current)) return true;
    visited.add(current);
    const res = await executor.query(
      `SELECT master_issue_id FROM complaint_links WHERE linked_issue_id = $1 AND is_active = TRUE LIMIT 1`,
      [current]
    );
    if (res.rows.length === 0) return false;
    current = Number(res.rows[0].master_issue_id);
  }
  return true;
}

const linkDuplicateComplaints = async ({ actorUser, masterIssueId, linkedIssueId, reason }) => {
  const mId = Number(masterIssueId);
  const lId = Number(linkedIssueId);
  if (!Number.isInteger(mId) || !Number.isInteger(lId) || mId <= 0 || lId <= 0) {
    throw new AppError('Valid master_issue_id and linked_issue_id are required.', 400, 'VALIDATION_ERROR');
  }
  if (mId === lId) {
    throw new AppError('A complaint cannot be linked to itself.', 400, 'SELF_LINK_FORBIDDEN');
  }

  return db.withTransaction(async (client) => {
    const master = await assertAdminIssueScope(actorUser, mId, client);
    const linked = await assertAdminIssueScope(actorUser, lId, client);

    const existingActive = await client.query(
      `SELECT id, master_issue_id FROM complaint_links WHERE linked_issue_id = $1 AND is_active = TRUE LIMIT 1`,
      [lId]
    );
    if (existingActive.rows.length > 0) {
      throw new AppError(
        `Complaint #${linked.complaint_reference} is already linked to another master complaint.`,
        409,
        'ALREADY_LINKED'
      );
    }

    const hasCycle = await detectLinkCycle(mId, lId, client);
    if (hasCycle) {
      throw new AppError(
        'Cannot create circular complaint link relationship.',
        409,
        'CIRCULAR_LINK_FORBIDDEN'
      );
    }

    const cleanReason = String(reason || 'Related duplicate report of the same physical issue.').trim();
    const ins = await client.query(
      `INSERT INTO complaint_links (master_issue_id, linked_issue_id, linked_by, link_reason, is_active)
       VALUES ($1, $2, $3, $4, TRUE)
       RETURNING *`,
      [mId, lId, actorUser.id, cleanReason]
    );

    await createNotification(
      {
        userId: linked.user_id,
        issueId: linked.id,
        title: `Complaint Linked to Master ${master.complaint_reference}`,
        message: `Your complaint ${linked.complaint_reference} has been linked as related to ${master.complaint_reference}. Your original record and confirmation rights remain preserved.`,
        dedupKey: `link:${mId}:${lId}`,
      },
      client
    );

    await recordAuditLog(
      {
        actorUserId: actorUser.id,
        actorRole: actorUser.role,
        action: 'COMPLAINT_DUPLICATE_LINKED',
        targetType: 'issue',
        targetId: mId,
        summary: `Linked ${linked.complaint_reference} under master ${master.complaint_reference}`,
        metadata: { master_issue_id: mId, linked_issue_id: lId, reason: cleanReason },
      },
      client
    );

    return ins.rows[0];
  });
};

const unlinkDuplicateComplaint = async ({ actorUser, linkId, reason }) => {
  return db.withTransaction(async (client) => {
    const linkRes = await client.query(
      `SELECT cl.*, m.complaint_reference AS master_ref, l.complaint_reference AS linked_ref
       FROM complaint_links cl
       JOIN issues m ON m.id = cl.master_issue_id
       JOIN issues l ON l.id = cl.linked_issue_id
       WHERE cl.id = $1 LIMIT 1`,
      [Number(linkId)]
    );
    if (linkRes.rows.length === 0) {
      throw new AppError('Complaint link not found.', 404, 'LINK_NOT_FOUND');
    }
    const link = linkRes.rows[0];
    await assertAdminIssueScope(actorUser, link.master_issue_id, client);

    const upd = await client.query(
      `UPDATE complaint_links
       SET is_active = FALSE,
           unlinked_at = NOW(),
           unlinked_by = $1,
           unlink_reason = $2
       WHERE id = $3
       RETURNING *`,
      [actorUser.id, String(reason || 'Unlinked by administrator').trim(), link.id]
    );

    await recordAuditLog(
      {
        actorUserId: actorUser.id,
        actorRole: actorUser.role,
        action: 'COMPLAINT_DUPLICATE_UNLINKED',
        targetType: 'issue',
        targetId: link.master_issue_id,
        summary: `Unlinked ${link.linked_ref} from ${link.master_ref}`,
        metadata: { link_id: link.id, reason },
      },
      client
    );
    return upd.rows[0];
  });
};

const getComplaintLinksSummary = async ({ issueId, requester }) => {
  const id = Number(issueId);
  const issueRes = await db.query(
    `SELECT id, user_id, department_id, is_public, complaint_reference, status
     FROM issues WHERE id = $1 LIMIT 1`,
    [id]
  );
  if (issueRes.rows.length === 0) {
    throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
  }
  const issue = issueRes.rows[0];
  if (!canAccessIssueRecord(requester, issue)) {
    throw new AppError('Access to this complaint is forbidden.', 403, 'FORBIDDEN');
  }

  try {
    const masterRes = await db.query(
      `SELECT cl.id AS link_id, cl.link_reason, cl.created_at AS linked_at,
              m.id, m.complaint_reference, m.title, m.status, m.resolved_at
       FROM complaint_links cl
       JOIN issues m ON m.id = cl.master_issue_id
       WHERE cl.linked_issue_id = $1 AND cl.is_active = TRUE
       LIMIT 1`,
      [id]
    );
    const childrenRes = await db.query(
      `SELECT cl.id AS link_id, cl.link_reason, cl.created_at AS linked_at,
              l.id, l.complaint_reference, l.title, l.status
       FROM complaint_links cl
       JOIN issues l ON l.id = cl.linked_issue_id
       WHERE cl.master_issue_id = $1 AND cl.is_active = TRUE
       ORDER BY cl.created_at ASC`,
      [id]
    );
    const master = masterRes.rows[0] || null;
    const progressNote =
      master && (master.status === 'Resolved' || master.status === 'Closed')
        ? `Master complaint ${master.complaint_reference} is ${master.status}. This linked complaint retains its own status (${issue.status}) until independently confirmed.`
        : master
        ? `Master complaint ${master.complaint_reference} is currently ${master.status}.`
        : null;

    return {
      issue_id: id,
      complaint_reference: issue.complaint_reference,
      own_status: issue.status,
      master_complaint: master,
      master_progress_note: progressNote,
      linked_complaints: childrenRes.rows,
      linked_count: childrenRes.rows.length,
    };
  } catch (err) {
    if (err?.code === '42P01') {
      return {
        issue_id: id,
        complaint_reference: issue.complaint_reference,
        own_status: issue.status,
        master_complaint: null,
        master_progress_note: null,
        linked_complaints: [],
        linked_count: 0,
      };
    }
    throw err;
  }
};

// ============================================================================
// Field Inspections (Section 25) & Verification Appeals (Section 26)
// ============================================================================

const scheduleOrRecordInspection = async ({
  actorUser,
  issueId,
  scheduledFor = null,
  notes = null,
  outcome = 'scheduled',
  recommendation = null,
  inspectionImagePath = null,
}) => {
  if (!['scheduled', 'completed', 'cancelled'].includes(outcome)) {
    throw new AppError('Invalid inspection outcome.', 400, 'INVALID_INSPECTION_OUTCOME');
  }
  if (recommendation && !['recommend_verify', 'recommend_reject', 'needs_more_info'].includes(recommendation)) {
    throw new AppError('Invalid inspection recommendation.', 400, 'INVALID_RECOMMENDATION');
  }

  return db.withTransaction(async (client) => {
    const issue = await assertAdminIssueScope(actorUser, issueId, client);
    const inspectedAt = outcome === 'completed' ? new Date() : null;
    const ins = await client.query(
      `INSERT INTO issue_field_inspections (
         issue_id, officer_id, scheduled_for, inspected_at, notes, inspection_image_path, outcome, recommendation
       )
       VALUES ($1, $2, $3, $4, $5, $6, $7, $8)
       RETURNING *`,
      [
        issue.id,
        actorUser.id,
        scheduledFor ? new Date(scheduledFor) : new Date(),
        inspectedAt,
        notes ? String(notes).trim() : null,
        inspectionImagePath || null,
        outcome,
        recommendation || null,
      ]
    );

    const msCode = outcome === 'completed' ? 'inspection_completed' : 'inspection_scheduled';
    if (outcome !== 'cancelled') {
      await recordLifecycleMilestone(
        {
          issueId: issue.id,
          milestoneCode: msCode,
          actorUser,
          notes: notes || MILESTONE_LABELS[msCode],
          metadata: { inspection_id: ins.rows[0].id, recommendation },
        },
        client
      );
      await createNotification(
        {
          userId: issue.user_id,
          issueId: issue.id,
          title: `${issue.complaint_reference}: ${MILESTONE_LABELS[msCode]}`,
          message: notes ? `${MILESTONE_LABELS[msCode]}: ${notes}` : MILESTONE_LABELS[msCode],
          dedupKey: `insp:${issue.id}:${ins.rows[0].id}:${outcome}`,
        },
        client
      );
    }

    await recordAuditLog(
      {
        actorUserId: actorUser.id,
        actorRole: actorUser.role,
        action: 'FIELD_INSPECTION_RECORDED',
        targetType: 'issue',
        targetId: issue.id,
        summary: `Inspection (${outcome}) recorded on ${issue.complaint_reference}`,
        metadata: { inspection_id: ins.rows[0].id, recommendation, has_photo: Boolean(inspectionImagePath) },
      },
      client
    );
    return ins.rows[0];
  });
};

const getIssueInspections = async ({ issueId, requester }) => {
  const issueRes = await db.query(
    `SELECT id, user_id, department_id, is_public FROM issues WHERE id = $1 LIMIT 1`,
    [Number(issueId)]
  );
  if (issueRes.rows.length === 0) {
    throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
  }
  const issue = issueRes.rows[0];
  if (!canAccessIssueRecord(requester, issue)) {
    throw new AppError('Access to inspections is forbidden.', 403, 'FORBIDDEN');
  }
  try {
    const res = await db.query(
      `SELECT fi.*, u.name AS officer_name
       FROM issue_field_inspections fi
       JOIN users u ON u.id = fi.officer_id
       WHERE fi.issue_id = $1
       ORDER BY fi.created_at DESC`,
      [issue.id]
    );
    return res.rows;
  } catch (err) {
    if (err?.code === '42P01') return [];
    throw err;
  }
};

const createVerificationRequestOrAppeal = async ({
  actorUser,
  issueId,
  requestType,
  message,
  evidencePath = null,
}) => {
  if (!['additional_evidence', 'citizen_appeal'].includes(requestType)) {
    throw new AppError('Invalid verification request type.', 400, 'VALIDATION_ERROR');
  }
  const cleanMsg = String(message || '').trim();
  if (cleanMsg.length < 5) {
    throw new AppError('Please provide at least 5 characters.', 400, 'VALIDATION_ERROR');
  }

  return db.withTransaction(async (client) => {
    const issueRes = await client.query(`SELECT * FROM issues WHERE id = $1 LIMIT 1`, [Number(issueId)]);
    if (issueRes.rows.length === 0) {
      throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
    }
    const issue = issueRes.rows[0];

    if (requestType === 'citizen_appeal') {
      if (Number(issue.user_id) !== Number(actorUser.id)) {
        throw new AppError('Only the complaint owner can appeal.', 403, 'FORBIDDEN');
      }
      const ins = await client.query(
        `INSERT INTO issue_verification_requests (
           issue_id, requested_by, request_type, status, message, citizen_response_text, citizen_evidence_path, responded_by, responded_at
         )
         VALUES ($1, $2, 'citizen_appeal', 'submitted', $3, $3, $4, $2, NOW())
         RETURNING *`,
        [issue.id, actorUser.id, cleanMsg, evidencePath]
      );
      await recordAuditLog(
        {
          actorUserId: actorUser.id,
          actorRole: actorUser.role,
          action: 'CITIZEN_APPEAL_SUBMITTED',
          targetType: 'issue',
          targetId: issue.id,
          summary: `Citizen appealed verification/rejection on ${issue.complaint_reference}`,
          metadata: { request_id: ins.rows[0].id },
        },
        client
      );
      return ins.rows[0];
    }

    await assertAdminIssueScope(actorUser, issueId, client);
    const ins = await client.query(
      `INSERT INTO issue_verification_requests (issue_id, requested_by, request_type, status, message)
       VALUES ($1, $2, 'additional_evidence', 'open', $3)
       RETURNING *`,
      [issue.id, actorUser.id, cleanMsg]
    );
    await createNotification(
      {
        userId: issue.user_id,
        issueId: issue.id,
        title: `Additional Evidence Requested (${issue.complaint_reference})`,
        message: cleanMsg,
        dedupKey: `evreq:${issue.id}:${ins.rows[0].id}`,
      },
      client
    );
    return ins.rows[0];
  });
};

const respondToEvidenceRequest = async ({ citizenUser, requestId, responseText, evidencePath = null }) => {
  return db.withTransaction(async (client) => {
    const reqRes = await client.query(
      `SELECT r.*, i.user_id AS owner_id, i.complaint_reference
       FROM issue_verification_requests r
       JOIN issues i ON i.id = r.issue_id
       WHERE r.id = $1 LIMIT 1`,
      [Number(requestId)]
    );
    if (reqRes.rows.length === 0) {
      throw new AppError('Verification request not found.', 404, 'REQUEST_NOT_FOUND');
    }
    const row = reqRes.rows[0];
    if (Number(row.owner_id) !== Number(citizenUser.id)) {
      throw new AppError('Only the complaint owner can respond to this request.', 403, 'FORBIDDEN');
    }
    const upd = await client.query(
      `UPDATE issue_verification_requests
       SET status = 'submitted',
           citizen_response_text = $1,
           citizen_evidence_path = COALESCE($2, citizen_evidence_path),
           responded_by = $3,
           responded_at = NOW()
       WHERE id = $4
       RETURNING *`,
      [String(responseText || '').trim(), evidencePath, citizenUser.id, row.id]
    );
    return upd.rows[0];
  });
};

const resolveVerificationRequest = async ({ actorUser, requestId, status, resolvedNotes }) => {
  if (!['approved', 'rejected', 'closed'].includes(status)) {
    throw new AppError('status must be approved, rejected, or closed.', 400, 'VALIDATION_ERROR');
  }
  return db.withTransaction(async (client) => {
    const reqRes = await client.query(
      `SELECT * FROM issue_verification_requests WHERE id = $1 LIMIT 1`,
      [Number(requestId)]
    );
    if (reqRes.rows.length === 0) {
      throw new AppError('Verification request not found.', 404, 'REQUEST_NOT_FOUND');
    }
    const row = reqRes.rows[0];
    const issue = await assertAdminIssueScope(actorUser, row.issue_id, client);

    const upd = await client.query(
      `UPDATE issue_verification_requests
       SET status = $1,
           resolved_by = $2,
           resolved_notes = $3,
           resolved_at = NOW()
       WHERE id = $4
       RETURNING *`,
      [status, actorUser.id, String(resolvedNotes || '').trim(), row.id]
    );

    if (status === 'approved' && row.request_type === 'additional_evidence') {
      const { awardContributionPoints } = require('./fraudAndContributionService');
      await awardContributionPoints(
        {
          userId: issue.user_id,
          actionCode: 'SUPPORTING_EVIDENCE_ACCEPTED',
          issueId: issue.id,
          referenceKey: `supporting_evidence:${row.id}`,
          reason: `Additional supporting evidence accepted for ${issue.complaint_reference}`,
          awardedBy: actorUser.id,
        },
        client
      );
    }

    await createNotification(
      {
        userId: issue.user_id,
        issueId: issue.id,
        title: `${issue.complaint_reference}: Verification Request ${status}`,
        message: resolvedNotes || `Your ${row.request_type.replace('_', ' ')} was marked ${status}.`,
        dedupKey: `verres:${row.id}:${status}`,
      },
      client
    );
    await recordAuditLog(
      {
        actorUserId: actorUser.id,
        actorRole: actorUser.role,
        action: 'VERIFICATION_REQUEST_RESOLVED',
        targetType: 'issue',
        targetId: issue.id,
        summary: `Resolved ${row.request_type} #${row.id} as ${status}`,
        metadata: { request_id: row.id, status, notes: resolvedNotes },
      },
      client
    );
    return upd.rows[0];
  });
};

const getIssueVerificationRequests = async ({ issueId, requester }) => {
  const issueRes = await db.query(
    `SELECT id, user_id, department_id, is_public FROM issues WHERE id = $1 LIMIT 1`,
    [Number(issueId)]
  );
  if (issueRes.rows.length === 0) {
    throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
  }
  const issue = issueRes.rows[0];
  if (!canAccessIssueRecord(requester, issue)) {
    throw new AppError('Access to verification requests is forbidden.', 403, 'FORBIDDEN');
  }
  try {
    const res = await db.query(
      `SELECT r.*, req_u.name AS requested_by_name, res_u.name AS resolved_by_name
       FROM issue_verification_requests r
       JOIN users req_u ON req_u.id = r.requested_by
       LEFT JOIN users res_u ON res_u.id = r.resolved_by
       WHERE r.issue_id = $1
       ORDER BY r.created_at DESC`,
      [issue.id]
    );
    return res.rows;
  } catch (err) {
    if (err?.code === '42P01') return [];
    throw err;
  }
};

module.exports = {
  MILESTONE_LABELS,
  detectLinkCycle,
  recordLifecycleMilestone,
  getIssueMilestones,
  addAdminMilestoneUpdate,
  linkDuplicateComplaints,
  unlinkDuplicateComplaint,
  getComplaintLinksSummary,
  scheduleOrRecordInspection,
  getIssueInspections,
  createVerificationRequestOrAppeal,
  respondToEvidenceRequest,
  resolveVerificationRequest,
  getIssueVerificationRequests,
};
