const db = require('../config/db');
const env = require('../config/env');
const { AppError } = require('../utils/response');
const auditService = require('./auditService');
const notificationService = require('./notificationService');

const normalizeSeverityLevel = (severityLevel) => {
  if (!severityLevel) return 'Medium';
  const map = {
    low: 'Low',
    medium: 'Medium',
    high: 'High',
    critical: 'Critical',
  };
  return map[String(severityLevel).trim().toLowerCase()] || 'Medium';
};

const resolveSlaPolicyForIssue = async (
  { departmentId = null, categoryId = null, severityLevel = null },
  executor = db
) => {
  const normSeverity = severityLevel ? normalizeSeverityLevel(severityLevel) : null;
  const result = await executor.query(
    `SELECT *
     FROM sla_policies
     WHERE is_active = TRUE
       AND (department_id IS NULL OR department_id = $1)
       AND (category_id IS NULL OR category_id = $2)
       AND (severity_level IS NULL OR severity_level = $3)
     ORDER BY
       (CASE WHEN department_id IS NOT NULL THEN 4 ELSE 0 END +
        CASE WHEN category_id IS NOT NULL THEN 2 ELSE 0 END +
        CASE WHEN severity_level IS NOT NULL THEN 1 ELSE 0 END) DESC,
       resolution_hours ASC
     LIMIT 1`,
    [departmentId || null, categoryId || null, normSeverity]
  );

  if (result.rows.length > 0) {
    return result.rows[0];
  }

  const defaultHours = Number(env.escalationThresholdHours || 72);
  return {
    id: null,
    name: 'System Default SLA Policy',
    department_id: null,
    category_id: null,
    severity_level: null,
    first_response_hours: Math.min(24, Math.max(4, Math.round(defaultHours / 3))),
    in_progress_hours: Math.min(48, Math.max(8, Math.round((defaultHours * 2) / 3))),
    resolution_hours: defaultHours,
    warning_threshold_percent: 75,
    escalation_level: 1,
    is_active: true,
  };
};

const attachOrUpdateIssueSla = async (
  issueId,
  { departmentId = null, categoryId = null, severityLevel = null, referenceTimestamp = null } = {},
  executor = db
) => {
  const issueRes = await executor.query(
    `SELECT id, department_id, category_id, severity_level, submitted_at, status, first_response_at, sla_policy_id
     FROM issues
     WHERE id = $1`,
    [issueId]
  );
  if (issueRes.rows.length === 0) {
    throw new AppError('Issue not found for SLA computation.', 404, 'ISSUE_NOT_FOUND');
  }
  const issue = issueRes.rows[0];

  const effDeptId = departmentId !== null ? departmentId : issue.department_id;
  const effCatId = categoryId !== null ? categoryId : issue.category_id;
  const effSeverity = severityLevel !== null ? severityLevel : issue.severity_level;

  const policy = await resolveSlaPolicyForIssue(
    {
      departmentId: effDeptId,
      categoryId: effCatId,
      severityLevel: effSeverity,
    },
    executor
  );

  const baseTime = referenceTimestamp
    ? new Date(referenceTimestamp)
    : new Date(issue.submitted_at || Date.now());

  const firstResponseDueAt = new Date(
    baseTime.getTime() + Number(policy.first_response_hours) * 3600 * 1000
  );
  const resolutionDueAt = new Date(
    baseTime.getTime() + Number(policy.resolution_hours) * 3600 * 1000
  );

  const now = new Date();
  let slaStatus = 'on_track';
  if (['Resolved', 'Closed'].includes(issue.status)) {
    slaStatus = now <= resolutionDueAt ? 'met' : 'resolved_late';
  } else if (now > resolutionDueAt) {
    slaStatus = 'breached';
  } else {
    const totalWindowMs = resolutionDueAt.getTime() - baseTime.getTime();
    const elapsedMs = now.getTime() - baseTime.getTime();
    const warningRatio = Number(policy.warning_threshold_percent || 75) / 100;
    if (totalWindowMs > 0 && elapsedMs / totalWindowMs >= warningRatio) {
      slaStatus = 'at_risk';
    }
  }

  const updateRes = await executor.query(
    `UPDATE issues
     SET sla_policy_id = $1,
         sla_target_hours = $2,
         first_response_due_at = $3,
         resolution_due_at = $4,
         sla_status = $5,
         updated_at = CURRENT_TIMESTAMP
     WHERE id = $6
     RETURNING *`,
    [
      policy.id,
      policy.resolution_hours,
      firstResponseDueAt.toISOString(),
      resolutionDueAt.toISOString(),
      slaStatus,
      issueId,
    ]
  );

  const eventType = issue.sla_policy_id ? 'sla_recalculated' : 'sla_assigned';
  await executor.query(
    `INSERT INTO sla_events (issue_id, sla_policy_id, event_type, threshold_hours, details)
     VALUES ($1, $2, $3, $4, $5)`,
    [
      issueId,
      policy.id,
      eventType,
      policy.resolution_hours,
      JSON.stringify({
        policy_name: policy.name,
        first_response_hours: policy.first_response_hours,
        resolution_hours: policy.resolution_hours,
        first_response_due_at: firstResponseDueAt.toISOString(),
        resolution_due_at: resolutionDueAt.toISOString(),
      }),
    ]
  );

  return {
    issue: updateRes.rows[0],
    policy,
  };
};

const evaluateActiveIssueSlas = async (executor = db) => {
  const activeIssuesRes = await executor.query(
    `SELECT
       i.id,
       i.complaint_reference,
       i.title,
       i.user_id,
       i.status,
       i.department_id,
       i.assigned_admin_id,
       i.submitted_at,
       i.sla_policy_id,
       i.sla_target_hours,
       i.first_response_due_at,
       i.first_response_at,
       i.resolution_due_at,
       i.sla_warning_sent_at,
       i.sla_breached_at,
       i.sla_status,
       COALESCE(sp.warning_threshold_percent, 75) AS warning_threshold_percent,
       COALESCE(sp.escalation_level, 1) AS policy_escalation_level,
       COALESCE(sp.name, 'Default SLA Policy') AS policy_name
     FROM issues i
     LEFT JOIN sla_policies sp ON sp.id = i.sla_policy_id
     WHERE i.status NOT IN ('Resolved', 'Closed', 'Rejected')
       AND i.resolution_due_at IS NOT NULL`
  );

  const now = new Date();
  const warningsTriggered = [];
  const breachesTriggered = [];

  for (const issue of activeIssuesRes.rows) {
    const createdAt = new Date(issue.submitted_at);
    const resolutionDue = new Date(issue.resolution_due_at);
    const totalMs = Math.max(1, resolutionDue.getTime() - createdAt.getTime());
    const elapsedMs = Math.max(0, now.getTime() - createdAt.getTime());
    const elapsedHours = Number((elapsedMs / (3600 * 1000)).toFixed(2));
    const progressPercent = (elapsedMs / totalMs) * 100;

    if (now > resolutionDue && !issue.sla_breached_at) {
      await executor.query(
        `UPDATE issues
         SET sla_status = 'breached',
             sla_breached_at = CURRENT_TIMESTAMP,
             updated_at = CURRENT_TIMESTAMP
         WHERE id = $1`,
        [issue.id]
      );

      await executor.query(
        `INSERT INTO sla_events (issue_id, sla_policy_id, event_type, threshold_hours, elapsed_hours, details)
         VALUES ($1, $2, 'resolution_breach', $3, $4, $5)`,
        [
          issue.id,
          issue.sla_policy_id,
          issue.sla_target_hours,
          elapsedHours,
          JSON.stringify({
            policy_name: issue.policy_name,
            resolution_due_at: resolutionDue.toISOString(),
            elapsed_hours: elapsedHours,
          }),
        ]
      );

      await executor.query(
        `INSERT INTO escalation_logs (issue_id, escalation_reason, escalation_level)
         SELECT $1::int, $2::text, $3::int
         WHERE NOT EXISTS (
           SELECT 1 FROM escalation_logs
           WHERE issue_id = $1::int AND escalated_at > CURRENT_TIMESTAMP - INTERVAL '24 hours'
         )`,
        [
          issue.id,
          `SLA Breach (${issue.policy_name}): Unresolved past ${issue.sla_target_hours}h deadline (${elapsedHours}h elapsed).`,
          issue.policy_escalation_level || 1,
        ]
      );

      if (issue.assigned_admin_id) {
        await notificationService.createNotification(
          {
            userId: issue.assigned_admin_id,
            issueId: issue.id,
            title: `SLA Breached: ${issue.complaint_reference || `#${issue.id}`}`,
            message: `Complaint "${issue.title}" has breached its ${issue.sla_target_hours}h SLA resolution deadline.`,
            type: 'escalation_alert',
          },
          executor
        );
      }

      breachesTriggered.push(issue.id);
      continue;
    }

    if (
      now <= resolutionDue &&
      progressPercent >= Number(issue.warning_threshold_percent) &&
      !issue.sla_warning_sent_at
    ) {
      await executor.query(
        `UPDATE issues
         SET sla_status = 'at_risk',
             sla_warning_sent_at = CURRENT_TIMESTAMP,
             updated_at = CURRENT_TIMESTAMP
         WHERE id = $1`,
        [issue.id]
      );

      await executor.query(
        `INSERT INTO sla_events (issue_id, sla_policy_id, event_type, threshold_hours, elapsed_hours, details)
         VALUES ($1, $2, 'pre_deadline_warning', $3, $4, $5)`,
        [
          issue.id,
          issue.sla_policy_id,
          issue.sla_target_hours,
          elapsedHours,
          JSON.stringify({
            policy_name: issue.policy_name,
            warning_threshold_percent: issue.warning_threshold_percent,
            progress_percent: Math.round(progressPercent),
            resolution_due_at: resolutionDue.toISOString(),
          }),
        ]
      );

      if (issue.assigned_admin_id) {
        await notificationService.createNotification(
          {
            userId: issue.assigned_admin_id,
            issueId: issue.id,
            title: `SLA Warning: ${issue.complaint_reference || `#${issue.id}`}`,
            message: `Complaint "${issue.title}" has reached ${Math.round(
              progressPercent
            )}% of its SLA window and is due by ${resolutionDue.toISOString()}.`,
            type: 'escalation_alert',
          },
          executor
        );
      }

      warningsTriggered.push(issue.id);
    }
  }

  return {
    evaluated_count: activeIssuesRes.rows.length,
    warnings_triggered_count: warningsTriggered.length,
    breaches_triggered_count: breachesTriggered.length,
    warning_issue_ids: warningsTriggered,
    breached_issue_ids: breachesTriggered,
  };
};

const listSlaPolicies = async ({ includeInactive = false } = {}, executor = db) => {
  const whereClause = includeInactive ? '' : 'WHERE sp.is_active = TRUE';
  const result = await executor.query(
    `SELECT
       sp.*,
       d.name AS department_name,
       d.code AS department_code,
       c.category_name
     FROM sla_policies sp
     LEFT JOIN departments d ON d.id = sp.department_id
     LEFT JOIN categories c ON c.id = sp.category_id
     ${whereClause}
     ORDER BY sp.is_active DESC, sp.resolution_hours ASC, sp.id ASC`
  );
  return result.rows;
};

const upsertSlaPolicy = async (actorUser, payload, policyId = null, executor = db) => {
  let existing = null;
  if (policyId) {
    const existingRes = await executor.query(
      'SELECT * FROM sla_policies WHERE id = $1 LIMIT 1',
      [policyId]
    );
    if (existingRes.rows.length === 0) {
      throw new AppError('SLA policy not found.', 404, 'SLA_POLICY_NOT_FOUND');
    }
    existing = existingRes.rows[0];
  }

  const name =
    payload.name !== undefined
      ? String(payload.name || '').trim()
      : existing
        ? existing.name
        : '';
  const departmentId =
    payload.department_id !== undefined
      ? payload.department_id
        ? Number(payload.department_id)
        : null
      : existing
        ? existing.department_id
        : null;
  const categoryId =
    payload.category_id !== undefined
      ? payload.category_id
        ? Number(payload.category_id)
        : null
      : existing
        ? existing.category_id
        : null;
  const rawSev = payload.severity_level ?? payload.priority_level;
  const severityLevel =
    rawSev !== undefined
      ? rawSev
        ? normalizeSeverityLevel(rawSev)
        : null
      : existing
        ? existing.severity_level
        : null;
  const firstResponseHours = Number(
    payload.first_response_hours ?? (existing ? existing.first_response_hours : 12)
  );
  const inProgressHours = Number(
    payload.in_progress_hours ??
      payload.progress_hours ??
      (existing ? existing.in_progress_hours : Math.max(firstResponseHours, 24))
  );
  const resolutionHours = Number(
    payload.resolution_hours ?? (existing ? existing.resolution_hours : 72)
  );
  const warningThresholdPercent = Number(
    payload.warning_threshold_percent ?? (existing ? existing.warning_threshold_percent : 75)
  );
  const escalationLevel = Number(
    payload.escalation_level ?? (existing ? existing.escalation_level : 1)
  );
  const isActive =
    payload.is_active !== undefined
      ? Boolean(payload.is_active)
      : existing
        ? Boolean(existing.is_active)
        : true;

  if (!name) {
    throw new AppError('SLA policy name is required.', 400, 'VALIDATION_ERROR');
  }
  if (
    !Number.isInteger(firstResponseHours) ||
    !Number.isInteger(resolutionHours) ||
    firstResponseHours <= 0 ||
    resolutionHours < firstResponseHours
  ) {
    throw new AppError(
      'first_response_hours and resolution_hours must be positive integers with resolution_hours >= first_response_hours.',
      400,
      'INVALID_SLA_HOURS'
    );
  }

  let record;
  if (policyId) {
    const res = await executor.query(
      `UPDATE sla_policies
       SET name = $1,
           department_id = $2,
           category_id = $3,
           severity_level = $4,
           first_response_hours = $5,
           in_progress_hours = $6,
           resolution_hours = $7,
           warning_threshold_percent = $8,
           escalation_level = $9,
           is_active = $10,
           updated_at = CURRENT_TIMESTAMP
       WHERE id = $11
       RETURNING *`,
      [
        name,
        departmentId,
        categoryId,
        severityLevel,
        firstResponseHours,
        inProgressHours,
        resolutionHours,
        warningThresholdPercent,
        escalationLevel,
        isActive,
        policyId,
      ]
    );
    record = res.rows[0];
  } else {
    const res = await executor.query(
      `INSERT INTO sla_policies (
         name,
         department_id,
         category_id,
         severity_level,
         first_response_hours,
         in_progress_hours,
         resolution_hours,
         warning_threshold_percent,
         escalation_level,
         is_active,
         created_by
       )
       VALUES ($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11)
       RETURNING *`,
      [
        name,
        departmentId,
        categoryId,
        severityLevel,
        firstResponseHours,
        inProgressHours,
        resolutionHours,
        warningThresholdPercent,
        escalationLevel,
        isActive,
        actorUser.id,
      ]
    );
    record = res.rows[0];
  }

  await auditService.recordAuditLog(
    {
      actorUserId: actorUser.id,
      actorRole: actorUser.role,
      action: policyId ? 'SLA_POLICY_UPDATED' : 'SLA_POLICY_CREATED',
      targetType: 'sla_policy',
      targetId: record.id,
      departmentId: record.department_id,
      summary: `${policyId ? 'Updated' : 'Created'} SLA policy "${record.name}" (${record.resolution_hours}h)`,
      metadata: {
        policy_id: record.id,
        name: record.name,
        department_id: record.department_id,
        category_id: record.category_id,
        severity_level: record.severity_level,
        first_response_hours: record.first_response_hours,
        resolution_hours: record.resolution_hours,
      },
    },
    executor
  );

  return record;
};

const getSlaOverview = async ({ departmentId = null } = {}, executor = db) => {
  const params = [];
  let whereClause = '';
  if (departmentId) {
    params.push(Number(departmentId));
    whereClause = `WHERE i.department_id = $1`;
  }

  const res = await executor.query(
    `SELECT
       COUNT(i.id)::int AS total_monitored,
       COUNT(i.id) FILTER (WHERE i.sla_status = 'on_track' AND i.status NOT IN ('Resolved', 'Closed', 'Rejected'))::int AS on_track,
       COUNT(i.id) FILTER (WHERE i.sla_status = 'at_risk' AND i.status NOT IN ('Resolved', 'Closed', 'Rejected'))::int AS at_risk,
       COUNT(i.id) FILTER (
         WHERE (i.sla_status = 'breached' OR (i.resolution_due_at IS NOT NULL AND i.resolution_due_at < CURRENT_TIMESTAMP))
           AND i.status NOT IN ('Resolved', 'Closed', 'Rejected')
       )::int AS breached,
       COUNT(i.id) FILTER (WHERE i.sla_status = 'met')::int AS resolved_within_sla,
       COUNT(i.id) FILTER (WHERE i.sla_status = 'resolved_late')::int AS resolved_late
     FROM issues i
     ${whereClause}`,
    params
  );

  const escRes = await executor.query(
    `SELECT COUNT(*)::int AS escalations_triggered
     FROM escalation_logs e
     ${departmentId ? 'JOIN issues i ON i.id = e.issue_id WHERE i.department_id = $1' : ''}`,
    params
  );

  const row = res.rows[0] || {};
  const completedCount = (row.resolved_within_sla || 0) + (row.resolved_late || 0);
  const slaCompliancePercent =
    completedCount > 0
      ? Number(((row.resolved_within_sla / completedCount) * 100).toFixed(2))
      : row.total_monitored > 0
        ? Number((((row.total_monitored - (row.breached || 0)) / row.total_monitored) * 100).toFixed(2))
        : 100;

  return {
    total_monitored: row.total_monitored || 0,
    total_active: (row.on_track || 0) + (row.at_risk || 0) + (row.breached || 0),
    on_track: row.on_track || 0,
    at_risk: row.at_risk || 0,
    at_risk_count: row.at_risk || 0,
    breached: row.breached || 0,
    breached_count: row.breached || 0,
    resolved_within_sla: row.resolved_within_sla || 0,
    resolved_late: row.resolved_late || 0,
    escalations_triggered: escRes.rows[0]?.escalations_triggered || 0,
    sla_compliance_percent: slaCompliancePercent,
  };
};

module.exports = {
  resolveSlaPolicyForIssue,
  attachOrUpdateIssueSla,
  evaluateActiveIssueSlas,
  listSlaPolicies,
  upsertSlaPolicy,
  getSlaOverview,
};
