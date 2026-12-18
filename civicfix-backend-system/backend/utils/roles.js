const ROLES = Object.freeze({
  CITIZEN: 'citizen',
  DEPARTMENT_ADMIN: 'department_admin',
  SUPER_ADMIN: 'super_admin',
  LEGACY_ADMIN: 'admin',
});

const ACTIVE_ROLES = Object.freeze([
  ROLES.CITIZEN,
  ROLES.DEPARTMENT_ADMIN,
  ROLES.SUPER_ADMIN,
]);

const ALL_ROLES = Object.freeze([
  ROLES.CITIZEN,
  ROLES.DEPARTMENT_ADMIN,
  ROLES.SUPER_ADMIN,
]);

const ADMIN_ROLES = Object.freeze([
  ROLES.DEPARTMENT_ADMIN,
  ROLES.SUPER_ADMIN,
]);

const normalizeRole = (userOrRole) => {
  if (!userOrRole) return '';
  if (typeof userOrRole === 'string') return userOrRole.trim().toLowerCase();
  if (typeof userOrRole === 'object' && typeof userOrRole.role === 'string') {
    return userOrRole.role.trim().toLowerCase();
  }
  return '';
};

const isCitizen = (userOrRole) => normalizeRole(userOrRole) === ROLES.CITIZEN;
const isDepartmentAdmin = (userOrRole) => normalizeRole(userOrRole) === ROLES.DEPARTMENT_ADMIN;
const isSuperAdmin = (userOrRole) => normalizeRole(userOrRole) === ROLES.SUPER_ADMIN;
const isAnyAdmin = (userOrRole) => ADMIN_ROLES.includes(normalizeRole(userOrRole));

const getRoleCapabilities = (role, departmentId = null) => {
  const normalized = normalizeRole(role);

  if (normalized === ROLES.SUPER_ADMIN) {
    return {
      role: ROLES.SUPER_ADMIN,
      department_id: null,
      can_verify_issues: true,
      can_assign_departments: true,
      can_reassign_issues: true,
      can_reject_issues: true,
      can_update_assigned_department_issues: true,
      can_upload_resolution_evidence: true,
      can_escalate_to_super_admin: false,
      can_manage_departments: true,
      can_manage_department_admins: true,
      can_moderate_content: true,
      can_view_global_analytics: true,
      can_view_audit_logs: true,
      can_verify_audit_chain: true,
      can_manage_sla_policies: true,
      can_manage_jurisdictions: true,
      can_manage_grievance_guidance: true,
      can_review_fraud_flags: true,
      can_manage_contribution_rules: true,
    };
  }

  if (normalized === ROLES.DEPARTMENT_ADMIN) {
    return {
      role: ROLES.DEPARTMENT_ADMIN,
      department_id: departmentId || null,
      can_verify_issues: false,
      can_assign_departments: false,
      can_reassign_issues: false,
      can_reject_issues: false,
      can_update_assigned_department_issues: Boolean(departmentId),
      can_upload_resolution_evidence: Boolean(departmentId),
      can_escalate_to_super_admin: Boolean(departmentId),
      can_manage_departments: false,
      can_manage_department_admins: false,
      can_moderate_content: false,
      can_view_global_analytics: false,
      can_view_audit_logs: Boolean(departmentId),
      can_verify_audit_chain: false,
      can_manage_sla_policies: false,
      can_manage_jurisdictions: false,
      can_manage_grievance_guidance: false,
      can_review_fraud_flags: false,
      can_manage_contribution_rules: false,
    };
  }

  return {
    role: ROLES.CITIZEN,
    department_id: null,
    can_verify_issues: false,
    can_assign_departments: false,
    can_reassign_issues: false,
    can_reject_issues: false,
    can_update_assigned_department_issues: false,
    can_upload_resolution_evidence: false,
    can_escalate_to_super_admin: false,
    can_manage_departments: false,
    can_manage_department_admins: false,
    can_moderate_content: false,
    can_view_global_analytics: false,
    can_view_audit_logs: false,
    can_verify_audit_chain: false,
    can_manage_sla_policies: false,
    can_manage_jurisdictions: false,
    can_manage_grievance_guidance: false,
    can_review_fraud_flags: false,
    can_manage_contribution_rules: false,
  };
};

/**
 * Evaluates whether a requester can view an issue record (or its evidence/timeline).
 */
const canAccessIssueRecord = (user, issueRow) => {
  if (!issueRow) return false;
  if (isSuperAdmin(user)) return true;
  if (isDepartmentAdmin(user)) {
    return (
      Boolean(user.department_id) &&
      Number(user.department_id) === Number(issueRow.department_id)
    );
  }
  if (user && Number(user.id) === Number(issueRow.user_id)) {
    return true;
  }
  return Boolean(issueRow.is_public);
};

module.exports = {
  ROLES,
  ACTIVE_ROLES,
  ALL_ROLES,
  ADMIN_ROLES,
  normalizeRole,
  isCitizen,
  isDepartmentAdmin,
  isSuperAdmin,
  isAnyAdmin,
  getRoleCapabilities,
  canAccessIssueRecord,
};
