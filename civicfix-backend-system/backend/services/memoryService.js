const { query } = require('../config/db');
const {
  getRecurringRadiusMeters,
  getRecurringWindowDays,
  getRecurringMinOccurrences,
} = require('./settingsService');

/**
 * Lists distinct localities with historical complaint counts and resolution metrics.
 */
const listLocalities = async ({ search = undefined, page = 1, limit = 30 } = {}) => {
  const offset = (page - 1) * limit;
  const params = [];
  const conditions = [`i.is_public = TRUE`, `i.status <> 'Rejected'`, `COALESCE(TRIM(i.locality), '') <> ''`];

  if (search) {
    params.push(`%${String(search).trim()}%`);
    conditions.push(`i.locality ILIKE $${params.length}`);
  }

  const whereClause = `WHERE ${conditions.join(' AND ')}`;

  const countRes = await query(
    `SELECT COUNT(DISTINCT LOWER(TRIM(i.locality)))::INTEGER AS total
     FROM issues i
     ${whereClause}`,
    params
  );

  const dataParams = [...params, limit, offset];
  const { rows } = await query(
    `SELECT
       MIN(TRIM(i.locality)) AS locality,
       COUNT(*)::INTEGER AS total_complaints,
       COUNT(*) FILTER (WHERE i.status IN ('Resolved', 'Closed'))::INTEGER AS resolved_complaints,
       COUNT(*) FILTER (WHERE i.status IN ('Pending', 'Verified', 'Assigned', 'In Progress', 'Escalated'))::INTEGER AS unresolved_complaints,
       COALESCE(SUM(i.reopen_count), 0)::INTEGER AS total_reopens,
       MAX(i.submitted_at) AS last_reported_at
     FROM issues i
     ${whereClause}
     GROUP BY LOWER(TRIM(i.locality))
     ORDER BY total_complaints DESC, locality ASC
     LIMIT $${dataParams.length - 1}
     OFFSET $${dataParams.length}`,
    dataParams
  );

  return {
    items: rows,
    pagination: { page, limit, total: countRes.rows[0].total },
  };
};

/**
 * Detects genuine recurring issue clusters by matching:
 *  - SAME category_id
 *  - Geographic proximity within recurring_radius_meters
 *  - Within recurring_window_days
 *  - Meeting minimum occurrence threshold (>= recurring_min_occurrences)
 *
 * Does NOT classify unrelated nearby complaints of different categories as recurring.
 */
const findRecurringIssueClusters = async ({
  locality = undefined,
  categoryId = undefined,
  latitude = undefined,
  longitude = undefined,
  radiusKm = undefined,
} = {}) => {
  const [radiusMeters, windowDays, minOccurrences] = await Promise.all([
    getRecurringRadiusMeters(),
    getRecurringWindowDays(),
    getRecurringMinOccurrences(),
  ]);

  const clusterRadiusKm = radiusMeters / 1000.0;

  const baseConditions = [
    'i.is_public = TRUE',
    `i.status <> 'Rejected'`,
    `i.submitted_at >= NOW() - ($1 * INTERVAL '1 day')`,
  ];
  const params = [windowDays, clusterRadiusKm, minOccurrences];

  if (locality) {
    params.push(`%${String(locality).trim()}%`);
    baseConditions.push(`(i.locality ILIKE $${params.length} OR i.address ILIKE $${params.length})`);
  }

  if (categoryId) {
    params.push(Number(categoryId));
    baseConditions.push(`i.category_id = $${params.length}`);
  }

  if (
    latitude !== undefined &&
    longitude !== undefined &&
    Number.isFinite(Number(latitude)) &&
    Number.isFinite(Number(longitude))
  ) {
    const searchRadius = Number(radiusKm) > 0 ? Number(radiusKm) : 5;
    params.push(Number(latitude));
    const latP = `$${params.length}`;
    params.push(Number(longitude));
    const lngP = `$${params.length}`;
    params.push(searchRadius);
    const radP = `$${params.length}`;
    baseConditions.push(`(
      6371.0 * ACOS(
        LEAST(1.0, GREATEST(-1.0,
          COS(RADIANS(${latP})) * COS(RADIANS(i.latitude::DOUBLE PRECISION)) *
          COS(RADIANS(i.longitude::DOUBLE PRECISION) - RADIANS(${lngP})) +
          SIN(RADIANS(${latP})) * SIN(RADIANS(i.latitude::DOUBLE PRECISION))
        ))
      )
    ) <= ${radP}`);
  }

  const whereClause = `WHERE ${baseConditions.join(' AND ')}`;

  // Group into fine geographic grid cells (~200-300m) + exact category_id and verify
  // true pairwise proximity so only genuine same-category recurring hotspots are flagged.
  const { rows } = await query(
    `WITH scoped AS (
       SELECT
         i.id,
         i.complaint_reference,
         i.category_id,
         c.category_name,
         i.title,
         i.locality,
         i.address,
         i.latitude,
         i.longitude,
         i.status,
         i.reopen_count,
         i.submitted_at
       FROM issues i
       INNER JOIN categories c ON c.id = i.category_id
       ${whereClause}
     ),
     neighbor_counts AS (
       SELECT
         a.id,
         a.category_id,
         a.category_name,
         COALESCE(NULLIF(TRIM(a.locality), ''), 'Unspecified') AS locality,
         ROUND(a.latitude::NUMERIC, 3) AS cell_lat,
         ROUND(a.longitude::NUMERIC, 3) AS cell_lng,
         a.latitude,
         a.longitude,
         a.status,
         a.reopen_count,
         a.submitted_at,
         COUNT(b.id)::INTEGER AS nearby_same_category_count
       FROM scoped a
       INNER JOIN scoped b
         ON b.category_id = a.category_id
        AND (
          6371.0 * ACOS(
            LEAST(1.0, GREATEST(-1.0,
              COS(RADIANS(a.latitude::DOUBLE PRECISION)) * COS(RADIANS(b.latitude::DOUBLE PRECISION)) *
              COS(RADIANS(b.longitude::DOUBLE PRECISION) - RADIANS(a.longitude::DOUBLE PRECISION)) +
              SIN(RADIANS(a.latitude::DOUBLE PRECISION)) * SIN(RADIANS(b.latitude::DOUBLE PRECISION))
            ))
          )
        ) <= $2
       GROUP BY a.id, a.category_id, a.category_name, a.locality, a.latitude, a.longitude, a.status, a.reopen_count, a.submitted_at
     )
     SELECT
       category_id,
       category_name,
       MIN(locality) AS locality,
       ROUND(AVG(latitude)::NUMERIC, 6) AS center_latitude,
       ROUND(AVG(longitude)::NUMERIC, 6) AS center_longitude,
       COUNT(*)::INTEGER AS occurrence_count,
       COUNT(*) FILTER (WHERE status IN ('Resolved', 'Closed'))::INTEGER AS resolved_count,
       COUNT(*) FILTER (WHERE status IN ('Pending', 'Verified', 'Assigned', 'In Progress', 'Escalated'))::INTEGER AS unresolved_count,
       COALESCE(SUM(reopen_count), 0)::INTEGER AS total_reopens,
       MIN(submitted_at) AS first_reported_at,
       MAX(submitted_at) AS last_reported_at,
       ARRAY_AGG(id ORDER BY submitted_at DESC) AS issue_ids
     FROM neighbor_counts
     WHERE nearby_same_category_count >= $3
     GROUP BY category_id, category_name, cell_lat, cell_lng
     HAVING COUNT(*) >= $3 OR COALESCE(SUM(reopen_count), 0) >= 1
     ORDER BY occurrence_count DESC, last_reported_at DESC
     LIMIT 50`,
    params
  );

  return {
    criteria: {
      radius_meters: radiusMeters,
      window_days: windowDays,
      min_occurrences: minOccurrences,
    },
    recurring_clusters: rows.map((row) => ({
      category_id: row.category_id,
      category_name: row.category_name,
      locality: row.locality,
      center_latitude: Number(row.center_latitude),
      center_longitude: Number(row.center_longitude),
      occurrence_count: row.occurrence_count,
      resolved_count: row.resolved_count,
      unresolved_count: row.unresolved_count,
      total_reopens: row.total_reopens,
      first_reported_at: row.first_reported_at,
      last_reported_at: row.last_reported_at,
      issue_ids: row.issue_ids,
    })),
  };
};

/**
 * Feature 9 — Full CivicMemory report for a specific locality.
 */
const getLocalityMemory = async ({ locality, months = 12 }) => {
  const cleanLocality = String(locality || '').trim();
  const safeMonths = Math.min(36, Math.max(1, Number(months) || 12));
  const pattern = `%${cleanLocality}%`;

  const [summaryRes, categoryRes, monthlyTrendRes, recentIssuesRes, recurringData] =
    await Promise.all([
      query(
        `SELECT
           COUNT(*)::INTEGER AS total_complaints,
           COUNT(*) FILTER (WHERE status IN ('Resolved', 'Closed'))::INTEGER AS resolved_complaints,
           COUNT(*) FILTER (WHERE status IN ('Pending', 'Verified', 'Assigned', 'In Progress', 'Escalated'))::INTEGER AS unresolved_complaints,
           COUNT(*) FILTER (WHERE status = 'Escalated')::INTEGER AS escalated_complaints,
           COALESCE(SUM(reopen_count), 0)::INTEGER AS total_reopens,
           ROUND(
             AVG(
               CASE WHEN resolved_at IS NOT NULL
               THEN EXTRACT(EPOCH FROM (resolved_at - submitted_at)) / 3600.0
               ELSE NULL END
             )::NUMERIC,
             2
           ) AS avg_resolution_hours
         FROM issues
         WHERE is_public = TRUE
           AND status <> 'Rejected'
           AND (locality ILIKE $1 OR address ILIKE $1)`,
        [pattern]
      ),
      query(
        `SELECT
           c.id AS category_id,
           c.category_name,
           COUNT(i.id)::INTEGER AS complaint_count,
           COUNT(i.id) FILTER (WHERE i.status IN ('Resolved', 'Closed'))::INTEGER AS resolved_count,
           COUNT(i.id) FILTER (WHERE i.status IN ('Pending', 'Verified', 'Assigned', 'In Progress', 'Escalated'))::INTEGER AS unresolved_count
         FROM issues i
         INNER JOIN categories c ON c.id = i.category_id
         WHERE i.is_public = TRUE
           AND i.status <> 'Rejected'
           AND (i.locality ILIKE $1 OR i.address ILIKE $1)
         GROUP BY c.id, c.category_name
         ORDER BY complaint_count DESC`,
        [pattern]
      ),
      query(
        `SELECT
           TO_CHAR(DATE_TRUNC('month', submitted_at), 'YYYY-MM') AS month,
           COUNT(*)::INTEGER AS total_complaints,
           COUNT(*) FILTER (WHERE status IN ('Resolved', 'Closed'))::INTEGER AS resolved_complaints,
           COUNT(*) FILTER (WHERE status IN ('Pending', 'Verified', 'Assigned', 'In Progress', 'Escalated'))::INTEGER AS unresolved_complaints
         FROM issues
         WHERE is_public = TRUE
           AND status <> 'Rejected'
           AND (locality ILIKE $1 OR address ILIKE $1)
           AND submitted_at >= NOW() - ($2 * INTERVAL '1 month')
         GROUP BY DATE_TRUNC('month', submitted_at)
         ORDER BY DATE_TRUNC('month', submitted_at) ASC`,
        [pattern, safeMonths]
      ),
      query(
        `SELECT
           i.id,
           i.complaint_reference,
           i.title,
           i.category_id,
           c.category_name,
           i.status,
           i.priority_level,
           i.supporter_count,
           i.reopen_count,
           i.latitude,
           i.longitude,
           i.address,
           i.locality,
           i.submitted_at,
           i.resolved_at
         FROM issues i
         INNER JOIN categories c ON c.id = i.category_id
         WHERE i.is_public = TRUE
           AND i.status <> 'Rejected'
           AND (i.locality ILIKE $1 OR i.address ILIKE $1)
         ORDER BY i.submitted_at DESC
         LIMIT 25`,
        [pattern]
      ),
      findRecurringIssueClusters({ locality: cleanLocality }),
    ]);

  const monthly = monthlyTrendRes.rows;
  let trendDirection = 'stable';
  if (monthly.length >= 2) {
    const prev = monthly[monthly.length - 2].total_complaints;
    const latest = monthly[monthly.length - 1].total_complaints;
    if (latest > prev) trendDirection = 'increasing';
    else if (latest < prev) trendDirection = 'decreasing';
  }

  return {
    locality: cleanLocality,
    summary: {
      ...summaryRes.rows[0],
      avg_resolution_hours:
        summaryRes.rows[0].avg_resolution_hours !== null
          ? Number(summaryRes.rows[0].avg_resolution_hours)
          : null,
      recurring_cluster_count: recurringData.recurring_clusters.length,
    },
    frequently_affected_categories: categoryRes.rows,
    historical_frequency: {
      months_analyzed: safeMonths,
      trend_direction: trendDirection,
      monthly_series: monthly,
    },
    recurring_issues: recurringData.recurring_clusters,
    recurring_criteria: recurringData.criteria,
    previous_complaints: recentIssuesRes.rows.map((row) => ({
      ...row,
      latitude: Number(row.latitude),
      longitude: Number(row.longitude),
    })),
  };
};

module.exports = {
  listLocalities,
  findRecurringIssueClusters,
  getLocalityMemory,
};
