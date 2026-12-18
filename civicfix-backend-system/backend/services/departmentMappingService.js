const { query } = require('../config/db');

/**
 * Policy mapping from civic complaint categories & AI-detected issue types to
 * municipal department codes (from Migration 002) and keyword hints.
 * Never hardcodes numeric PostgreSQL department IDs; all IDs are resolved
 * dynamically from active rows in the `departments` table.
 */
const CATEGORY_DEPARTMENT_POLICIES = Object.freeze([
  {
    categoryNames: ['roads and potholes'],
    detectedTypes: ['potholes', 'road damage'],
    preferredCodes: ['PWD-ROADS'],
    keywords: ['road', 'pothole', 'pavement', 'public works', 'pwd', 'highway'],
  },
  {
    categoryNames: ['waste management'],
    detectedTypes: ['garbage'],
    preferredCodes: ['SWM'],
    keywords: ['solid waste', 'waste', 'garbage', 'trash', 'refuse'],
  },
  {
    categoryNames: ['drainage problems', 'waterlogging'],
    detectedTypes: ['drainage problems', 'waterlogging'],
    preferredCodes: ['DRAINAGE'],
    keywords: ['drainage', 'stormwater', 'sewer', 'waterlog', 'flood'],
  },
  {
    categoryNames: ['water supply'],
    detectedTypes: ['water leakage'],
    preferredCodes: ['WATER'],
    keywords: ['water supply', 'water', 'pipeline', 'distribution'],
  },
  {
    categoryNames: ['streetlights'],
    detectedTypes: ['damaged streetlights'],
    preferredCodes: ['LIGHTING'],
    keywords: ['street lighting', 'lighting', 'streetlight', 'electrical', 'lamp'],
  },
  {
    categoryNames: ['public sanitation'],
    detectedTypes: ['public sanitation'],
    preferredCodes: ['SANITATION'],
    keywords: ['sanitation', 'public health', 'hygiene', 'toilet'],
  },
  {
    categoryNames: ['other'],
    detectedTypes: ['public infrastructure damage', 'other'],
    preferredCodes: ['GENERAL'],
    keywords: ['general municipal', 'general', 'municipal'],
  },
]);

const normalizeText = (value) => String(value || '').trim().toLowerCase();

/**
 * Loads active departments from PostgreSQL dynamically.
 * Uses only active departments so deactivated departments are never suggested.
 */
const loadActiveDepartments = async (dbClient = null) => {
  const exec = dbClient ? dbClient.query.bind(dbClient) : query;
  try {
    const { rows } = await exec(
      `SELECT id, name, code, jurisdiction, sla_hours, is_active
       FROM departments
       WHERE is_active = TRUE
       ORDER BY id ASC`
    );
    return rows;
  } catch (err) {
    // PostgreSQL 42P01 = undefined_table (if queried before migration 002 runs)
    if (err && err.code === '42P01') {
      return [];
    }
    throw err;
  }
};

/**
 * Resolves a suggested municipal department from a list of active PostgreSQL
 * `departments` rows using category name and optional detected issue type.
 */
const mapCategoryToDepartment = ({
  categoryId = null,
  categoryName = null,
  detectedIssueType = null,
  preferredDepartmentCode = null,
  departments = [],
} = {}) => {
  const activeDepts = Array.isArray(departments)
    ? departments.filter((d) => d && d.is_active !== false)
    : [];

  const cleanCategoryName = normalizeText(categoryName);
  const cleanDetectedType = normalizeText(detectedIssueType);
  const cleanPreferredCode = String(preferredDepartmentCode || '').trim().toUpperCase();

  if (activeDepts.length === 0) {
    return {
      department_id: null,
      department_name: null,
      department_code: null,
      jurisdiction: null,
      sla_hours: null,
      matched_by: 'no_active_departments',
      confidence: 'none',
      matched_category_id: categoryId || null,
      matched_category_name: categoryName || null,
      auto_assigned: false,
      requires_super_admin_approval: true,
    };
  }

  const findByCode = (code) =>
    activeDepts.find((d) => String(d.code || '').trim().toUpperCase() === code.toUpperCase());

  const findByKeywords = (keywords) =>
    activeDepts.find((d) => {
      const hay = `${normalizeText(d.name)} ${normalizeText(d.code)} ${normalizeText(d.description)}`;
      return keywords.some((kw) => hay.includes(kw));
    });

  // 1. Match explicit category policy first (authoritative municipal routing)
  let policy = null;
  if (cleanCategoryName) {
    policy = CATEGORY_DEPARTMENT_POLICIES.find((p) => p.categoryNames.includes(cleanCategoryName));
  }
  if (!policy && cleanDetectedType) {
    policy = CATEGORY_DEPARTMENT_POLICIES.find((p) => p.detectedTypes.includes(cleanDetectedType));
  }

  let matchedDept = null;
  let matchedBy = 'unmapped';
  let mappingConfidence = 'low';

  if (policy) {
    for (const code of policy.preferredCodes) {
      const byCode = findByCode(code);
      if (byCode) {
        matchedDept = byCode;
        matchedBy = 'category_code_policy';
        mappingConfidence = 'high';
        break;
      }
    }

    if (!matchedDept) {
      const byKw = findByKeywords(policy.keywords);
      if (byKw) {
        matchedDept = byKw;
        matchedBy = 'keyword_match';
        mappingConfidence = 'medium';
      }
    }
  }

  // 2. If category is custom/unknown, try matching category words directly against active departments
  if (!matchedDept && cleanCategoryName) {
    const tokens = cleanCategoryName.split(/[\s/&,-]+/).filter((t) => t.length >= 4);
    if (tokens.length > 0) {
      const dynamicMatch = findByKeywords(tokens);
      if (dynamicMatch) {
        matchedDept = dynamicMatch;
        matchedBy = 'dynamic_category_keyword';
        mappingConfidence = 'medium';
      }
    }
  }

  // 3. Optional AI department code hint (only when category policy didn't match)
  if (!matchedDept && cleanPreferredCode) {
    const hinted = findByCode(cleanPreferredCode);
    if (hinted) {
      matchedDept = hinted;
      matchedBy = 'ai_department_hint';
      mappingConfidence = 'medium';
    }
  }

  // 4. Safe fallback to General Municipal Services (code GENERAL) if available
  if (!matchedDept) {
    const generalDept = findByCode('GENERAL') || findByKeywords(['general municipal', 'general']);
    if (generalDept) {
      matchedDept = generalDept;
      matchedBy = cleanCategoryName === 'other' ? 'category_code_policy' : 'general_fallback';
      mappingConfidence = cleanCategoryName === 'other' ? 'high' : 'low';
    }
  }

  if (!matchedDept) {
    return {
      department_id: null,
      department_name: null,
      department_code: null,
      jurisdiction: null,
      sla_hours: null,
      matched_by: 'unmapped',
      confidence: 'none',
      matched_category_id: categoryId || null,
      matched_category_name: categoryName || null,
      auto_assigned: false,
      requires_super_admin_approval: true,
    };
  }

  return {
    department_id: matchedDept.id,
    department_name: matchedDept.name,
    department_code: matchedDept.code,
    jurisdiction: matchedDept.jurisdiction || 'City-Wide',
    sla_hours: matchedDept.sla_hours !== undefined ? Number(matchedDept.sla_hours) : null,
    matched_by: matchedBy,
    confidence: mappingConfidence,
    matched_category_id: categoryId || null,
    matched_category_name: categoryName || null,
    auto_assigned: false,
    requires_super_admin_approval: true,
  };
};

/**
 * Convenience DB-backed resolver given a category_id and/or category_name.
 */
const suggestDepartmentForCategory = async ({
  categoryId = null,
  categoryName = null,
  detectedIssueType = null,
  dbClient = null,
} = {}) => {
  const exec = dbClient ? dbClient.query.bind(dbClient) : query;
  let resolvedCategoryId = categoryId ? Number(categoryId) : null;
  let resolvedCategoryName = categoryName || null;

  if (resolvedCategoryId && !resolvedCategoryName) {
    const catRes = await exec(
      'SELECT id, category_name FROM categories WHERE id = $1 LIMIT 1',
      [resolvedCategoryId]
    );
    if (catRes.rows[0]) {
      resolvedCategoryId = catRes.rows[0].id;
      resolvedCategoryName = catRes.rows[0].category_name;
    }
  }

  const departments = await loadActiveDepartments(dbClient);
  return mapCategoryToDepartment({
    categoryId: resolvedCategoryId,
    categoryName: resolvedCategoryName,
    detectedIssueType,
    departments,
  });
};

/**
 * Enriches an array of categories with their dynamically resolved responsible department.
 */
const enrichCategoriesWithDepartments = (categories = [], departments = []) =>
  categories.map((cat) => ({
    ...cat,
    suggested_department: mapCategoryToDepartment({
      categoryId: cat.id,
      categoryName: cat.category_name,
      departments,
    }),
  }));

module.exports = {
  CATEGORY_DEPARTMENT_POLICIES,
  loadActiveDepartments,
  mapCategoryToDepartment,
  suggestDepartmentForCategory,
  enrichCategoriesWithDepartments,
};
