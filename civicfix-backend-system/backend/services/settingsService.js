const { query } = require('../config/db');
const env = require('../config/env');

/**
 * Retrieves a positive numeric setting from PostgreSQL system_settings,
 * falling back to the configured environment variable / default if missing or invalid.
 */
const getNumericSetting = async (settingKey, fallbackValue, client = null) => {
  try {
    const executor = client || { query };
    const { rows } = await executor.query(
      'SELECT setting_value FROM system_settings WHERE setting_key = $1 LIMIT 1',
      [settingKey]
    );
    if (rows.length > 0) {
      const parsed = Number(rows[0].setting_value);
      if (Number.isFinite(parsed) && parsed > 0) {
        return parsed;
      }
    }
  } catch (err) {
    console.warn(`[CivicFix Settings] Could not load "${settingKey}" from DB: ${err.message}`);
  }
  return fallbackValue;
};

const getNonNegativeSetting = async (settingKey, fallbackValue, client = null) => {
  try {
    const executor = client || { query };
    const { rows } = await executor.query(
      'SELECT setting_value FROM system_settings WHERE setting_key = $1 LIMIT 1',
      [settingKey]
    );
    if (rows.length > 0) {
      const parsed = Number(rows[0].setting_value);
      if (Number.isFinite(parsed) && parsed >= 0) {
        return parsed;
      }
    }
  } catch (err) {
    console.warn(`[CivicFix Settings] Could not load "${settingKey}" from DB: ${err.message}`);
  }
  return fallbackValue;
};

const getEscalationHours = (client = null) =>
  getNumericSetting('escalation_hours', env.escalationHours, client);

const getReopenWindowDays = (client = null) =>
  getNumericSetting('reopen_window_days', env.reopenWindowDays, client);

const getMaxReopenCount = (client = null) =>
  getNumericSetting('max_reopen_count', env.maxReopenCount, client);

const getDuplicateRadiusMeters = (client = null) =>
  getNumericSetting('duplicate_radius_meters', env.duplicateRadiusMeters, client);

const getDuplicateTimeWindowDays = (client = null) =>
  getNumericSetting('duplicate_time_window_days', env.duplicateTimeWindowDays, client);

const getRecurringRadiusMeters = (client = null) =>
  getNumericSetting('recurring_radius_meters', env.recurringRadiusMeters, client);

const getRecurringWindowDays = (client = null) =>
  getNumericSetting('recurring_window_days', env.recurringWindowDays, client);

const getRecurringMinOccurrences = (client = null) =>
  getNumericSetting('recurring_min_occurrences', env.recurringMinOccurrences, client);

const getPriorityWeights = async (client = null) => {
  const defaults = {
    priority_weight_severity: env.priorityWeights.severity,
    priority_weight_supporters: env.priorityWeights.supporters,
    priority_weight_recurrence: env.priorityWeights.recurrence,
    priority_weight_safety: env.priorityWeights.safety,
  };
  const values = { ...defaults };

  try {
    const executor = client || { query };
    const { rows } = await executor.query(
      'SELECT setting_key, setting_value FROM system_settings WHERE setting_key = ANY($1::text[])',
      [Object.keys(defaults)]
    );
    for (const row of rows) {
      const parsed = Number(row.setting_value);
      if (Number.isFinite(parsed) && parsed >= 0) {
        values[row.setting_key] = parsed;
      }
    }
  } catch (err) {
    console.warn(`[CivicFix Settings] Could not load priority weights from DB: ${err.message}`);
  }

  const severity = values.priority_weight_severity;
  const supporters = values.priority_weight_supporters;
  const recurrence = values.priority_weight_recurrence;
  const safety = values.priority_weight_safety;

  const total = severity + supporters + recurrence + safety;
  if (total <= 0) {
    return { severity: 0.35, supporters: 0.25, recurrence: 0.2, safety: 0.2 };
  }

  return {
    severity: severity / total,
    supporters: supporters / total,
    recurrence: recurrence / total,
    safety: safety / total,
  };
};

module.exports = {
  getNumericSetting,
  getNonNegativeSetting,
  getEscalationHours,
  getReopenWindowDays,
  getMaxReopenCount,
  getDuplicateRadiusMeters,
  getDuplicateTimeWindowDays,
  getRecurringRadiusMeters,
  getRecurringWindowDays,
  getRecurringMinOccurrences,
  getPriorityWeights,
};
