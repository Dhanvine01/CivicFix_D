const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const dotenv = require('dotenv');

const backendEnvPath = path.resolve(__dirname, '..', '.env');
const rootEnvPath = path.resolve(__dirname, '..', '..', '.env');

if (fs.existsSync(backendEnvPath)) {
  dotenv.config({ path: backendEnvPath });
}
if (fs.existsSync(rootEnvPath)) {
  dotenv.config({ path: rootEnvPath, override: false });
}

const parsePositiveNumber = (value, fallback) => {
  const parsed = Number(value);
  return Number.isFinite(parsed) && parsed > 0 ? parsed : fallback;
};

const parseNonNegativeNumber = (value, fallback) => {
  const parsed = Number(value);
  return Number.isFinite(parsed) && parsed >= 0 ? parsed : fallback;
};

const parseConfidenceThreshold = (value, fallback) => {
  const parsed = Number(value);
  return Number.isFinite(parsed) && parsed > 0 && parsed <= 1 ? parsed : fallback;
};

const parseBoolean = (value, fallback) => {
  if (value === undefined || value === null || value === '') {
    return fallback;
  }
  return String(value).trim().toLowerCase() === 'true';
};

const nodeEnv = process.env.NODE_ENV || 'development';
const rawJwtSecret = (process.env.JWT_SECRET || '').trim();
const isPlaceholderSecret =
  !rawJwtSecret ||
  rawJwtSecret === 'replace_with_a_long_random_secret' ||
  rawJwtSecret.length < 16;

let jwtSecret = rawJwtSecret;
let usingEphemeralJwtSecret = false;

if (isPlaceholderSecret) {
  if (nodeEnv === 'production') {
    throw new Error(
      'JWT_SECRET must be configured with a strong secret (at least 16 characters) in production.'
    );
  }
  jwtSecret = crypto.randomBytes(32).toString('hex');
  usingEphemeralJwtSecret = true;
}

// Gemini Vision API configuration (strictly server-side, never returned to clients)
const rawGeminiKey = (process.env.GEMINI_API_KEY || '').trim();
const rawGeminiModel = (process.env.GEMINI_MODEL || '').trim();

const PLACEHOLDER_KEY_VALUES = new Set([
  'YOUR_GEMINI_API_KEY',
  'YOUR_ACTUAL_GEMINI_API_KEY',
  'MY_GEMINI_API_KEY',
  'GEMINI_API_KEY',
  'CHANGE_ME',
]);

const isPlaceholderGeminiKey =
  !rawGeminiKey ||
  PLACEHOLDER_KEY_VALUES.has(rawGeminiKey.toUpperCase()) ||
  rawGeminiKey.toUpperCase().startsWith('REPLACE_') ||
  rawGeminiKey.toUpperCase().startsWith('YOUR_') ||
  rawGeminiKey.toUpperCase().startsWith('EXAMPLE_') ||
  (rawGeminiKey.startsWith('<') && rawGeminiKey.endsWith('>'));

const isPlaceholderGeminiModel =
  !rawGeminiModel ||
  rawGeminiModel.toUpperCase() === 'YOUR_SUPPORTED_GEMINI_MODEL' ||
  rawGeminiModel.toUpperCase().startsWith('REPLACE_') ||
  rawGeminiModel.toUpperCase().startsWith('YOUR_');

const geminiApiKey = isPlaceholderGeminiKey ? '' : rawGeminiKey;
const geminiModel = isPlaceholderGeminiModel ? 'gemini-3-flash-preview' : rawGeminiModel;
const geminiFallbackModels = Object.freeze([
  'gemini-3-flash-preview',
  'gemini-3.1-flash-lite',
  'gemini-3.5-flash',
]);
const isGeminiConfigured = Boolean(geminiApiKey);
const geminiConfigStatus = isGeminiConfigured
  ? 'configured'
  : rawGeminiKey
    ? 'placeholder_key'
    : 'missing_key';
const aiConfidenceThreshold = parseConfidenceThreshold(process.env.AI_CONFIDENCE_THRESHOLD, 0.6);

// Groq secondary AI fallback configuration (strictly server-side, never returned to clients)
const rawGroqKey = (process.env.GROQ_API_KEY || '').trim();
const rawGroqModel = (process.env.GROQ_MODEL || '').trim();
const rawGroqVisionModel = (process.env.GROQ_VISION_MODEL || '').trim();

const GROQ_PLACEHOLDER_VALUES = new Set([
  'YOUR_GROQ_API_KEY',
  'MY_GROQ_API_KEY',
  'GROQ_API_KEY',
  'CHANGE_ME',
]);

const isPlaceholderGroqKey =
  !rawGroqKey ||
  GROQ_PLACEHOLDER_VALUES.has(rawGroqKey.toUpperCase()) ||
  rawGroqKey.toUpperCase().startsWith('REPLACE_') ||
  rawGroqKey.toUpperCase().startsWith('YOUR_') ||
  rawGroqKey.toUpperCase().startsWith('EXAMPLE_') ||
  (rawGroqKey.startsWith('<') && rawGroqKey.endsWith('>'));

const groqApiKey = isPlaceholderGroqKey ? '' : rawGroqKey;
const groqModel =
  !rawGroqModel ||
  rawGroqModel.toUpperCase().startsWith('YOUR_') ||
  rawGroqModel.toUpperCase().startsWith('REPLACE_')
    ? 'openai/gpt-oss-120b'
    : rawGroqModel;
const groqVisionModel =
  !rawGroqVisionModel ||
  rawGroqVisionModel.toUpperCase().startsWith('YOUR_') ||
  rawGroqVisionModel.toUpperCase().startsWith('REPLACE_')
    ? 'qwen/qwen3.8-27b'
    : rawGroqVisionModel;
const isGroqConfigured = Boolean(groqApiKey);
const groqConfigStatus = isGroqConfigured
  ? 'configured'
  : rawGroqKey
    ? 'placeholder_key'
    : 'missing_key';

const corsOrigins = (process.env.CORS_ORIGINS || '')
  .split(',')
  .map((origin) => origin.trim())
  .filter(Boolean);

const env = {
  nodeEnv,
  port: parsePositiveNumber(process.env.PORT, 3000),
  host: '0.0.0.0',
  databaseUrl: (process.env.DATABASE_URL || '').trim(),
  jwtSecret,
  usingEphemeralJwtSecret,
  jwtExpiresIn: (process.env.JWT_EXPIRES_IN || '7d').trim(),
  escalationHours: parsePositiveNumber(process.env.ESCALATION_HOURS, 72),
  escalationCronSchedule: (process.env.ESCALATION_CRON_SCHEDULE || '*/15 * * * *').trim(),
  uploadMaxSizeMb: parsePositiveNumber(process.env.UPLOAD_MAX_SIZE_MB, 5),
  uploadMaxSizeBytes: Math.round(parsePositiveNumber(process.env.UPLOAD_MAX_SIZE_MB, 5) * 1024 * 1024),
  reopenWindowDays: parsePositiveNumber(process.env.REOPEN_WINDOW_DAYS, 7),
  maxReopenCount: parsePositiveNumber(process.env.MAX_REOPEN_COUNT, 2),
  // Gemini AI settings
  geminiApiKey,
  geminiModel,
  geminiFallbackModels,
  isGeminiConfigured,
  geminiConfigStatus,
  aiConfidenceThreshold,
  aiQuotaCooldownMs: parsePositiveNumber(process.env.AI_QUOTA_COOLDOWN_MS, 5 * 60 * 1000),
  aiTransientRetryAttempts: parseNonNegativeNumber(process.env.AI_TRANSIENT_RETRY_ATTEMPTS, 2),
  aiRetryBaseDelayMs: parsePositiveNumber(process.env.AI_RETRY_BASE_DELAY_MS, 500),
  // Groq secondary AI fallback settings
  groqApiKey,
  groqModel,
  groqVisionModel,
  isGroqConfigured,
  groqConfigStatus,
  // Duplicate & CivicMemory defaults
  duplicateRadiusMeters: parsePositiveNumber(process.env.DUPLICATE_RADIUS_METERS, 250),
  duplicateTimeWindowDays: parsePositiveNumber(process.env.DUPLICATE_TIME_WINDOW_DAYS, 30),
  recurringRadiusMeters: parsePositiveNumber(process.env.RECURRING_RADIUS_METERS, 300),
  recurringWindowDays: parsePositiveNumber(process.env.RECURRING_WINDOW_DAYS, 180),
  recurringMinOccurrences: parsePositiveNumber(process.env.RECURRING_MIN_OCCURRENCES, 2),
  // Priority scoring default weights
  priorityWeights: {
    severity: parseNonNegativeNumber(process.env.PRIORITY_WEIGHT_SEVERITY, 0.35),
    supporters: parseNonNegativeNumber(process.env.PRIORITY_WEIGHT_SUPPORTERS, 0.25),
    recurrence: parseNonNegativeNumber(process.env.PRIORITY_WEIGHT_RECURRENCE, 0.2),
    safety: parseNonNegativeNumber(process.env.PRIORITY_WEIGHT_SAFETY, 0.2),
  },
  autoInitDb: parseBoolean(process.env.AUTO_INIT_DB, true),
  corsOrigins,
  uploadsDir: path.resolve(__dirname, '..', 'uploads'),
  databaseDir: path.resolve(__dirname, '..', '..', 'database'),
  migrationsDir: path.resolve(__dirname, '..', 'migrations'),
};

module.exports = env;
