const { query } = require('../config/db');
const { buildIssueImageMeta } = require('./fileService');

/**
 * Feature 4 — Interactive Civic Map:
 * Returns map-ready complaint pins with real stored GPS coordinates (never fabricated),
 * category, status, priority, locality, created date, and public image reference.
 */
const getMapIssues = async (filters = {}) => {
  const limit = Number(filters.limit) > 0 ? Math.min(Number(filters.limit), 500) : 250;
  const conditions = [
    'i.is_public = TRUE',
    'i.latitude IS NOT NULL',
    'i.longitude IS NOT NULL',
    `i.status <> 'Rejected'`,
  ];
  const params = [];

  if (filters.category_id) {
    params.push(Number(filters.category_id));
    conditions.push(`i.category_id = $${params.length}`);
  }

  if (filters.status) {
    params.push(filters.status);
    conditions.push(`i.status = $${params.length}`);
  }

  if (filters.priority_level) {
    params.push(filters.priority_level);
    conditions.push(`i.priority_level = $${params.length}`);
  }

  if (filters.locality) {
    params.push(`%${String(filters.locality).trim()}%`);
    conditions.push(`(i.locality ILIKE $${params.length} OR i.address ILIKE $${params.length})`);
  }

  if (filters.jurisdiction_id) {
    params.push(Number(filters.jurisdiction_id));
    conditions.push(`i.jurisdiction_id = $${params.length}`);
  }

  if (filters.jurisdiction_id) {
    params.push(Number(filters.jurisdiction_id));
    conditions.push(`i.jurisdiction_id = $${params.length}`);
  }

  if (filters.date_from) {
    params.push(filters.date_from);
    conditions.push(`i.submitted_at >= $${params.length}::timestamptz`);
  }

  if (filters.date_to) {
    params.push(filters.date_to);
    conditions.push(`i.submitted_at <= $${params.length}::timestamptz`);
  }

  // Geographic viewport bounding box
  if (filters.min_lat !== undefined && filters.min_lat !== '') {
    params.push(Number(filters.min_lat));
    conditions.push(`i.latitude >= $${params.length}`);
  }
  if (filters.max_lat !== undefined && filters.max_lat !== '') {
    params.push(Number(filters.max_lat));
    conditions.push(`i.latitude <= $${params.length}`);
  }
  if (filters.min_lng !== undefined && filters.min_lng !== '') {
    params.push(Number(filters.min_lng));
    conditions.push(`i.longitude >= $${params.length}`);
  }
  if (filters.max_lng !== undefined && filters.max_lng !== '') {
    params.push(Number(filters.max_lng));
    conditions.push(`i.longitude <= $${params.length}`);
  }

  // Optional proximity radius filter
  if (
    filters.latitude !== undefined &&
    filters.latitude !== '' &&
    filters.longitude !== undefined &&
    filters.longitude !== ''
  ) {
    const centerLat = Number(filters.latitude);
    const centerLng = Number(filters.longitude);
    const radiusKm = Number(filters.radius_km) > 0 ? Number(filters.radius_km) : 10;

    if (Number.isFinite(centerLat) && Number.isFinite(centerLng)) {
      params.push(centerLat);
      const latParam = `$${params.length}`;
      params.push(centerLng);
      const lngParam = `$${params.length}`;
      params.push(radiusKm);
      const radiusParam = `$${params.length}`;

      conditions.push(`(
        6371.0 * ACOS(
          LEAST(1.0, GREATEST(-1.0,
            COS(RADIANS(${latParam})) * COS(RADIANS(i.latitude::DOUBLE PRECISION)) *
            COS(RADIANS(i.longitude::DOUBLE PRECISION) - RADIANS(${lngParam})) +
            SIN(RADIANS(${latParam})) * SIN(RADIANS(i.latitude::DOUBLE PRECISION))
          ))
        )
      ) <= ${radiusParam}`);
    }
  }

  const whereClause = `WHERE ${conditions.join(' AND ')}`;
  params.push(limit);

  const { rows } = await query(
    `SELECT
       i.id,
       i.complaint_reference,
       i.title,
       i.latitude,
       i.longitude,
       i.category_id,
       c.category_name,
       i.status,
       i.priority_level,
       i.priority_score,
       i.locality,
       i.address,
       i.supporter_count,
       i.image_path,
       i.submitted_at
     FROM issues i
     INNER JOIN categories c ON c.id = i.category_id
     ${whereClause}
     ORDER BY i.priority_score DESC, i.submitted_at DESC
     LIMIT $${params.length}`,
    params
  );

  return rows.map((row) => {
    const imageMeta = buildIssueImageMeta({ ...row, is_public: true });
    return {
      complaint_id: row.id,
      complaint_reference: row.complaint_reference,
      title: row.title,
      latitude: Number(row.latitude),
      longitude: Number(row.longitude),
      category_id: row.category_id,
      category: row.category_name,
      status: row.status,
      priority: row.priority_level,
      priority_score: Number(row.priority_score || 0),
      locality: row.locality,
      address: row.address,
      supporter_count: row.supporter_count || 0,
      created_at: row.submitted_at,
      image_available: imageMeta.image_available,
      public_image_url: imageMeta.public_image_url,
    };
  });
};

/**
 * Feature 5 — Civic Heatmap:
 * Computes live PostgreSQL aggregates for total, unresolved, resolved, category-wise,
 * locality-wise, and rounded spatial grid density points with optional date-range filters.
 */
const getHeatmapData = async (filters = {}) => {
  const precision =
    Number.isInteger(Number(filters.grid_precision)) &&
    Number(filters.grid_precision) >= 1 &&
    Number(filters.grid_precision) <= 4
      ? Number(filters.grid_precision)
      : 3; // 3 decimal places (~110m grid cell)

  const conditions = ['i.is_public = TRUE', `i.status <> 'Rejected'`];
  const params = [];

  if (filters.date_from) {
    params.push(filters.date_from);
    conditions.push(`i.submitted_at >= $${params.length}::timestamptz`);
  }

  if (filters.date_to) {
    params.push(filters.date_to);
    conditions.push(`i.submitted_at <= $${params.length}::timestamptz`);
  }

  if (filters.category_id) {
    params.push(Number(filters.category_id));
    conditions.push(`i.category_id = $${params.length}`);
  }

  if (filters.status) {
    params.push(filters.status);
    conditions.push(`i.status = $${params.length}`);
  }

  if (filters.locality) {
    params.push(`%${String(filters.locality).trim()}%`);
    conditions.push(`(i.locality ILIKE $${params.length} OR i.address ILIKE $${params.length})`);
  }

  if (filters.jurisdiction_id) {
    params.push(Number(filters.jurisdiction_id));
    conditions.push(`i.jurisdiction_id = $${params.length}`);
  }

  const whereClause = `WHERE ${conditions.join(' AND ')}`;

  const [totalsRes, byCategoryRes, byLocalityRes, densityRes] = await Promise.all([
    query(
      `SELECT
         COUNT(*)::INTEGER AS total_issues,
         COUNT(*) FILTER (WHERE i.status IN ('Pending', 'Verified', 'Assigned', 'In Progress', 'Escalated'))::INTEGER AS unresolved_issues,
         COUNT(*) FILTER (WHERE i.status IN ('Resolved', 'Closed'))::INTEGER AS resolved_issues
       FROM issues i
       ${whereClause}`,
      params
    ),
    query(
      `SELECT
         c.id AS category_id,
         c.category_name,
         COUNT(i.id)::INTEGER AS total_issues,
         COUNT(i.id) FILTER (WHERE i.status IN ('Pending', 'Verified', 'Assigned', 'In Progress', 'Escalated'))::INTEGER AS unresolved_issues,
         COUNT(i.id) FILTER (WHERE i.status IN ('Resolved', 'Closed'))::INTEGER AS resolved_issues
       FROM issues i
       INNER JOIN categories c ON c.id = i.category_id
       ${whereClause}
       GROUP BY c.id, c.category_name
       ORDER BY total_issues DESC, c.id ASC`,
      params
    ),
    query(
      `SELECT
         COALESCE(NULLIF(TRIM(i.locality), ''), 'Unspecified') AS locality,
         COUNT(*)::INTEGER AS total_issues,
         COUNT(*) FILTER (WHERE i.status IN ('Pending', 'Verified', 'Assigned', 'In Progress', 'Escalated'))::INTEGER AS unresolved_issues,
         COUNT(*) FILTER (WHERE i.status IN ('Resolved', 'Closed'))::INTEGER AS resolved_issues,
         ROUND(AVG(i.latitude)::NUMERIC, 6) AS center_latitude,
         ROUND(AVG(i.longitude)::NUMERIC, 6) AS center_longitude
       FROM issues i
       ${whereClause}
       GROUP BY COALESCE(NULLIF(TRIM(i.locality), ''), 'Unspecified')
       ORDER BY total_issues DESC
       LIMIT 100`,
      params
    ),
    query(
      `SELECT
         ROUND(i.latitude::NUMERIC, ${precision}) AS grid_latitude,
         ROUND(i.longitude::NUMERIC, ${precision}) AS grid_longitude,
         COUNT(*)::INTEGER AS issue_count,
         COUNT(*) FILTER (WHERE i.status IN ('Pending', 'Verified', 'Assigned', 'In Progress', 'Escalated'))::INTEGER AS unresolved_count,
         ROUND(AVG(i.priority_score)::NUMERIC, 2) AS avg_priority_score,
         ROUND(SUM(GREATEST(1, i.priority_score / 25.0))::NUMERIC, 2) AS weight
       FROM issues i
       ${whereClause}
       GROUP BY ROUND(i.latitude::NUMERIC, ${precision}), ROUND(i.longitude::NUMERIC, ${precision})
       ORDER BY issue_count DESC, weight DESC
       LIMIT 500`,
      params
    ),
  ]);

  return {
    summary: totalsRes.rows[0],
    grid_precision: precision,
    category_distribution: byCategoryRes.rows,
    locality_distribution: byLocalityRes.rows.map((row) => ({
      locality: row.locality,
      total_issues: row.total_issues,
      unresolved_issues: row.unresolved_issues,
      resolved_issues: row.resolved_issues,
      center_latitude: Number(row.center_latitude),
      center_longitude: Number(row.center_longitude),
    })),
    geographic_density: densityRes.rows.map((row) => ({
      latitude: Number(row.grid_latitude),
      longitude: Number(row.grid_longitude),
      issue_count: row.issue_count,
      unresolved_count: row.unresolved_count,
      avg_priority_score: Number(row.avg_priority_score || 0),
      weight: Number(row.weight || 1),
    })),
  };
};

module.exports = {
  getMapIssues,
  getHeatmapData,
};
