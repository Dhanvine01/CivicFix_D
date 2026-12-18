const db = require('../config/db');
const env = require('../config/env');
const { AppError } = require('../utils/response');

const getPredictiveIssueHotspots = async (
  {
    locality = null,
    categoryId = null,
    jurisdictionId = null,
    lookbackDays = 180,
    minHistoricalThreshold = null,
  } = {},
  executor = db
) => {
  const minThreshold = Number(
    minHistoricalThreshold ||
      env.predictionMinHistoricalIssues ||
      process.env.PREDICTION_MIN_HISTORICAL_ISSUES ||
      3
  );
  const safeLookbackDays = Math.max(14, Math.min(730, Number(lookbackDays) || 180));

  const params = [safeLookbackDays];
  const filters = [`i.submitted_at >= CURRENT_TIMESTAMP - ($1::int * INTERVAL '1 day')`];

  if (locality) {
    params.push(`%${String(locality).trim()}%`);
    filters.push(`(i.locality ILIKE $${params.length} OR i.address ILIKE $${params.length})`);
  }
  if (categoryId) {
    params.push(Number(categoryId));
    filters.push(`i.category_id = $${params.length}`);
  }
  if (jurisdictionId) {
    params.push(Number(jurisdictionId));
    filters.push(`i.jurisdiction_id = $${params.length}`);
  }

  const totalCountRes = await executor.query(
    `SELECT COUNT(*)::int AS total_historical_issues
     FROM issues i
     WHERE ${filters.join(' AND ')}`,
    params
  );

  const totalHistorical = totalCountRes.rows[0]?.total_historical_issues || 0;
  if (totalHistorical < minThreshold) {
    return {
      is_prediction: true,
      advisory_disclaimer:
        'Predictive risk outputs are advisory analytical projections and are NOT actual active complaints.',
      sufficient_data: false,
      minimum_required_historical_issues: minThreshold,
      observed_historical_issues: totalHistorical,
      lookback_days: safeLookbackDays,
      message: `Insufficient historical complaint data (${totalHistorical} found, minimum ${minThreshold} required in ${safeLookbackDays}-day window) to generate reliable predictive hotspots.`,
      predictions: [],
    };
  }

  const clusterSql = `
    SELECT
      COALESCE(NULLIF(TRIM(i.locality), ''), 'Unspecified Locality') AS locality,
      i.category_id,
      c.category_name,
      i.jurisdiction_id,
      j.name AS jurisdiction_name,
      j.code AS jurisdiction_code,
      ROUND(AVG(i.latitude)::numeric, 5)::float AS center_latitude,
      ROUND(AVG(i.longitude)::numeric, 5)::float AS center_longitude,
      COUNT(i.id)::int AS historical_issue_count,
      COUNT(i.id) FILTER (
        WHERE i.submitted_at >= CURRENT_TIMESTAMP - INTERVAL '30 days'
      )::int AS last_30d_count,
      COUNT(i.id) FILTER (
        WHERE i.submitted_at >= CURRENT_TIMESTAMP - INTERVAL '60 days'
          AND i.submitted_at < CURRENT_TIMESTAMP - INTERVAL '30 days'
      )::int AS prev_30d_count,
      SUM(COALESCE(i.reopen_count, 0))::int AS total_reopens,
      COUNT(i.id) FILTER (
        WHERE i.priority_level IN ('Critical', 'High')
      )::int AS high_severity_count,
      MAX(i.submitted_at) AS most_recent_issue_at
    FROM issues i
    JOIN categories c ON c.id = i.category_id
    LEFT JOIN jurisdictions j ON j.id = i.jurisdiction_id
    WHERE ${filters.join(' AND ')}
    GROUP BY
      COALESCE(NULLIF(TRIM(i.locality), ''), 'Unspecified Locality'),
      i.category_id,
      c.category_name,
      i.jurisdiction_id,
      j.name,
      j.code
    HAVING COUNT(i.id) >= 2
    ORDER BY historical_issue_count DESC, last_30d_count DESC
    LIMIT 25
  `;

  const clustersRes = await executor.query(clusterSql, params);

  if (clustersRes.rows.length === 0) {
    return {
      is_prediction: true,
      advisory_disclaimer:
        'Predictive risk outputs are advisory analytical projections and are NOT actual active complaints.',
      sufficient_data: false,
      minimum_required_historical_issues: minThreshold,
      observed_historical_issues: totalHistorical,
      lookback_days: safeLookbackDays,
      message:
        'No recurring locality-category clusters met the minimum recurrence threshold (at least 2 issues per cluster).',
      predictions: [],
    };
  }

  const currentMonth = new Date().getUTCMonth() + 1;
  const isMonsoonWindow = currentMonth >= 6 && currentMonth <= 9;

  const predictions = clustersRes.rows.map((row) => {
    const accelerationRatio =
      row.prev_30d_count > 0
        ? row.last_30d_count / row.prev_30d_count
        : row.last_30d_count > 0
        ? 1.5
        : 0.7;

    const seasonalMultiplier =
      isMonsoonWindow &&
      /road|pothole|drain|water|garbage|flood/i.test(row.category_name)
        ? 1.2
        : 1.0;

    const rawRisk =
      Math.min(45, row.historical_issue_count * 9) +
      Math.min(25, row.last_30d_count * 8) +
      Math.min(15, row.total_reopens * 5) +
      Math.min(15, row.high_severity_count * 4);

    const riskScore = Math.min(100, Math.round(rawRisk * seasonalMultiplier));
    const riskLevel =
      riskScore >= 75
        ? 'Critical'
        : riskScore >= 55
        ? 'High'
        : riskScore >= 35
        ? 'Moderate'
        : 'Low';

    const factors = [
      `${row.historical_issue_count} historical "${row.category_name}" complaints recorded in ${row.locality} over the past ${safeLookbackDays} days.`,
    ];
    if (row.last_30d_count > 0) {
      factors.push(
        `${row.last_30d_count} complaints occurred in the last 30 days (trend ratio ${accelerationRatio.toFixed(
          2
        )}x vs prior 30 days).`
      );
    }
    if (row.total_reopens > 0) {
      factors.push(
        `${row.total_reopens} previously resolved complaints in this cluster were disputed/reopened by citizens.`
      );
    }
    if (seasonalMultiplier > 1.0) {
      factors.push(
        'Seasonal monsoon vulnerability factor applied for drainage/road/water category.'
      );
    }

    return {
      is_prediction: true,
      record_type: 'predictive_risk_advisory',
      locality: row.locality,
      jurisdiction_id: row.jurisdiction_id,
      jurisdiction_name: row.jurisdiction_name,
      jurisdiction_code: row.jurisdiction_code,
      category_id: row.category_id,
      category_name: row.category_name,
      center_coordinates: {
        latitude: row.center_latitude,
        longitude: row.center_longitude,
      },
      risk_score: riskScore,
      risk_level: riskLevel,
      historical_evidence: {
        total_historical_complaints: row.historical_issue_count,
        last_30_days_complaints: row.last_30d_count,
        previous_30_days_complaints: row.prev_30d_count,
        reopened_complaints: row.total_reopens,
        high_or_critical_complaints: row.high_severity_count,
        most_recent_complaint_at: row.most_recent_issue_at,
      },
      explanation_factors: factors,
      recommended_preventive_action: `Schedule proactive inspection for ${row.category_name} in ${row.locality}.`,
    };
  });

  return {
    is_prediction: true,
    advisory_disclaimer:
      'Predictive risk outputs are advisory analytical projections based on historical complaint patterns and are NOT actual active complaints.',
    sufficient_data: true,
    minimum_required_historical_issues: minThreshold,
    observed_historical_issues: totalHistorical,
    lookback_days: safeLookbackDays,
    predictions,
  };
};

/**
 * Generates persistent Geographic Hotspot Alerts (Section 6 enhancement)
 * for high/critical predictive clusters without duplicating existing active alerts.
 */
const generateHotspotAlerts = async ({ minRiskScore = 55 } = {}, executor = db) => {
  const insight = await getPredictiveIssueHotspots({}, executor);
  if (!insight.sufficient_data || !Array.isArray(insight.predictions)) {
    return { generated_count: 0, alerts: [] };
  }

  const createdAlerts = [];
  for (const pred of insight.predictions) {
    if (Number(pred.risk_score) < Number(minRiskScore)) continue;
    const existing = await executor.query(
      `SELECT id FROM hotspot_alerts
       WHERE alert_status = 'active'
         AND LOWER(locality) = LOWER($1)
         AND COALESCE(category_id, 0) = COALESCE($2, 0)
       LIMIT 1`,
      [pred.locality, pred.category_id]
    );
    if (existing.rows.length > 0) continue;

    const inserted = await executor.query(
      `INSERT INTO hotspot_alerts (
         jurisdiction_id, category_id, locality, center_latitude, center_longitude,
         risk_score, severity, complaint_count, alert_status, message
       )
       VALUES ($1,$2,$3,$4,$5,$6,$7,$8,'active',$9)
       RETURNING *`,
      [
        pred.jurisdiction_id || null,
        pred.category_id || null,
        pred.locality,
        pred.center_coordinates.latitude,
        pred.center_coordinates.longitude,
        pred.risk_score,
        pred.risk_level,
        pred.historical_evidence.total_historical_complaints,
        `${pred.risk_level} hotspot alert: ${pred.historical_evidence.total_historical_complaints} ${pred.category_name} complaints in ${pred.locality}. ${pred.recommended_preventive_action}`,
      ]
    );
    createdAlerts.push(inserted.rows[0]);
  }

  return {
    generated_count: createdAlerts.length,
    alerts: createdAlerts,
  };
};

const listHotspotAlerts = async ({ status = 'active', limit = 30 } = {}, executor = db) => {
  const safeLimit = Math.max(1, Math.min(100, Number(limit) || 30));
  const params = [];
  const conditions = [];
  if (status && ['active', 'acknowledged', 'resolved'].includes(String(status).toLowerCase())) {
    params.push(String(status).toLowerCase());
    conditions.push(`a.alert_status = $${params.length}`);
  }
  const whereClause = conditions.length > 0 ? `WHERE ${conditions.join(' AND ')}` : '';
  params.push(safeLimit);

  const res = await executor.query(
    `SELECT
       a.*,
       c.category_name,
       j.name AS jurisdiction_name,
       j.code AS jurisdiction_code
     FROM hotspot_alerts a
     LEFT JOIN categories c ON c.id = a.category_id
     LEFT JOIN jurisdictions j ON j.id = a.jurisdiction_id
     ${whereClause}
     ORDER BY a.risk_score DESC, a.created_at DESC
     LIMIT $${params.length}`,
    params
  );

  return res.rows.map((r) => ({
    ...r,
    center_latitude: Number(r.center_latitude),
    center_longitude: Number(r.center_longitude),
    risk_score: Number(r.risk_score),
  }));
};

const acknowledgeHotspotAlert = async (alertId, adminUser, status = 'acknowledged', executor = db) => {
  const targetStatus = ['acknowledged', 'resolved'].includes(String(status).toLowerCase())
    ? String(status).toLowerCase()
    : 'acknowledged';
  const res = await executor.query(
    `UPDATE hotspot_alerts
     SET alert_status = $1,
         acknowledged_by = $2,
         acknowledged_at = CURRENT_TIMESTAMP,
         updated_at = CURRENT_TIMESTAMP
     WHERE id = $3
     RETURNING *`,
    [targetStatus, adminUser.id, Number(alertId)]
  );
  if (res.rows.length === 0) {
    throw new AppError('Hotspot alert not found.', 404, 'HOTSPOT_ALERT_NOT_FOUND');
  }
  return res.rows[0];
};

module.exports = {
  getPredictiveIssueHotspots,
  generateHotspotAlerts,
  listHotspotAlerts,
  acknowledgeHotspotAlert,
};
