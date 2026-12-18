const db = require('../config/db');
const { AppError } = require('../utils/response');
const auditService = require('./auditService');

const isPointInPolygon = (lat, lng, ring) => {
  if (!Array.isArray(ring) || ring.length < 3) return false;
  let inside = false;
  for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) {
    const xi = Number(ring[i][0]);
    const yi = Number(ring[i][1]);
    const xj = Number(ring[j][0]);
    const yj = Number(ring[j][1]);

    const intersect =
      yi > lat !== yj > lat &&
      lng < ((xj - xi) * (lat - yi)) / (yj - yi + Number.EPSILON) + xi;
    if (intersect) inside = !inside;
  }
  return inside;
};

const matchesGeoJsonBoundary = (lat, lng, geojson) => {
  if (!geojson || typeof geojson !== 'object') return false;
  if (geojson.type === 'Polygon' && Array.isArray(geojson.coordinates)) {
    return isPointInPolygon(lat, lng, geojson.coordinates[0]);
  }
  if (geojson.type === 'MultiPolygon' && Array.isArray(geojson.coordinates)) {
    return geojson.coordinates.some(
      (poly) => Array.isArray(poly) && isPointInPolygon(lat, lng, poly[0])
    );
  }
  return false;
};

const detectJurisdictionForCoordinates = async (
  { latitude, longitude, locality = null, manualJurisdictionId = null },
  executor = db
) => {
  const activeJurisdictionsRes = await executor.query(
    `SELECT *
     FROM jurisdictions
     WHERE is_active = TRUE
     ORDER BY
       is_verified DESC,
       CASE jurisdiction_type
         WHEN 'ward' THEN 1
         WHEN 'panchayat' THEN 2
         WHEN 'zone' THEN 3
         WHEN 'municipality' THEN 4
         WHEN 'corporation' THEN 5
         ELSE 6
       END ASC,
       ward_number ASC NULLS LAST,
       name ASC`
  );
  const availableJurisdictions = activeJurisdictionsRes.rows;
  const verifiedJurisdictions = availableJurisdictions.filter((j) => Boolean(j.is_verified));

  if (manualJurisdictionId !== null && manualJurisdictionId !== undefined && manualJurisdictionId !== '') {
    const manualId = Number(manualJurisdictionId);
    if (!Number.isInteger(manualId) || manualId <= 0) {
      throw new AppError('Invalid jurisdiction_id provided.', 400, 'INVALID_JURISDICTION_ID');
    }
    const jur = availableJurisdictions.find((j) => Number(j.id) === manualId);
    if (!jur) {
      throw new AppError(
        'Selected jurisdiction was not found or is inactive.',
        404,
        'JURISDICTION_NOT_FOUND'
      );
    }
    return {
      detected: true,
      status: 'citizen_selected',
      jurisdiction: jur,
      jurisdiction_id: jur.id,
      jurisdiction_status: jur.is_verified ? 'citizen_selected' : 'manual_review_required',
      jurisdiction_detection_method: 'manual_selection',
      jurisdiction_manually_corrected: true,
      requires_manual_selection: false,
      allow_submission_without_jurisdiction: true,
      available_jurisdictions: availableJurisdictions,
      message: `Jurisdiction manually selected: ${jur.name} (${jur.code}).`,
    };
  }

  const lat = Number(latitude);
  const lng = Number(longitude);
  if (!Number.isFinite(lat) || !Number.isFinite(lng)) {
    return {
      detected: false,
      status: 'invalid_coordinates',
      jurisdiction: null,
      jurisdiction_id: null,
      jurisdiction_status: 'unverified',
      jurisdiction_detection_method: 'none',
      jurisdiction_manually_corrected: false,
      requires_manual_selection: availableJurisdictions.length > 0,
      allow_submission_without_jurisdiction: true,
      available_jurisdictions: availableJurisdictions,
      message:
        availableJurisdictions.length > 0
          ? 'Valid GPS coordinates are required for automatic jurisdiction detection. You may select a jurisdiction manually or submit without one for Super Admin verification.'
          : 'Valid GPS coordinates are required for automatic jurisdiction detection. You can still submit your complaint; jurisdiction will be assigned during Super Admin verification.',
    };
  }

  if (verifiedJurisdictions.length === 0) {
    return {
      detected: false,
      status: 'unconfigured_ward_data',
      jurisdiction: null,
      jurisdiction_id: null,
      jurisdiction_status: 'unverified',
      jurisdiction_detection_method: 'none',
      jurisdiction_manually_corrected: false,
      requires_manual_selection: availableJurisdictions.length > 0,
      allow_submission_without_jurisdiction: true,
      available_jurisdictions: availableJurisdictions,
      message:
        availableJurisdictions.length > 0
          ? 'No verified jurisdiction boundaries are configured for automatic GPS matching. You may select an active jurisdiction manually or submit without one for Super Admin verification.'
          : 'No verified jurisdiction boundaries are configured in the database. You can submit your complaint without selecting a jurisdiction; Super Admin verification will assign the ward/jurisdiction.',
    };
  }

  for (const jur of verifiedJurisdictions) {
    if (jur.boundary_geojson && matchesGeoJsonBoundary(lat, lng, jur.boundary_geojson)) {
      return {
        detected: true,
        status: 'detected',
        jurisdiction: jur,
        jurisdiction_id: jur.id,
        jurisdiction_status: 'auto_detected',
        jurisdiction_detection_method: 'gps_polygon',
        jurisdiction_manually_corrected: false,
        requires_manual_selection: false,
        allow_submission_without_jurisdiction: true,
        available_jurisdictions: availableJurisdictions,
        message: `Automatically resolved verified jurisdiction: ${jur.name} (${jur.code}).`,
      };
    }
  }

  for (const jur of verifiedJurisdictions) {
    const hasBbox =
      jur.min_lat !== null &&
      jur.max_lat !== null &&
      jur.min_lng !== null &&
      jur.max_lng !== null;
    if (
      hasBbox &&
      lat >= Number(jur.min_lat) &&
      lat <= Number(jur.max_lat) &&
      lng >= Number(jur.min_lng) &&
      lng <= Number(jur.max_lng)
    ) {
      return {
        detected: true,
        status: 'detected',
        jurisdiction: jur,
        jurisdiction_id: jur.id,
        jurisdiction_status: 'auto_detected',
        jurisdiction_detection_method: 'gps_bounding_box',
        jurisdiction_manually_corrected: false,
        requires_manual_selection: false,
        allow_submission_without_jurisdiction: true,
        available_jurisdictions: availableJurisdictions,
        message: `Automatically resolved verified jurisdiction via bounding box: ${jur.name} (${jur.code}).`,
      };
    }
  }

  if (locality && String(locality).trim()) {
    const normLoc = String(locality).trim().toLowerCase();
    const matchedByName = verifiedJurisdictions.find(
      (j) =>
        String(j.name || '').toLowerCase() === normLoc ||
        String(j.code || '').toLowerCase() === normLoc
    );
    if (matchedByName) {
      return {
        detected: true,
        status: 'detected',
        jurisdiction: matchedByName,
        jurisdiction_id: matchedByName.id,
        jurisdiction_status: 'auto_detected',
        jurisdiction_detection_method: 'verified_locality_match',
        jurisdiction_manually_corrected: false,
        requires_manual_selection: false,
        allow_submission_without_jurisdiction: true,
        available_jurisdictions: availableJurisdictions,
        message: `Automatically resolved verified jurisdiction via locality match: ${matchedByName.name} (${matchedByName.code}).`,
      };
    }
  }

  return {
    detected: false,
    status: 'out_of_bounds',
    jurisdiction: null,
    jurisdiction_id: null,
    jurisdiction_status: 'manual_review_required',
    jurisdiction_detection_method: 'none',
    jurisdiction_manually_corrected: false,
    requires_manual_selection: availableJurisdictions.length > 0,
    allow_submission_without_jurisdiction: true,
    available_jurisdictions: availableJurisdictions,
    message:
      'Coordinates fall outside configured verified jurisdiction boundaries. You may select a jurisdiction manually or submit without one for Super Admin verification.',
  };
};

const listJurisdictions = async ({ onlyVerified = false, includeInactive = false } = {}, executor = db) => {
  const conditions = [];
  const params = [];

  if (!includeInactive) {
    conditions.push(`j.is_active = TRUE`);
  }
  if (onlyVerified) {
    conditions.push(`j.is_verified = TRUE`);
  }

  const whereClause = conditions.length > 0 ? `WHERE ${conditions.join(' AND ')}` : '';
  const result = await executor.query(
    `SELECT
       j.*,
       (
         SELECT COUNT(*)::int
         FROM issues i
         WHERE i.jurisdiction_id = j.id
       ) AS total_issues_count
     FROM jurisdictions j
     ${whereClause}
     ORDER BY j.is_verified DESC, j.ward_number ASC NULLS LAST, j.name ASC`,
    params
  );

  return result.rows.map((row) => ({
    ...row,
    bbox_min_lat: row.min_lat !== null ? Number(row.min_lat) : null,
    bbox_max_lat: row.max_lat !== null ? Number(row.max_lat) : null,
    bbox_min_lng: row.min_lng !== null ? Number(row.min_lng) : null,
    bbox_max_lng: row.max_lng !== null ? Number(row.max_lng) : null,
  }));
};

const validateGeoJsonBoundary = (geojson) => {
  if (geojson === null || geojson === undefined) {
    return { valid: true, computedBbox: null };
  }
  let parsed = geojson;
  if (typeof geojson === 'string') {
    try {
      parsed = JSON.parse(geojson);
    } catch (_err) {
      throw new AppError('boundary_geojson must be valid GeoJSON.', 400, 'INVALID_GEOJSON');
    }
  }
  if (!parsed || typeof parsed !== 'object' || !['Polygon', 'MultiPolygon'].includes(parsed.type)) {
    throw new AppError(
      'boundary_geojson must be a GeoJSON Polygon or MultiPolygon.',
      400,
      'INVALID_GEOJSON'
    );
  }
  const polygons = parsed.type === 'Polygon' ? [parsed.coordinates] : parsed.coordinates;
  if (!Array.isArray(polygons) || polygons.length === 0) {
    throw new AppError('boundary_geojson coordinates must not be empty.', 400, 'INVALID_GEOJSON');
  }

  let minLat = 90;
  let maxLat = -90;
  let minLng = 180;
  let maxLng = -180;

  for (const poly of polygons) {
    if (!Array.isArray(poly) || poly.length === 0) {
      throw new AppError('Invalid GeoJSON polygon ring structure.', 400, 'INVALID_GEOJSON');
    }
    const outerRing = poly[0];
    if (!Array.isArray(outerRing) || outerRing.length < 4) {
      throw new AppError(
        'GeoJSON polygon outer ring must contain at least 4 coordinates (closed ring).',
        400,
        'INVALID_GEOJSON'
      );
    }
    for (const pt of outerRing) {
      if (!Array.isArray(pt) || pt.length < 2) {
        throw new AppError('Each GeoJSON coordinate must be [lng, lat].', 400, 'INVALID_GEOJSON');
      }
      const lng = Number(pt[0]);
      const lat = Number(pt[1]);
      if (!Number.isFinite(lat) || !Number.isFinite(lng) || lat < -90 || lat > 90 || lng < -180 || lng > 180) {
        throw new AppError('GeoJSON contains out-of-range coordinates.', 400, 'INVALID_GEOJSON');
      }
      if (lat < minLat) minLat = lat;
      if (lat > maxLat) maxLat = lat;
      if (lng < minLng) minLng = lng;
      if (lng > maxLng) maxLng = lng;
    }
  }

  return {
    valid: true,
    normalizedGeojson: parsed,
    computedBbox: {
      min_lat: Number(minLat.toFixed(6)),
      max_lat: Number(maxLat.toFixed(6)),
      min_lng: Number(minLng.toFixed(6)),
      max_lng: Number(maxLng.toFixed(6)),
    },
  };
};

const createOrUpdateJurisdiction = async (actorUser, payload, jurisdictionId = null, executor = db) => {
  let existing = null;
  if (jurisdictionId) {
    const existingRes = await executor.query(
      'SELECT * FROM jurisdictions WHERE id = $1 LIMIT 1',
      [jurisdictionId]
    );
    if (existingRes.rows.length === 0) {
      throw new AppError('Jurisdiction not found.', 404, 'JURISDICTION_NOT_FOUND');
    }
    existing = existingRes.rows[0];
  }

  const code =
    payload.code !== undefined
      ? String(payload.code || '').trim().toUpperCase()
      : existing
        ? existing.code
        : '';
  const name =
    payload.name !== undefined
      ? String(payload.name || '').trim()
      : existing
        ? existing.name
        : '';
  const nameKn =
    payload.name_kn !== undefined
      ? payload.name_kn
        ? String(payload.name_kn).trim()
        : null
      : existing
        ? existing.name_kn
        : null;
  const jurisdictionType =
    payload.jurisdiction_type !== undefined
      ? payload.jurisdiction_type || 'ward'
      : existing
        ? existing.jurisdiction_type
        : 'ward';
  const rawParent = payload.parent_jurisdiction_name ?? payload.parent_authority ?? payload.zone;
  const parentJurisdictionName =
    rawParent !== undefined
      ? rawParent
        ? String(rawParent).trim()
        : null
      : existing
        ? existing.parent_jurisdiction_name
        : null;
  const wardNumber =
    payload.ward_number !== undefined
      ? payload.ward_number !== null && payload.ward_number !== ''
        ? Number.isFinite(Number(payload.ward_number))
          ? Number(payload.ward_number)
          : null
        : null
      : existing
        ? existing.ward_number
        : null;

  if (!code || !name) {
    throw new AppError('Jurisdiction code and name are required.', 400, 'VALIDATION_ERROR');
  }
  if (!['ward', 'panchayat', 'municipality', 'zone', 'corporation'].includes(jurisdictionType)) {
    throw new AppError('Invalid jurisdiction_type.', 400, 'VALIDATION_ERROR');
  }

  const rawGeojson =
    payload.boundary_geojson !== undefined
      ? payload.boundary_geojson
      : existing
        ? existing.boundary_geojson
        : null;
  const geoValidation = validateGeoJsonBoundary(rawGeojson);
  const boundaryGeojson = geoValidation.normalizedGeojson ?? null;

  const rawMinLat = payload.min_lat ?? payload.bbox_min_lat;
  const rawMaxLat = payload.max_lat ?? payload.bbox_max_lat;
  const rawMinLng = payload.min_lng ?? payload.bbox_min_lng;
  const rawMaxLng = payload.max_lng ?? payload.bbox_max_lng;

  let minLat =
    rawMinLat !== undefined
      ? rawMinLat !== null
        ? Number(rawMinLat)
        : null
      : existing && existing.min_lat !== null
        ? Number(existing.min_lat)
        : null;
  let maxLat =
    rawMaxLat !== undefined
      ? rawMaxLat !== null
        ? Number(rawMaxLat)
        : null
      : existing && existing.max_lat !== null
        ? Number(existing.max_lat)
        : null;
  let minLng =
    rawMinLng !== undefined
      ? rawMinLng !== null
        ? Number(rawMinLng)
        : null
      : existing && existing.min_lng !== null
        ? Number(existing.min_lng)
        : null;
  let maxLng =
    rawMaxLng !== undefined
      ? rawMaxLng !== null
        ? Number(rawMaxLng)
        : null
      : existing && existing.max_lng !== null
        ? Number(existing.max_lng)
        : null;

  if (
    geoValidation.computedBbox &&
    minLat === null &&
    maxLat === null &&
    minLng === null &&
    maxLng === null
  ) {
    minLat = geoValidation.computedBbox.min_lat;
    maxLat = geoValidation.computedBbox.max_lat;
    minLng = geoValidation.computedBbox.min_lng;
    maxLng = geoValidation.computedBbox.max_lng;
  }

  if (
    minLat !== null &&
    maxLat !== null &&
    minLng !== null &&
    maxLng !== null &&
    (minLat > maxLat || minLng > maxLng)
  ) {
    throw new AppError(
      'Invalid jurisdiction bounding box: min_lat/min_lng must not exceed max_lat/max_lng.',
      400,
      'INVALID_BOUNDING_BOX'
    );
  }

  const isVerified =
    payload.is_verified !== undefined
      ? Boolean(payload.is_verified)
      : existing
        ? Boolean(existing.is_verified)
        : Boolean(boundaryGeojson || (minLat !== null && maxLat !== null && minLng !== null && maxLng !== null));
  const isActive =
    payload.is_active !== undefined
      ? Boolean(payload.is_active)
      : existing
        ? Boolean(existing.is_active)
        : true;

  // Detect overlapping verified active boundaries when bounding box is provided
  let overlappingJurisdictions = [];
  if (isActive && isVerified && minLat !== null && maxLat !== null && minLng !== null && maxLng !== null) {
    const overlapRes = await executor.query(
      `SELECT id, code, name
       FROM jurisdictions
       WHERE is_active = TRUE
         AND is_verified = TRUE
         AND min_lat IS NOT NULL
         AND max_lat IS NOT NULL
         AND min_lng IS NOT NULL
         AND max_lng IS NOT NULL
         AND ($5::int IS NULL OR id <> $5::int)
         AND NOT (max_lat <= $1 OR min_lat >= $2 OR max_lng <= $3 OR min_lng >= $4)`,
      [minLat, maxLat, minLng, maxLng, jurisdictionId || null]
    );
    overlappingJurisdictions = overlapRes.rows;
  }

  let record;
  if (jurisdictionId) {
    const updateRes = await executor.query(
      `UPDATE jurisdictions
       SET code = $1,
           name = $2,
           name_kn = $3,
           jurisdiction_type = $4,
           parent_jurisdiction_name = $5,
           ward_number = $6,
           min_lat = $7,
           max_lat = $8,
           min_lng = $9,
           max_lng = $10,
           boundary_geojson = $11,
           is_verified = $12,
           is_active = $13,
           verified_by = CASE WHEN $12 = TRUE THEN $14 ELSE verified_by END,
           verified_at = CASE WHEN $12 = TRUE THEN CURRENT_TIMESTAMP ELSE verified_at END,
           updated_at = CURRENT_TIMESTAMP
       WHERE id = $15
       RETURNING *`,
      [
        code,
        name,
        nameKn,
        jurisdictionType,
        parentJurisdictionName,
        wardNumber,
        minLat,
        maxLat,
        minLng,
        maxLng,
        boundaryGeojson,
        isVerified,
        isActive,
        actorUser.id,
        jurisdictionId,
      ]
    );
    if (updateRes.rows.length === 0) {
      throw new AppError('Jurisdiction not found.', 404, 'JURISDICTION_NOT_FOUND');
    }
    record = updateRes.rows[0];
  } else {
    const insertRes = await executor.query(
      `INSERT INTO jurisdictions (
         code,
         name,
         name_kn,
         jurisdiction_type,
         parent_jurisdiction_name,
         ward_number,
         min_lat,
         max_lat,
         min_lng,
         max_lng,
         boundary_geojson,
         is_verified,
         is_active,
         created_by,
         verified_by,
         verified_at
       )
       VALUES ($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15, CASE WHEN $12 = TRUE THEN CURRENT_TIMESTAMP ELSE NULL END)
       RETURNING *`,
      [
        code,
        name,
        nameKn,
        jurisdictionType,
        parentJurisdictionName,
        wardNumber,
        minLat,
        maxLat,
        minLng,
        maxLng,
        boundaryGeojson,
        isVerified,
        isActive,
        actorUser.id,
        isVerified ? actorUser.id : null,
      ]
    );
    record = insertRes.rows[0];
  }

  await auditService.recordAuditLog(
    {
      actorUserId: actorUser.id,
      actorRole: actorUser.role,
      action: jurisdictionId ? 'JURISDICTION_UPDATED' : 'JURISDICTION_CREATED',
      targetType: 'jurisdiction',
      targetId: record.id,
      summary: `${jurisdictionId ? 'Updated' : 'Created'} jurisdiction ${record.code} (${record.name})`,
      metadata: {
        code: record.code,
        name: record.name,
        jurisdiction_type: record.jurisdiction_type,
        is_verified: record.is_verified,
        is_active: record.is_active,
      },
    },
    executor
  );

  return {
    ...record,
    bbox_min_lat: record.min_lat !== null ? Number(record.min_lat) : null,
    bbox_max_lat: record.max_lat !== null ? Number(record.max_lat) : null,
    bbox_min_lng: record.min_lng !== null ? Number(record.min_lng) : null,
    bbox_max_lng: record.max_lng !== null ? Number(record.max_lng) : null,
    overlapping_jurisdictions: overlappingJurisdictions,
    overlap_detected: overlappingJurisdictions.length > 0,
  };
};

const updateIssueJurisdiction = async (
  issueId,
  actorUser,
  { jurisdiction_id },
  executor = db
) => {
  const issueRes = await executor.query(
    `SELECT id, user_id, status, jurisdiction_id FROM issues WHERE id = $1`,
    [issueId]
  );
  if (issueRes.rows.length === 0) {
    throw new AppError('Issue not found.', 404, 'ISSUE_NOT_FOUND');
  }
  const issue = issueRes.rows[0];

  const isOwner = Number(issue.user_id) === Number(actorUser.id);
  const isSuperAdmin = actorUser.role === 'super_admin';

  if (!isOwner && !isSuperAdmin) {
    throw new AppError(
      'Only the reporting citizen or a Super Admin can update the issue jurisdiction.',
      403,
      'FORBIDDEN'
    );
  }

  if (isOwner && !isSuperAdmin && !['Pending', 'Verified'].includes(issue.status)) {
    throw new AppError(
      'Citizen jurisdiction override is only permitted while the complaint is Pending or Verified.',
      400,
      'INVALID_ISSUE_STATE_FOR_JURISDICTION_OVERRIDE'
    );
  }

  const rawJurId =
    jurisdiction_id === undefined ||
    jurisdiction_id === null ||
    jurisdiction_id === '' ||
    String(jurisdiction_id).toLowerCase() === 'null' ||
    Number(jurisdiction_id) === 0
      ? null
      : Number(jurisdiction_id);

  if (rawJurId === null) {
    const updatedClear = await executor.query(
      `UPDATE issues
       SET jurisdiction_id = NULL,
           jurisdiction_status = 'unverified',
           jurisdiction_detection_method = 'unverified_pending',
           jurisdiction_manually_corrected = TRUE,
           updated_at = CURRENT_TIMESTAMP
       WHERE id = $1
       RETURNING *`,
      [issueId]
    );
    return {
      issue: updatedClear.rows[0],
      jurisdiction: null,
    };
  }

  if (!Number.isInteger(rawJurId) || rawJurId <= 0) {
    throw new AppError(
      'jurisdiction_id must be a positive integer or null.',
      400,
      'INVALID_JURISDICTION_ID'
    );
  }

  const jurRes = await executor.query(
    `SELECT * FROM jurisdictions WHERE id = $1 AND is_active = TRUE`,
    [rawJurId]
  );
  if (jurRes.rows.length === 0) {
    throw new AppError('Selected jurisdiction not found or inactive.', 404, 'JURISDICTION_NOT_FOUND');
  }
  const jur = jurRes.rows[0];

  const nextStatus = isSuperAdmin
    ? 'super_admin_verified'
    : jur.is_verified
      ? 'citizen_selected'
      : 'manual_review_required';
  const nextMethod = isSuperAdmin ? 'admin_override' : 'manual_selection';

  const updated = await executor.query(
    `UPDATE issues
     SET jurisdiction_id = $1,
         jurisdiction_status = $2,
         jurisdiction_detection_method = $3,
         jurisdiction_manually_corrected = TRUE,
         jurisdiction_verified_by = CASE WHEN $4::BOOLEAN = TRUE THEN $5::INTEGER ELSE jurisdiction_verified_by END,
         jurisdiction_verified_at = CASE WHEN $4::BOOLEAN = TRUE THEN CURRENT_TIMESTAMP ELSE jurisdiction_verified_at END,
         updated_at = CURRENT_TIMESTAMP
     WHERE id = $6
     RETURNING *`,
    [jur.id, nextStatus, nextMethod, isSuperAdmin, actorUser.id, issueId]
  );

  if (isSuperAdmin) {
    await auditService.recordAuditLog(
      {
        actorUserId: actorUser.id,
        actorRole: actorUser.role,
        action: 'ISSUE_JURISDICTION_VERIFIED',
        targetType: 'issue',
        targetId: issueId,
        summary: `Verified/overrode jurisdiction of issue #${issueId} to ${jur.code}`,
        metadata: {
          previous_jurisdiction_id: issue.jurisdiction_id,
          new_jurisdiction_id: jur.id,
          jurisdiction_code: jur.code,
        },
      },
      executor
    );
  }

  return {
    issue: updated.rows[0],
    jurisdiction: jur,
  };
};

const getWardLevelDashboardAnalytics = async ({ jurisdictionId = null } = {}, executor = db) => {
  const verifiedWardsRes = await executor.query(
    `SELECT *
     FROM jurisdictions
     WHERE is_active = TRUE AND is_verified = TRUE
     ORDER BY ward_number ASC NULLS LAST, name ASC`
  );

  if (verifiedWardsRes.rows.length === 0) {
    const unverifiedCountRes = await executor.query(
      `SELECT COUNT(*)::int AS unverified_issues
       FROM issues
       WHERE jurisdiction_id IS NULL`
    );
    return {
      verified_jurisdictions_configured: false,
      comparison_available: false,
      notice:
        'No verified ward/jurisdiction boundary records exist in the database. Ward-level comparisons are disabled to prevent fabricated ward attributions.',
      unattributed_issue_count: unverifiedCountRes.rows[0].unverified_issues,
      wards: [],
    };
  }

  const filterClause = jurisdictionId ? `AND j.id = $1` : '';
  const params = jurisdictionId ? [Number(jurisdictionId)] : [];

  const metricsRes = await executor.query(
    `SELECT
       j.id AS jurisdiction_id,
       j.code,
       j.name,
       j.name_kn,
       j.jurisdiction_type,
       j.ward_number,
       j.parent_jurisdiction_name,
       COUNT(i.id)::int AS total_complaints,
       COUNT(i.id) FILTER (WHERE i.status IN ('Resolved', 'Closed'))::int AS resolved_complaints,
       COUNT(i.id) FILTER (WHERE i.status NOT IN ('Resolved', 'Closed', 'Rejected'))::int AS open_complaints,
       COUNT(i.id) FILTER (
         WHERE i.status NOT IN ('Resolved', 'Closed', 'Rejected')
           AND (
             i.sla_status = 'breached'
             OR (i.resolution_due_at IS NOT NULL AND i.resolution_due_at < CURRENT_TIMESTAMP)
           )
       )::int AS overdue_complaints,
       COUNT(i.id) FILTER (WHERE COALESCE(i.reopen_count, 0) > 0)::int AS recurring_reopened_complaints,
       ROUND(
         CASE
           WHEN COUNT(i.id) > 0 THEN
             (COUNT(i.id) FILTER (WHERE i.status IN ('Resolved', 'Closed'))::numeric / COUNT(i.id)::numeric) * 100
           ELSE 0
         END,
         2
       )::float AS resolution_rate_percent,
       ROUND(
         AVG(
           CASE
             WHEN i.resolved_at IS NOT NULL THEN
               EXTRACT(EPOCH FROM (i.resolved_at - i.submitted_at)) / 3600.0
             ELSE NULL
           END
         )::numeric,
         2
       )::float AS avg_resolution_hours
     FROM jurisdictions j
     LEFT JOIN issues i ON i.jurisdiction_id = j.id
     WHERE j.is_active = TRUE
       AND j.is_verified = TRUE
       ${filterClause}
     GROUP BY j.id
     ORDER BY total_complaints DESC, j.ward_number ASC NULLS LAST`,
    params
  );

  const deptBreakdownRes = await executor.query(
    `SELECT
       i.jurisdiction_id,
       d.id AS department_id,
       d.code AS department_code,
       d.name AS department_name,
       COUNT(i.id)::int AS total_assigned,
       COUNT(i.id) FILTER (WHERE i.status IN ('Resolved', 'Closed'))::int AS resolved_count,
       COUNT(i.id) FILTER (WHERE i.sla_status = 'breached')::int AS sla_breached_count
     FROM issues i
     JOIN departments d ON d.id = i.department_id
     JOIN jurisdictions j ON j.id = i.jurisdiction_id
     WHERE j.is_active = TRUE
       AND j.is_verified = TRUE
       ${filterClause}
     GROUP BY i.jurisdiction_id, d.id, d.code, d.name
     ORDER BY total_assigned DESC`,
    params
  );

  const deptByWard = new Map();
  for (const row of deptBreakdownRes.rows) {
    if (!deptByWard.has(row.jurisdiction_id)) {
      deptByWard.set(row.jurisdiction_id, []);
    }
    deptByWard.get(row.jurisdiction_id).push(row);
  }

  const wards = metricsRes.rows.map((w) => {
    const resRate = Number(w.resolution_rate_percent || 0);
    const overdueRatio = w.total_complaints > 0 ? (w.overdue_complaints / w.total_complaints) * 100 : 0;
    const reopenPenalty =
      w.total_complaints > 0 ? Math.min(20, (w.recurring_reopened_complaints / w.total_complaints) * 40) : 0;
    const civicHealthScore = Number(
      Math.max(0, Math.min(100, resRate * 0.7 + 30 - overdueRatio * 0.5 - reopenPenalty)).toFixed(1)
    );
    return {
      ...w,
      resolved_issues: w.resolved_complaints,
      open_issues: w.open_complaints,
      overdue_issues: w.overdue_complaints,
      escalated_issues: 0,
      civic_health_score: civicHealthScore,
      department_performance: deptByWard.get(w.jurisdiction_id) || [],
    };
  });

  const totalIssues = wards.reduce((acc, w) => acc + (w.total_complaints || 0), 0);
  const totalResolved = wards.reduce((acc, w) => acc + (w.resolved_complaints || 0), 0);
  const overallResolutionRate =
    totalIssues > 0 ? Number(((totalResolved / totalIssues) * 100).toFixed(2)) : 0;

  return {
    verified_jurisdictions_configured: true,
    ward_boundaries_configured: true,
    comparison_available: wards.length > 1,
    summary: {
      total_wards: wards.length,
      total_issues: totalIssues,
      unassigned_ward_issues: 0,
      overall_resolution_rate_percent: overallResolutionRate,
    },
    wards,
  };
};

module.exports = {
  detectJurisdictionForCoordinates,
  listJurisdictions,
  createOrUpdateJurisdiction,
  updateIssueJurisdiction,
  getWardLevelDashboardAnalytics,
};
