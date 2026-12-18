const { query } = require('../config/db');
const {
  getPriorityWeights,
  getRecurringRadiusMeters,
  getRecurringWindowDays,
} = require('./settingsService');

const SEVERITY_SCORES = Object.freeze({
  Low: 25,
  Medium: 50,
  High: 75,
  Critical: 100,
});

// Server-derived baseline severity & public safety impact (1..5) per civic category.
// Citizens cannot manipulate these directly.
const CATEGORY_BASELINES = Object.freeze({
  'roads and potholes': { severity: 'High', safetyImpact: 4 },
  'waterlogging': { severity: 'High', safetyImpact: 4 },
  'drainage problems': { severity: 'High', safetyImpact: 4 },
  'water supply': { severity: 'High', safetyImpact: 4 },
  'streetlights': { severity: 'Medium', safetyImpact: 3 },
  'waste management': { severity: 'Medium', safetyImpact: 3 },
  'public sanitation': { severity: 'Medium', safetyImpact: 3 },
  'other': { severity: 'Medium', safetyImpact: 2 },
});

const getCategoryBaseline = (categoryName) => {
  const key = String(categoryName || '').trim().toLowerCase();
  return CATEGORY_BASELINES[key] || { severity: 'Medium', safetyImpact: 2 };
};

/**
 * Pure, deterministic priority scoring function (0..100).
 *
 * Formula:
 *   S = Severity score (Low=25, Medium=50, High=75, Critical=100)
 *   U = min(100, uniqueSupporters * 5)
 *   R = min(100, (recurrenceCount + reopenCount) * 25)
 *   P = (clamp(publicSafetyImpact, 1, 5) / 5) * 100
 *   total = round2(wS*S + wU*U + wR*R + wP*P)
 *
 * Levels:
 *   Critical >= 75 | High >= 55 | Medium >= 35 | Low < 35
 */
const computePriorityScore = ({
  severityLevel = 'Medium',
  supporterCount = 0,
  recurrenceCount = 0,
  reopenCount = 0,
  publicSafetyImpact = 2,
  weights = { severity: 0.35, supporters: 0.25, recurrence: 0.2, safety: 0.2 },
}) => {
  const normalizedWeights = (() => {
    const sum =
      Number(weights.severity || 0) +
      Number(weights.supporters || 0) +
      Number(weights.recurrence || 0) +
      Number(weights.safety || 0);
    if (sum <= 0) {
      return { severity: 0.35, supporters: 0.25, recurrence: 0.2, safety: 0.2 };
    }
    return {
      severity: Number(weights.severity || 0) / sum,
      supporters: Number(weights.supporters || 0) / sum,
      recurrence: Number(weights.recurrence || 0) / sum,
      safety: Number(weights.safety || 0) / sum,
    };
  })();

  const severityScore = SEVERITY_SCORES[severityLevel] || SEVERITY_SCORES.Medium;
  const safeSupporters = Math.max(0, Number(supporterCount) || 0);
  const supporterScore = Math.min(100, safeSupporters * 5);

  const safeRecurrence = Math.max(0, Number(recurrenceCount) || 0) + Math.max(0, Number(reopenCount) || 0);
  const recurrenceScore = Math.min(100, safeRecurrence * 25);

  const clampedImpact = Math.min(5, Math.max(1, Math.round(Number(publicSafetyImpact) || 2)));
  const safetyScore = (clampedImpact / 5) * 100;

  const rawScore =
    normalizedWeights.severity * severityScore +
    normalizedWeights.supporters * supporterScore +
    normalizedWeights.recurrence * recurrenceScore +
    normalizedWeights.safety * safetyScore;

  const priorityScore = Number(Math.min(100, Math.max(0, rawScore)).toFixed(2));

  let priorityLevel = 'Low';
  if (priorityScore >= 75) {
    priorityLevel = 'Critical';
  } else if (priorityScore >= 55) {
    priorityLevel = 'High';
  } else if (priorityScore >= 35) {
    priorityLevel = 'Medium';
  }

  return {
    priorityScore,
    priorityLevel,
    breakdown: {
      severity_score: severityScore,
      supporter_score: supporterScore,
      recurrence_score: recurrenceScore,
      safety_score: safetyScore,
      weights: normalizedWeights,
    },
  };
};

/**
 * Recalculates and persists an issue's priority_score and priority_level in PostgreSQL
 * using real supporter counts, nearby same-category recurrence history, severity, and safety impact.
 */
const recalculateIssuePriority = async (issueId, client = null) => {
  const executor = client || { query };

  const { rows: issueRows } = await executor.query(
    `SELECT id, category_id, latitude, longitude, severity_level, public_safety_impact, reopen_count
     FROM issues
     WHERE id = $1
     LIMIT 1`,
    [issueId]
  );

  if (issueRows.length === 0) {
    return null;
  }

  const issue = issueRows[0];
  // Run sequentially when executing on a transaction client to avoid pg overlapping client.query() deprecation
  const weights = await getPriorityWeights(client);
  const radiusMeters = await getRecurringRadiusMeters(client);
  const windowDays = await getRecurringWindowDays(client);

  const radiusKm = radiusMeters / 1000.0;

  const supporterRes = await executor.query(
    'SELECT COUNT(*)::INTEGER AS supporter_count FROM issue_supporters WHERE issue_id = $1',
    [issueId]
  );
  const recurrenceRes = await executor.query(
    `SELECT COUNT(*)::INTEGER AS recurrence_count
     FROM issues other
     WHERE other.id <> $1
       AND other.category_id = $2
       AND other.status <> 'Rejected'
       AND other.submitted_at >= NOW() - ($3 * INTERVAL '1 day')
       AND (
         6371.0 * ACOS(
           LEAST(1.0, GREATEST(-1.0,
             COS(RADIANS($4)) * COS(RADIANS(other.latitude::DOUBLE PRECISION)) *
             COS(RADIANS(other.longitude::DOUBLE PRECISION) - RADIANS($5)) +
             SIN(RADIANS($4)) * SIN(RADIANS(other.latitude::DOUBLE PRECISION))
           ))
         )
       ) <= $6`,
    [
      issue.id,
      issue.category_id,
      windowDays,
      Number(issue.latitude),
      Number(issue.longitude),
      radiusKm,
    ]
  );

  const supporterCount = supporterRes.rows[0].supporter_count;
  const recurrenceCount = recurrenceRes.rows[0].recurrence_count;

  const computed = computePriorityScore({
    severityLevel: issue.severity_level,
    supporterCount,
    recurrenceCount,
    reopenCount: issue.reopen_count,
    publicSafetyImpact: issue.public_safety_impact,
    weights,
  });

  await executor.query(
    `UPDATE issues
     SET supporter_count = $1,
         priority_score = $2,
         priority_level = $3,
         updated_at = NOW()
     WHERE id = $4`,
    [supporterCount, computed.priorityScore, computed.priorityLevel, issueId]
  );

  return {
    issue_id: issueId,
    supporter_count: supporterCount,
    recurrence_count: recurrenceCount,
    priority_score: computed.priorityScore,
    priority_level: computed.priorityLevel,
    breakdown: computed.breakdown,
  };
};

module.exports = {
  SEVERITY_SCORES,
  getCategoryBaseline,
  computePriorityScore,
  recalculateIssuePriority,
};
