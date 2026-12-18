const db = require('../config/db');
const { AppError } = require('../utils/response');

const getDepartmentAdminWorkloadSnapshot = async (departmentId, executor = db) => {
  const deptId = Number(departmentId);
  if (!Number.isInteger(deptId) || deptId <= 0) {
    throw new AppError('Valid department_id is required.', 400, 'INVALID_DEPARTMENT_ID');
  }

  const deptRes = await executor.query(
    `SELECT id, code, name, is_active
     FROM departments
     WHERE id = $1`,
    [deptId]
  );
  if (deptRes.rows.length === 0) {
    throw new AppError('Department not found.', 404, 'DEPARTMENT_NOT_FOUND');
  }
  const department = deptRes.rows[0];
  if (!department.is_active) {
    throw new AppError(
      `Department "${department.name}" is inactive and cannot receive new assignments.`,
      400,
      'DEPARTMENT_INACTIVE'
    );
  }

  const adminsRes = await executor.query(
    `SELECT
       u.id,
       u.name,
       u.email,
       u.department_id,
       u.is_active,
       COALESCE(u.max_active_assignments, 25) AS max_active_assignments,
       COALESCE(u.is_available_for_assignment, TRUE) AS is_available_for_assignment,
       COUNT(i.id) FILTER (
         WHERE i.status NOT IN ('Resolved', 'Closed', 'Rejected')
       )::int AS active_open_issues,
       COUNT(i.id) FILTER (
         WHERE i.status = 'In Progress'
       )::int AS in_progress_issues,
       COUNT(i.id) FILTER (
         WHERE i.status NOT IN ('Resolved', 'Closed', 'Rejected')
           AND i.priority_level IN ('Critical', 'High')
       )::int AS high_priority_open_issues,
       COUNT(i.id) FILTER (
         WHERE i.status NOT IN ('Resolved', 'Closed', 'Rejected')
           AND i.sla_status = 'breached'
       )::int AS overdue_open_issues,
       COUNT(i.id) FILTER (
         WHERE i.status IN ('Resolved', 'Closed')
       )::int AS historical_resolved_issues,
       MAX(ia.assigned_at) AS last_assigned_at
     FROM users u
     LEFT JOIN issues i ON i.assigned_admin_id = u.id AND i.department_id = u.department_id
     LEFT JOIN issue_assignments ia ON ia.assigned_to_user_id = u.id AND ia.is_active = TRUE
     WHERE u.role = 'department_admin'
       AND u.department_id = $1
       AND u.is_active = TRUE
     GROUP BY u.id
     ORDER BY
       COALESCE(u.is_available_for_assignment, TRUE) DESC,
       active_open_issues ASC,
       high_priority_open_issues ASC,
       overdue_open_issues ASC,
       last_assigned_at ASC NULLS FIRST,
       u.id ASC`,
    [deptId]
  );

  const candidates = adminsRes.rows.map((admin) => {
    const capacity = Math.max(1, Number(admin.max_active_assignments || 25));
    const utilizationPercent = Number(
      ((Number(admin.active_open_issues) / capacity) * 100).toFixed(1)
    );
    const loadScore =
      Number(admin.active_open_issues) * 10 +
      Number(admin.high_priority_open_issues) * 5 +
      Number(admin.overdue_open_issues) * 8;

    return {
      ...admin,
      capacity_utilization_percent: utilizationPercent,
      at_or_above_capacity: Number(admin.active_open_issues) >= capacity,
      workload_score: loadScore,
    };
  });

  const availableCandidates = candidates.filter(
    (c) => c.is_available_for_assignment && !c.at_or_above_capacity
  );
  const fallbackCandidates = candidates.filter((c) => c.is_available_for_assignment);

  const recommended =
    availableCandidates[0] || fallbackCandidates[0] || candidates[0] || null;

  return {
    department,
    recommended_assignee: recommended
      ? {
          user_id: recommended.id,
          name: recommended.name,
          email: recommended.email,
          active_open_issues: recommended.active_open_issues,
          max_active_assignments: recommended.max_active_assignments,
          capacity_utilization_percent: recommended.capacity_utilization_percent,
          workload_score: recommended.workload_score,
          rationale: `Lowest active workload in ${department.name} (${recommended.active_open_issues}/${recommended.max_active_assignments} active open complaints, ${recommended.high_priority_open_issues} high/critical).`,
        }
      : null,
    advisory_only: true,
    final_assignment_authority: 'super_admin',
    candidate_admins: candidates,
  };
};

module.exports = {
  getDepartmentAdminWorkloadSnapshot,
};
