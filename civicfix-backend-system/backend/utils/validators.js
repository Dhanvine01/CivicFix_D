const { body, param, query } = require('express-validator');
const { ALL_STATUSES } = require('./statusWorkflow');

const PRIORITY_LEVELS = ['Low', 'Medium', 'High', 'Critical'];
const PRIORITY_CANONICAL_MAP = Object.freeze({
  low: 'Low',
  medium: 'Medium',
  high: 'High',
  critical: 'Critical',
});
const normalizePriorityInput = (value) => {
  if (typeof value !== 'string') return value;
  const trimmed = value.trim();
  if (!trimmed) return trimmed;
  return PRIORITY_CANONICAL_MAP[trimmed.toLowerCase()] || trimmed;
};
const FEED_TABS = ['latest', 'nearby', 'trending', 'most_supported'];
const MODERATION_STATUSES = ['visible', 'flagged', 'hidden', 'removed'];
const REPORT_REVIEW_STATUSES = ['reviewed', 'action_taken', 'dismissed'];

const idParamValidator = [
  param('id')
    .isInt({ min: 1 })
    .withMessage('Resource ID must be a positive integer.')
    .toInt(),
];

const registerValidator = [
  body('name')
    .trim()
    .notEmpty()
    .withMessage('Name is required.')
    .isLength({ min: 2, max: 120 })
    .withMessage('Name must be between 2 and 120 characters.'),
  body('email')
    .trim()
    .notEmpty()
    .withMessage('Email is required.')
    .isEmail()
    .withMessage('Please provide a valid email address.')
    .normalizeEmail({ gmail_remove_dots: false })
    .isLength({ max: 255 })
    .withMessage('Email must not exceed 255 characters.'),
  body('password')
    .isString()
    .withMessage('Password must be a string.')
    .isLength({ min: 8, max: 128 })
    .withMessage('Password must be between 8 and 128 characters.'),
  body('phone')
    .optional({ nullable: true, checkFalsy: true })
    .trim()
    .isLength({ min: 7, max: 20 })
    .withMessage('Phone number must be between 7 and 20 characters.')
    .matches(/^[0-9+\-\s()]+$/)
    .withMessage('Phone number contains invalid characters.'),
];

const loginValidator = [
  body('email')
    .trim()
    .notEmpty()
    .withMessage('Email is required.')
    .isEmail()
    .withMessage('Please provide a valid email address.')
    .normalizeEmail({ gmail_remove_dots: false }),
  body('password')
    .isString()
    .notEmpty()
    .withMessage('Password is required.'),
];

const updateProfileValidator = [
  body('name')
    .optional()
    .trim()
    .isLength({ min: 2, max: 120 })
    .withMessage('Name must be between 2 and 120 characters.'),
  body('phone')
    .optional({ nullable: true, checkFalsy: true })
    .trim()
    .isLength({ min: 7, max: 20 })
    .withMessage('Phone number must be between 7 and 20 characters.')
    .matches(/^[0-9+\-\s()]+$/)
    .withMessage('Phone number contains invalid characters.'),
  body('current_password')
    .optional()
    .isString()
    .notEmpty()
    .withMessage('Current password cannot be empty.'),
  body('new_password')
    .optional()
    .isString()
    .isLength({ min: 8, max: 128 })
    .withMessage('New password must be between 8 and 128 characters.'),
];

const normalizeOptionalPositiveIntFields = (fields) => (req, _res, next) => {
  if (req.body && typeof req.body === 'object') {
    for (const field of fields) {
      const val = req.body[field];
      if (
        val === undefined ||
        val === null ||
        val === '' ||
        val === 0 ||
        val === '0' ||
        String(val).trim().toLowerCase() === 'null' ||
        String(val).trim().toLowerCase() === 'undefined'
      ) {
        delete req.body[field];
      }
    }
  }
  return next();
};

const createIssueValidator = [
  normalizeOptionalPositiveIntFields([
    'ai_analysis_id',
    'jurisdiction_id',
    'voice_draft_id',
  ]),
  body('category_id')
    .notEmpty()
    .withMessage('Complaint category is required.')
    .isInt({ min: 1 })
    .withMessage('category_id must be a valid positive integer.')
    .toInt(),
  body('title')
    .if((value, { req }) => !req.body.voice_draft_id || value !== undefined)
    .trim()
    .notEmpty()
    .withMessage('Complaint title is required.')
    .isLength({ min: 5, max: 200 })
    .withMessage('Title must be between 5 and 200 characters.'),
  body('description')
    .if((value, { req }) => !req.body.voice_draft_id || value !== undefined)
    .trim()
    .notEmpty()
    .withMessage('Detailed description is required.')
    .isLength({ min: 10, max: 5000 })
    .withMessage('Description must be between 10 and 5000 characters.'),
  body('latitude')
    .notEmpty()
    .withMessage('Latitude is required.')
    .isFloat({ min: -90, max: 90 })
    .withMessage('Latitude must be a number between -90 and 90.')
    .toFloat(),
  body('longitude')
    .notEmpty()
    .withMessage('Longitude is required.')
    .isFloat({ min: -180, max: 180 })
    .withMessage('Longitude must be a number between -180 and 180.')
    .toFloat(),
  body('address')
    .optional({ nullable: true, checkFalsy: true })
    .trim()
    .isLength({ min: 3, max: 500 })
    .withMessage('Address must be between 3 and 500 characters.'),
  body('locality')
    .optional({ nullable: true, checkFalsy: true })
    .trim()
    .isLength({ min: 2, max: 150 })
    .withMessage('Locality must be between 2 and 150 characters.'),
  body('is_public')
    .optional()
    .isBoolean()
    .withMessage('is_public must be a boolean value.')
    .toBoolean(),
  body('is_anonymous')
    .optional()
    .isBoolean()
    .withMessage('is_anonymous must be a boolean value.')
    .toBoolean(),
  body('ai_analysis_id')
    .optional({ nullable: true, checkFalsy: true })
    .isInt({ min: 1 })
    .withMessage('ai_analysis_id must be a positive integer.')
    .toInt(),
  body('jurisdiction_id')
    .optional({ nullable: true, checkFalsy: true })
    .isInt({ min: 1 })
    .withMessage('jurisdiction_id must be a positive integer.')
    .toInt(),
  body('voice_draft_id')
    .optional({ nullable: true, checkFalsy: true })
    .isInt({ min: 1 })
    .withMessage('voice_draft_id must be a positive integer.')
    .toInt(),
];

const updateIssueValidator = [
  ...idParamValidator,
  body('category_id')
    .optional()
    .isInt({ min: 1 })
    .withMessage('category_id must be a valid positive integer.')
    .toInt(),
  body('title')
    .optional()
    .trim()
    .isLength({ min: 5, max: 200 })
    .withMessage('Title must be between 5 and 200 characters.'),
  body('description')
    .optional()
    .trim()
    .isLength({ min: 10, max: 5000 })
    .withMessage('Description must be between 10 and 5000 characters.'),
  body('latitude')
    .optional()
    .isFloat({ min: -90, max: 90 })
    .withMessage('Latitude must be a number between -90 and 90.')
    .toFloat(),
  body('longitude')
    .optional()
    .isFloat({ min: -180, max: 180 })
    .withMessage('Longitude must be a number between -180 and 180.')
    .toFloat(),
  body('address')
    .optional()
    .trim()
    .isLength({ min: 3, max: 500 })
    .withMessage('Address must be between 3 and 500 characters.'),
  body('locality')
    .optional({ nullable: true, checkFalsy: true })
    .trim()
    .isLength({ min: 2, max: 150 })
    .withMessage('Locality must be between 2 and 150 characters.'),
  body('is_public')
    .optional()
    .isBoolean()
    .withMessage('is_public must be a boolean value.')
    .toBoolean(),
  body('is_anonymous')
    .optional()
    .isBoolean()
    .withMessage('is_anonymous must be a boolean value.')
    .toBoolean(),
  body('reopen')
    .optional()
    .isBoolean()
    .withMessage('reopen must be a boolean value.')
    .toBoolean(),
  body('remarks')
    .optional({ nullable: true })
    .trim()
    .isLength({ max: 1000 })
    .withMessage('Remarks must not exceed 1000 characters.'),
];

const adminUpdateStatusValidator = [
  ...idParamValidator,
  body('status')
    .trim()
    .notEmpty()
    .withMessage('New status is required.')
    .isIn(ALL_STATUSES)
    .withMessage(`Status must be one of: ${ALL_STATUSES.join(', ')}.`),
  body('remarks')
    .optional({ nullable: true })
    .trim()
    .isLength({ max: 2000 })
    .withMessage('Remarks must not exceed 2000 characters.'),
  body('assigned_department')
    .optional({ nullable: true })
    .trim()
    .isLength({ max: 150 })
    .withMessage('Assigned department must not exceed 150 characters.'),
  body('department_id')
    .optional({ nullable: true, checkFalsy: true })
    .isInt({ min: 1 })
    .withMessage('department_id must be a positive integer.')
    .toInt(),
  body('assigned_admin_id')
    .optional({ nullable: true, checkFalsy: true })
    .isInt({ min: 1 })
    .withMessage('assigned_admin_id must be a positive integer.')
    .toInt(),
];

const adminAssignDepartmentValidator = [
  ...idParamValidator,
  body('department_id')
    .notEmpty()
    .withMessage('department_id is required.')
    .isInt({ min: 1 })
    .withMessage('department_id must be a positive integer.')
    .toInt(),
  body('assigned_admin_id')
    .optional({ nullable: true, checkFalsy: true })
    .isInt({ min: 1 })
    .withMessage('assigned_admin_id must be a positive integer.')
    .toInt(),
  body('assigned_to_user_id')
    .optional({ nullable: true, checkFalsy: true })
    .isInt({ min: 1 })
    .withMessage('assigned_to_user_id must be a positive integer.')
    .toInt(),
  body('remarks')
    .optional({ nullable: true })
    .trim()
    .isLength({ max: 2000 })
    .withMessage('Remarks must not exceed 2000 characters.'),
];

const superAdminAssignValidator = [
  ...idParamValidator,
  body('department_id')
    .notEmpty()
    .withMessage('department_id is required.')
    .isInt({ min: 1 })
    .withMessage('department_id must be a positive integer.')
    .toInt(),
  body('assigned_admin_id')
    .custom((value, { req }) => {
      const candidate = value !== undefined && value !== '' ? value : req.body.assigned_to_user_id;
      if (candidate === undefined || candidate === null || candidate === '') {
        throw new Error('assigned_admin_id is required.');
      }
      const parsed = Number(candidate);
      if (!Number.isInteger(parsed) || parsed < 1) {
        throw new Error('assigned_admin_id must be a positive integer.');
      }
      return true;
    }),
  body('remarks')
    .optional({ nullable: true })
    .trim()
    .isLength({ max: 2000 })
    .withMessage('Remarks must not exceed 2000 characters.'),
];

const superAdminReassignValidator = [
  ...superAdminAssignValidator,
  body('reason')
    .trim()
    .notEmpty()
    .withMessage('Reassignment reason is required.')
    .isLength({ min: 3, max: 1000 })
    .withMessage('Reassignment reason must be between 3 and 1000 characters.'),
];

const superAdminRejectValidator = [
  ...idParamValidator,
  body('reason')
    .custom((value, { req }) => {
      const candidate = String(value || req.body.remarks || '').trim();
      if (candidate.length < 3) {
        throw new Error('Rejection reason must be at least 3 characters.');
      }
      if (candidate.length > 1000) {
        throw new Error('Rejection reason must not exceed 1000 characters.');
      }
      return true;
    }),
];

const createDepartmentAdminValidator = [
  body('name')
    .trim()
    .notEmpty()
    .withMessage('Name is required.')
    .isLength({ min: 2, max: 120 })
    .withMessage('Name must be between 2 and 120 characters.'),
  body('email')
    .trim()
    .notEmpty()
    .withMessage('Email is required.')
    .isEmail()
    .withMessage('Please provide a valid email address.')
    .normalizeEmail({ gmail_remove_dots: false })
    .isLength({ max: 255 })
    .withMessage('Email must not exceed 255 characters.'),
  body('password')
    .isString()
    .withMessage('Password must be a string.')
    .isLength({ min: 8, max: 128 })
    .withMessage('Password must be between 8 and 128 characters.'),
  body('phone')
    .optional({ nullable: true, checkFalsy: true })
    .trim()
    .isLength({ min: 7, max: 20 })
    .withMessage('Phone number must be between 7 and 20 characters.')
    .matches(/^[0-9+\-\s()]+$/)
    .withMessage('Phone number contains invalid characters.'),
  body('department_id')
    .notEmpty()
    .withMessage('department_id is required for a department administrator.')
    .isInt({ min: 1 })
    .withMessage('department_id must be a positive integer.')
    .toInt(),
];

const updateDepartmentAdminValidator = [
  ...idParamValidator,
  body('name')
    .optional()
    .trim()
    .isLength({ min: 2, max: 120 })
    .withMessage('Name must be between 2 and 120 characters.'),
  body('email')
    .optional()
    .trim()
    .isEmail()
    .withMessage('Please provide a valid email address.')
    .normalizeEmail({ gmail_remove_dots: false })
    .isLength({ max: 255 })
    .withMessage('Email must not exceed 255 characters.'),
  body('password')
    .optional({ checkFalsy: true })
    .isString()
    .isLength({ min: 8, max: 128 })
    .withMessage('Password must be between 8 and 128 characters.'),
  body('phone')
    .optional({ nullable: true, checkFalsy: true })
    .trim()
    .isLength({ min: 7, max: 20 })
    .withMessage('Phone number must be between 7 and 20 characters.')
    .matches(/^[0-9+\-\s()]+$/)
    .withMessage('Phone number contains invalid characters.'),
  body('department_id')
    .optional()
    .isInt({ min: 1 })
    .withMessage('department_id must be a positive integer.')
    .toInt(),
];

const departmentAdminEscalateValidator = [
  ...idParamValidator,
  body('reason')
    .custom((value, { req }) => {
      const candidate = String(value || req.body.remarks || '').trim();
      if (candidate.length < 5) {
        throw new Error('Escalation reason must be at least 5 characters.');
      }
      if (candidate.length > 1000) {
        throw new Error('Escalation reason must not exceed 1000 characters.');
      }
      return true;
    }),
];

const auditLogQueryValidator = [
  query('page')
    .optional()
    .isInt({ min: 1 })
    .withMessage('page must be a positive integer.')
    .toInt(),
  query('limit')
    .optional()
    .isInt({ min: 1, max: 100 })
    .withMessage('limit must be an integer between 1 and 100.')
    .toInt(),
  query('department_id')
    .optional()
    .isInt({ min: 1 })
    .withMessage('department_id must be a positive integer.')
    .toInt(),
  query('actor_user_id')
    .optional()
    .isInt({ min: 1 })
    .withMessage('actor_user_id must be a positive integer.')
    .toInt(),
  query('target_id')
    .optional()
    .isInt({ min: 1 })
    .withMessage('target_id must be a positive integer.')
    .toInt(),
  query('date_from')
    .optional()
    .isISO8601()
    .withMessage('date_from must be a valid ISO-8601 date.'),
  query('date_to')
    .optional()
    .isISO8601()
    .withMessage('date_to must be a valid ISO-8601 date.'),
];

const adminPriorityFactorsValidator = [
  ...idParamValidator,
  body('severity_level')
    .optional()
    .trim()
    .customSanitizer(normalizePriorityInput)
    .isIn(PRIORITY_LEVELS)
    .withMessage(`severity_level must be one of: ${PRIORITY_LEVELS.join(', ')}.`),
  body('public_safety_impact')
    .optional()
    .isInt({ min: 1, max: 5 })
    .withMessage('public_safety_impact must be an integer between 1 and 5.')
    .toInt(),
  body('remarks')
    .optional({ nullable: true })
    .trim()
    .isLength({ max: 1000 })
    .withMessage('Remarks must not exceed 1000 characters.'),
];

const paginationAndIssueQueryValidator = [
  query('page')
    .optional()
    .isInt({ min: 1 })
    .withMessage('page must be a positive integer.')
    .toInt(),
  query('limit')
    .optional()
    .isInt({ min: 1, max: 100 })
    .withMessage('limit must be an integer between 1 and 100.')
    .toInt(),
  query('status')
    .optional()
    .trim()
    .isIn(ALL_STATUSES)
    .withMessage(`status must be one of: ${ALL_STATUSES.join(', ')}.`),
  query('priority_level')
    .optional()
    .trim()
    .customSanitizer(normalizePriorityInput)
    .isIn(PRIORITY_LEVELS)
    .withMessage(`priority_level must be one of: ${PRIORITY_LEVELS.join(', ')}.`),
  query('category_id')
    .optional()
    .isInt({ min: 1 })
    .withMessage('category_id must be a positive integer.')
    .toInt(),
  query('department_id')
    .optional()
    .isInt({ min: 1 })
    .withMessage('department_id must be a positive integer.')
    .toInt(),
  query('assigned_admin_id')
    .optional()
    .isInt({ min: 1 })
    .withMessage('assigned_admin_id must be a positive integer.')
    .toInt(),
  query('unassigned_only')
    .optional()
    .isBoolean()
    .withMessage('unassigned_only must be true or false.')
    .toBoolean(),
  query('user_id')
    .optional()
    .isInt({ min: 1 })
    .withMessage('user_id must be a positive integer.')
    .toInt(),
  query('date_from')
    .optional()
    .isISO8601()
    .withMessage('date_from must be a valid ISO-8601 date.'),
  query('date_to')
    .optional()
    .isISO8601()
    .withMessage('date_to must be a valid ISO-8601 date.'),
  query('latitude')
    .optional()
    .isFloat({ min: -90, max: 90 })
    .withMessage('latitude must be between -90 and 90.')
    .toFloat(),
  query('longitude')
    .optional()
    .isFloat({ min: -180, max: 180 })
    .withMessage('longitude must be between -180 and 180.')
    .toFloat(),
  query('radius_km')
    .optional()
    .isFloat({ min: 0.1, max: 500 })
    .withMessage('radius_km must be between 0.1 and 500.')
    .toFloat(),
  query('min_lat')
    .optional()
    .isFloat({ min: -90, max: 90 })
    .withMessage('min_lat must be between -90 and 90.')
    .toFloat(),
  query('max_lat')
    .optional()
    .isFloat({ min: -90, max: 90 })
    .withMessage('max_lat must be between -90 and 90.')
    .toFloat(),
  query('min_lng')
    .optional()
    .isFloat({ min: -180, max: 180 })
    .withMessage('min_lng must be between -180 and 180.')
    .toFloat(),
  query('max_lng')
    .optional()
    .isFloat({ min: -180, max: 180 })
    .withMessage('max_lng must be between -180 and 180.')
    .toFloat(),
  query('sort_order')
    .optional()
    .trim()
    .isIn(['asc', 'desc', 'ASC', 'DESC'])
    .withMessage('sort_order must be asc or desc.'),
];

const duplicateCheckValidator = [
  query('latitude')
    .optional({ nullable: true, checkFalsy: true })
    .isFloat({ min: -90, max: 90 })
    .withMessage('latitude must be between -90 and 90.')
    .toFloat(),
  query('longitude')
    .optional({ nullable: true, checkFalsy: true })
    .isFloat({ min: -180, max: 180 })
    .withMessage('longitude must be between -180 and 180.')
    .toFloat(),
  query('category_id')
    .notEmpty()
    .withMessage('category_id is required.')
    .isInt({ min: 1 })
    .withMessage('category_id must be a positive integer.')
    .toInt(),
  query('radius_meters')
    .optional()
    .isFloat({ min: 10, max: 5000 })
    .withMessage('radius_meters must be between 10 and 5000.')
    .toFloat(),
  query('window_days')
    .optional()
    .isInt({ min: 1, max: 365 })
    .withMessage('window_days must be between 1 and 365.')
    .toInt(),
];

const aiConfirmValidator = [
  ...idParamValidator,
  body('action')
    .trim()
    .notEmpty()
    .withMessage('action is required.')
    .isIn(['confirmed', 'corrected', 'dismissed'])
    .withMessage('action must be confirmed, corrected, or dismissed.'),
  body('final_category_id')
    .optional({ nullable: true, checkFalsy: true })
    .isInt({ min: 1 })
    .withMessage('final_category_id must be a positive integer.')
    .toInt(),
];

const feedQueryValidator = [
  ...paginationAndIssueQueryValidator,
  query('tab')
    .optional()
    .trim()
    .isIn(FEED_TABS)
    .withMessage(`tab must be one of: ${FEED_TABS.join(', ')}.`),
];

const mapQueryValidator = [
  ...paginationAndIssueQueryValidator.filter((chain) => {
    const fields = chain.builder && chain.builder.fields;
    return !Array.isArray(fields) || !fields.includes('limit');
  }),
  query('limit')
    .optional()
    .isInt({ min: 1, max: 500 })
    .withMessage('limit must be an integer between 1 and 500.')
    .toInt(),
  query('grid_precision')
    .optional()
    .isInt({ min: 1, max: 4 })
    .withMessage('grid_precision must be an integer between 1 and 4.')
    .toInt(),
];

const commentValidator = [
  ...idParamValidator,
  (req, _res, next) => {
    if (req.body && req.body.content === undefined) {
      const fallback = req.body.comment_text ?? req.body.comment;
      if (fallback !== undefined) {
        req.body.content = fallback;
      }
    }
    next();
  },
  body('content')
    .trim()
    .notEmpty()
    .withMessage('Comment content is required.')
    .isLength({ min: 2, max: 1500 })
    .withMessage('Comment must be between 2 and 1500 characters.'),
];

const reportContentValidator = [
  body('target_type')
    .trim()
    .notEmpty()
    .withMessage('target_type is required.')
    .isIn(['issue', 'comment'])
    .withMessage('target_type must be issue or comment.'),
  body('issue_id')
    .if(body('target_type').equals('issue'))
    .notEmpty()
    .withMessage('issue_id is required when reporting an issue.')
    .isInt({ min: 1 })
    .withMessage('issue_id must be a positive integer.')
    .toInt(),
  body('comment_id')
    .if(body('target_type').equals('comment'))
    .notEmpty()
    .withMessage('comment_id is required when reporting a comment.')
    .isInt({ min: 1 })
    .withMessage('comment_id must be a positive integer.')
    .toInt(),
  body('reason')
    .trim()
    .notEmpty()
    .withMessage('Report reason is required.')
    .isLength({ min: 3, max: 100 })
    .withMessage('Reason must be between 3 and 100 characters.'),
  body('details')
    .optional({ nullable: true })
    .trim()
    .isLength({ max: 1000 })
    .withMessage('Details must not exceed 1000 characters.'),
];

const moderateCommentValidator = [
  param('commentId')
    .isInt({ min: 1 })
    .withMessage('commentId must be a positive integer.')
    .toInt(),
  body('moderation_status')
    .trim()
    .notEmpty()
    .withMessage('moderation_status is required.')
    .isIn(MODERATION_STATUSES)
    .withMessage(`moderation_status must be one of: ${MODERATION_STATUSES.join(', ')}.`),
  body('reason')
    .optional({ nullable: true })
    .trim()
    .isLength({ max: 500 })
    .withMessage('Moderation reason must not exceed 500 characters.'),
];

const reviewReportValidator = [
  param('reportId')
    .isInt({ min: 1 })
    .withMessage('reportId must be a positive integer.')
    .toInt(),
  body('status')
    .trim()
    .notEmpty()
    .withMessage('status is required.')
    .isIn(REPORT_REVIEW_STATUSES)
    .withMessage(`status must be one of: ${REPORT_REVIEW_STATUSES.join(', ')}.`),
  body('review_notes')
    .optional({ nullable: true })
    .trim()
    .isLength({ max: 1000 })
    .withMessage('review_notes must not exceed 1000 characters.'),
];

const departmentCreateValidator = [
  body('name')
    .trim()
    .notEmpty()
    .withMessage('Department name is required.')
    .isLength({ min: 2, max: 150 })
    .withMessage('Department name must be between 2 and 150 characters.'),
  body('code')
    .trim()
    .notEmpty()
    .withMessage('Department code is required.')
    .isLength({ min: 2, max: 40 })
    .withMessage('Department code must be between 2 and 40 characters.')
    .matches(/^[A-Za-z0-9_-]+$/)
    .withMessage('Department code may only contain letters, numbers, hyphens, and underscores.'),
  body('jurisdiction')
    .optional()
    .trim()
    .isLength({ min: 2, max: 150 })
    .withMessage('Jurisdiction must be between 2 and 150 characters.'),
  body('sla_hours')
    .optional()
    .isInt({ min: 1, max: 720 })
    .withMessage('sla_hours must be between 1 and 720.')
    .toInt(),
  body('contact_email')
    .optional({ nullable: true, checkFalsy: true })
    .trim()
    .isEmail()
    .withMessage('contact_email must be a valid email address.'),
];

const departmentUpdateValidator = [
  ...idParamValidator,
  body('name')
    .optional()
    .trim()
    .isLength({ min: 2, max: 150 })
    .withMessage('Department name must be between 2 and 150 characters.'),
  body('code')
    .optional()
    .trim()
    .isLength({ min: 2, max: 40 })
    .matches(/^[A-Za-z0-9_-]+$/)
    .withMessage('Department code may only contain letters, numbers, hyphens, and underscores.'),
  body('sla_hours')
    .optional()
    .isInt({ min: 1, max: 720 })
    .withMessage('sla_hours must be between 1 and 720.')
    .toInt(),
  body('is_active')
    .optional()
    .isBoolean()
    .withMessage('is_active must be a boolean.')
    .toBoolean(),
];

const disputeResolutionValidator = [
  ...idParamValidator,
  body('reason')
    .trim()
    .notEmpty()
    .withMessage('A dispute reason is required when reopening a resolved complaint.')
    .isLength({ min: 5, max: 1000 })
    .withMessage('Reason must be between 5 and 1000 characters.'),
];

const feedbackSubmitValidator = [
  body('issue_id')
    .notEmpty()
    .withMessage('issue_id is required.')
    .isInt({ min: 1 })
    .withMessage('issue_id must be a positive integer.')
    .toInt(),
  body('resolution_rating')
    .notEmpty()
    .withMessage('resolution_rating is required.')
    .isInt({ min: 1, max: 5 })
    .withMessage('resolution_rating must be an integer between 1 and 5.')
    .toInt(),
  body('service_rating')
    .optional({ nullable: true })
    .isInt({ min: 1, max: 5 })
    .withMessage('service_rating must be an integer between 1 and 5.')
    .toInt(),
  body('feedback_comment')
    .optional({ nullable: true })
    .trim()
    .isLength({ max: 2000 })
    .withMessage('feedback_comment must not exceed 2000 characters.'),
  body('is_public_comment')
    .optional()
    .isBoolean()
    .withMessage('is_public_comment must be a boolean.')
    .toBoolean(),
];

const notificationQueryValidator = [
  query('page')
    .optional()
    .isInt({ min: 1 })
    .withMessage('page must be a positive integer.')
    .toInt(),
  query('limit')
    .optional()
    .isInt({ min: 1, max: 100 })
    .withMessage('limit must be an integer between 1 and 100.')
    .toInt(),
  query('is_read')
    .optional()
    .isBoolean()
    .withMessage('is_read must be true or false.')
    .toBoolean(),
];

module.exports = {
  idParamValidator,
  registerValidator,
  loginValidator,
  updateProfileValidator,
  createIssueValidator,
  updateIssueValidator,
  adminUpdateStatusValidator,
  adminAssignDepartmentValidator,
  superAdminAssignValidator,
  superAdminReassignValidator,
  superAdminRejectValidator,
  createDepartmentAdminValidator,
  updateDepartmentAdminValidator,
  departmentAdminEscalateValidator,
  auditLogQueryValidator,
  adminPriorityFactorsValidator,
  paginationAndIssueQueryValidator,
  duplicateCheckValidator,
  aiConfirmValidator,
  feedQueryValidator,
  mapQueryValidator,
  commentValidator,
  reportContentValidator,
  moderateCommentValidator,
  reviewReportValidator,
  departmentCreateValidator,
  departmentUpdateValidator,
  disputeResolutionValidator,
  feedbackSubmitValidator,
  notificationQueryValidator,
};
