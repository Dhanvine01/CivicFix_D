const db = require('../config/db');
const { AppError } = require('../utils/response');
const { canAccessIssueRecord, ROLES } = require('../utils/roles');
const auditService = require('./auditService');

const getPublicTransparencySummary = async (executor = db) => {
  const summaryRes = await executor.query(
    `SELECT
       COUNT(*)::int AS total_public_complaints,
       COUNT(*) FILTER (WHERE status = 'Pending')::int AS pending_count,
       COUNT(*) FILTER (WHERE status = 'Verified')::int AS verified_count,
       COUNT(*) FILTER (WHERE status = 'Assigned')::int AS assigned_count,
       COUNT(*) FILTER (WHERE status = 'In Progress')::int AS in_progress_count,
       COUNT(*) FILTER (WHERE status = 'Resolved')::int AS resolved_count,
       COUNT(*) FILTER (WHERE status = 'Closed')::int AS closed_count,
       COUNT(*) FILTER (WHERE status = 'Rejected')::int AS rejected_count,
       COUNT(*) FILTER (WHERE status = 'Escalated')::int AS escalated_count,
       COALESCE(SUM(reopen_count), 0)::int AS total_reopens,
       COUNT(*) FILTER (
         WHERE status NOT IN ('Resolved', 'Closed', 'Rejected')
           AND sla_status = 'breached'
       )::int AS active_sla_breached_count,
       ROUND(
         CASE
           WHEN COUNT(*) > 0 THEN
             (COUNT(*) FILTER (WHERE status IN ('Resolved', 'Closed'))::numeric / COUNT(*)::numeric) * 100
           ELSE 0
         END,
         2
       )::float AS public_resolution_rate_percent,
       ROUND(
         AVG(
           CASE
             WHEN resolved_at IS NOT NULL THEN
               EXTRACT(EPOCH FROM (resolved_at - submitted_at)) / 3600.0
             ELSE NULL
           END
         )::numeric,
         2
       )::float AS average_resolution_hours
     FROM issues
     WHERE is_public = TRUE AND COALESCE(is_demo, FALSE) = FALSE`
  );

  const ratingRes = await executor.query(
    `SELECT ROUND(AVG(resolution_rating)::numeric, 2)::float AS average_rating
     FROM issue_feedback f
     JOIN issues i ON i.id = f.issue_id
     WHERE i.is_public = TRUE AND COALESCE(i.is_demo, FALSE) = FALSE`
  );

  const deptPerformanceRes = await executor.query(
    `SELECT
       d.id AS department_id,
       d.code AS department_code,
       d.name AS department_name,
       COUNT(i.id)::int AS public_assigned_count,
       COUNT(i.id) FILTER (WHERE i.status IN ('Resolved', 'Closed'))::int AS public_resolved_count,
       COUNT(i.id) FILTER (
         WHERE i.status NOT IN ('Resolved', 'Closed', 'Rejected')
           AND i.sla_status = 'breached'
       )::int AS active_overdue_count,
       ROUND(
         CASE
           WHEN COUNT(i.id) > 0 THEN
             (COUNT(i.id) FILTER (WHERE i.status IN ('Resolved', 'Closed'))::numeric / COUNT(i.id)::numeric) * 100
           ELSE 0
         END,
         2
       )::float AS resolution_rate_percent,
       ROUND(AVG(cf.resolution_rating)::numeric, 2)::float AS avg_citizen_rating
     FROM departments d
     LEFT JOIN issues i ON i.department_id = d.id AND i.is_public = TRUE AND COALESCE(i.is_demo, FALSE) = FALSE
     LEFT JOIN issue_feedback cf ON cf.issue_id = i.id
     WHERE d.is_active = TRUE
     GROUP BY d.id
     ORDER BY resolution_rate_percent DESC, public_resolved_count DESC, d.name ASC`
  );

  const categoryBreakdownRes = await executor.query(
    `SELECT
       c.id AS category_id,
       c.category_name,
       COUNT(i.id)::int AS total_public_issues,
       COUNT(i.id) FILTER (WHERE i.status IN ('Resolved', 'Closed'))::int AS resolved_public_issues,
       COUNT(i.id)::int AS count
     FROM categories c
     LEFT JOIN issues i ON i.category_id = c.id AND i.is_public = TRUE AND COALESCE(i.is_demo, FALSE) = FALSE
     WHERE c.is_active = TRUE
     GROUP BY c.id, c.category_name
     ORDER BY total_public_issues DESC, c.id ASC`
  );

  const recentResolvedRes = await executor.query(
    `SELECT
       i.id,
       i.complaint_reference,
       i.title,
       i.status,
       c.category_name,
       d.name AS department_name,
       i.locality,
       i.submitted_at,
       i.resolved_at
     FROM issues i
     JOIN categories c ON c.id = i.category_id
     LEFT JOIN departments d ON d.id = i.department_id
     WHERE i.is_public = TRUE AND COALESCE(i.is_demo, FALSE) = FALSE AND i.status IN ('Resolved', 'Closed')
     ORDER BY COALESCE(i.resolved_at, i.updated_at) DESC
     LIMIT 10`
  );

  const s = summaryRes.rows[0] || {};
  const totalPublic = s.total_public_complaints || 0;
  const resolvedPlusClosed = (s.resolved_count || 0) + (s.closed_count || 0);
  const unresolvedCount =
    (s.pending_count || 0) +
    (s.verified_count || 0) +
    (s.assigned_count || 0) +
    (s.in_progress_count || 0) +
    (s.escalated_count || 0);
  const resolutionRate = s.public_resolution_rate_percent || 0;
  const avgRating = ratingRes.rows[0]?.average_rating ?? null;
  const reopenRatePercent =
    totalPublic > 0 ? Number(((s.total_reopens / totalPublic) * 100).toFixed(2)) : 0;
  const slaBreachPenalty =
    totalPublic > 0 ? Math.min(25, ((s.active_sla_breached_count || 0) / totalPublic) * 100 * 0.5) : 0;
  const ratingBonus = avgRating !== null ? (avgRating / 5.0) * 20 : 14;
  const civicHealthScore = Number(
    Math.max(
      0,
      Math.min(100, resolutionRate * 0.65 + ratingBonus + 15 - slaBreachPenalty - reopenRatePercent * 0.5)
    ).toFixed(1)
  );

  const enrichedDepts = deptPerformanceRes.rows.map((d) => ({
    ...d,
    total_issues: d.public_assigned_count,
    resolved_issues: d.public_resolved_count,
    resolution_rate: d.resolution_rate_percent,
    average_rating: d.avg_citizen_rating,
  }));

  return {
    privacy_policy:
      'Public transparency data includes only public civic complaints (is_public = true) and strictly excludes citizen PII, private complaints, and internal administrative remarks.',
    total_public_issues: totalPublic,
    resolved_issues: resolvedPlusClosed,
    closed_issues: s.closed_count || 0,
    unresolved_issues: unresolvedCount,
    escalated_issues: s.escalated_count || 0,
    resolution_rate: resolutionRate,
    avg_resolution_hours: s.average_resolution_hours,
    average_rating: avgRating,
    reopen_rate_percent: reopenRatePercent,
    civic_health_score: civicHealthScore,
    by_category: categoryBreakdownRes.rows.map((c) => ({
      ...c,
      resolved_count: c.resolved_public_issues,
    })),
    by_department: enrichedDepts,
    top_resolving_departments: enrichedDepts.slice(0, 5),
    recent_public_resolutions: recentResolvedRes.rows,
    overview: s,
    summary: s,
    departments: enrichedDepts,
    categories: categoryBreakdownRes.rows,
    generated_at: new Date().toISOString(),
  };
};

const listPublicTransparencyIssues = async (query = {}, executor = db) => {
  const page = Math.max(1, Number(query.page) || 1);
  const limit = Math.max(1, Math.min(50, Number(query.limit) || 20));
  const offset = (page - 1) * limit;

  const conditions = [`i.is_public = TRUE`];
  const params = [];

  if (query.status) {
    params.push(String(query.status).trim());
    conditions.push(`i.status = $${params.length}`);
  }
  if (query.category_id) {
    params.push(Number(query.category_id));
    conditions.push(`i.category_id = $${params.length}`);
  }
  if (query.department_id) {
    params.push(Number(query.department_id));
    conditions.push(`i.department_id = $${params.length}`);
  }
  if (query.jurisdiction_id) {
    params.push(Number(query.jurisdiction_id));
    conditions.push(`i.jurisdiction_id = $${params.length}`);
  }
  if (query.locality) {
    params.push(`%${String(query.locality).trim()}%`);
    conditions.push(`i.locality ILIKE $${params.length}`);
  }

  const whereClause = `WHERE ${conditions.join(' AND ')}`;

  const countRes = await executor.query(
    `SELECT COUNT(*)::int AS total
     FROM issues i
     ${whereClause}`,
    params
  );

  const listParams = [...params, limit, offset];
  const listRes = await executor.query(
    `SELECT
       i.id,
       i.complaint_reference,
       i.title,
       i.description,
       i.original_language,
       i.translated_title,
       i.translated_description,
       i.status,
       i.priority_level,
       i.priority_score,
       i.locality,
       i.address,
       ROUND(i.latitude::numeric, 4)::float AS latitude,
       ROUND(i.longitude::numeric, 4)::float AS longitude,
       i.supporter_count,
       i.comment_count,
       i.reopen_count,
       i.sla_status,
       i.sla_target_hours,
       i.resolution_due_at,
       i.submitted_at,
       i.verified_at,
       i.assigned_at,
       i.in_progress_at,
       i.resolved_at,
       i.closed_at,
       c.category_name,
       d.name AS department_name,
       d.code AS department_code,
       j.name AS jurisdiction_name,
       j.code AS jurisdiction_code
     FROM issues i
     JOIN categories c ON c.id = i.category_id
     LEFT JOIN departments d ON d.id = i.department_id
     LEFT JOIN jurisdictions j ON j.id = i.jurisdiction_id
     ${whereClause}
     ORDER BY i.submitted_at DESC
     LIMIT $${listParams.length - 1} OFFSET $${listParams.length}`,
    listParams
  );

  const total = countRes.rows[0]?.total || 0;
  return {
    items: listRes.rows,
    pagination: {
      page,
      limit,
      total,
      total_pages: Math.ceil(total / limit) || 1,
    },
  };
};

const listGrievanceGuidance = async (
  { language = 'en', categoryId = null, departmentId = null, includeUnpublished = false } = {},
  executor = db
) => {
  const lang = ['en', 'kn'].includes(String(language).toLowerCase())
    ? String(language).toLowerCase()
    : 'en';

  const conditions = [];
  const params = [];

  if (!includeUnpublished) {
    conditions.push(`g.is_published = TRUE`);
  }
  if (categoryId) {
    params.push(Number(categoryId));
    conditions.push(`(g.category_id = $${params.length} OR g.category_id IS NULL)`);
  }
  if (departmentId) {
    params.push(Number(departmentId));
    conditions.push(`(g.department_id = $${params.length} OR g.department_id IS NULL)`);
  }

  const whereClause = conditions.length > 0 ? `WHERE ${conditions.join(' AND ')}` : '';
  const res = await executor.query(
    `SELECT
       g.*,
       c.category_name,
       d.name AS department_name,
       d.code AS department_code
     FROM grievance_guidance g
     LEFT JOIN categories c ON c.id = g.category_id
     LEFT JOIN departments d ON d.id = g.department_id
     ${whereClause}
     ORDER BY g.display_order ASC, g.id ASC`,
    params
  );

  return res.rows.map((row) => {
    const rawSteps = Array.isArray(row.lifecycle_steps) ? row.lifecycle_steps : [];
    const stepStrings = rawSteps.map((s) =>
      typeof s === 'string'
        ? s
        : [s.stage || s.step, lang === 'kn' && s.description_kn ? s.description_kn : s.description_en || s.description]
            .filter(Boolean)
            .join(': ')
    );
    const rawEscalation = Array.isArray(row.escalation_stages) ? row.escalation_stages : [];
    const escalationPath = rawEscalation
      .map((e) =>
        typeof e === 'string'
          ? e
          : [e.level || e.stage, e.trigger || e.description].filter(Boolean).join(' — ')
      )
      .filter(Boolean)
      .join('\n');
    const rawChannels = Array.isArray(row.official_channels) ? row.official_channels : [];
    const officialChannelsText = rawChannels
      .map((ch) =>
        typeof ch === 'string'
          ? ch
          : [ch.name || ch.channel, ch.contact || ch.url].filter(Boolean).join(': ')
      )
      .filter(Boolean)
      .join(' • ');
    const resolvedTitle = lang === 'kn' && row.title_kn ? row.title_kn : row.title_en;
    const resolvedSummary = lang === 'kn' && row.summary_kn ? row.summary_kn : row.summary_en;

    return {
      id: row.id,
      slug: row.slug,
      category_id: row.category_id,
      category_name: row.category_name,
      department_id: row.department_id,
      department_name: row.department_name,
      department_code: row.department_code,
      language_requested: lang,
      title: resolvedTitle,
      summary: resolvedSummary,
      body: resolvedSummary,
      title_en: row.title_en,
      title_kn: row.title_kn,
      summary_en: row.summary_en,
      summary_kn: row.summary_kn,
      body_en: row.summary_en,
      body_kn: row.summary_kn,
      steps: stepStrings,
      lifecycle_steps: row.lifecycle_steps || [],
      escalation_path: escalationPath || null,
      escalation_stages: row.escalation_stages || [],
      evidence_checklist: row.evidence_checklist || [],
      official_channels: officialChannelsText || null,
      official_channels_list: row.official_channels || [],
      is_published: row.is_published,
      display_order: row.display_order,
      updated_at: row.updated_at,
    };
  });
};

const upsertGrievanceGuidance = async (actorUser, payload, guidanceId = null, executor = db) => {
  const slug = String(payload.slug || '').trim().toLowerCase();
  const titleEn = String(payload.title_en || '').trim();
  const summaryEn = String(payload.summary_en || payload.procedural_guidance_en || '').trim();
  const titleKn = payload.title_kn ? String(payload.title_kn).trim() : null;
  const summaryKn = payload.summary_kn || payload.procedural_guidance_kn
    ? String(payload.summary_kn || payload.procedural_guidance_kn).trim()
    : null;
  const categoryId = payload.category_id ? Number(payload.category_id) : null;
  const departmentId = payload.department_id ? Number(payload.department_id) : null;
  const lifecycleSteps = Array.isArray(payload.lifecycle_steps)
    ? payload.lifecycle_steps
    : Array.isArray(payload.workflow_steps)
    ? payload.workflow_steps
    : [];
  const escalationStages = Array.isArray(payload.escalation_stages)
    ? payload.escalation_stages
    : [];
  const evidenceChecklist = Array.isArray(payload.evidence_checklist)
    ? payload.evidence_checklist
    : Array.isArray(payload.required_evidence)
    ? payload.required_evidence
    : [];
  const officialChannels = Array.isArray(payload.official_channels)
    ? payload.official_channels
    : [];
  const isPublished = payload.is_published !== undefined ? Boolean(payload.is_published) : true;
  const displayOrder = Number.isInteger(Number(payload.display_order))
    ? Number(payload.display_order)
    : 100;

  if (!slug || !titleEn || !summaryEn) {
    throw new AppError(
      'slug, title_en, and summary_en are required for grievance guidance.',
      400,
      'VALIDATION_ERROR'
    );
  }

  let record;
  if (guidanceId) {
    const res = await executor.query(
      `UPDATE grievance_guidance
       SET slug = $1,
           category_id = $2,
           department_id = $3,
           title_en = $4,
           title_kn = $5,
           summary_en = $6,
           summary_kn = $7,
           lifecycle_steps = $8,
           escalation_stages = $9,
           evidence_checklist = $10,
           official_channels = $11,
           is_published = $12,
           display_order = $13,
           updated_by = $14,
           updated_at = CURRENT_TIMESTAMP
       WHERE id = $15
       RETURNING *`,
      [
        slug,
        categoryId,
        departmentId,
        titleEn,
        titleKn,
        summaryEn,
        summaryKn,
        JSON.stringify(lifecycleSteps),
        JSON.stringify(escalationStages),
        JSON.stringify(evidenceChecklist),
        JSON.stringify(officialChannels),
        isPublished,
        displayOrder,
        actorUser.id,
        Number(guidanceId),
      ]
    );
    if (res.rows.length === 0) {
      throw new AppError('Grievance guidance article not found.', 404, 'GUIDANCE_NOT_FOUND');
    }
    record = res.rows[0];
  } else {
    const res = await executor.query(
      `INSERT INTO grievance_guidance (
         slug,
         category_id,
         department_id,
         title_en,
         title_kn,
         summary_en,
         summary_kn,
         lifecycle_steps,
         escalation_stages,
         evidence_checklist,
         official_channels,
         is_published,
         display_order,
         updated_by
       )
       VALUES ($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14)
       RETURNING *`,
      [
        slug,
        categoryId,
        departmentId,
        titleEn,
        titleKn,
        summaryEn,
        summaryKn,
        JSON.stringify(lifecycleSteps),
        JSON.stringify(escalationStages),
        JSON.stringify(evidenceChecklist),
        JSON.stringify(officialChannels),
        isPublished,
        displayOrder,
        actorUser.id,
      ]
    );
    record = res.rows[0];
  }

  await auditService.recordAuditLog(
    {
      actorUserId: actorUser.id,
      actorRole: actorUser.role,
      action: guidanceId ? 'GRIEVANCE_GUIDANCE_UPDATED' : 'GRIEVANCE_GUIDANCE_CREATED',
      targetType: 'grievance_guidance',
      targetId: record.id,
      departmentId: record.department_id,
      summary: `${guidanceId ? 'Updated' : 'Created'} grievance guidance "${record.title_en}" (${record.slug})`,
      metadata: {
        slug: record.slug,
        title_en: record.title_en,
        is_published: record.is_published,
      },
    },
    executor
  );

  return record;
};

const getIssueEvidenceTimeline = async (issueId, requesterUser = null, executor = db) => {
  const id = Number(issueId);
  if (!Number.isInteger(id) || id <= 0) {
    throw new AppError('Valid issue id is required.', 400, 'INVALID_ISSUE_ID');
  }

  const issueRes = await executor.query(
    `SELECT
       i.*,
       c.category_name,
       d.name AS department_name,
       d.code AS department_code,
       j.name AS jurisdiction_name,
       j.code AS jurisdiction_code,
       j.jurisdiction_type
     FROM issues i
     JOIN categories c ON c.id = i.category_id
     LEFT JOIN departments d ON d.id = i.department_id
     LEFT JOIN jurisdictions j ON j.id = i.jurisdiction_id
     WHERE i.id = $1`,
    [id]
  );

  if (issueRes.rows.length === 0) {
    throw new AppError('Issue not found.', 404, 'ISSUE_NOT_FOUND');
  }
  const issue = issueRes.rows[0];

  if (!canAccessIssueRecord(requesterUser, issue)) {
    throw new AppError(
      'You are not authorized to access the evidence timeline for this complaint.',
      403,
      'FORBIDDEN'
    );
  }

  const isPrivileged =
    requesterUser &&
    ([ROLES.SUPER_ADMIN, ROLES.DEPARTMENT_ADMIN].includes(requesterUser.role) ||
      Number(requesterUser.id) === Number(issue.user_id));

  const timelineEvents = [];

  timelineEvents.push({
    event_type: 'issue_submitted',
    timestamp: issue.submitted_at,
    actor_role: 'citizen',
    title: 'Complaint Submitted',
    description: `Complaint ${issue.complaint_reference || `#${issue.id}`} submitted in language "${
      issue.original_language || 'en'
    }" via ${issue.input_mode || 'text'} mode.`,
    evidence: {
      before_image_available: Boolean(issue.image_path),
      before_image_endpoint: issue.image_path
        ? issue.is_public && !isPrivileged
          ? `/api/feed/${issue.id}/image`
          : `/api/issues/${issue.id}/image`
        : null,
      original_language: issue.original_language || 'en',
      original_title: issue.original_title || issue.title,
      translated_title: issue.translated_title || null,
      client_sync_id: isPrivileged ? issue.client_sync_id : undefined,
      synced_at: issue.synced_at || null,
    },
  });

  if (issue.jurisdiction_id || issue.jurisdiction_status) {
    timelineEvents.push({
      event_type: 'jurisdiction_resolution',
      timestamp: issue.jurisdiction_verified_at || issue.submitted_at,
      actor_role: issue.jurisdiction_verified_by ? 'super_admin' : 'system',
      title: 'Jurisdiction Evaluation',
      description: issue.jurisdiction_name
        ? `Jurisdiction resolved to ${issue.jurisdiction_name} (${issue.jurisdiction_code}) via ${issue.jurisdiction_detection_method} [${issue.jurisdiction_status}].`
        : `Jurisdiction status: ${issue.jurisdiction_status} (method: ${issue.jurisdiction_detection_method}).`,
      evidence: {
        jurisdiction_id: issue.jurisdiction_id,
        jurisdiction_name: issue.jurisdiction_name,
        jurisdiction_code: issue.jurisdiction_code,
        jurisdiction_status: issue.jurisdiction_status,
        detection_method: issue.jurisdiction_detection_method,
        manually_corrected: issue.jurisdiction_manually_corrected,
      },
    });
  }

  const aiLogsRes = await executor.query(
    `SELECT
       a.id,
       COALESCE(a.suggested_category_name, a.detected_issue_type) AS detected_category_name,
       a.confidence_score,
       a.explanation AS ai_explanation,
       (a.citizen_action = 'confirmed') AS user_accepted_ai,
       a.citizen_action,
       a.model_name,
       a.created_at
     FROM issue_ai_analysis a
     WHERE a.issue_id = $1
     ORDER BY a.created_at ASC`,
    [id]
  );

  for (const ai of aiLogsRes.rows) {
    timelineEvents.push({
      event_type: 'ai_analysis_recorded',
      timestamp: ai.created_at,
      actor_role: 'ai_advisory',
      title: 'AI Vision Advisory Analysis',
      description: `Detected category "${ai.detected_category_name}" (confidence: ${
        ai.confidence_score !== null ? Math.round(Number(ai.confidence_score) * 100) : 0
      }%). Citizen action: ${ai.citizen_action || (ai.user_accepted_ai ? 'confirmed' : 'modified')}.`,
      evidence: {
        detected_category_name: ai.detected_category_name,
        confidence_score: ai.confidence_score,
        suggested_department_name: issue.department_name || null,
        ai_explanation: ai.ai_explanation,
        user_accepted_ai: Boolean(ai.user_accepted_ai),
        model_name: ai.model_name,
      },
    });
  }

  const statusHistoryRes = await executor.query(
    `SELECT
       sh.id,
       sh.previous_status,
       sh.new_status,
       sh.remarks,
       sh.created_at,
       u.role AS actor_role,
       u.name AS actor_name
     FROM issue_status_history sh
     LEFT JOIN users u ON u.id = sh.updated_by
     WHERE sh.issue_id = $1
     ORDER BY sh.created_at ASC, sh.id ASC`,
    [id]
  );

  for (const sh of statusHistoryRes.rows) {
    timelineEvents.push({
      event_type: 'status_transition',
      timestamp: sh.created_at,
      actor_role: sh.actor_role || 'system',
      actor_name: isPrivileged ? sh.actor_name : undefined,
      title: `Status Changed: ${sh.previous_status || 'Initial'} -> ${sh.new_status}`,
      description: isPrivileged
        ? sh.remarks || `Transitioned to ${sh.new_status}.`
        : `Complaint status updated to ${sh.new_status}.`,
      evidence: {
        previous_status: sh.previous_status,
        new_status: sh.new_status,
      },
    });
  }

  const assignRes = await executor.query(
    `SELECT
       ia.id,
       ia.department_id,
       ia.assigned_to_user_id,
       ia.assignment_type,
       ia.reason,
       ia.remarks,
       ia.is_active,
       ia.assigned_at,
       ia.unassigned_at,
       ia.suggestion_metadata,
       d.name AS department_name,
       d.code AS department_code,
       u_to.name AS assignee_name
     FROM issue_assignments ia
     JOIN departments d ON d.id = ia.department_id
     LEFT JOIN users u_to ON u_to.id = ia.assigned_to_user_id
     WHERE ia.issue_id = $1
     ORDER BY ia.assigned_at ASC, ia.id ASC`,
    [id]
  );

  for (const ia of assignRes.rows) {
    timelineEvents.push({
      event_type:
        ia.assignment_type === 'reassignment' ? 'department_reassigned' : 'department_assigned',
      timestamp: ia.assigned_at,
      actor_role: 'super_admin',
      title:
        ia.assignment_type === 'reassignment'
          ? `Reassigned to ${ia.department_name}`
          : `Assigned to ${ia.department_name}`,
      description: isPrivileged
        ? `${ia.reason || ia.remarks || 'Assigned by Super Admin'}${
            ia.assignee_name ? ` (Assignee: ${ia.assignee_name})` : ''
          }`
        : `Assigned to department: ${ia.department_name} (${ia.department_code}).`,
      evidence: {
        department_id: ia.department_id,
        department_name: ia.department_name,
        department_code: ia.department_code,
        assignment_type: ia.assignment_type,
        is_active: ia.is_active,
        assigned_to_admin: isPrivileged ? ia.assignee_name : undefined,
        workload_suggestion_used: isPrivileged ? ia.suggestion_metadata : undefined,
      },
    });
  }

  const slaEventsRes = await executor.query(
    `SELECT *
     FROM sla_events
     WHERE issue_id = $1
     ORDER BY created_at ASC, id ASC`,
    [id]
  );

  for (const se of slaEventsRes.rows) {
    timelineEvents.push({
      event_type: `sla_${se.event_type}`,
      timestamp: se.created_at,
      actor_role: 'sla_engine',
      title: `SLA Event: ${se.event_type.replace(/_/g, ' ').toUpperCase()}`,
      description: `Threshold: ${se.threshold_hours || issue.sla_target_hours || 72}h${
        se.elapsed_hours !== null ? `, Elapsed: ${se.elapsed_hours}h` : ''
      }.`,
      evidence: se.details || {},
    });
  }

  const escRes = await executor.query(
    `SELECT *
     FROM escalation_logs
     WHERE issue_id = $1
     ORDER BY escalated_at ASC, id ASC`,
    [id]
  );

  for (const esc of escRes.rows) {
    timelineEvents.push({
      event_type: 'issue_escalated',
      timestamp: esc.escalated_at,
      actor_role: 'escalation_monitor',
      title: `Escalated (Level ${esc.escalation_level})`,
      description: esc.escalation_reason,
      evidence: {
        escalation_level: esc.escalation_level,
      },
    });
  }

  const resEvRes = await executor.query(
    `SELECT
       r.*,
       u.name AS uploaded_by_name,
       u.role AS uploaded_by_role
     FROM issue_resolution_evidence r
     LEFT JOIN users u ON u.id = r.uploaded_by
     WHERE r.issue_id = $1
     ORDER BY r.uploaded_at ASC, r.id ASC`,
    [id]
  );

  for (const rev of resEvRes.rows) {
    timelineEvents.push({
      event_type: 'after_resolution_evidence_uploaded',
      timestamp: rev.uploaded_at,
      actor_role: rev.uploaded_by_role || 'department_admin',
      title: 'After-Resolution Photo Evidence Uploaded',
      description: rev.notes || 'Photographic resolution proof submitted by department.',
      evidence: {
        resolution_id: rev.id,
        after_image_available: Boolean(rev.image_path),
        after_image_endpoint: `/api/issues/${issue.id}/resolution-evidence/${rev.id}/image`,
        verification_status: rev.verification_status,
      },
    });

    if (rev.citizen_verified_at) {
      timelineEvents.push({
        event_type:
          rev.verification_status === 'confirmed'
            ? 'citizen_resolution_confirmed'
            : 'citizen_resolution_disputed',
        timestamp: rev.citizen_verified_at,
        actor_role: 'citizen',
        title:
          rev.verification_status === 'confirmed'
            ? 'Citizen Confirmed Resolution'
            : 'Citizen Disputed Resolution (Reopened & Escalated)',
        description:
          rev.citizen_verification_notes ||
          `Citizen marked resolution as ${rev.verification_status}.`,
        evidence: {
          resolution_id: rev.id,
          verification_status: rev.verification_status,
        },
      });
    }
  }

  timelineEvents.sort((a, b) => new Date(a.timestamp).getTime() - new Date(b.timestamp).getTime());

  return {
    issue_summary: {
      id: issue.id,
      complaint_reference: issue.complaint_reference,
      title: issue.title,
      status: issue.status,
      category_name: issue.category_name,
      department_name: issue.department_name,
      jurisdiction_name: issue.jurisdiction_name,
      jurisdiction_status: issue.jurisdiction_status,
      sla_status: issue.sla_status,
      sla_target_hours: issue.sla_target_hours,
      resolution_due_at: issue.resolution_due_at,
      is_public: issue.is_public,
      submitted_at: issue.submitted_at,
      resolved_at: issue.resolved_at,
      closed_at: issue.closed_at,
    },
    evidence_comparison: {
      before_submission_image_endpoint: issue.image_path
        ? issue.is_public && !isPrivileged
          ? `/api/feed/${issue.id}/image`
          : `/api/issues/${issue.id}/image`
        : null,
      after_resolution_images: resEvRes.rows.map((r) => ({
        evidence_id: r.id,
        endpoint: `/api/issues/${issue.id}/resolution-evidence/${r.id}/image`,
        verification_status: r.verification_status,
        uploaded_at: r.uploaded_at,
      })),
    },
    total_events: timelineEvents.length,
    timeline: timelineEvents,
  };
};

module.exports = {
  getPublicTransparencySummary,
  listPublicTransparencyIssues,
  listGrievanceGuidance,
  upsertGrievanceGuidance,
  getIssueEvidenceTimeline,
};
