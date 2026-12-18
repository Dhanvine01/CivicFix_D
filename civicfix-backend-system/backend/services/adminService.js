const { query, withTransaction } = require('../config/db');
const { AppError } = require('../utils/response');
const { isSuperAdmin, isDepartmentAdmin } = require('../utils/roles');
const {
  ISSUE_STATUSES,
  ACTIVE_UNRESOLVED_STATUSES,
  canRoleTransition,
  getAllowedTransitionsForRole,
  buildStatusNotification,
} = require('../utils/statusWorkflow');
const { recalculateIssuePriority } = require('./priorityService');
const { createNotification } = require('./notificationService');
const { getEscalationHours } = require('./settingsService');
const { recordAuditLog } = require('./auditService');
const { suggestDepartmentForCategory } = require('./departmentMappingService');
const { attachOrUpdateIssueSla } = require('./slaService');
const { getDepartmentAdminWorkloadSnapshot } = require('./workloadService');
const { notifySubscribersForIssueEvent } = require('./subscriptionService');
const {
  awardContributionPoints,
  reverseContributionPointsByReference,
} = require('./fraudAndContributionService');
const { formatIssueRow } = require('./issueService');
const { buildIssueImageMeta } = require('./fileService');

const assertDepartmentScope = (adminUser, issue) => {
  if (isDepartmentAdmin(adminUser)) {
    if (
      !adminUser.department_id ||
      Number(issue.department_id) !== Number(adminUser.department_id)
    ) {
      throw new AppError(
        'Department administrators may only access complaints assigned to their own department.',
        403,
        'FORBIDDEN_DEPARTMENT_ACCESS'
      );
    }
  }
};

const getDashboardStats = async (adminUser) => {
  const isDeptScoped = isDepartmentAdmin(adminUser);
  const deptId = isDeptScoped ? Number(adminUser.department_id) : null;
  const escalationHours = await getEscalationHours();

  const params = [escalationHours];
  let whereClause = '';
  if (isDeptScoped) {
    params.push(deptId);
    whereClause = 'WHERE i.department_id = $2';
  }

  const [countsRes, categoryRes, priorityRes, recentRes, resolvedRes, overdueRes, deptRes] =
    await Promise.all([
      query(
        `SELECT
           COUNT(*)::INTEGER AS total_complaints,
           COUNT(*) FILTER (WHERE i.status = 'Pending')::INTEGER AS pending_count,
           COUNT(*) FILTER (WHERE i.status = 'Verified')::INTEGER AS verified_count,
           COUNT(*) FILTER (WHERE i.status = 'Assigned')::INTEGER AS assigned_count,
           COUNT(*) FILTER (WHERE i.status = 'In Progress')::INTEGER AS in_progress_count,
           COUNT(*) FILTER (WHERE i.status = 'Resolved')::INTEGER AS resolved_count,
           COUNT(*) FILTER (WHERE i.status = 'Closed')::INTEGER AS closed_count,
           COUNT(*) FILTER (WHERE i.status = 'Rejected')::INTEGER AS rejected_count,
           COUNT(*) FILTER (WHERE i.status = 'Escalated')::INTEGER AS escalated_count,
           COUNT(*) FILTER (
             WHERE i.department_id IS NULL
               AND i.status NOT IN ('Resolved', 'Closed', 'Rejected')
           )::INTEGER AS unassigned_count,
           COUNT(*) FILTER (
             WHERE i.status IN ('Pending', 'Verified', 'Assigned', 'In Progress')
               AND (
                 i.sla_status = 'breached'
                 OR (i.resolution_due_at IS NOT NULL AND i.resolution_due_at < NOW())
                 OR i.submitted_at <= NOW() - ($1 * INTERVAL '1 hour')
               )
           )::INTEGER AS overdue_count,
           COUNT(*) FILTER (
             WHERE i.status IN ('Pending', 'Verified', 'Assigned', 'In Progress')
               AND i.sla_status = 'at_risk'
           )::INTEGER AS sla_at_risk_count,
           ROUND(
             AVG(
               CASE
                 WHEN i.resolved_at IS NOT NULL
                 THEN EXTRACT(EPOCH FROM (i.resolved_at - i.submitted_at)) / 3600.0
                 ELSE NULL
               END
             )::NUMERIC,
             2
           ) AS avg_resolution_hours
         FROM issues i
         ${whereClause}`,
        params
      ),
      query(
        `SELECT
           c.id AS category_id,
           c.category_name,
           COUNT(i.id)::INTEGER AS count,
           COUNT(i.id)::INTEGER AS total_count,
           COUNT(i.id) FILTER (WHERE i.status = 'Pending')::INTEGER AS pending_count,
           COUNT(i.id) FILTER (WHERE i.status = 'In Progress')::INTEGER AS in_progress_count,
           COUNT(i.id) FILTER (WHERE i.status IN ('Resolved', 'Closed'))::INTEGER AS resolved_count,
           COUNT(i.id) FILTER (WHERE i.status = 'Escalated')::INTEGER AS escalated_count
         FROM categories c
         LEFT JOIN issues i ON i.category_id = c.id ${isDeptScoped ? 'AND i.department_id = $1' : ''}
         WHERE c.is_active = TRUE
         GROUP BY c.id, c.category_name
         ORDER BY count DESC, c.category_name ASC`,
        isDeptScoped ? [deptId] : []
      ),
      query(
        `SELECT
           i.priority_level,
           COUNT(*)::INTEGER AS count
         FROM issues i
         ${isDeptScoped ? 'WHERE i.department_id = $1' : ''}
         GROUP BY i.priority_level`,
        isDeptScoped ? [deptId] : []
      ),
      query(
        `SELECT
           i.id,
           i.complaint_reference,
           i.title,
           i.status,
           i.priority_level,
           i.priority_score,
           i.department_id,
           i.image_path,
           i.is_public,
           d.name AS department_name,
           c.category_name,
           i.submitted_at
         FROM issues i
         INNER JOIN categories c ON c.id = i.category_id
         LEFT JOIN departments d ON d.id = i.department_id
         ${isDeptScoped ? 'WHERE i.department_id = $1' : ''}
         ORDER BY i.submitted_at DESC
         LIMIT 10`,
        isDeptScoped ? [deptId] : []
      ),
      query(
        `SELECT
           i.id,
           i.complaint_reference,
           i.title,
           i.status,
           i.priority_level,
           i.priority_score,
           i.department_id,
           i.image_path,
           i.is_public,
           d.name AS department_name,
           c.category_name,
           i.submitted_at,
           i.resolved_at
         FROM issues i
         INNER JOIN categories c ON c.id = i.category_id
         LEFT JOIN departments d ON d.id = i.department_id
         WHERE i.status IN ('Resolved', 'Closed')
           ${isDeptScoped ? 'AND i.department_id = $1' : ''}
         ORDER BY COALESCE(i.resolved_at, i.updated_at) DESC
         LIMIT 10`,
        isDeptScoped ? [deptId] : []
      ),
      query(
        `SELECT
           i.id,
           i.complaint_reference,
           i.title,
           i.status,
           i.priority_level,
           i.priority_score,
           i.department_id,
           i.image_path,
           i.is_public,
           d.name AS department_name,
           c.category_name,
           i.submitted_at,
           i.resolution_due_at,
           ROUND(GREATEST(0, EXTRACT(EPOCH FROM (NOW() - i.submitted_at)) / 3600.0 - $1)::NUMERIC, 1)::float AS hours_overdue
         FROM issues i
         INNER JOIN categories c ON c.id = i.category_id
         LEFT JOIN departments d ON d.id = i.department_id
         WHERE i.status IN ('Pending', 'Verified', 'Assigned', 'In Progress')
           AND (
             i.sla_status = 'breached'
             OR (i.resolution_due_at IS NOT NULL AND i.resolution_due_at < NOW())
             OR i.submitted_at <= NOW() - ($1 * INTERVAL '1 hour')
           )
           ${isDeptScoped ? 'AND i.department_id = $2' : ''}
         ORDER BY i.priority_score DESC, i.submitted_at ASC
         LIMIT 10`,
        isDeptScoped ? [escalationHours, deptId] : [escalationHours]
      ),
      isDeptScoped && deptId
        ? query(
            `SELECT id, name, code, jurisdiction, sla_hours, is_active FROM departments WHERE id = $1 LIMIT 1`,
            [deptId]
          )
        : Promise.resolve({ rows: [] }),
    ]);

  const rawSummary = countsRes.rows[0];
  const nonRejected = rawSummary.total_complaints - rawSummary.rejected_count;
  const completed = rawSummary.resolved_count + rawSummary.closed_count;
  const resolutionPercentage =
    nonRejected > 0 ? Number(((completed / nonRejected) * 100).toFixed(2)) : 0;
  const avgResolutionHours =
    rawSummary.avg_resolution_hours !== null ? Number(rawSummary.avg_resolution_hours) : null;

  const summary = {
    ...rawSummary,
    pending_complaints: rawSummary.pending_count,
    verified_complaints: rawSummary.verified_count,
    assigned_complaints: rawSummary.assigned_count,
    in_progress_complaints: rawSummary.in_progress_count,
    resolved_complaints: rawSummary.resolved_count,
    closed_complaints: rawSummary.closed_count,
    rejected_complaints: rawSummary.rejected_count,
    escalated_complaints: rawSummary.escalated_count,
    overdue_complaints: rawSummary.overdue_count,
    completed_count: completed,
    resolution_percentage: resolutionPercentage,
    resolution_rate: resolutionPercentage,
    avg_resolution_hours: avgResolutionHours,
  };

  const priorityBreakdown = {
    critical: 0,
    high: 0,
    medium: 0,
    low: 0,
    total: rawSummary.total_complaints,
  };
  for (const row of priorityRes.rows) {
    const key = String(row.priority_level || '').trim().toLowerCase();
    if (key === 'critical') priorityBreakdown.critical = row.count;
    else if (key === 'high') priorityBreakdown.high = row.count;
    else if (key === 'medium') priorityBreakdown.medium = row.count;
    else if (key === 'low') priorityBreakdown.low = row.count;
  }

  const attachImageFields = (rows) =>
    rows.map((row) => ({
      ...row,
      ...buildIssueImageMeta(row),
    }));

  const recentWithImages = attachImageFields(recentRes.rows);
  const resolvedWithImages = attachImageFields(resolvedRes.rows);
  const overdueWithImages = attachImageFields(overdueRes.rows);

  return {
    role_scope: isDeptScoped ? 'department_admin' : 'super_admin',
    department_id: deptId,
    department: deptRes.rows[0] || null,
    escalation_threshold_hours: escalationHours,
    summary,
    by_category: categoryRes.rows,
    complaints_by_category: categoryRes.rows,
    by_priority: priorityRes.rows,
    priority_breakdown: priorityBreakdown,
    recent_complaints: recentWithImages,
    recently_submitted: recentWithImages,
    recently_resolved: resolvedWithImages,
    overdue_complaints: overdueWithImages,
  };
};

const listAdminIssues = async (adminUser, queryParams = {}) => {
  const page = Math.max(1, Number(queryParams.page) || 1);
  const limit = Math.min(100, Math.max(1, Number(queryParams.limit) || 20));
  const offset = (page - 1) * limit;

  const conditions = [];
  const params = [];

  if (isDepartmentAdmin(adminUser)) {
    params.push(Number(adminUser.department_id));
    conditions.push(`i.department_id = $${params.length}`);
  } else if (queryParams.department_id) {
    params.push(Number(queryParams.department_id));
    conditions.push(`i.department_id = $${params.length}`);
  }

  if (
    queryParams.unassigned_only === true ||
    String(queryParams.unassigned_only).toLowerCase() === 'true'
  ) {
    conditions.push('i.department_id IS NULL');
    conditions.push("i.status NOT IN ('Resolved', 'Closed', 'Rejected')");
  }

  if (queryParams.status) {
    params.push(queryParams.status);
    conditions.push(`i.status = $${params.length}`);
  }
  if (queryParams.priority_level) {
    params.push(queryParams.priority_level);
    conditions.push(`i.priority_level = $${params.length}`);
  }
  if (queryParams.category_id) {
    params.push(Number(queryParams.category_id));
    conditions.push(`i.category_id = $${params.length}`);
  }
  if (queryParams.jurisdiction_id) {
    params.push(Number(queryParams.jurisdiction_id));
    conditions.push(`i.jurisdiction_id = $${params.length}`);
  }
  if (queryParams.assigned_admin_id) {
    params.push(Number(queryParams.assigned_admin_id));
    conditions.push(`i.assigned_admin_id = $${params.length}`);
  }
  if (queryParams.user_id) {
    params.push(Number(queryParams.user_id));
    conditions.push(`i.user_id = $${params.length}`);
  }
  if (queryParams.locality) {
    params.push(`%${String(queryParams.locality).trim()}%`);
    conditions.push(`i.locality ILIKE $${params.length}`);
  }
  if (queryParams.date_from) {
    params.push(queryParams.date_from);
    conditions.push(`i.submitted_at >= $${params.length}::timestamptz`);
  }
  if (queryParams.date_to) {
    params.push(queryParams.date_to);
    conditions.push(`i.submitted_at <= $${params.length}::timestamptz`);
  }
  if (queryParams.search) {
    params.push(`%${String(queryParams.search).trim()}%`);
    const p = `$${params.length}`;
    conditions.push(
      `(i.title ILIKE ${p} OR i.description ILIKE ${p} OR COALESCE(i.translated_title, '') ILIKE ${p} OR i.address ILIKE ${p} OR COALESCE(i.locality, '') ILIKE ${p} OR i.complaint_reference ILIKE ${p} OR u.name ILIKE ${p} OR u.email ILIKE ${p})`
    );
  }

  const whereClause = conditions.length > 0 ? `WHERE ${conditions.join(' AND ')}` : '';
  const sortOrder =
    String(queryParams.sort_order || 'desc').toUpperCase() === 'ASC' ? 'ASC' : 'DESC';

  const countRes = await query(
    `SELECT COUNT(*)::INTEGER AS total
     FROM issues i
     INNER JOIN users u ON u.id = i.user_id
     ${whereClause}`,
    params
  );

  const listParams = [...params, limit, offset];
  const { rows } = await query(
    `SELECT
       i.*,
       u.name AS reporter_name,
       u.email AS reporter_email,
       u.phone AS reporter_phone,
       c.category_name,
       d.name AS department_name,
       d.code AS department_code,
       j.name AS jurisdiction_name,
       j.code AS jurisdiction_code,
       j.ward_number,
       au.name AS assigned_admin_name,
       au.email AS assigned_admin_email
     FROM issues i
     INNER JOIN users u ON u.id = i.user_id
     INNER JOIN categories c ON c.id = i.category_id
     LEFT JOIN departments d ON d.id = i.department_id
     LEFT JOIN jurisdictions j ON j.id = i.jurisdiction_id
     LEFT JOIN users au ON au.id = i.assigned_admin_id
     ${whereClause}
     ORDER BY i.priority_score DESC, i.submitted_at ${sortOrder}
     LIMIT $${params.length + 1} OFFSET $${params.length + 2}`,
    listParams
  );

  return {
    items: rows.map((row) => ({
      ...formatIssueRow(row),
      allowed_next_statuses: getAllowedTransitionsForRole(adminUser.role, row.status),
    })),
    pagination: { page, limit, total: countRes.rows[0].total },
  };
};

const listUnassignedIssues = async (adminUser, queryParams = {}) =>
  listAdminIssues(adminUser, {
    ...queryParams,
    unassigned_only: true,
  });

const getAdminIssueDetail = async (issueId, adminUser) => {
  const { rows } = await query(
    `SELECT
       i.*,
       u.name AS reporter_name,
       u.email AS reporter_email,
       u.phone AS reporter_phone,
       c.category_name,
       d.name AS department_name,
       d.code AS department_code,
       j.name AS jurisdiction_name,
       j.name_kn AS jurisdiction_name_kn,
       j.code AS jurisdiction_code,
       j.jurisdiction_type,
       j.ward_number,
       vu.name AS verified_by_name,
       asu.name AS assigned_by_name,
       au.name AS assigned_admin_name,
       au.email AS assigned_admin_email
     FROM issues i
     INNER JOIN users u ON u.id = i.user_id
     INNER JOIN categories c ON c.id = i.category_id
     LEFT JOIN departments d ON d.id = i.department_id
     LEFT JOIN jurisdictions j ON j.id = i.jurisdiction_id
     LEFT JOIN users vu ON vu.id = i.verified_by
     LEFT JOIN users asu ON asu.id = i.assigned_by
     LEFT JOIN users au ON au.id = i.assigned_admin_id
     WHERE i.id = $1
     LIMIT 1`,
    [issueId]
  );

  if (rows.length === 0) {
    throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
  }

  const issue = rows[0];
  assertDepartmentScope(adminUser, issue);

  const [
    historyRes,
    assignmentsRes,
    escalationsRes,
    evidenceRes,
    aiRes,
    slaEventsRes,
    suggestedDepartment,
  ] = await Promise.all([
    query(
      `SELECT
         h.*,
         u.name AS updated_by_name,
         u.role AS updated_by_role
       FROM issue_status_history h
       LEFT JOIN users u ON u.id = h.updated_by
       WHERE h.issue_id = $1
       ORDER BY h.created_at ASC`,
      [issueId]
    ),
    query(
      `SELECT
         ia.*,
         d.name AS department_name,
         d.code AS department_code,
         pd.name AS previous_department_name,
         ab.name AS assigned_by_name,
         atu.name AS assigned_to_name,
         atu.email AS assigned_to_email
       FROM issue_assignments ia
       INNER JOIN departments d ON d.id = ia.department_id
       LEFT JOIN departments pd ON pd.id = ia.previous_department_id
       LEFT JOIN users ab ON ab.id = ia.assigned_by
       LEFT JOIN users atu ON atu.id = ia.assigned_to_user_id
       WHERE ia.issue_id = $1
       ORDER BY ia.assigned_at DESC`,
      [issueId]
    ),
    query(
      `SELECT * FROM escalation_logs WHERE issue_id = $1 ORDER BY escalated_at DESC`,
      [issueId]
    ),
    query(
      `SELECT e.*, u.name AS uploaded_by_name
       FROM issue_resolution_evidence e
       LEFT JOIN users u ON u.id = e.uploaded_by
       WHERE e.issue_id = $1
       ORDER BY e.uploaded_at DESC`,
      [issueId]
    ),
    query(
      `SELECT * FROM issue_ai_analysis WHERE issue_id = $1 ORDER BY created_at DESC`,
      [issueId]
    ),
    query(
      `SELECT * FROM sla_events WHERE issue_id = $1 ORDER BY created_at ASC`,
      [issueId]
    ),
    suggestDepartmentForCategory({
      categoryId: issue.category_id,
      categoryName: issue.category_name,
    }),
  ]);

  const mappedEvidence = evidenceRes.rows.map((ev) => ({
    ...ev,
    created_at: ev.uploaded_at,
    image_url: `/api/issues/${issueId}/resolution-evidence/${ev.id}/image`,
  }));

  const formattedIssue = formatIssueRow(issue);
  return {
    ...formattedIssue,
    before_image_url: formattedIssue.image_url,
    after_image_urls: mappedEvidence.map((ev) => ev.image_url),
    suggested_department: suggestedDepartment,
    allowed_next_statuses: getAllowedTransitionsForRole(adminUser.role, issue.status),
    status_history: historyRes.rows,
    assignments: assignmentsRes.rows,
    escalation_logs: escalationsRes.rows,
    resolution_evidence: mappedEvidence,
    ai_analyses: aiRes.rows,
    sla_events: slaEventsRes.rows,
  };
};

/**
 * Super Administrator verifies a Pending or Escalated complaint (`-> Verified`).
 * Awards Feature 25 `ISSUE_VERIFIED` contribution points to the reporting citizen.
 */
const verifyIssue = async ({ issueId, adminUser, remarks = null, ipAddress = null }) => {
  await withTransaction(async (client) => {
    const issueRes = await client.query('SELECT * FROM issues WHERE id = $1 LIMIT 1', [issueId]);
    if (issueRes.rows.length === 0) {
      throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
    }

    const issue = issueRes.rows[0];
    if (!canRoleTransition(adminUser.role, issue.status, ISSUE_STATUSES.VERIFIED)) {
      throw new AppError(
        `Cannot transition complaint from "${issue.status}" to "Verified".`,
        400,
        'INVALID_STATUS_TRANSITION'
      );
    }

    const cleanRemarks = remarks
      ? String(remarks).trim()
      : 'Complaint verified by Super Administrator.';

    await client.query(
      `UPDATE issues
       SET status = $1,
           verified_at = COALESCE(verified_at, NOW()),
           verified_by = $2,
           first_response_at = COALESCE(first_response_at, NOW()),
           admin_remarks = COALESCE($3, admin_remarks),
           updated_at = NOW()
       WHERE id = $4`,
      [ISSUE_STATUSES.VERIFIED, adminUser.id, cleanRemarks, issueId]
    );

    await client.query(
      `INSERT INTO issue_status_history (
         issue_id, previous_status, new_status, updated_by, remarks
       )
       VALUES ($1, $2, $3, $4, $5)`,
      [issueId, issue.status, ISSUE_STATUSES.VERIFIED, adminUser.id, cleanRemarks]
    );

    await awardContributionPoints(
      {
        userId: issue.user_id,
        actionCode: 'ISSUE_VERIFIED',
        issueId: issue.id,
        referenceKey: `issue_verified:${issue.id}`,
        reason: `Complaint ${issue.complaint_reference} verified as genuine by Super Administrator`,
        awardedBy: adminUser.id,
      },
      client
    );

    const notif = buildStatusNotification(issue, ISSUE_STATUSES.VERIFIED, cleanRemarks);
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
        eventType: 'status_change',
        title: `Complaint Verified: ${issue.complaint_reference}`,
        message: `Complaint "${issue.title}" has been verified by the Super Administrator.`,
        excludeUserIds: [issue.user_id, adminUser.id],
      },
      client
    );

    await recordAuditLog(
      {
        actorUserId: adminUser.id,
        actorRole: adminUser.role,
        action: 'ISSUE_VERIFIED',
        targetType: 'issue',
        targetId: issueId,
        departmentId: issue.department_id,
        summary: `Verified complaint ${issue.complaint_reference} (${issue.status} -> Verified).`,
        metadata: {
          previous_status: issue.status,
          new_status: ISSUE_STATUSES.VERIFIED,
          remarks: cleanRemarks,
        },
        ipAddress,
      },
      client
    );
  });
  return getAdminIssueDetail(issueId, adminUser);
};

/**
 * Super Administrator assigns a complaint to an active department and an active department_admin
 * belonging to that department.
 * Integrates Feature 15 (SLA recalculation) and Feature 16 (Workload suggestion metadata).
 */
const assignIssueToDepartment = async ({
  issueId,
  adminUser,
  departmentId,
  assignedAdminId = null,
  remarks = null,
  requireAdmin = false,
  ipAddress = null,
}) => {
  await withTransaction(async (client) => {
    const issueRes = await client.query('SELECT * FROM issues WHERE id = $1 LIMIT 1', [issueId]);
    if (issueRes.rows.length === 0) {
      throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
    }

    const issue = issueRes.rows[0];
    if ([ISSUE_STATUSES.CLOSED, ISSUE_STATUSES.REJECTED].includes(issue.status)) {
      throw new AppError(
        `Cannot assign a complaint that is already "${issue.status}".`,
        400,
        'ISSUE_ALREADY_TERMINAL'
      );
    }

    const deptRes = await client.query(
      'SELECT * FROM departments WHERE id = $1 AND is_active = TRUE LIMIT 1',
      [departmentId]
    );
    if (deptRes.rows.length === 0) {
      throw new AppError(
        'Target department does not exist or is inactive.',
        404,
        'DEPARTMENT_NOT_FOUND'
      );
    }
    const department = deptRes.rows[0];

    // Feature 16: Compute workload recommendation snapshot
    const workloadSnapshot = await getDepartmentAdminWorkloadSnapshot(department.id, client);

    let effectiveAssignedAdminId = assignedAdminId;
    if (!effectiveAssignedAdminId && !requireAdmin && workloadSnapshot.recommended_assignee) {
      effectiveAssignedAdminId = workloadSnapshot.recommended_assignee.user_id;
    }

    if (requireAdmin && !effectiveAssignedAdminId) {
      throw new AppError(
        'assigned_admin_id is required when assigning a complaint.',
        400,
        'ASSIGNED_ADMIN_REQUIRED'
      );
    }

    let assignedAdmin = null;
    if (effectiveAssignedAdminId) {
      const adminRes = await client.query(
        'SELECT id, name, email, role, department_id, is_active FROM users WHERE id = $1 LIMIT 1',
        [effectiveAssignedAdminId]
      );

      if (adminRes.rows.length === 0) {
        throw new AppError(
          'Selected department administrator does not exist.',
          404,
          'DEPARTMENT_ADMIN_NOT_FOUND'
        );
      }

      assignedAdmin = adminRes.rows[0];
      if (!assignedAdmin.is_active) {
        throw new AppError(
          'Cannot assign complaint to a deactivated administrator account.',
          400,
          'DEPARTMENT_ADMIN_INACTIVE'
        );
      }
      if (assignedAdmin.role !== 'department_admin') {
        throw new AppError(
          'Target assignee must have the department_admin role.',
          400,
          'INVALID_ASSIGNEE_ROLE'
        );
      }
      if (Number(assignedAdmin.department_id) !== Number(department.id)) {
        throw new AppError(
          `Administrator "${assignedAdmin.name}" does not belong to department "${department.name}".`,
          400,
          'DEPARTMENT_ADMIN_MISMATCH'
        );
      }
    }

    const suggestionMetadata = {
      recommended_user_id: workloadSnapshot.recommended_assignee
        ? workloadSnapshot.recommended_assignee.user_id
        : null,
      recommended_name: workloadSnapshot.recommended_assignee
        ? workloadSnapshot.recommended_assignee.name
        : null,
      recommended_workload_score: workloadSnapshot.recommended_assignee
        ? workloadSnapshot.recommended_assignee.workload_score
        : null,
      selected_user_id: assignedAdmin ? assignedAdmin.id : null,
      used_recommendation: Boolean(
        assignedAdmin &&
          workloadSnapshot.recommended_assignee &&
          Number(assignedAdmin.id) === Number(workloadSnapshot.recommended_assignee.user_id)
      ),
    };

    await client.query(
      `UPDATE issue_assignments
       SET is_active = FALSE,
           unassigned_at = NOW()
       WHERE issue_id = $1 AND is_active = TRUE`,
      [issueId]
    );

    await client.query(
      `INSERT INTO issue_assignments (
         issue_id,
         department_id,
         assigned_by,
         assigned_to_user_id,
         remarks,
         is_active,
         assignment_type,
         previous_department_id,
         previous_assigned_to_user_id,
         suggestion_metadata
       )
       VALUES ($1, $2, $3, $4, $5, TRUE, 'initial', $6, $7, $8)`,
      [
        issueId,
        department.id,
        adminUser.id,
        assignedAdmin ? assignedAdmin.id : null,
        remarks ? String(remarks).trim() : null,
        issue.department_id || null,
        issue.assigned_admin_id || null,
        JSON.stringify(suggestionMetadata),
      ]
    );

    const nextStatus = [ISSUE_STATUSES.PENDING, ISSUE_STATUSES.VERIFIED, ISSUE_STATUSES.ESCALATED].includes(
      issue.status
    )
      ? ISSUE_STATUSES.ASSIGNED
      : issue.status;

    const cleanRemarks = remarks
      ? String(remarks).trim()
      : `Assigned to ${department.name}${assignedAdmin ? ` (${assignedAdmin.name})` : ''}.`;

    await client.query(
      `UPDATE issues
       SET department_id = $1,
           assigned_department = $2,
           assigned_by = $3,
           assigned_admin_id = $4,
           status = $5,
           verified_at = COALESCE(verified_at, NOW()),
           verified_by = COALESCE(verified_by, $3),
           assigned_at = COALESCE(assigned_at, NOW()),
           first_response_at = COALESCE(first_response_at, NOW()),
           admin_remarks = COALESCE($6, admin_remarks),
           updated_at = NOW()
       WHERE id = $7`,
      [
        department.id,
        department.name,
        adminUser.id,
        assignedAdmin ? assignedAdmin.id : null,
        nextStatus,
        cleanRemarks,
        issueId,
      ]
    );

    if (nextStatus !== issue.status) {
      await client.query(
        `INSERT INTO issue_status_history (
           issue_id, previous_status, new_status, updated_by, remarks
         )
         VALUES ($1, $2, $3, $4, $5)`,
        [issueId, issue.status, nextStatus, adminUser.id, cleanRemarks]
      );
    }

    // Feature 15: Recalculate SLA policy for the assigned department
    await attachOrUpdateIssueSla(
      issueId,
      {
        departmentId: department.id,
        categoryId: issue.category_id,
        severityLevel: issue.severity_level,
        referenceTimestamp: issue.submitted_at,
      },
      client
    );

    if (issue.status === ISSUE_STATUSES.PENDING) {
      await awardContributionPoints(
        {
          userId: issue.user_id,
          actionCode: 'ISSUE_VERIFIED',
          issueId: issue.id,
          referenceKey: `issue_verified:${issue.id}`,
          reason: `Complaint ${issue.complaint_reference} verified and assigned to ${department.name}`,
          awardedBy: adminUser.id,
        },
        client
      );
    }

    const notif = buildStatusNotification(issue, nextStatus, cleanRemarks, department.name);
    await createNotification(
      {
        userId: issue.user_id,
        issueId: issue.id,
        title: notif.title,
        message: notif.message,
        type: 'department_assigned',
      },
      client
    );

    if (assignedAdmin) {
      await createNotification(
        {
          userId: assignedAdmin.id,
          issueId: issue.id,
          title: `New Complaint Assigned: ${issue.complaint_reference}`,
          message: `Complaint "${issue.title}" (${issue.complaint_reference}) has been assigned to you in ${department.name}.`,
          type: 'department_assigned',
        },
        client
      );
    }

    await notifySubscribersForIssueEvent(
      { ...issue, department_id: department.id },
      {
        eventType: 'status_change',
        title: `Complaint Assigned to ${department.name}`,
        message: `Complaint ${issue.complaint_reference} ("${issue.title}") has been assigned to ${department.name}.`,
        excludeUserIds: [
          issue.user_id,
          adminUser.id,
          assignedAdmin ? assignedAdmin.id : null,
        ].filter(Boolean),
      },
      client
    );

    await recordAuditLog(
      {
        actorUserId: adminUser.id,
        actorRole: adminUser.role,
        action: 'ISSUE_ASSIGNED',
        targetType: 'issue',
        targetId: issueId,
        departmentId: department.id,
        summary: `Assigned complaint ${issue.complaint_reference} to ${department.name}${assignedAdmin ? ` (${assignedAdmin.name})` : ''}.`,
        metadata: {
          previous_status: issue.status,
          new_status: nextStatus,
          department_id: department.id,
          department_name: department.name,
          assigned_admin_id: assignedAdmin ? assignedAdmin.id : null,
          workload_suggestion: suggestionMetadata,
          remarks: cleanRemarks,
        },
        ipAddress,
      },
      client
    );
  });
  return getAdminIssueDetail(issueId, adminUser);
};

/**
 * Super Administrator atomically reassigns a complaint across departments/admins with a mandatory reason.
 */
const reassignIssue = async ({
  issueId,
  adminUser,
  departmentId,
  assignedAdminId,
  reason,
  remarks = null,
  ipAddress = null,
}) => {
  await withTransaction(async (client) => {
    const cleanReason = String(reason || '').trim();
    if (cleanReason.length < 3) {
      throw new AppError(
        'A reassignment reason of at least 3 characters is required.',
        400,
        'REASSIGNMENT_REASON_REQUIRED'
      );
    }

    const issueRes = await client.query('SELECT * FROM issues WHERE id = $1 LIMIT 1', [issueId]);
    if (issueRes.rows.length === 0) {
      throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
    }

    const issue = issueRes.rows[0];
    if ([ISSUE_STATUSES.CLOSED, ISSUE_STATUSES.REJECTED].includes(issue.status)) {
      throw new AppError(
        `Cannot reassign a complaint that is already "${issue.status}".`,
        400,
        'ISSUE_ALREADY_TERMINAL'
      );
    }

    const deptRes = await client.query(
      'SELECT * FROM departments WHERE id = $1 AND is_active = TRUE LIMIT 1',
      [departmentId]
    );
    if (deptRes.rows.length === 0) {
      throw new AppError(
        'Target department does not exist or is inactive.',
        404,
        'DEPARTMENT_NOT_FOUND'
      );
    }
    const department = deptRes.rows[0];

    const adminRes = await client.query(
      'SELECT id, name, email, role, department_id, is_active FROM users WHERE id = $1 LIMIT 1',
      [assignedAdminId]
    );
    if (adminRes.rows.length === 0) {
      throw new AppError(
        'Target department administrator does not exist.',
        404,
        'DEPARTMENT_ADMIN_NOT_FOUND'
      );
    }

    const assignedAdmin = adminRes.rows[0];
    if (!assignedAdmin.is_active) {
      throw new AppError(
        'Cannot reassign complaint to a deactivated administrator account.',
        400,
        'DEPARTMENT_ADMIN_INACTIVE'
      );
    }
    if (assignedAdmin.role !== 'department_admin') {
      throw new AppError(
        'Target assignee must have the department_admin role.',
        400,
        'INVALID_ASSIGNEE_ROLE'
      );
    }
    if (Number(assignedAdmin.department_id) !== Number(department.id)) {
      throw new AppError(
        `Administrator "${assignedAdmin.name}" does not belong to department "${department.name}".`,
        400,
        'DEPARTMENT_ADMIN_MISMATCH'
      );
    }

    const workloadSnapshot = await getDepartmentAdminWorkloadSnapshot(department.id, client);
    const suggestionMetadata = {
      recommended_user_id: workloadSnapshot.recommended_assignee
        ? workloadSnapshot.recommended_assignee.user_id
        : null,
      selected_user_id: assignedAdmin.id,
      used_recommendation: Boolean(
        workloadSnapshot.recommended_assignee &&
          Number(assignedAdmin.id) === Number(workloadSnapshot.recommended_assignee.user_id)
      ),
    };

    await client.query(
      `UPDATE issue_assignments
       SET is_active = FALSE,
           unassigned_at = NOW()
       WHERE issue_id = $1 AND is_active = TRUE`,
      [issueId]
    );

    await client.query(
      `INSERT INTO issue_assignments (
         issue_id,
         department_id,
         assigned_by,
         assigned_to_user_id,
         remarks,
         is_active,
         assignment_type,
         previous_department_id,
         previous_assigned_to_user_id,
         reason,
         suggestion_metadata
       )
       VALUES ($1, $2, $3, $4, $5, TRUE, 'reassignment', $6, $7, $8, $9)`,
      [
        issueId,
        department.id,
        adminUser.id,
        assignedAdmin.id,
        remarks ? String(remarks).trim() : cleanReason,
        issue.department_id || null,
        issue.assigned_admin_id || null,
        cleanReason,
        JSON.stringify(suggestionMetadata),
      ]
    );

    const nextStatus = ISSUE_STATUSES.ASSIGNED;
    const historyNote = `Reassigned to ${department.name} (${assignedAdmin.name}). Reason: ${cleanReason}${remarks ? ` | Remarks: ${String(remarks).trim()}` : ''}`;

    await client.query(
      `UPDATE issues
       SET department_id = $1,
           assigned_department = $2,
           assigned_by = $3,
           assigned_admin_id = $4,
           status = $5,
           verified_at = COALESCE(verified_at, NOW()),
           verified_by = COALESCE(verified_by, $3),
           assigned_at = NOW(),
           admin_remarks = $6,
           updated_at = NOW()
       WHERE id = $7`,
      [
        department.id,
        department.name,
        adminUser.id,
        assignedAdmin.id,
        nextStatus,
        historyNote,
        issueId,
      ]
    );

    await client.query(
      `INSERT INTO issue_status_history (
         issue_id, previous_status, new_status, updated_by, remarks
       )
       VALUES ($1, $2, $3, $4, $5)`,
      [issueId, issue.status, nextStatus, adminUser.id, historyNote]
    );

    await attachOrUpdateIssueSla(
      issueId,
      {
        departmentId: department.id,
        categoryId: issue.category_id,
        severityLevel: issue.severity_level,
        referenceTimestamp: issue.submitted_at,
      },
      client
    );

    await createNotification(
      {
        userId: issue.user_id,
        issueId: issue.id,
        title: `Complaint Reassigned: ${issue.complaint_reference}`,
        message: `Your complaint "${issue.title}" has been reassigned to ${department.name}. Reason: ${cleanReason}`,
        type: 'department_assigned',
      },
      client
    );

    await createNotification(
      {
        userId: assignedAdmin.id,
        issueId: issue.id,
        title: `Complaint Reassigned to You: ${issue.complaint_reference}`,
        message: `Complaint "${issue.title}" (${issue.complaint_reference}) has been reassigned to you in ${department.name}. Reason: ${cleanReason}`,
        type: 'department_assigned',
      },
      client
    );

    if (
      issue.assigned_admin_id &&
      Number(issue.assigned_admin_id) !== Number(assignedAdmin.id)
    ) {
      await createNotification(
        {
          userId: issue.assigned_admin_id,
          issueId: issue.id,
          title: `Complaint Reassigned Away: ${issue.complaint_reference}`,
          message: `Complaint "${issue.title}" (${issue.complaint_reference}) has been reassigned to ${department.name} (${assignedAdmin.name}). Reason: ${cleanReason}`,
          type: 'department_assigned',
        },
        client
      );
    }

    await recordAuditLog(
      {
        actorUserId: adminUser.id,
        actorRole: adminUser.role,
        action: 'ISSUE_REASSIGNED',
        targetType: 'issue',
        targetId: issueId,
        departmentId: department.id,
        summary: `Reassigned complaint ${issue.complaint_reference} to ${department.name} (${assignedAdmin.name}).`,
        metadata: {
          previous_department_id: issue.department_id,
          new_department_id: department.id,
          previous_assigned_admin_id: issue.assigned_admin_id,
          new_assigned_admin_id: assignedAdmin.id,
          previous_status: issue.status,
          new_status: nextStatus,
          reason: cleanReason,
          remarks: remarks ? String(remarks).trim() : null,
        },
        ipAddress,
      },
      client
    );
  });
  return getAdminIssueDetail(issueId, adminUser);
};

/**
 * Super Administrator rejects a complaint with a mandatory reason.
 * Reverses any contribution points awarded on that complaint.
 */
const rejectIssue = async ({ issueId, adminUser, reason, ipAddress = null }) => {
  await withTransaction(async (client) => {
    const cleanReason = String(reason || '').trim();
    if (cleanReason.length < 3) {
      throw new AppError(
        'A rejection reason of at least 3 characters is required.',
        400,
        'REJECTION_REASON_REQUIRED'
      );
    }

    const issueRes = await client.query('SELECT * FROM issues WHERE id = $1 LIMIT 1', [issueId]);
    if (issueRes.rows.length === 0) {
      throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
    }

    const issue = issueRes.rows[0];
    if (!canRoleTransition(adminUser.role, issue.status, ISSUE_STATUSES.REJECTED)) {
      throw new AppError(
        `Cannot reject a complaint currently in "${issue.status}" status.`,
        400,
        'INVALID_STATUS_TRANSITION'
      );
    }

    await client.query(
      `UPDATE issues
       SET status = $1,
           admin_remarks = $2,
           updated_at = NOW()
       WHERE id = $3`,
      [ISSUE_STATUSES.REJECTED, cleanReason, issueId]
    );

    await client.query(
      `INSERT INTO issue_status_history (
         issue_id, previous_status, new_status, updated_by, remarks
       )
       VALUES ($1, $2, $3, $4, $5)`,
      [issueId, issue.status, ISSUE_STATUSES.REJECTED, adminUser.id, cleanReason]
    );

    await reverseContributionPointsByReference(
      {
        issueId: issue.id,
        userId: issue.user_id,
        reversedBy: adminUser.id,
        reversalReason: `Complaint rejected by Super Administrator: ${cleanReason}`,
      },
      client
    );

    const notif = buildStatusNotification(issue, ISSUE_STATUSES.REJECTED, cleanReason);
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

    await recordAuditLog(
      {
        actorUserId: adminUser.id,
        actorRole: adminUser.role,
        action: 'ISSUE_REJECTED',
        targetType: 'issue',
        targetId: issueId,
        departmentId: issue.department_id,
        summary: `Rejected complaint ${issue.complaint_reference}. Reason: ${cleanReason}`,
        metadata: {
          previous_status: issue.status,
          new_status: ISSUE_STATUSES.REJECTED,
          reason: cleanReason,
        },
        ipAddress,
      },
      client
    );
  });
  return getAdminIssueDetail(issueId, adminUser);
};

/**
 * Department Administrator (or Super Administrator) transitions an Assigned complaint to In Progress.
 */
const startDepartmentWork = async ({ issueId, adminUser, remarks = null, ipAddress = null }) => {
  await withTransaction(async (client) => {
    const issueRes = await client.query('SELECT * FROM issues WHERE id = $1 LIMIT 1', [issueId]);
    if (issueRes.rows.length === 0) {
      throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
    }

    const issue = issueRes.rows[0];
    assertDepartmentScope(adminUser, issue);

    if (!canRoleTransition(adminUser.role, issue.status, ISSUE_STATUSES.IN_PROGRESS)) {
      throw new AppError(
        `Cannot transition complaint from "${issue.status}" to "In Progress".`,
        400,
        'INVALID_STATUS_TRANSITION'
      );
    }

    const cleanRemarks = remarks
      ? String(remarks).trim()
      : 'Department started field work on the complaint.';

    await client.query(
      `UPDATE issues
       SET status = $1,
           in_progress_at = COALESCE(in_progress_at, NOW()),
           first_response_at = COALESCE(first_response_at, NOW()),
           admin_remarks = COALESCE($2, admin_remarks),
           updated_at = NOW()
       WHERE id = $3`,
      [ISSUE_STATUSES.IN_PROGRESS, cleanRemarks, issueId]
    );

    await client.query(
      `INSERT INTO issue_status_history (
         issue_id, previous_status, new_status, updated_by, remarks
       )
       VALUES ($1, $2, $3, $4, $5)`,
      [issueId, issue.status, ISSUE_STATUSES.IN_PROGRESS, adminUser.id, cleanRemarks]
    );

    const notif = buildStatusNotification(
      issue,
      ISSUE_STATUSES.IN_PROGRESS,
      cleanRemarks,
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
        eventType: 'status_change',
        title: `Work Started: ${issue.complaint_reference}`,
        message: `Work has started on complaint "${issue.title}".`,
        excludeUserIds: [issue.user_id, adminUser.id],
      },
      client
    );

    await recordAuditLog(
      {
        actorUserId: adminUser.id,
        actorRole: adminUser.role,
        action: 'ISSUE_IN_PROGRESS',
        targetType: 'issue',
        targetId: issueId,
        departmentId: issue.department_id,
        summary: `Marked complaint ${issue.complaint_reference} as In Progress.`,
        metadata: {
          previous_status: issue.status,
          new_status: ISSUE_STATUSES.IN_PROGRESS,
          remarks: cleanRemarks,
        },
        ipAddress,
      },
      client
    );
  });
  return getAdminIssueDetail(issueId, adminUser);
};

/**
 * Department Administrator escalates an assigned complaint to the Super Administrator with a mandatory reason.
 */
const escalateAssignedIssue = async ({ issueId, adminUser, reason, ipAddress = null }) => {
  await withTransaction(async (client) => {
    const cleanReason = String(reason || '').trim();
    if (cleanReason.length < 5) {
      throw new AppError(
        'An escalation reason of at least 5 characters is required.',
        400,
        'ESCALATION_REASON_REQUIRED'
      );
    }

    const issueRes = await client.query('SELECT * FROM issues WHERE id = $1 LIMIT 1', [issueId]);
    if (issueRes.rows.length === 0) {
      throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
    }

    const issue = issueRes.rows[0];
    assertDepartmentScope(adminUser, issue);

    if (!canRoleTransition(adminUser.role, issue.status, ISSUE_STATUSES.ESCALATED)) {
      throw new AppError(
        `Cannot escalate complaint from "${issue.status}" status.`,
        400,
        'INVALID_STATUS_TRANSITION'
      );
    }

    const maxLevelRes = await client.query(
      'SELECT COALESCE(MAX(escalation_level), 0)::INTEGER AS max_lvl FROM escalation_logs WHERE issue_id = $1',
      [issueId]
    );
    const nextLevel = maxLevelRes.rows[0].max_lvl + 1;

    await client.query(
      `UPDATE issues
       SET status = $1,
           admin_remarks = $2,
           updated_at = NOW()
       WHERE id = $3`,
      [ISSUE_STATUSES.ESCALATED, cleanReason, issueId]
    );

    await client.query(
      `INSERT INTO issue_status_history (
         issue_id, previous_status, new_status, updated_by, remarks
       )
       VALUES ($1, $2, $3, $4, $5)`,
      [
        issueId,
        issue.status,
        ISSUE_STATUSES.ESCALATED,
        adminUser.id,
        `Escalated to Super Administrator (Level ${nextLevel}): ${cleanReason}`,
      ]
    );

    await client.query(
      `INSERT INTO escalation_logs (issue_id, escalation_reason, escalation_level)
       VALUES ($1, $2, $3)`,
      [
        issueId,
        `Department Administrator (${adminUser.name}) escalated ${issue.complaint_reference}: ${cleanReason}`,
        nextLevel,
      ]
    );

    const superAdminsRes = await client.query(
      `SELECT id FROM users WHERE role = 'super_admin' AND is_active = TRUE`
    );

    for (const sa of superAdminsRes.rows) {
      await createNotification(
        {
          userId: sa.id,
          issueId: issue.id,
          title: `Department Escalation (Level ${nextLevel}): ${issue.complaint_reference}`,
          message: `Department Administrator ${adminUser.name} escalated "${issue.title}" (${issue.complaint_reference}): ${cleanReason}`,
          type: 'escalation_alert',
        },
        client
      );
    }

    await createNotification(
      {
        userId: issue.user_id,
        issueId: issue.id,
        title: `Complaint Escalated for Review: ${issue.complaint_reference}`,
        message: `Your complaint "${issue.title}" has been escalated to the Super Administrator for review. Reason: ${cleanReason}`,
        type: 'escalation_alert',
      },
      client
    );

    await recordAuditLog(
      {
        actorUserId: adminUser.id,
        actorRole: adminUser.role,
        action: 'ISSUE_ESCALATED_BY_DEPT_ADMIN',
        targetType: 'issue',
        targetId: issueId,
        departmentId: issue.department_id,
        summary: `Escalated complaint ${issue.complaint_reference} to Super Administrator (Level ${nextLevel}).`,
        metadata: {
          previous_status: issue.status,
          new_status: ISSUE_STATUSES.ESCALATED,
          escalation_level: nextLevel,
          reason: cleanReason,
        },
        ipAddress,
      },
      client
    );
  });
  return getAdminIssueDetail(issueId, adminUser);
};

/**
 * Backward-compatible status update endpoint (/api/admin/issues/:id/status).
 */
const updateIssueStatus = async ({
  issueId,
  adminUser,
  newStatus,
  remarks = null,
  assignedDepartment = null,
  departmentId = null,
  assignedAdminId = null,
  ipAddress = null,
}) => {
  if (newStatus === ISSUE_STATUSES.VERIFIED) {
    if (!isSuperAdmin(adminUser)) {
      throw new AppError(
        'Only a Super Administrator can verify complaints.',
        403,
        'FORBIDDEN'
      );
    }
    return verifyIssue({ issueId, adminUser, remarks, ipAddress });
  }

  if (newStatus === ISSUE_STATUSES.REJECTED) {
    if (!isSuperAdmin(adminUser)) {
      throw new AppError(
        'Only a Super Administrator can reject complaints.',
        403,
        'FORBIDDEN'
      );
    }
    return rejectIssue({
      issueId,
      adminUser,
      reason: remarks || 'Complaint rejected by Super Administrator.',
      ipAddress,
    });
  }

  if (newStatus === ISSUE_STATUSES.ASSIGNED && departmentId) {
    if (!isSuperAdmin(adminUser)) {
      throw new AppError(
        'Only a Super Administrator can assign complaints to departments.',
        403,
        'FORBIDDEN'
      );
    }
    return assignIssueToDepartment({
      issueId,
      adminUser,
      departmentId: Number(departmentId),
      assignedAdminId: assignedAdminId ? Number(assignedAdminId) : null,
      remarks,
      requireAdmin: false,
      ipAddress,
    });
  }

  if (newStatus === ISSUE_STATUSES.IN_PROGRESS) {
    return startDepartmentWork({ issueId, adminUser, remarks, ipAddress });
  }

  if (newStatus === ISSUE_STATUSES.ESCALATED && isDepartmentAdmin(adminUser)) {
    return escalateAssignedIssue({
      issueId,
      adminUser,
      reason: remarks || 'Escalated to Super Administrator for review.',
      ipAddress,
    });
  }

  await withTransaction(async (client) => {
    const issueRes = await client.query('SELECT * FROM issues WHERE id = $1 LIMIT 1', [issueId]);
    if (issueRes.rows.length === 0) {
      throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
    }

    const issue = issueRes.rows[0];
    assertDepartmentScope(adminUser, issue);

    if (!canRoleTransition(adminUser.role, issue.status, newStatus)) {
      throw new AppError(
        `Role "${adminUser.role}" cannot transition complaint from "${issue.status}" to "${newStatus}".`,
        400,
        'INVALID_STATUS_TRANSITION'
      );
    }

    let resolvedDeptId = issue.department_id;
    let resolvedDeptName = assignedDepartment || issue.assigned_department;

    if (departmentId && isSuperAdmin(adminUser)) {
      const deptRes = await client.query(
        'SELECT id, name FROM departments WHERE id = $1 AND is_active = TRUE LIMIT 1',
        [Number(departmentId)]
      );
      if (deptRes.rows.length === 0) {
        throw new AppError('Department not found or inactive.', 404, 'DEPARTMENT_NOT_FOUND');
      }
      resolvedDeptId = deptRes.rows[0].id;
      resolvedDeptName = deptRes.rows[0].name;
    }

    const cleanRemarks = remarks ? String(remarks).trim() : null;

    await client.query(
      `UPDATE issues
       SET status = $1::VARCHAR,
           department_id = $2,
           assigned_department = $3,
           admin_remarks = COALESCE($4, admin_remarks),
           verified_at = CASE WHEN $1::VARCHAR = 'Verified' THEN COALESCE(verified_at, NOW()) ELSE verified_at END,
           assigned_at = CASE WHEN $1::VARCHAR = 'Assigned' THEN COALESCE(assigned_at, NOW()) ELSE assigned_at END,
           in_progress_at = CASE WHEN $1::VARCHAR = 'In Progress' THEN COALESCE(in_progress_at, NOW()) ELSE in_progress_at END,
           resolved_at = CASE WHEN $1::VARCHAR = 'Resolved' THEN COALESCE(resolved_at, NOW()) ELSE resolved_at END,
           closed_at = CASE WHEN $1::VARCHAR = 'Closed' THEN COALESCE(closed_at, NOW()) ELSE closed_at END,
           updated_at = NOW()
       WHERE id = $5`,
      [newStatus, resolvedDeptId, resolvedDeptName, cleanRemarks, issueId]
    );

    await client.query(
      `INSERT INTO issue_status_history (
         issue_id, previous_status, new_status, updated_by, remarks
       )
       VALUES ($1, $2, $3, $4, $5)`,
      [
        issueId,
        issue.status,
        newStatus,
        adminUser.id,
        cleanRemarks || `Status updated to "${newStatus}".`,
      ]
    );

    if (newStatus === ISSUE_STATUSES.ESCALATED) {
      const maxLevelRes = await client.query(
        'SELECT COALESCE(MAX(escalation_level), 0)::INTEGER AS max_lvl FROM escalation_logs WHERE issue_id = $1',
        [issueId]
      );
      await client.query(
        `INSERT INTO escalation_logs (issue_id, escalation_reason, escalation_level)
         VALUES ($1, $2, $3)`,
        [
          issueId,
          cleanRemarks || `Escalated by ${adminUser.role}.`,
          maxLevelRes.rows[0].max_lvl + 1,
        ]
      );
    }

    const notif = buildStatusNotification(issue, newStatus, cleanRemarks, resolvedDeptName);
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
        eventType: [ISSUE_STATUSES.RESOLVED, ISSUE_STATUSES.CLOSED].includes(newStatus)
          ? 'resolution'
          : 'status_change',
        title: `Complaint Status Updated: ${newStatus}`,
        message: `Complaint ${issue.complaint_reference} ("${issue.title}") is now ${newStatus}.`,
        excludeUserIds: [issue.user_id, adminUser.id],
      },
      client
    );

    await recordAuditLog(
      {
        actorUserId: adminUser.id,
        actorRole: adminUser.role,
        action: `ISSUE_STATUS_${newStatus.toUpperCase().replace(/\s+/g, '_')}`,
        targetType: 'issue',
        targetId: issueId,
        departmentId: resolvedDeptId,
        summary: `Updated complaint ${issue.complaint_reference} status (${issue.status} -> ${newStatus}).`,
        metadata: {
          previous_status: issue.status,
          new_status: newStatus,
          remarks: cleanRemarks,
        },
        ipAddress,
      },
      client
    );
  });
  return getAdminIssueDetail(issueId, adminUser);
};

const updateIssuePriorityFactors = async ({
  issueId,
  adminUser,
  severityLevel = undefined,
  publicSafetyImpact = undefined,
  remarks = null,
  ipAddress = null,
}) =>
  withTransaction(async (client) => {
    const issueRes = await client.query('SELECT * FROM issues WHERE id = $1 LIMIT 1', [issueId]);
    if (issueRes.rows.length === 0) {
      throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
    }

    const issue = issueRes.rows[0];
    assertDepartmentScope(adminUser, issue);

    const nextSeverity = severityLevel || issue.severity_level;
    const nextSafety =
      publicSafetyImpact !== undefined ? Number(publicSafetyImpact) : issue.public_safety_impact;

    await client.query(
      `UPDATE issues
       SET severity_level = $1,
           public_safety_impact = $2,
           admin_remarks = COALESCE($3, admin_remarks),
           updated_at = NOW()
       WHERE id = $4`,
      [nextSeverity, nextSafety, remarks ? String(remarks).trim() : null, issueId]
    );

    const recalculated = await recalculateIssuePriority(issueId, client);

    await attachOrUpdateIssueSla(
      issueId,
      {
        departmentId: issue.department_id,
        categoryId: issue.category_id,
        severityLevel: nextSeverity,
        referenceTimestamp: issue.submitted_at,
      },
      client
    );

    await recordAuditLog(
      {
        actorUserId: adminUser.id,
        actorRole: adminUser.role,
        action: 'ISSUE_PRIORITY_UPDATED',
        targetType: 'issue',
        targetId: issueId,
        departmentId: issue.department_id,
        summary: `Updated priority factors for complaint ${issue.complaint_reference} -> ${recalculated.priority_level} (${recalculated.priority_score}).`,
        metadata: {
          severity_level: nextSeverity,
          public_safety_impact: nextSafety,
          priority_score: recalculated.priority_score,
          priority_level: recalculated.priority_level,
          remarks: remarks ? String(remarks).trim() : null,
        },
        ipAddress,
      },
      client
    );

    return recalculated;
  });

const getOverdueIssues = async (adminUser, queryParams = {}) => {
  const page = Math.max(1, Number(queryParams.page) || 1);
  const limit = Math.min(100, Math.max(1, Number(queryParams.limit) || 20));
  const offset = (page - 1) * limit;
  const escalationHours = await getEscalationHours();

  const conditions = [
    `i.status = ANY($1::text[])`,
    `(i.sla_status = 'breached' OR (i.resolution_due_at IS NOT NULL AND i.resolution_due_at < NOW()) OR i.submitted_at <= NOW() - (COALESCE(d.sla_hours, $2) * INTERVAL '1 hour'))`,
  ];
  const params = [ACTIVE_UNRESOLVED_STATUSES, escalationHours];

  if (isDepartmentAdmin(adminUser)) {
    params.push(Number(adminUser.department_id));
    conditions.push(`i.department_id = $${params.length}`);
  } else if (queryParams.department_id) {
    params.push(Number(queryParams.department_id));
    conditions.push(`i.department_id = $${params.length}`);
  }

  const whereClause = `WHERE ${conditions.join(' AND ')}`;

  const countRes = await query(
    `SELECT COUNT(*)::INTEGER AS total
     FROM issues i
     LEFT JOIN departments d ON d.id = i.department_id
     ${whereClause}`,
    params
  );

  const listParams = [...params, limit, offset];
  const { rows } = await query(
    `SELECT
       i.*,
       c.category_name,
       d.name AS department_name,
       d.code AS department_code,
       d.sla_hours AS department_sla_hours,
       u.name AS reporter_name,
       ROUND((EXTRACT(EPOCH FROM (NOW() - i.submitted_at)) / 3600.0)::NUMERIC, 1) AS hours_open
     FROM issues i
     INNER JOIN categories c ON c.id = i.category_id
     INNER JOIN users u ON u.id = i.user_id
     LEFT JOIN departments d ON d.id = i.department_id
     ${whereClause}
     ORDER BY i.priority_score DESC, i.submitted_at ASC
     LIMIT $${params.length + 1} OFFSET $${params.length + 2}`,
    listParams
  );

  return {
    escalation_threshold_hours: escalationHours,
    items: rows.map((row) => ({
      ...formatIssueRow(row),
      hours_open: Number(row.hours_open),
    })),
    pagination: { page, limit, total: countRes.rows[0].total },
  };
};

const getEscalatedIssues = async (adminUser, queryParams = {}) => {
  const page = Math.max(1, Number(queryParams.page) || 1);
  const limit = Math.min(100, Math.max(1, Number(queryParams.limit) || 20));
  const offset = (page - 1) * limit;

  const conditions = [`(i.status = 'Escalated' OR el.escalation_count > 0)`];
  const params = [];

  if (isDepartmentAdmin(adminUser)) {
    params.push(Number(adminUser.department_id));
    conditions.push(`i.department_id = $${params.length}`);
  } else if (queryParams.department_id) {
    params.push(Number(queryParams.department_id));
    conditions.push(`i.department_id = $${params.length}`);
  }

  const whereClause = `WHERE ${conditions.join(' AND ')}`;

  const baseCte = `
    WITH el AS (
      SELECT
        issue_id,
        COUNT(*)::INTEGER AS escalation_count,
        MAX(escalation_level)::INTEGER AS max_escalation_level,
        MAX(escalated_at) AS last_escalated_at
      FROM escalation_logs
      GROUP BY issue_id
    )
  `;

  const countRes = await query(
    `${baseCte}
     SELECT COUNT(*)::INTEGER AS total
     FROM issues i
     LEFT JOIN el ON el.issue_id = i.id
     ${whereClause}`,
    params
  );

  const listParams = [...params, limit, offset];
  const { rows } = await query(
    `${baseCte}
     SELECT
       i.*,
       c.category_name,
       d.name AS department_name,
       d.code AS department_code,
       u.name AS reporter_name,
       COALESCE(el.escalation_count, 0) AS escalation_count,
       COALESCE(el.max_escalation_level, 0) AS max_escalation_level,
       el.last_escalated_at
     FROM issues i
     INNER JOIN categories c ON c.id = i.category_id
     INNER JOIN users u ON u.id = i.user_id
     LEFT JOIN departments d ON d.id = i.department_id
     LEFT JOIN el ON el.issue_id = i.id
     ${whereClause}
     ORDER BY COALESCE(el.last_escalated_at, i.updated_at) DESC
     LIMIT $${params.length + 1} OFFSET $${params.length + 2}`,
    listParams
  );

  return {
    items: rows.map(formatIssueRow),
    pagination: { page, limit, total: countRes.rows[0].total },
  };
};

module.exports = {
  getDashboardStats,
  listAdminIssues,
  listUnassignedIssues,
  getAdminIssueDetail,
  verifyIssue,
  assignIssueToDepartment,
  reassignIssue,
  rejectIssue,
  startDepartmentWork,
  escalateAssignedIssue,
  updateIssueStatus,
  updateIssuePriorityFactors,
  getOverdueIssues,
  getEscalatedIssues,
};
