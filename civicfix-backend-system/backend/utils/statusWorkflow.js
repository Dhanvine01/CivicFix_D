const { ROLES } = require('./roles');

const ISSUE_STATUSES = Object.freeze({
  PENDING: 'Pending',
  VERIFIED: 'Verified',
  ASSIGNED: 'Assigned',
  IN_PROGRESS: 'In Progress',
  RESOLVED: 'Resolved',
  CLOSED: 'Closed',
  REJECTED: 'Rejected',
  ESCALATED: 'Escalated',
});

const ALL_STATUSES = Object.freeze(Object.values(ISSUE_STATUSES));

// Active unresolved states eligible for overdue monitoring & auto-escalation
const ACTIVE_UNRESOLVED_STATUSES = Object.freeze([
  ISSUE_STATUSES.PENDING,
  ISSUE_STATUSES.VERIFIED,
  ISSUE_STATUSES.ASSIGNED,
  ISSUE_STATUSES.IN_PROGRESS,
]);

// States considered resolved/complete for analytics
const COMPLETED_STATUSES = Object.freeze([
  ISSUE_STATUSES.RESOLVED,
  ISSUE_STATUSES.CLOSED,
]);

/**
 * Super Administrator transition matrix:
 *   Pending -> Verified | Rejected | Escalated
 *   Verified -> Assigned | Rejected | Escalated
 *   Assigned -> In Progress | Rejected | Escalated (plus reassignment via dedicated flow)
 *   In Progress -> Resolved | Escalated | Rejected
 *   Escalated -> Verified | Assigned | In Progress | Resolved | Rejected
 *   Resolved -> Closed | Escalated
 */
const SUPER_ADMIN_TRANSITIONS = Object.freeze({
  [ISSUE_STATUSES.PENDING]: [
    ISSUE_STATUSES.VERIFIED,
    ISSUE_STATUSES.REJECTED,
    ISSUE_STATUSES.ESCALATED,
  ],
  [ISSUE_STATUSES.VERIFIED]: [
    ISSUE_STATUSES.ASSIGNED,
    ISSUE_STATUSES.REJECTED,
    ISSUE_STATUSES.ESCALATED,
  ],
  [ISSUE_STATUSES.ASSIGNED]: [
    ISSUE_STATUSES.IN_PROGRESS,
    ISSUE_STATUSES.REJECTED,
    ISSUE_STATUSES.ESCALATED,
  ],
  [ISSUE_STATUSES.IN_PROGRESS]: [
    ISSUE_STATUSES.RESOLVED,
    ISSUE_STATUSES.ESCALATED,
    ISSUE_STATUSES.REJECTED,
  ],
  [ISSUE_STATUSES.ESCALATED]: [
    ISSUE_STATUSES.VERIFIED,
    ISSUE_STATUSES.ASSIGNED,
    ISSUE_STATUSES.IN_PROGRESS,
    ISSUE_STATUSES.RESOLVED,
    ISSUE_STATUSES.REJECTED,
  ],
  [ISSUE_STATUSES.RESOLVED]: [
    ISSUE_STATUSES.CLOSED,
    ISSUE_STATUSES.ESCALATED,
  ],
  [ISSUE_STATUSES.CLOSED]: [],
  [ISSUE_STATUSES.REJECTED]: [],
});

/**
 * Department Administrator transition matrix (strictly on own department's assigned complaints):
 *   - CANNOT verify Pending complaints or bypass verification
 *   - CANNOT self-assign Verified complaints
 *   - CANNOT reject or close complaints
 *   - CAN start work (Assigned -> In Progress), mark Resolved (In Progress -> Resolved),
 *     or escalate back to Super Administrator (Assigned / In Progress -> Escalated).
 */
const DEPARTMENT_ADMIN_TRANSITIONS = Object.freeze({
  [ISSUE_STATUSES.PENDING]: [],
  [ISSUE_STATUSES.VERIFIED]: [],
  [ISSUE_STATUSES.ASSIGNED]: [
    ISSUE_STATUSES.IN_PROGRESS,
    ISSUE_STATUSES.ESCALATED,
  ],
  [ISSUE_STATUSES.IN_PROGRESS]: [
    ISSUE_STATUSES.RESOLVED,
    ISSUE_STATUSES.ESCALATED,
  ],
  [ISSUE_STATUSES.ESCALATED]: [],
  [ISSUE_STATUSES.RESOLVED]: [],
  [ISSUE_STATUSES.CLOSED]: [],
  [ISSUE_STATUSES.REJECTED]: [],
});

// Backward-compatible export referencing global super_admin matrix
const ADMIN_TRANSITIONS = SUPER_ADMIN_TRANSITIONS;

const isValidStatus = (status) => ALL_STATUSES.includes(status);

const getTransitionsMapForRole = (role = ROLES.SUPER_ADMIN) => {
  if (role === ROLES.SUPER_ADMIN) {
    return SUPER_ADMIN_TRANSITIONS;
  }
  if (role === ROLES.DEPARTMENT_ADMIN) {
    return DEPARTMENT_ADMIN_TRANSITIONS;
  }
  return {};
};

const canRoleTransition = (role, currentStatus, nextStatus) => {
  const map = getTransitionsMapForRole(role);
  const allowed = map[currentStatus] || [];
  return allowed.includes(nextStatus);
};

const getAllowedTransitionsForRole = (role, currentStatus) => {
  const map = getTransitionsMapForRole(role);
  return map[currentStatus] ? [...map[currentStatus]] : [];
};

const canAdminTransition = (currentStatus, nextStatus, role = ROLES.SUPER_ADMIN) =>
  canRoleTransition(role, currentStatus, nextStatus);

const getAllowedAdminTransitions = (currentStatus, role = ROLES.SUPER_ADMIN) =>
  getAllowedTransitionsForRole(role, currentStatus);

const buildStatusNotification = (issue, newStatus, remarks, departmentName = null) => {
  const ref = issue.complaint_reference;
  const suffix = remarks ? ` Remarks: ${remarks}` : '';

  switch (newStatus) {
    case ISSUE_STATUSES.VERIFIED:
      return {
        title: 'Complaint Verified',
        message: `Your complaint ${ref} ("${issue.title}") has been verified by the Super Administrator.${suffix}`,
      };
    case ISSUE_STATUSES.ASSIGNED:
      return {
        title: 'Complaint Assigned',
        message: `Your complaint ${ref} ("${issue.title}") has been assigned${departmentName ? ` to ${departmentName}` : ' to a municipal department'}.${suffix}`,
      };
    case ISSUE_STATUSES.IN_PROGRESS:
      return {
        title: 'Work Started on Complaint',
        message: `Work has started on complaint ${ref} ("${issue.title}").${suffix}`,
      };
    case ISSUE_STATUSES.RESOLVED:
      return {
        title: 'Complaint Resolved',
        message: `Complaint ${ref} ("${issue.title}") has been marked as Resolved. Please review the resolution evidence and confirm or dispute the resolution.${suffix}`,
      };
    case ISSUE_STATUSES.CLOSED:
      return {
        title: 'Complaint Closed',
        message: `Complaint ${ref} ("${issue.title}") has been confirmed and Closed.${suffix}`,
      };
    case ISSUE_STATUSES.REJECTED:
      return {
        title: 'Complaint Rejected',
        message: `Complaint ${ref} ("${issue.title}") has been Rejected.${suffix}`,
      };
    case ISSUE_STATUSES.ESCALATED:
      return {
        title: 'Complaint Escalated',
        message: `Complaint ${ref} ("${issue.title}") has been escalated for Super Administrator review.${suffix}`,
      };
    default:
      return {
        title: 'Complaint Status Updated',
        message: `Complaint ${ref} ("${issue.title}") status changed to ${newStatus}.${suffix}`,
      };
  }
};

module.exports = {
  ISSUE_STATUSES,
  ALL_STATUSES,
  ACTIVE_UNRESOLVED_STATUSES,
  COMPLETED_STATUSES,
  SUPER_ADMIN_TRANSITIONS,
  DEPARTMENT_ADMIN_TRANSITIONS,
  ADMIN_TRANSITIONS,
  isValidStatus,
  canRoleTransition,
  getAllowedTransitionsForRole,
  canAdminTransition,
  getAllowedAdminTransitions,
  buildStatusNotification,
};
