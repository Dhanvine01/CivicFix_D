const crypto = require('crypto');
const fsp = require('fs/promises');
const path = require('path');
const Groq = require('groq-sdk');
const env = require('../config/env');
const { query } = require('../config/db');
const { AppError } = require('../utils/response');
const { toRelativeImagePath, deleteUploadSafely, resolveSafeUploadPath } = require('./fileService');
const {
  loadActiveDepartments,
  mapCategoryToDepartment,
  suggestDepartmentForCategory,
  enrichCategoriesWithDepartments,
} = require('./departmentMappingService');

const ALLOWED_DETECTED_TYPES = Object.freeze([
  'Potholes',
  'Garbage',
  'Damaged streetlights',
  'Drainage problems',
  'Water leakage',
  'Road damage',
  'Public infrastructure damage',
  'Public sanitation',
  'Waterlogging',
  'Other',
]);

// Maps AI-detected issue types to the 8 seeded PostgreSQL category names
const DETECTED_TYPE_TO_CATEGORY_NAME = Object.freeze({
  'potholes': 'Roads and Potholes',
  'road damage': 'Roads and Potholes',
  'garbage': 'Waste Management',
  'damaged streetlights': 'Streetlights',
  'drainage problems': 'Drainage Problems',
  'water leakage': 'Water Supply',
  'waterlogging': 'Waterlogging',
  'public sanitation': 'Public Sanitation',
  'public infrastructure damage': 'Other',
  'other': 'Other',
});

const ALLOWED_SEVERITIES = new Set(['Low', 'Medium', 'High', 'Critical']);

const sanitizeLogMessage = (text) => {
  let raw = String(text || '').trim();
  if (!raw) return 'Unknown AI error';
  if (env.geminiApiKey) {
    raw = raw.split(env.geminiApiKey).join('[REDACTED_GEMINI_KEY]');
  }
  if (env.groqApiKey) {
    raw = raw.split(env.groqApiKey).join('[REDACTED_GROQ_KEY]');
  }
  return raw.slice(0, 300);
};

// Module-level Gemini quota circuit breaker to avoid repeatedly calling Gemini when quota is exhausted.
const geminiQuotaState = {
  exhausted: false,
  cooldownUntil: 0,
  exhaustedAt: null,
  lastErrorCode: null,
  lastProviderStatus: null,
};

const getGeminiQuotaState = () => {
  const now = Date.now();
  if (geminiQuotaState.exhausted && now >= geminiQuotaState.cooldownUntil) {
    geminiQuotaState.exhausted = false;
    geminiQuotaState.cooldownUntil = 0;
  }
  const remainingMs = geminiQuotaState.exhausted
    ? Math.max(0, geminiQuotaState.cooldownUntil - now)
    : 0;
  return {
    quota_exhausted: geminiQuotaState.exhausted,
    cooldown_until: geminiQuotaState.cooldownUntil
      ? new Date(geminiQuotaState.cooldownUntil).toISOString()
      : null,
    cooldown_remaining_seconds: Math.ceil(remainingMs / 1000),
    exhausted_at: geminiQuotaState.exhaustedAt,
    last_error_code: geminiQuotaState.lastErrorCode,
    last_provider_status: geminiQuotaState.lastProviderStatus,
  };
};

const markGeminiQuotaExhausted = ({
  cooldownMs = env.aiQuotaCooldownMs,
  code = 'AI_QUOTA_EXCEEDED',
  providerStatus = 'RESOURCE_EXHAUSTED',
} = {}) => {
  const safeCooldown = Math.max(0, Number(cooldownMs ?? env.aiQuotaCooldownMs) || 0);
  const now = Date.now();
  geminiQuotaState.exhausted = safeCooldown > 0;
  geminiQuotaState.cooldownUntil = safeCooldown > 0 ? now + safeCooldown : 0;
  geminiQuotaState.exhaustedAt = new Date(now).toISOString();
  geminiQuotaState.lastErrorCode = code;
  geminiQuotaState.lastProviderStatus = providerStatus;
  return getGeminiQuotaState();
};

const resetGeminiQuotaState = () => {
  geminiQuotaState.exhausted = false;
  geminiQuotaState.cooldownUntil = 0;
  geminiQuotaState.exhaustedAt = null;
  geminiQuotaState.lastErrorCode = null;
  geminiQuotaState.lastProviderStatus = null;
};

const getAiStatus = () => {
  const anyConfigured = Boolean(env.isGeminiConfigured || env.isGroqConfigured);
  const quotaState = getGeminiQuotaState();
  const primaryActive = env.isGeminiConfigured && !quotaState.quota_exhausted;
  const activeProvider = primaryActive
    ? 'gemini'
    : env.isGroqConfigured
      ? 'groq'
      : env.isGeminiConfigured
        ? 'gemini'
        : null;

  return {
    configured: anyConfigured,
    gemini_configured: env.isGeminiConfigured,
    status: anyConfigured ? (activeProvider === 'groq' && quotaState.quota_exhausted ? 'fallback_active' : 'ready') : 'not_configured',
    reason_code: anyConfigured ? null : 'AI_NOT_CONFIGURED',
    config_status: env.geminiConfigStatus,
    provider: activeProvider || 'gemini',
    primary_provider: 'gemini',
    model: env.isGeminiConfigured ? env.geminiModel : null,
    fallback_provider: env.isGroqConfigured ? 'groq' : null,
    fallback_configured: env.isGroqConfigured,
    fallback_config_status: env.groqConfigStatus,
    fallback_model: env.isGroqConfigured ? env.groqModel : null,
    fallback_vision_model: env.isGroqConfigured ? env.groqVisionModel : null,
    endpoint_version: 'v1beta',
    confidence_threshold: env.aiConfidenceThreshold,
    fallback_supported: true,
    quota_state: quotaState,
  };
};

/**
 * Classifies Gemini REST API HTTP errors into clear, actionable error codes
 * without leaking API keys or sensitive backend details.
 */
const classifyGeminiHttpError = (httpStatus, errJson = null) => {
  const providerStatus = String(errJson?.error?.status || '').trim().toUpperCase();
  const providerMessage = sanitizeLogMessage(errJson?.error?.message || '');
  const lowerMsg = providerMessage.toLowerCase();

  const isKeyFailure =
    providerStatus === 'UNAUTHENTICATED' ||
    lowerMsg.includes('api key') ||
    lowerMsg.includes('api_key_invalid') ||
    lowerMsg.includes('invalid authentication') ||
    (httpStatus === 403 && providerStatus === 'PERMISSION_DENIED' && !lowerMsg.includes('quota'));

  if (isKeyFailure || httpStatus === 401) {
    const err = new Error('Gemini API key is invalid or unauthorized.');
    err.code = 'AI_INVALID_API_KEY';
    err.providerHttpStatus = httpStatus;
    err.providerErrorStatus = providerStatus || 'API_KEY_INVALID';
    err.userMessage =
      'AI authentication failed due to an invalid or unauthorized server API key. Please select a category manually.';
    return err;
  }

  if (
    httpStatus === 429 ||
    providerStatus === 'RESOURCE_EXHAUSTED' ||
    lowerMsg.includes('quota') ||
    lowerMsg.includes('rate limit')
  ) {
    const isPermanentQuota =
      providerStatus === 'RESOURCE_EXHAUSTED' ||
      httpStatus === 429 ||
      lowerMsg.includes('quota') ||
      lowerMsg.includes('limit: 0') ||
      lowerMsg.includes('perday');
    const err = new Error('Gemini API quota or rate limit exceeded.');
    err.code = 'AI_QUOTA_EXCEEDED';
    err.isQuotaError = true;
    err.isPermanentQuota = isPermanentQuota;
    err.retryable = !isPermanentQuota;
    err.providerHttpStatus = httpStatus;
    err.providerErrorStatus = providerStatus || 'RESOURCE_EXHAUSTED';
    err.userMessage =
      'AI analysis quota or rate limit has been exceeded. Please try again later or select a category manually.';
    return err;
  }

  if (
    httpStatus === 404 ||
    providerStatus === 'NOT_FOUND' ||
    (lowerMsg.includes('model') &&
      (lowerMsg.includes('not found') ||
        lowerMsg.includes('not supported') ||
        lowerMsg.includes('unavailable')))
  ) {
    const err = new Error(`Configured Gemini model "${env.geminiModel}" is unavailable.`);
    err.code = 'AI_MODEL_UNAVAILABLE';
    err.retryable = false;
    err.providerHttpStatus = httpStatus;
    err.providerErrorStatus = providerStatus || 'NOT_FOUND';
    err.userMessage =
      'Configured AI model is currently unavailable or unsupported. Please select a category manually.';
    return err;
  }

  if (httpStatus === 400 && (lowerMsg.includes('image') || lowerMsg.includes('unable to process'))) {
    const err = new Error('Gemini could not process the uploaded image.');
    err.code = 'AI_INVALID_IMAGE_INPUT';
    err.retryable = false;
    err.providerHttpStatus = httpStatus;
    err.providerErrorStatus = providerStatus || 'INVALID_ARGUMENT';
    err.userMessage =
      'The uploaded image could not be processed by AI. Please try a clearer JPEG/PNG/WebP photo or select a category manually.';
    return err;
  }

  const err = new Error(`AI provider returned HTTP ${httpStatus}.`);
  err.code = 'AI_PROVIDER_ERROR';
  err.retryable = httpStatus >= 500;
  err.providerHttpStatus = httpStatus;
  err.providerErrorStatus = providerStatus || `HTTP_${httpStatus}`;
  err.userMessage =
    'AI provider encountered an error while analyzing the image. Please select a category manually.';
  return err;
};

const DETECTED_TYPE_ALIASES = Object.freeze({
  pothole: 'Potholes',
  potholes: 'Potholes',
  'road damage': 'Road damage',
  'road maintenance': 'Road damage',
  garbage: 'Garbage',
  waste: 'Garbage',
  trash: 'Garbage',
  streetlight: 'Damaged streetlights',
  streetlights: 'Damaged streetlights',
  'damaged streetlight': 'Damaged streetlights',
  'damaged streetlights': 'Damaged streetlights',
  drainage: 'Drainage problems',
  'drainage problem': 'Drainage problems',
  'drainage problems': 'Drainage problems',
  'water leak': 'Water leakage',
  'water leakage': 'Water leakage',
  waterlogging: 'Waterlogging',
  sanitation: 'Public sanitation',
  'public sanitation': 'Public sanitation',
  'public infrastructure damage': 'Public infrastructure damage',
  other: 'Other',
});

const NON_CIVIC_WARNING_MESSAGE =
  'This photograph does not appear to show a civic issue. Please upload relevant evidence.';

const normalizeValidationStatus = ({ rawStatus, isCivicIssue, confidenceScore, lowConfidence }) => {
  const upper = String(rawStatus || '').trim().toUpperCase();
  if (upper === 'NON_CIVIC') {
    return isCivicIssue === true ? 'UNCERTAIN' : lowConfidence ? 'UNCERTAIN' : 'NON_CIVIC';
  }
  if (upper === 'UNCERTAIN') return 'UNCERTAIN';
  if (isCivicIssue === false) {
    return confidenceScore >= env.aiConfidenceThreshold ? 'NON_CIVIC' : 'UNCERTAIN';
  }
  if (lowConfidence) return 'UNCERTAIN';
  return 'CIVIC';
};

/**
 * Validates and normalizes the raw JSON returned by Gemini Vision.
 * Optionally resolves the suggested municipal department when active departments are supplied.
 */
const validateGeminiPayload = (rawPayload, categories, departments = []) => {
  if (!rawPayload || typeof rawPayload !== 'object' || Array.isArray(rawPayload)) {
    const err = new Error('AI response was not a valid JSON object.');
    err.code = 'AI_INVALID_RESPONSE';
    throw err;
  }

  const rawType = String(rawPayload.detected_issue_type || 'Other').trim();
  const matchedType =
    ALLOWED_DETECTED_TYPES.find((t) => t.toLowerCase() === rawType.toLowerCase()) ||
    DETECTED_TYPE_ALIASES[rawType.toLowerCase()] ||
    'Other';

  const rawSuggestedCategory = String(rawPayload.suggested_category || '').trim();
  const directCategoryMatch = rawSuggestedCategory
    ? categories.find((c) => c.category_name.toLowerCase() === rawSuggestedCategory.toLowerCase())
    : null;

  const mappedCategoryName =
    matchedType.toLowerCase() === 'other' && directCategoryMatch
      ? directCategoryMatch.category_name
      : DETECTED_TYPE_TO_CATEGORY_NAME[matchedType.toLowerCase()] ||
        rawSuggestedCategory ||
        'Other';

  let matchedCategory =
    categories.find((c) => c.category_name.toLowerCase() === mappedCategoryName.toLowerCase()) ||
    directCategoryMatch;

  if (!matchedCategory) {
    matchedCategory =
      categories.find((c) => c.category_name.toLowerCase() === 'other') || categories[0] || null;
  }

  const rawConfidence = Number(rawPayload.confidence_score);
  const hasNumericConfidence =
    rawPayload.confidence_score !== undefined &&
    rawPayload.confidence_score !== null &&
    rawPayload.confidence_score !== '' &&
    Number.isFinite(rawConfidence);

  const confidenceScore = hasNumericConfidence
    ? Number(Math.min(1, Math.max(0, rawConfidence)).toFixed(4))
    : 0.5;

  const rawSeverity = String(rawPayload.suggested_severity || 'Medium').trim();
  const matchedSeverity =
    Array.from(ALLOWED_SEVERITIES).find((s) => s.toLowerCase() === rawSeverity.toLowerCase()) ||
    'Medium';

  const explanation = String(rawPayload.explanation || '')
    .trim()
    .slice(0, 1000);

  if (!explanation) {
    const err = new Error('AI response did not include an explanation.');
    err.code = 'AI_INVALID_RESPONSE';
    throw err;
  }

  const isCivicIssue = rawPayload.is_civic_issue !== false;
  const lowConfidence = confidenceScore < env.aiConfidenceThreshold;
  const validationStatus = normalizeValidationStatus({
    rawStatus: rawPayload.validation_status,
    isCivicIssue,
    confidenceScore,
    lowConfidence,
  });
  const requiresManualReview = lowConfidence || !isCivicIssue || validationStatus !== 'CIVIC';
  const reviewReason =
    validationStatus === 'NON_CIVIC'
      ? 'AI_NON_CIVIC_IMAGE'
      : lowConfidence
        ? 'AI_LOW_CONFIDENCE'
        : !isCivicIssue
          ? 'AI_NON_CIVIC_IMAGE'
          : null;

  const suggestedDepartment =
    Array.isArray(departments) && departments.length > 0
      ? mapCategoryToDepartment({
          categoryId: matchedCategory ? matchedCategory.id : null,
          categoryName: matchedCategory ? matchedCategory.category_name : mappedCategoryName,
          detectedIssueType: matchedType,
          preferredDepartmentCode: rawPayload.suggested_department_code || null,
          departments,
        })
      : null;

  return {
    detected_issue_type: matchedType,
    suggested_category_id: matchedCategory ? matchedCategory.id : null,
    suggested_category_name: matchedCategory ? matchedCategory.category_name : mappedCategoryName,
    suggested_severity: matchedSeverity,
    confidence_score: confidenceScore,
    low_confidence: lowConfidence,
    requires_manual_review: requiresManualReview,
    review_reason: reviewReason,
    explanation,
    is_civic_issue: validationStatus === 'NON_CIVIC' ? false : isCivicIssue,
    validation_status: validationStatus,
    user_warning: validationStatus === 'NON_CIVIC' ? NON_CIVIC_WARNING_MESSAGE : null,
    allow_accept_suggestion: validationStatus !== 'NON_CIVIC',
    allow_submission: validationStatus !== 'NON_CIVIC',
    suggested_department: suggestedDepartment,
    suggested_department_id: suggestedDepartment ? suggestedDepartment.department_id : null,
    suggested_department_name: suggestedDepartment ? suggestedDepartment.department_name : null,
    suggested_department_code: suggestedDepartment ? suggestedDepartment.department_code : null,
  };
};

/**
 * Extracts and parses structured JSON from a Gemini generateContent response body.
 */
const parseGeminiGenerateContentBody = (body) => {
  if (body?.promptFeedback?.blockReason) {
    const err = new Error(`AI content blocked: ${body.promptFeedback.blockReason}`);
    err.code = 'AI_CONTENT_BLOCKED';
    err.userMessage =
      'AI could not analyze this photograph due to provider safety filtering. Please select a category manually.';
    throw err;
  }

  const firstCandidate = Array.isArray(body?.candidates) ? body.candidates[0] : null;
  if (firstCandidate?.finishReason === 'SAFETY') {
    const err = new Error('AI candidate blocked by safety filter.');
    err.code = 'AI_CONTENT_BLOCKED';
    err.userMessage =
      'AI could not analyze this photograph due to provider safety filtering. Please select a category manually.';
    throw err;
  }

  const candidateText =
    firstCandidate &&
    firstCandidate.content &&
    Array.isArray(firstCandidate.content.parts)
      ? firstCandidate.content.parts.map((p) => p.text || '').join('')
      : '';

  if (!candidateText.trim()) {
    const err = new Error(
      `AI provider returned an empty response (finishReason=${firstCandidate?.finishReason || 'unknown'}).`
    );
    err.code = 'AI_INVALID_RESPONSE';
    err.userMessage =
      'AI returned an empty response for this photograph. Please select a category manually.';
    throw err;
  }

  const cleanedJson = candidateText
    .trim()
    .replace(/^```json\s*/i, '')
    .replace(/^```\s*/i, '')
    .replace(/\s*```$/, '');

  try {
    return JSON.parse(cleanedJson);
  } catch (parseErr) {
    const err = new Error('AI response could not be parsed as JSON.');
    err.code = 'AI_INVALID_RESPONSE';
    err.userMessage =
      'AI returned an unreadable response format. Please select a category manually.';
    throw err;
  }
};

/**
 * Calls Google Gemini REST API strictly from the backend.
 * API key is sent in x-goog-api-key header (never logged or returned to clients).
 */
const callGeminiVisionApi = async ({
  base64Image,
  mimeType,
  categoryNames,
  departments = [],
  apiKey = env.geminiApiKey,
  model = env.geminiModel,
  fetchImpl = fetch,
}) => {
  const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(
    model
  )}:generateContent`;

  const deptHintLines =
    Array.isArray(departments) && departments.length > 0
      ? `Available municipal departments (code: name): ${departments
          .map((d) => `${d.code}: ${d.name}`)
          .join('; ')}.`
      : '';

  const prompt = [
    'You are a civic infrastructure issue classifier for a municipal complaint platform.',
    'Analyze the photograph and classify the visible civic issue into ONE of these exact detected_issue_type values:',
    ALLOWED_DETECTED_TYPES.join(', ') + '.',
    `Available municipal categories: ${categoryNames.join(', ')}.`,
    deptHintLines,
    'Return ONLY valid JSON matching this schema:',
    '{',
    '  "is_civic_issue": boolean,',
    '  "detected_issue_type": string (exact value from the list above),',
    '  "suggested_category": string (exact value from available municipal categories),',
    '  "suggested_department_code": string (optional department code from the list above),',
    '  "suggested_severity": "Low" | "Medium" | "High" | "Critical",',
    '  "confidence_score": number between 0.0 and 1.0,',
    '  "explanation": string (1-2 concise objective sentences describing what is visible)',
    '}',
  ]
    .filter(Boolean)
    .join('\n');

  let response;
  try {
    response = await fetchImpl(endpoint, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'x-goog-api-key': apiKey,
      },
      body: JSON.stringify({
        contents: [
          {
            role: 'user',
            parts: [
              { text: prompt },
              {
                inline_data: {
                  mime_type: mimeType,
                  data: base64Image,
                },
              },
            ],
          },
        ],
        generationConfig: {
          temperature: 0.2,
          // 1536 tokens ensures thinking-capable models (e.g. gemini-2.5-flash) do not truncate JSON
          maxOutputTokens: 1536,
          responseMimeType: 'application/json',
        },
      }),
      signal: AbortSignal.timeout(35000),
    });
  } catch (networkErr) {
    if (networkErr?.name === 'TimeoutError' || networkErr?.name === 'AbortError') {
      const err = new Error('Gemini API request timed out.');
      err.code = 'AI_PROVIDER_TIMEOUT';
      err.userMessage = 'AI analysis timed out. Please select a category manually.';
      throw err;
    }
    const err = new Error(`Network failure reaching Gemini API: ${sanitizeLogMessage(networkErr?.message)}`);
    err.code = 'AI_PROVIDER_UNREACHABLE';
    err.userMessage =
      'Unable to reach the AI analysis service right now. Please select a category manually.';
    throw err;
  }

  if (!response.ok) {
    const errJson = await response.json().catch(() => null);
    throw classifyGeminiHttpError(response.status, errJson);
  }

  const body = await response.json();
  return parseGeminiGenerateContentBody(body);
};

/**
 * Shared backend Gemini JSON generator for text and multimodal prompts.
 * Respects active quota cooldown (avoids repeated calls during 429 RESOURCE_EXHAUSTED),
 * retries bounded transient failures with backoff, and clears cooldown upon recovery.
 * Never logs or exposes env.geminiApiKey.
 */
const callGeminiStructuredJson = async ({
  prompt,
  parts = [],
  temperature = 0.2,
  maxOutputTokens = 1536,
  timeoutMs = 25000,
  apiKey = env.geminiApiKey,
  model = env.geminiModel,
  fetchImpl = fetch,
  bypassCooldown = false,
  cooldownMs = env.aiQuotaCooldownMs,
  retryAttempts = env.aiTransientRetryAttempts,
  retryBaseDelayMs = env.aiRetryBaseDelayMs,
}) => {
  if (!apiKey) {
    const err = new Error('Gemini API key is not configured on server.');
    err.code = 'AI_NOT_CONFIGURED';
    throw err;
  }

  const quotaState = getGeminiQuotaState();
  if (!bypassCooldown && quotaState.quota_exhausted) {
    const err = new Error('Gemini API quota cooldown is active; skipping repeated request.');
    err.code = 'AI_QUOTA_EXCEEDED';
    err.isQuotaError = true;
    err.fromCooldown = true;
    err.providerHttpStatus = 429;
    err.providerErrorStatus = quotaState.last_provider_status || 'RESOURCE_EXHAUSTED';
    throw err;
  }

  const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(
    model
  )}:generateContent`;
  const maxRetries = Math.max(0, Number(retryAttempts ?? 0) || 0);
  const baseDelay = Math.max(0, Number(retryBaseDelayMs ?? 0) || 0);

  let lastErr = null;
  for (let attempt = 0; attempt <= maxRetries; attempt += 1) {
    let response;
    try {
      response = await fetchImpl(endpoint, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'x-goog-api-key': apiKey,
        },
        body: JSON.stringify({
          contents: [{ role: 'user', parts: [{ text: prompt }, ...parts] }],
          generationConfig: {
            temperature,
            maxOutputTokens,
            responseMimeType: 'application/json',
          },
        }),
        signal: AbortSignal.timeout(timeoutMs),
      });
    } catch (networkErr) {
      if (networkErr?.name === 'TimeoutError' || networkErr?.name === 'AbortError') {
        const err = new Error('Gemini API request timed out.');
        err.code = 'AI_PROVIDER_TIMEOUT';
        err.retryable = true;
        lastErr = err;
      } else {
        const err = new Error(`Network failure reaching Gemini API: ${sanitizeLogMessage(networkErr?.message)}`);
        err.code = 'AI_PROVIDER_UNREACHABLE';
        err.retryable = true;
        lastErr = err;
      }

      if (attempt < maxRetries) {
        if (baseDelay > 0) {
          await new Promise((r) => setTimeout(r, baseDelay * (2 ** attempt)));
        }
        continue;
      }
      throw lastErr;
    }

    if (!response.ok) {
      const errJson = await response.json().catch(() => null);
      const classified = classifyGeminiHttpError(response.status, errJson);
      if (classified.isQuotaError) {
        markGeminiQuotaExhausted({
          cooldownMs,
          code: classified.code,
          providerStatus: classified.providerErrorStatus,
        });
        throw classified;
      }
      lastErr = classified;
      if (classified.retryable && attempt < maxRetries) {
        if (baseDelay > 0) {
          await new Promise((r) => setTimeout(r, baseDelay * (2 ** attempt)));
        }
        continue;
      }
      throw classified;
    }

    const body = await response.json();
    const parsed = parseGeminiGenerateContentBody(body);
    resetGeminiQuotaState();
    return parsed;
  }

  throw lastErr || new Error('Gemini request failed.');
};

const shouldTriggerGroqFallback = (err) => {
  const code = String(err?.code || '').toUpperCase();
  return (
    !code ||
    code === 'AI_NOT_CONFIGURED' ||
    code === 'AI_QUOTA_EXCEEDED' ||
    code === 'AI_RATE_LIMITED' ||
    code === 'AI_PROVIDER_TIMEOUT' ||
    code === 'AI_PROVIDER_UNREACHABLE' ||
    code === 'AI_PROVIDER_ERROR' ||
    code === 'AI_MODEL_UNAVAILABLE' ||
    code === 'AI_INVALID_RESPONSE'
  );
};

const parseRateLimitDurationMs = (rawHeader) => {
  if (!rawHeader) return 0;
  const s = String(rawHeader).trim().toLowerCase();
  if (/^\d+(\.\d+)?$/.test(s)) return Math.round(Number(s) * 1000);
  let total = 0;
  const mMatch = s.match(/(\d+(?:\.\d+)?)m(?!s)/);
  const sMatch = s.match(/(\d+(?:\.\d+)?)s/);
  const msMatch = s.match(/(\d+(?:\.\d+)?)ms/);
  if (mMatch) total += Number(mMatch[1]) * 60000;
  if (sMatch) total += Number(sMatch[1]) * 1000;
  if (msMatch) total += Number(msMatch[1]);
  return Math.round(total);
};

const classifyGroqError = (err) => {
  const status = Number(err?.status || err?.statusCode || 0);
  const msg = sanitizeLogMessage(err?.message || '');
  const lower = msg.toLowerCase();

  if (status === 401 || lower.includes('invalid api key') || lower.includes('authentication')) {
    const wrapped = new Error('Groq API key is invalid or unauthorized.');
    wrapped.code = 'AI_INVALID_API_KEY';
    wrapped.providerHttpStatus = status || 401;
    wrapped.providerErrorStatus = 'INVALID_API_KEY';
    return wrapped;
  }
  if (status === 429 || lower.includes('rate limit') || lower.includes('quota')) {
    const hdr = (k) => (typeof err?.headers?.get === 'function' ? err.headers.get(k) : err?.headers?.[k]);
    const rawWaitMs = Math.max(
      parseRateLimitDurationMs(hdr('retry-after')),
      parseRateLimitDurationMs(hdr('x-ratelimit-reset-tokens'))
    );
    const shouldRetryHdr = String(hdr('x-should-retry') || '').toLowerCase();
    const isDailyOrQuota =
      lower.includes('quota') ||
      lower.includes('billing') ||
      lower.includes('tokens per day') ||
      lower.includes('requests per day') ||
      lower.includes('(tpd)') ||
      lower.includes('(rpd)') ||
      shouldRetryHdr === 'false' ||
      rawWaitMs > 60000;
    const wrapped = new Error(isDailyOrQuota ? 'Groq API daily quota exceeded.' : 'Groq API rate limit reached.');
    wrapped.code = isDailyOrQuota ? 'AI_QUOTA_EXCEEDED' : 'AI_RATE_LIMITED';
    wrapped.providerHttpStatus = 429;
    wrapped.providerErrorStatus = isDailyOrQuota ? 'QUOTA_EXCEEDED' : 'RATE_LIMITED';
    wrapped.retryable = !isDailyOrQuota;
    wrapped.retryAfterMs = !isDailyOrQuota ? Math.min(25000, Math.max(4000, rawWaitMs || 8000)) : 0;
    return wrapped;
  }
  if (status === 404 || lower.includes('model_not_found') || lower.includes('does not exist')) {
    const wrapped = new Error(`Groq model unavailable: ${msg}`);
    wrapped.code = 'AI_MODEL_UNAVAILABLE';
    wrapped.providerHttpStatus = status || 404;
    return wrapped;
  }
  if (err?.name === 'APIConnectionTimeoutError' || err?.name === 'AbortError' || lower.includes('timed out')) {
    const wrapped = new Error('Groq API request timed out.');
    wrapped.code = 'AI_PROVIDER_TIMEOUT';
    wrapped.retryable = true;
    return wrapped;
  }
  if (status >= 500 || err?.name === 'APIConnectionError') {
    const wrapped = new Error(`Groq provider error: ${msg}`);
    wrapped.code = 'AI_PROVIDER_ERROR';
    wrapped.providerHttpStatus = status || 503;
    wrapped.retryable = true;
    return wrapped;
  }
  const wrapped = new Error(`Groq request failed: ${msg}`);
  wrapped.code = 'AI_PROVIDER_ERROR';
  wrapped.providerHttpStatus = status || 500;
  return wrapped;
};

/**
 * Calls Groq Chat Completions API via official groq-sdk returning parsed JSON.
 * Supports both text prompts and optional base64 inline_data image inputs.
 * Never logs or exposes env.groqApiKey.
 */
const callGroqStructuredJson = async ({
  prompt,
  systemPrompt = null,
  parts = [],
  temperature = 0.2,
  maxOutputTokens = 1536,
  timeoutMs = 25000,
  apiKey = env.groqApiKey,
  model = env.groqModel,
  visionModel = env.groqVisionModel,
  client = null,
  retryAttempts = env.aiTransientRetryAttempts,
  retryBaseDelayMs = env.aiRetryBaseDelayMs,
}) => {
  if (!apiKey && !client) {
    const err = new Error('Groq API key is not configured on server.');
    err.code = 'AI_NOT_CONFIGURED';
    throw err;
  }

  const inlineImages = (Array.isArray(parts) ? parts : []).filter((p) => p?.inline_data?.data);
  const selectedModel = inlineImages.length > 0 ? visionModel || env.groqVisionModel : model;
  const groq = client || new Groq({ apiKey, timeout: timeoutMs });
  const maxRetries = Math.max(0, Number(retryAttempts ?? 0) || 0);
  const baseDelay = Math.max(0, Number(retryBaseDelayMs ?? 0) || 0);

  const userContent =
    inlineImages.length > 0
      ? [
          { type: 'text', text: String(prompt || '') },
          ...inlineImages.map((img) => ({
            type: 'image_url',
            image_url: {
              url: `data:${img.inline_data.mime_type || 'image/jpeg'};base64,${img.inline_data.data}`,
            },
          })),
        ]
      : String(prompt || '');

  const messages = [];
  if (systemPrompt) {
    messages.push({ role: 'system', content: String(systemPrompt) });
  } else {
    messages.push({
      role: 'system',
      content: 'You are a precise CivicFix JSON backend assistant. Always output strictly valid JSON.',
    });
  }
  messages.push({ role: 'user', content: userContent });

  let lastErr = null;
  for (let attempt = 0; attempt <= maxRetries; attempt += 1) {
    try {
      const completion = await groq.chat.completions.create({
        model: selectedModel,
        messages,
        temperature,
        max_tokens: maxOutputTokens,
        response_format: { type: 'json_object' },
      });

      const content = String(completion?.choices?.[0]?.message?.content || '').trim();
      if (!content) {
        const err = new Error('Groq returned an empty response.');
        err.code = 'AI_INVALID_RESPONSE';
        throw err;
      }

      const cleaned = content
        .replace(/^```json\s*/i, '')
        .replace(/^```\s*/i, '')
        .replace(/\s*```$/, '');
      try {
        return JSON.parse(cleaned);
      } catch (_parseErr) {
        const err = new Error('Groq response could not be parsed as JSON.');
        err.code = 'AI_INVALID_RESPONSE';
        throw err;
      }
    } catch (rawErr) {
      if (rawErr?.code === 'AI_INVALID_RESPONSE') {
        lastErr = rawErr;
        throw rawErr;
      }
      const classified = classifyGroqError(rawErr);
      lastErr = classified;
      const effectiveMaxRetries = classified.code === 'AI_RATE_LIMITED' ? Math.max(maxRetries, 2) : maxRetries;
      if (classified.retryable && attempt < effectiveMaxRetries) {
        const waitMs = classified.code === 'AI_RATE_LIMITED'
          ? Math.max(baseDelay * (2 ** attempt), classified.retryAfterMs || 2500)
          : baseDelay * (2 ** attempt);
        if (waitMs > 0) {
          await new Promise((r) => setTimeout(r, waitMs));
        }
        continue;
      }
      throw classified;
    }
  }
  throw lastErr || new Error('Groq request failed.');
};

/**
 * Shared CivicFix AI runner: Gemini primary -> Groq secondary fallback.
 * Never alters deterministic application decisions on provider failure,
 * never leaks secrets or citizen PII, and always reports which provider served the output.
 */
const callAiStructuredJsonWithFallback = async ({
  prompt,
  systemPrompt = null,
  parts = [],
  temperature = 0.2,
  maxOutputTokens = 1536,
  timeoutMs = 25000,
  geminiApiKey = env.geminiApiKey,
  geminiModel = env.geminiModel,
  groqApiKey = env.groqApiKey,
  groqModel = env.groqModel,
  groqVisionModel = env.groqVisionModel,
  fetchImpl = fetch,
  groqClient = null,
  bypassCooldown = false,
  taskName = 'ai_task',
}) => {
  let primaryErr = null;

  if (geminiApiKey) {
    try {
      const data = await callGeminiStructuredJson({
        prompt,
        parts,
        temperature,
        maxOutputTokens,
        timeoutMs,
        apiKey: geminiApiKey,
        model: geminiModel,
        fetchImpl,
        bypassCooldown,
      });
      return {
        data,
        provider_used: 'gemini',
        model_used: geminiModel,
        fallback_used: false,
        primary_error_code: null,
      };
    } catch (err) {
      primaryErr = err;
      if (!shouldTriggerGroqFallback(err) || (!groqApiKey && !groqClient)) {
        throw err;
      }
    }
  } else {
    const err = new Error('Gemini API key is not configured on server.');
    err.code = 'AI_NOT_CONFIGURED';
    primaryErr = err;
    if (!groqApiKey && !groqClient) {
      throw err;
    }
  }

  console.warn(
    `[CivicFix AI] Primary Gemini unavailable (${primaryErr?.code || 'UNKNOWN'}); invoking Groq fallback (task=${taskName}).`
  );

  const inlineImages = (Array.isArray(parts) ? parts : []).filter((p) => p?.inline_data?.data);
  const selectedGroqModel = inlineImages.length > 0 ? groqVisionModel || env.groqVisionModel : groqModel;
  const data = await callGroqStructuredJson({
    prompt,
    systemPrompt,
    parts,
    temperature,
    maxOutputTokens,
    timeoutMs,
    apiKey: groqApiKey,
    model: groqModel,
    visionModel: groqVisionModel,
    client: groqClient,
  });

  console.info(
    `[CivicFix AI] Groq fallback succeeded (task=${taskName}, model=${selectedGroqModel}).`
  );

  return {
    data,
    provider_used: 'groq',
    model_used: selectedGroqModel,
    fallback_used: true,
    primary_error_code: primaryErr?.code || null,
  };
};

const buildVisionClassificationPrompt = ({ categoryNames, departments = [] }) => {
  const deptHintLines =
    Array.isArray(departments) && departments.length > 0
      ? `Available municipal departments (code: name): ${departments
          .map((d) => `${d.code}: ${d.name}`)
          .join('; ')}.`
      : '';
  return [
    'You are a civic infrastructure issue classifier and relevance validator for a municipal complaint platform.',
    'Analyze the uploaded photograph carefully and determine BOTH whether it shows a genuine/plausible civic or public-space issue AND its category.',
    'STRICT CLASSIFICATION RULES FOR is_civic_issue & validation_status:',
    '- Mark is_civic_issue=false and validation_status="NON_CIVIC" when the photograph clearly shows personal, indoor, or non-civic scenes such as: personal water bottles on a table/desk, mobile phones, laptops/computers, indoor chairs/furniture, food plates/drinks, pets indoors, selfies without public hazards, clean intact rooms, or normal scenic nature/landscapes with NO visible litter, damage, or municipal hazard.',
    '- Mark is_civic_issue=true and validation_status="CIVIC" for real civic, municipal, environmental, or public-property issues, including unusual ones such as: plastic bottles dumped outdoors on a roadside/gutter, garbage beside a drain, broken public benches, damaged road signs/curbs/railings, potholes, water leaks, broken streetlights, dirty public restrooms, fallen trees on streets, or flooding.',
    '- Do NOT confuse category="Other" with non-civic: an unusual civic hazard (broken public bench, damaged road sign, fallen tree) still has is_civic_issue=true and validation_status="CIVIC".',
    '- Mark validation_status="UNCERTAIN" ONLY if the photo is too blurry, dark, cropped, or an abstract plain test/solid pattern where you cannot clearly identify either a civic issue or a non-civic personal object.',
    'Classify detected_issue_type into ONE of these exact values:',
    ALLOWED_DETECTED_TYPES.join(', ') + '.',
    `Available municipal categories: ${categoryNames.join(', ')}.`,
    deptHintLines,
    'Return ONLY valid JSON matching this schema:',
    '{',
    '  "is_civic_issue": boolean,',
    '  "validation_status": "CIVIC" | "NON_CIVIC" | "UNCERTAIN",',
    '  "detected_issue_type": string (exact value from the list above),',
    '  "suggested_category": string (exact value from available municipal categories),',
    '  "suggested_department_code": string (optional department code from the list above),',
    '  "suggested_severity": "Low" | "Medium" | "High" | "Critical",',
    '  "confidence_score": number between 0.0 and 1.0,',
    '  "explanation": string (1-2 concise objective sentences describing what is visible)',
    '}',
  ]
    .filter(Boolean)
    .join('\n');
};

/**
 * Analyzes an uploaded civic issue photograph using Gemini Vision (with Groq Vision fallback)
 * and resolves the responsible municipal department dynamically from PostgreSQL.
 * Never automatically submits or assigns a complaint — Super Admin approval
 * remains mandatory under three-level RBAC.
 */
const analyzeIssueImage = async ({ userId, uploadedFile, fetchImpl = fetch, groqClient = null }) => {
  if (!uploadedFile || !uploadedFile.path) {
    throw new AppError('An image file under field "image" is required.', 400, 'IMAGE_REQUIRED');
  }

  const relativePath = toRelativeImagePath(uploadedFile.filename);
  const [{ rows: categories }, departments] = await Promise.all([
    query('SELECT id, category_name FROM categories WHERE is_active = TRUE ORDER BY id ASC'),
    loadActiveDepartments(),
  ]);
  const enrichedCategories = enrichCategoriesWithDepartments(categories, departments);

  // Fallback path 1: neither Gemini nor Groq AI provider is configured
  if (!env.isGeminiConfigured && !env.isGroqConfigured && !groqClient) {
    const reasonMessage =
      env.geminiConfigStatus === 'placeholder_key'
        ? 'Gemini API key on the server is still set to a placeholder value. Please select a category manually.'
        : 'AI providers are not configured on the server. Please select a category manually.';

    const { rows } = await query(
      `INSERT INTO issue_ai_analysis (
         user_id, image_path, provider, model_name, citizen_action, status, explanation, raw_validation_summary
       )
       VALUES ($1, $2, 'gemini', NULL, 'fallback_manual', 'fallback', $3, $4)
       RETURNING id, created_at`,
      [
        userId,
        relativePath,
        reasonMessage,
        JSON.stringify({
          reason: 'AI_NOT_CONFIGURED',
          config_status: env.geminiConfigStatus,
          groq_status: env.groqConfigStatus,
        }),
      ]
    );

    return {
      analysis_id: rows[0].id,
      ai_available: false,
      fallback_to_manual: true,
      requires_manual_review: true,
      low_confidence: false,
      requires_citizen_confirmation: true,
      error_code: 'AI_NOT_CONFIGURED',
      error_message: reasonMessage,
      provider_status: env.geminiConfigStatus,
      detected_issue_type: null,
      suggested_category_id: null,
      suggested_category_name: null,
      suggested_severity: null,
      confidence_score: null,
      confidence_threshold: env.aiConfidenceThreshold,
      explanation: reasonMessage,
      suggested_department: null,
      suggested_department_id: null,
      suggested_department_name: null,
      suggested_department_code: null,
      assignment_policy: 'super_admin_verification_required',
      available_categories: enrichedCategories,
      available_departments: departments,
      created_at: rows[0].created_at,
    };
  }

  try {
    const buffer = await fsp.readFile(uploadedFile.path);
    const base64Image = buffer.toString('base64');
    const mimeType = uploadedFile.verifiedMime || uploadedFile.mimetype || 'image/jpeg';

    const candidateModels = [
      env.geminiModel,
      ...(Array.isArray(env.geminiFallbackModels) ? env.geminiFallbackModels : []),
    ].filter((m, idx, arr) => m && arr.indexOf(m) === idx);

    let rawAiJson = null;
    let providerUsed = 'gemini';
    let modelUsed = env.geminiModel;
    let lastError = null;

    if (env.isGeminiConfigured) {
      for (const candidateModel of candidateModels) {
        try {
          rawAiJson = await callGeminiVisionApi({
            base64Image,
            mimeType,
            categoryNames: categories.map((c) => c.category_name),
            departments,
            model: candidateModel,
            fetchImpl,
          });
          providerUsed = 'gemini';
          modelUsed = candidateModel;
          break;
        } catch (callErr) {
          lastError = callErr;
          if (callErr.isQuotaError) {
            markGeminiQuotaExhausted({
              code: callErr.code,
              providerStatus: callErr.providerErrorStatus,
            });
          }
          const canRetryNextGeminiModel =
            callErr.code === 'AI_MODEL_UNAVAILABLE' ||
            (callErr.code === 'AI_PROVIDER_ERROR' && callErr.providerHttpStatus === 503);
          if (!canRetryNextGeminiModel) {
            break;
          }
        }
      }
    }

    if (!rawAiJson && (env.isGroqConfigured || groqClient) && shouldTriggerGroqFallback(lastError)) {
      console.warn(
        `[CivicFix AI] Primary Gemini vision unavailable (${lastError?.code || 'NOT_CONFIGURED'}); trying Groq Vision fallback.`
      );
      const visionPrompt = buildVisionClassificationPrompt({
        categoryNames: categories.map((c) => c.category_name),
        departments,
      });
      rawAiJson = await callGroqStructuredJson({
        prompt: visionPrompt,
        parts: [{ inline_data: { mime_type: mimeType, data: base64Image } }],
        temperature: 0.2,
        maxOutputTokens: 450,
        visionModel: env.groqVisionModel,
        client: groqClient,
      });
      providerUsed = 'groq';
      modelUsed = env.groqVisionModel;
      console.info(`[CivicFix AI] Groq Vision fallback succeeded (model=${modelUsed}).`);
    }

    if (!rawAiJson) {
      throw lastError || new Error('No AI provider succeeded.');
    }

    const validated = validateGeminiPayload(rawAiJson, categories, departments);
    const imageSha256 = crypto.createHash('sha256').update(buffer).digest('hex');

    const lowConfidenceWarning =
      validated.validation_status === 'NON_CIVIC'
        ? NON_CIVIC_WARNING_MESSAGE
        : validated.low_confidence
          ? `AI confidence (${Math.round(validated.confidence_score * 100)}%) is below the ${Math.round(
              env.aiConfidenceThreshold * 100
            )}% threshold. Please review and manually confirm or correct the category.`
          : !validated.is_civic_issue
            ? 'The photo may not clearly show a civic issue. Please verify or upload clearer evidence.'
            : null;

    const { rows } = await query(
      `INSERT INTO issue_ai_analysis (
         user_id,
         image_path,
         image_sha256,
         provider,
         model_name,
         detected_issue_type,
         suggested_category_id,
         suggested_category_name,
         suggested_severity,
         confidence_score,
         explanation,
         validation_status,
         raw_validation_summary,
         citizen_action,
         status
       )
       VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, 'pending', 'completed')
       RETURNING id, created_at`,
      [
        userId,
        relativePath,
        imageSha256,
        providerUsed,
        modelUsed,
        validated.detected_issue_type,
        validated.suggested_category_id,
        validated.suggested_category_name,
        validated.suggested_severity,
        validated.confidence_score,
        validated.explanation,
        validated.validation_status,
        JSON.stringify({
          is_civic_issue: validated.is_civic_issue,
          validation_status: validated.validation_status,
          low_confidence: validated.low_confidence,
          requires_manual_review: validated.requires_manual_review,
          review_reason: validated.review_reason,
          suggested_department: validated.suggested_department,
          provider_used: providerUsed,
          fallback_used: providerUsed !== 'gemini',
        }),
      ]
    );

    return {
      analysis_id: rows[0].id,
      ai_available: true,
      provider: providerUsed,
      fallback_used: providerUsed !== 'gemini',
      model: modelUsed,
      fallback_to_manual: false,
      requires_manual_review: validated.requires_manual_review,
      low_confidence: validated.low_confidence,
      requires_citizen_confirmation: validated.validation_status !== 'NON_CIVIC',
      error_code: validated.review_reason,
      error_message: lowConfidenceWarning,
      provider_status:
        validated.validation_status === 'NON_CIVIC'
          ? 'non_civic'
          : validated.low_confidence
            ? 'low_confidence'
            : 'ok',
      is_civic_issue: validated.is_civic_issue,
      validation_status: validated.validation_status,
      user_warning: validated.user_warning,
      allow_accept_suggestion: validated.allow_accept_suggestion,
      allow_submission: validated.allow_submission,
      detected_issue_type: validated.detected_issue_type,
      suggested_category_id: validated.suggested_category_id,
      suggested_category_name: validated.suggested_category_name,
      suggested_severity: validated.suggested_severity,
      confidence_score: validated.confidence_score,
      confidence_threshold: env.aiConfidenceThreshold,
      explanation: validated.explanation,
      suggested_department: validated.suggested_department,
      suggested_department_id: validated.suggested_department_id,
      suggested_department_name: validated.suggested_department_name,
      suggested_department_code: validated.suggested_department_code,
      assignment_policy: 'super_admin_verification_required',
      available_categories: enrichedCategories,
      available_departments: departments,
      created_at: rows[0].created_at,
    };
  } catch (err) {
    const errorCode = err.code || 'AI_ANALYSIS_FAILED';
    const fallbackReason =
      err.userMessage ||
      'AI image analysis could not complete right now. Please select a category manually.';

    // Log sanitized failure reason without ever printing secrets
    console.warn(
      `[CivicFix AI] Gemini analysis fallback triggered (${errorCode}): ${sanitizeLogMessage(
        err.message
      )}`
    );

    const { rows } = await query(
      `INSERT INTO issue_ai_analysis (
         user_id, image_path, provider, model_name, citizen_action, status, explanation, raw_validation_summary
       )
       VALUES ($1, $2, 'gemini', $3, 'fallback_manual', 'fallback', $4, $5)
       RETURNING id, created_at`,
      [
        userId,
        relativePath,
        env.geminiModel,
        fallbackReason,
        JSON.stringify({
          reason: errorCode,
          provider_http_status: err.providerHttpStatus || null,
          provider_error_status: err.providerErrorStatus || null,
        }),
      ]
    );

    return {
      analysis_id: rows[0].id,
      ai_available: false,
      fallback_to_manual: true,
      requires_manual_review: true,
      low_confidence: false,
      requires_citizen_confirmation: true,
      error_code: errorCode,
      error_message: fallbackReason,
      provider_status: err.providerErrorStatus || errorCode,
      detected_issue_type: null,
      suggested_category_id: null,
      suggested_category_name: null,
      suggested_severity: null,
      confidence_score: null,
      confidence_threshold: env.aiConfidenceThreshold,
      explanation: fallbackReason,
      suggested_department: null,
      suggested_department_id: null,
      suggested_department_name: null,
      suggested_department_code: null,
      assignment_policy: 'super_admin_verification_required',
      available_categories: enrichedCategories,
      available_departments: departments,
      created_at: rows[0].created_at,
    };
  }
};

/**
 * Records a citizen's confirmation, correction, or dismissal of an AI suggestion
 * and returns the updated advisory responsible department for the confirmed category.
 */
const confirmAiAnalysis = async ({ analysisId, userId, action, finalCategoryId = null }) => {
  const { rows: existingRows } = await query(
    'SELECT * FROM issue_ai_analysis WHERE id = $1 LIMIT 1',
    [analysisId]
  );

  if (existingRows.length === 0) {
    throw new AppError('AI analysis record not found.', 404, 'AI_ANALYSIS_NOT_FOUND');
  }

  const existing = existingRows[0];
  if (existing.user_id !== userId) {
    throw new AppError(
      'You do not have permission to update this AI analysis.',
      403,
      'FORBIDDEN'
    );
  }

  let resolvedFinalCategoryId = finalCategoryId;
  if (action === 'confirmed' && !resolvedFinalCategoryId) {
    resolvedFinalCategoryId = existing.suggested_category_id;
  }

  if (action === 'corrected' && !resolvedFinalCategoryId) {
    throw new AppError(
      'final_category_id is required when correcting an AI suggestion.',
      400,
      'FINAL_CATEGORY_REQUIRED'
    );
  }

  let finalCategory = null;
  if (resolvedFinalCategoryId) {
    const catCheck = await query(
      'SELECT id, category_name FROM categories WHERE id = $1 AND is_active = TRUE LIMIT 1',
      [resolvedFinalCategoryId]
    );
    if (catCheck.rows.length === 0) {
      throw new AppError('Selected final_category_id does not exist.', 400, 'INVALID_CATEGORY');
    }
    finalCategory = catCheck.rows[0];
  }

  const suggestedDepartment =
    action !== 'dismissed' && finalCategory
      ? await suggestDepartmentForCategory({
          categoryId: finalCategory.id,
          categoryName: finalCategory.category_name,
          detectedIssueType: existing.detected_issue_type,
        })
      : null;

  const prevSummary =
    existing.raw_validation_summary && typeof existing.raw_validation_summary === 'object'
      ? existing.raw_validation_summary
      : {};
  const nextSummary = {
    ...prevSummary,
    ...(suggestedDepartment ? { confirmed_suggested_department: suggestedDepartment } : {}),
  };

  const { rows } = await query(
    `UPDATE issue_ai_analysis
     SET citizen_action = $1,
         final_category_id = $2,
         raw_validation_summary = $3,
         updated_at = NOW()
     WHERE id = $4
     RETURNING id, user_id, issue_id, detected_issue_type, suggested_category_id,
               suggested_category_name, suggested_severity, confidence_score,
               explanation, citizen_action, final_category_id, raw_validation_summary,
               status, created_at, updated_at`,
    [action, resolvedFinalCategoryId, JSON.stringify(nextSummary), analysisId]
  );

  if (action === 'dismissed' && existing.image_path && !existing.issue_id) {
    await deleteUploadSafely(existing.image_path);
  }

  const updated = rows[0];
  return {
    ...updated,
    confidence_score: updated.confidence_score !== null ? Number(updated.confidence_score) : null,
    final_category_name: finalCategory ? finalCategory.category_name : null,
    suggested_department: suggestedDepartment,
    suggested_department_id: suggestedDepartment ? suggestedDepartment.department_id : null,
    suggested_department_name: suggestedDepartment ? suggestedDepartment.department_name : null,
    suggested_department_code: suggestedDepartment ? suggestedDepartment.department_code : null,
    assignment_policy: 'super_admin_verification_required',
  };
};

const getUserAiAnalyses = async (userId, { page = 1, limit = 20 } = {}) => {
  const offset = (page - 1) * limit;
  const countRes = await query(
    'SELECT COUNT(*)::INTEGER AS total FROM issue_ai_analysis WHERE user_id = $1',
    [userId]
  );
  const { rows } = await query(
    `SELECT id, issue_id, provider, model_name, detected_issue_type,
            suggested_category_id, suggested_category_name, suggested_severity,
            confidence_score, explanation, citizen_action, final_category_id,
            raw_validation_summary, status, created_at, updated_at
     FROM issue_ai_analysis
     WHERE user_id = $1
     ORDER BY created_at DESC
     LIMIT $2 OFFSET $3`,
    [userId, limit, offset]
  );

  return {
    items: rows.map((row) => {
      const summary =
        row.raw_validation_summary && typeof row.raw_validation_summary === 'object'
          ? row.raw_validation_summary
          : {};
      const suggestedDept =
        summary.confirmed_suggested_department || summary.suggested_department || null;
      return {
        ...row,
        confidence_score: row.confidence_score !== null ? Number(row.confidence_score) : null,
        suggested_department: suggestedDept,
      };
    }),
    pagination: { page, limit, total: countRes.rows[0].total },
  };
};

const buildDeterministicDescriptionPolish = (raw) => {
  const cleaned = String(raw || '').replace(/\s+/g, ' ').trim();
  if (!cleaned) return '';
  const capitalized = cleaned.charAt(0).toUpperCase() + cleaned.slice(1);
  return /[.!?]$/.test(capitalized) ? capitalized : `${capitalized}.`;
};

const improveComplaintDescription = async ({
  userId,
  issueId = null,
  title = '',
  categoryName = '',
  locationText = '',
  originalDescription,
  fetchImpl = fetch,
}) => {
  const original = String(originalDescription || '').trim();
  if (original.length < 5) {
    throw new AppError(
      'Please enter at least 5 characters before requesting AI description improvement.',
      400,
      'VALIDATION_ERROR'
    );
  }

  let improved = buildDeterministicDescriptionPolish(original);
  let preservedFactsNote = 'Cleaned whitespace and punctuation without altering factual content.';
  let aiAvailable = false;
  let fallbackReason = null;
  let providerUsed = 'deterministic_fallback';
  let modelUsed = null;
  let groqFallbackUsed = false;

  if (env.isGeminiConfigured || env.isGroqConfigured) {
    const prompt = [
      'You are helping a citizen clarify a civic infrastructure complaint for municipal review.',
      'Strict rules:',
      '- Correct grammar, spelling, and sentence clarity.',
      '- Preserve the EXACT original meaning and factual details.',
      '- NEVER invent damage, severity, injuries, locations, times, evidence, or circumstances not explicitly stated.',
      '- Keep concise (2-4 clear sentences).',
      `Optional Context - Title: ${String(title || '').trim() || 'N/A'} | Category: ${String(categoryName || '').trim() || 'N/A'} | Location: ${String(locationText || '').trim() || 'N/A'}`,
      `Original Description: """${original}"""`,
      'Return ONLY valid JSON:',
      '{ "improved_description": string, "preserved_facts_note": string }',
    ].join('\n');

    try {
      const res = await callAiStructuredJsonWithFallback({
        prompt,
        fetchImpl,
        timeoutMs: 20000,
        taskName: 'improve_description',
      });
      const parsed = res.data;
      const candidate = String(parsed?.improved_description || '').trim();
      if (candidate.length >= 5) {
        improved = candidate.slice(0, 2000);
        preservedFactsNote = String(
          parsed?.preserved_facts_note || 'Clarified grammar while preserving original reported facts.'
        ).slice(0, 400);
        aiAvailable = true;
        providerUsed = res.provider_used;
        modelUsed = res.model_used;
        groqFallbackUsed = res.fallback_used;
      } else {
        fallbackReason = 'AI_INVALID_RESPONSE';
      }
    } catch (err) {
      fallbackReason = err.code || 'AI_UNAVAILABLE';
    }
  } else {
    fallbackReason = 'AI_NOT_CONFIGURED';
  }

  let logId = null;
  try {
    const ins = await query(
      `INSERT INTO ai_description_improvements (
         user_id, issue_id, original_description, improved_description, preserved_facts_note, action, provider, model_name
       )
       VALUES ($1, $2, $3, $4, $5, 'generated', $6, $7)
       RETURNING id`,
      [
        userId,
        issueId ? Number(issueId) : null,
        original,
        improved,
        preservedFactsNote,
        providerUsed,
        modelUsed,
      ]
    );
    logId = ins.rows[0]?.id || null;
  } catch (err) {
    if (err?.code !== '42P01') throw err;
  }

  return {
    improvement_id: logId,
    ai_generated: aiAvailable,
    ai_available: aiAvailable,
    provider: providerUsed,
    model_name: modelUsed,
    groq_fallback_used: groqFallbackUsed,
    fallback_used: !aiAvailable,
    fallback_reason: fallbackReason,
    original_description: original,
    improved_description: improved,
    preserved_facts_note: preservedFactsNote,
  };
};

const recordDescriptionImprovementAction = async ({ userId, improvementId, action, issueId = null }) => {
  if (!['accepted', 'edited', 'rejected'].includes(action)) {
    throw new AppError('action must be accepted, edited, or rejected.', 400, 'VALIDATION_ERROR');
  }
  try {
    const res = await query(
      `UPDATE ai_description_improvements
       SET action = $1,
           issue_id = COALESCE($2, issue_id)
       WHERE id = $3 AND user_id = $4
       RETURNING id, action, issue_id`,
      [action, issueId ? Number(issueId) : null, Number(improvementId), Number(userId)]
    );
    if (res.rows.length === 0) {
      throw new AppError('Description improvement log not found.', 404, 'NOT_FOUND');
    }
    return res.rows[0];
  } catch (err) {
    if (err?.code === '42P01') return { id: improvementId, action, issue_id: issueId };
    throw err;
  }
};

const getOrGenerateIssueSummary = async ({ issueId, forceRegenerate = false, fetchImpl = fetch }) => {
  const id = Number(issueId);
  const issueRes = await query(
    `SELECT i.*, c.category_name, d.name AS department_name, u.name AS reporter_name
     FROM issues i
     JOIN categories c ON c.id = i.category_id
     LEFT JOIN departments d ON d.id = i.department_id
     JOIN users u ON u.id = i.user_id
     WHERE i.id = $1 LIMIT 1`,
    [id]
  );
  if (issueRes.rows.length === 0) {
    throw new AppError('Complaint not found.', 404, 'ISSUE_NOT_FOUND');
  }
  const issue = issueRes.rows[0];

  const [histRes, evRes, inspRes] = await Promise.all([
    query(`SELECT previous_status, new_status, remarks, created_at FROM issue_status_history WHERE issue_id = $1 ORDER BY created_at ASC`, [id]),
    query(`SELECT id, verification_status, notes, uploaded_at FROM issue_resolution_evidence WHERE issue_id = $1 ORDER BY uploaded_at DESC`, [id]),
    query(`SELECT outcome, recommendation, notes, inspected_at, scheduled_for FROM issue_field_inspections WHERE issue_id = $1 ORDER BY created_at DESC`, [id]).catch((e) => (e?.code === '42P01' ? { rows: [] } : Promise.reject(e))),
  ]);

  const sourcePayload = {
    title: issue.title,
    description: issue.description,
    category: issue.category_name,
    status: issue.status,
    department: issue.department_name,
    address: issue.address,
    locality: issue.locality,
    priority_level: issue.priority_level,
    image_path: issue.image_path,
    hist_count: histRes.rows.length,
    ev_count: evRes.rows.length,
    insp_count: inspRes.rows.length,
    updated_at: issue.updated_at,
  };
  const sourceHash = crypto.createHash('sha256').update(JSON.stringify(sourcePayload)).digest('hex');

  if (!forceRegenerate) {
    try {
      const cached = await query(`SELECT * FROM issue_ai_summaries WHERE issue_id = $1 LIMIT 1`, [id]);
      if (cached.rows.length > 0 && cached.rows[0].source_hash === sourceHash) {
        return { ...cached.rows[0], cache_hit: true, ai_label: 'AI-Generated Summary' };
      }
    } catch (e) {
      if (e?.code !== '42P01') throw e;
    }
  }

  const verifiedFacts = [];
  if (issue.verified_at) verifiedFacts.push(`Verified on ${new Date(issue.verified_at).toISOString()}`);
  if (issue.department_name) verifiedFacts.push(`Assigned to ${issue.department_name}`);
  if (evRes.rows.length > 0) verifiedFacts.push(`${evRes.rows.length} after-resolution evidence upload(s)`);
  if (inspRes.rows.some((r) => r.outcome === 'completed')) verifiedFacts.push('Field inspection completed by officer');

  const reportedDetails = [
    `Citizen reported (${issue.category_name}): ${issue.title}`,
    `Severity / Priority indicator: ${issue.severity_level || issue.priority_level || 'Medium'} (Priority ${issue.priority_score || 0})`,
  ];
  const previousActions = histRes.rows.slice(-6).map((h) => `${h.new_status}: ${h.remarks || 'Updated'}`);
  const unresolvedDetails = [];
  if (!['Resolved', 'Closed'].includes(issue.status)) {
    unresolvedDetails.push(`Current status remains ${issue.status}`);
  }
  if (!issue.department_id) unresolvedDetails.push('Pending municipal department assignment');
  if (!issue.image_path) unresolvedDetails.push('No citizen before-photo attached');

  let summaryText = `${issue.complaint_reference} (${issue.category_name}) at ${issue.locality || issue.address}: "${issue.title}". Currently ${issue.status}${issue.department_name ? ` under ${issue.department_name}` : ''}.`;
  let generatedByAi = false;
  let aiFallback = true;
  let summaryProvider = 'deterministic_sql_fallback';
  let summaryModel = null;

  if (env.isGeminiConfigured || env.isGroqConfigured) {
    const prompt = [
      'Generate a concise, factual administrative summary for a CivicFix complaint.',
      'Rules: NEVER invent details. Distinguish reported citizen claims from verified administrative/inspection facts.',
      JSON.stringify({
        reference: issue.complaint_reference,
        category: issue.category_name,
        status: issue.status,
        location: `${issue.address} (Locality: ${issue.locality || 'N/A'})`,
        citizen_title: issue.title,
        citizen_description: issue.description,
        reported_details: reportedDetails,
        verified_facts: verifiedFacts,
        previous_actions: previousActions,
        unresolved_details: unresolvedDetails,
      }),
      'Return ONLY valid JSON:',
      '{ "summary_text": string, "reported_problem": string, "unresolved_details": [string] }',
    ].join('\n');

    try {
      const res = await callAiStructuredJsonWithFallback({
        prompt,
        fetchImpl,
        timeoutMs: 20000,
        taskName: 'issue_summary',
      });
      const parsed = res.data;
      if (parsed?.summary_text) {
        summaryText = String(parsed.summary_text).trim().slice(0, 1500);
        generatedByAi = true;
        aiFallback = false;
        summaryProvider = res.provider_used;
        summaryModel = res.model_used;
      }
    } catch {
      // Fallback safely preserves deterministic SQL summary
    }
  }

  const resultObj = {
    issue_id: id,
    summary_text: summaryText,
    reported_problem: `${issue.title} — ${issue.description}`.slice(0, 600),
    location_summary: `${issue.address}${issue.locality ? ` (${issue.locality})` : ''}`,
    severity_indicators: [`Severity: ${issue.severity_level || 'Medium'}`, `Priority: ${issue.priority_level || 'Medium'} (${issue.priority_score || 0})`],
    previous_actions: previousActions,
    unresolved_details: unresolvedDetails,
    reported_vs_verified: { reported_details: reportedDetails, verified_facts: verifiedFacts },
    source_hash: sourceHash,
    generated_by_ai: generatedByAi,
    ai_unavailable_fallback: aiFallback,
    provider: summaryProvider,
    model_name: summaryModel,
    cache_hit: false,
    ai_label: generatedByAi ? `AI-Generated Summary (${summaryProvider})` : 'Structured Case Summary (AI Fallback)',
  };

  try {
    const saved = await query(
      `INSERT INTO issue_ai_summaries (
         issue_id, summary_text, reported_problem, location_summary, severity_indicators,
         previous_actions, unresolved_details, reported_vs_verified, source_hash,
         generated_by_ai, ai_unavailable_fallback, provider, model_name
       )
       VALUES ($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13)
       ON CONFLICT (issue_id) DO UPDATE SET
         summary_text = EXCLUDED.summary_text,
         reported_problem = EXCLUDED.reported_problem,
         location_summary = EXCLUDED.location_summary,
         severity_indicators = EXCLUDED.severity_indicators,
         previous_actions = EXCLUDED.previous_actions,
         unresolved_details = EXCLUDED.unresolved_details,
         reported_vs_verified = EXCLUDED.reported_vs_verified,
         source_hash = EXCLUDED.source_hash,
         generated_by_ai = EXCLUDED.generated_by_ai,
         ai_unavailable_fallback = EXCLUDED.ai_unavailable_fallback,
         provider = EXCLUDED.provider,
         model_name = EXCLUDED.model_name,
         updated_at = NOW()
       RETURNING *`,
      [
        id,
        resultObj.summary_text,
        resultObj.reported_problem,
        resultObj.location_summary,
        JSON.stringify(resultObj.severity_indicators),
        JSON.stringify(resultObj.previous_actions),
        JSON.stringify(resultObj.unresolved_details),
        JSON.stringify(resultObj.reported_vs_verified),
        sourceHash,
        generatedByAi,
        aiFallback,
        resultObj.provider,
        resultObj.model_name,
      ]
    );
    return { ...saved.rows[0], cache_hit: false, ai_label: resultObj.ai_label };
  } catch (err) {
    if (err?.code === '42P01') return resultObj;
    throw err;
  }
};

const generateDashboardInsights = async ({
  roleScope = 'super_admin',
  departmentId = null,
  locality = null,
  periodDays = 30,
  fetchImpl = fetch,
} = {}) => {
  const safeDays = Math.max(7, Math.min(365, Number(periodDays) || 30));
  const conds = [];
  const params = [safeDays];

  if (departmentId) {
    params.push(Number(departmentId));
    conds.push(`i.department_id = $${params.length}`);
  }
  if (locality) {
    params.push(`%${String(locality).trim()}%`);
    conds.push(`(i.locality ILIKE $${params.length} OR i.address ILIKE $${params.length})`);
  }
  const extraWhere = conds.length ? `AND ${conds.join(' AND ')}` : '';

  const [periodRes, prevPeriodRes, byCatRes, byDeptRes, byLocalityRes] = await Promise.all([
    query(
      `SELECT
         COUNT(*)::int AS total_in_period,
         COUNT(*) FILTER (WHERE i.status IN ('Resolved', 'Closed'))::int AS resolved_in_period,
         COUNT(*) FILTER (WHERE i.status = 'Escalated' OR i.sla_status = 'breached')::int AS overdue_or_escalated,
         ROUND(AVG(EXTRACT(EPOCH FROM (COALESCE(i.resolved_at, i.closed_at) - i.submitted_at)) / 3600.0)
           FILTER (WHERE i.resolved_at IS NOT NULL)::numeric, 1)::float AS avg_resolution_hours
       FROM issues i
       WHERE i.submitted_at >= NOW() - ($1::int * INTERVAL '1 day') ${extraWhere}`,
      params
    ),
    query(
      `SELECT
         COUNT(*)::int AS prev_total,
         COUNT(*) FILTER (WHERE i.status IN ('Resolved', 'Closed'))::int AS prev_resolved
       FROM issues i
       WHERE i.submitted_at >= NOW() - (($1::int * 2) * INTERVAL '1 day')
         AND i.submitted_at < NOW() - ($1::int * INTERVAL '1 day') ${extraWhere}`,
      params
    ),
    query(
      `SELECT c.category_name, COUNT(i.id)::int AS count,
              COUNT(i.id) FILTER (WHERE i.status IN ('Resolved', 'Closed'))::int AS resolved_count
       FROM issues i
       JOIN categories c ON c.id = i.category_id
       WHERE i.submitted_at >= NOW() - ($1::int * INTERVAL '1 day') ${extraWhere}
       GROUP BY c.category_name
       ORDER BY count DESC LIMIT 8`,
      params
    ),
    query(
      `SELECT d.name AS department_name, COUNT(i.id)::int AS total_count,
              COUNT(i.id) FILTER (WHERE i.status IN ('Resolved', 'Closed'))::int AS resolved_count,
              COUNT(i.id) FILTER (WHERE i.sla_status = 'breached' OR i.status = 'Escalated')::int AS attention_count
       FROM issues i
       JOIN departments d ON d.id = i.department_id
       WHERE i.submitted_at >= NOW() - ($1::int * INTERVAL '1 day') ${extraWhere}
       GROUP BY d.name
       ORDER BY total_count DESC LIMIT 10`,
      params
    ),
    query(
      `SELECT COALESCE(NULLIF(TRIM(i.locality), ''), 'Unspecified') AS locality, COUNT(*)::int AS count
       FROM issues i
       WHERE i.submitted_at >= NOW() - ($1::int * INTERVAL '1 day') ${extraWhere}
       GROUP BY 1
       ORDER BY count DESC LIMIT 6`,
      params
    ),
  ]);

  const cur = periodRes.rows[0] || { total_in_period: 0, resolved_in_period: 0, overdue_or_escalated: 0, avg_resolution_hours: null };
  const prev = prevPeriodRes.rows[0] || { prev_total: 0, prev_resolved: 0 };

  if (cur.total_in_period === 0 && prev.prev_total === 0) {
    return {
      sufficient_data: false,
      scope: roleScope,
      period_days: safeDays,
      observed_metrics: { current_period: cur, previous_period: prev, by_category: [], by_department: [], by_locality: [] },
      ai_recommendations: [],
      executive_narrative: 'Insufficient complaint records in the selected filter window to generate trend comparisons.',
      ai_used: false,
      label: 'Observed Database Metrics (Insufficient Data)',
    };
  }

  const deltaTotal = cur.total_in_period - prev.prev_total;
  const resolutionRate = cur.total_in_period > 0 ? Number(((cur.resolved_in_period / cur.total_in_period) * 100).toFixed(1)) : 0;

  const observedMetrics = {
    current_period: { ...cur, resolution_rate_percent: resolutionRate },
    previous_period: prev,
    volume_change_count: deltaTotal,
    by_category: byCatRes.rows,
    by_department: byDeptRes.rows,
    by_locality: byLocalityRes.rows,
  };

  let executiveNarrative = `Observed ${cur.total_in_period} complaints over the past ${safeDays} days (${resolutionRate}% resolved; ${cur.overdue_or_escalated} overdue or escalated). Change vs prior ${safeDays} days: ${deltaTotal >= 0 ? '+' : ''}${deltaTotal}.`;
  let recommendations = [];
  if (cur.overdue_or_escalated > 0) {
    recommendations.push(`Prioritize ${cur.overdue_or_escalated} overdue or escalated complaint(s) awaiting administrative follow-up.`);
  }
  if (byCatRes.rows[0]) {
    recommendations.push(`Top category "${byCatRes.rows[0].category_name}" accounts for ${byCatRes.rows[0].count} report(s).`);
  }
  let aiUsed = false;
  let aiProvider = null;

  if (env.isGeminiConfigured || env.isGroqConfigured) {
    const prompt = [
      'You are an analytical assistant summarizing real CivicFix municipal SQL metrics.',
      'STRICT RULES: Use ONLY the numbers provided below. Never invent percentages, categories, or metrics. Separate observed facts from recommended actions.',
      JSON.stringify({ period_days: safeDays, scope: roleScope, observed_metrics: observedMetrics }),
      'Return ONLY valid JSON: { "executive_narrative": string, "ai_recommendations": [string] }',
    ].join('\n');
    try {
      const res = await callAiStructuredJsonWithFallback({
        prompt,
        fetchImpl,
        timeoutMs: 20000,
        taskName: 'dashboard_insights',
      });
      const parsed = res.data;
      if (parsed?.executive_narrative) {
        executiveNarrative = String(parsed.executive_narrative).trim().slice(0, 1200);
        if (Array.isArray(parsed.ai_recommendations) && parsed.ai_recommendations.length > 0) {
          recommendations = parsed.ai_recommendations.map((x) => String(x)).slice(0, 6);
        }
        aiUsed = true;
        aiProvider = res.provider_used;
      }
    } catch {
      // Deterministic SQL explanation stays cleanly in place
    }
  }

  return {
    sufficient_data: true,
    scope: roleScope,
    period_days: safeDays,
    observed_metrics: observedMetrics,
    executive_narrative: executiveNarrative,
    ai_recommendations: recommendations,
    ai_used: aiUsed,
    provider: aiProvider,
    label: aiUsed ? `Observed Metrics + AI Recommendations (${aiProvider})` : 'Observed SQL Metrics (Deterministic Summary)',
  };
};

/**
 * Server-side non-civic & image-description consistency gate invoked inside POST /api/issues.
 * Never trusts client-supplied flags; evaluates the actual image on disk + submitted text via
 * Gemini primary / Groq fallback. Rejects confident NON_CIVIC photos with HTTP 422 even when a
 * user supplies a misleading civic description or bypasses /api/ai/analyze-image directly.
 */
const validateEvidenceForIssueSubmission = async ({
  uploadedFile = null,
  relativeImagePath = null,
  userId,
  title = '',
  description = '',
  selectedCategoryName = '',
  locality = null,
  existingAiRecord = null,
  fetchImpl = fetch,
  groqClient = null,
}) => {
  if (!uploadedFile?.path && !relativeImagePath) {
    return {
      checked: false,
      validation_status: 'NO_IMAGE',
      consistency_status: 'NOT_APPLICABLE',
      clarification_needed: false,
      is_civic_issue: true,
    };
  }

  let absPath = uploadedFile?.path || null;
  let mimeType = uploadedFile?.verifiedMime || uploadedFile?.mimetype || 'image/jpeg';
  if (!absPath && relativeImagePath) {
    const resolved = resolveSafeUploadPath(relativeImagePath, { mustExist: false });
    if (!resolved.exists) {
      return {
        checked: false,
        validation_status: 'NO_IMAGE',
        consistency_status: 'NOT_APPLICABLE',
        clarification_needed: false,
        is_civic_issue: true,
      };
    }
    absPath = resolved.resolvedPath;
    mimeType = resolved.contentType || mimeType;
  }

  const buf = await fsp.readFile(absPath);
  const sha256 = crypto.createHash('sha256').update(buf).digest('hex');

  // If the prior server AI record corresponds to the EXACT same uploaded image hash and already
  // confidently classified it NON_CIVIC, block submission immediately (anti-bypass guarantee).
  if (
    existingAiRecord &&
    existingAiRecord.status === 'completed' &&
    (existingAiRecord.image_sha256 === sha256 || existingAiRecord.image_path === relativeImagePath)
  ) {
    const summary = existingAiRecord.raw_validation_summary || {};
    const prevVal = String(
      existingAiRecord.validation_status || summary.validation_status || ''
    ).toUpperCase();
    const prevConf = Number(existingAiRecord.confidence_score || 0);
    if (
      prevVal === 'NON_CIVIC' ||
      (summary.is_civic_issue === false && prevConf >= env.aiConfidenceThreshold)
    ) {
      throw new AppError(NON_CIVIC_WARNING_MESSAGE, 422, 'NON_CIVIC_IMAGE_REJECTED', {
        validation_status: 'NON_CIVIC',
        explanation: existingAiRecord.explanation || NON_CIVIC_WARNING_MESSAGE,
        confidence_score: prevConf,
      });
    }
  }

  // Tiny raw stub buffers (< 500 bytes, used only as header placeholders in low-level upload tests)
  // cannot be vision-decoded meaningfully -> treat as UNCERTAIN without failing.
  if (buf.length < 500) {
    return {
      checked: false,
      validation_status: 'UNCERTAIN',
      consistency_status: 'UNCERTAIN',
      clarification_needed: true,
      is_civic_issue: true,
    };
  }

  if (!env.isGeminiConfigured && !env.isGroqConfigured && !groqClient) {
    return {
      checked: false,
      validation_status: 'UNCERTAIN',
      consistency_status: 'UNCERTAIN',
      clarification_needed: true,
      is_civic_issue: true,
    };
  }

  const prompt = [
    'You are the mandatory server-side CivicFix evidence gatekeeper.',
    'Analyze the uploaded photograph FIRST on its actual pixels, then evaluate consistency with the complaint metadata:',
    `Submitted Category: ${selectedCategoryName || 'Unspecified'}`,
    `Submitted Title: ${String(title || '').slice(0, 180)}`,
    `Submitted Description: ${String(description || '').slice(0, 400)}`,
    `Reported Locality: ${locality || 'Unspecified'}`,
    '',
    'CRITICAL ANTI-SPOOFING RULES:',
    '1. DO NOT allow a misleading civic title/description (e.g. writing "massive pothole on highway") to override what is actually in the photograph.',
    '2. Set validation_status="NON_CIVIC" and is_civic_issue=false if the photograph clearly shows personal, household, indoor, or unrelated subjects: a personal water bottle on a table, smartphone indoors, indoor chair/furniture, laptop/desk, food items indoors, indoor pets, random indoor bedroom/room, clean natural scenery/mountains with zero damage/litter, or clean selfies.',
    '3. Set validation_status="CIVIC" and is_civic_issue=true for ANY plausible municipal, civic, environmental, or public infrastructure issue — including plastic bottles dumped on a roadside, garbage beside a drain, broken public bench, cracked road, pothole, overflowing trash bin, broken lamp/sign, flooding, leak, or unusual/uncommon public damage.',
    '4. If the photo IS a real civic issue (is_civic_issue=true) even when submitted under the wrong category (e.g. a drainage photo under Streetlights), set validation_status="CIVIC" and consistency_status="MISMATCH" so Fraud Detection flags the mismatch without silently losing genuine civic evidence.',
    '5. If the image is ambiguous, blurry, dark, too small, or an abstract plain synthetic texture/color pattern, set validation_status="UNCERTAIN", is_civic_issue=true, clarification_needed=true.',
    'Return ONLY valid JSON:',
    '{',
    '  "is_civic_issue": boolean,',
    '  "validation_status": "CIVIC" | "NON_CIVIC" | "UNCERTAIN",',
    '  "consistency_status": "CONSISTENT" | "MISMATCH" | "UNCERTAIN",',
    '  "clarification_needed": boolean,',
    '  "confidence_score": number 0.0..1.0,',
    '  "detected_objects_and_conditions": [string],',
    '  "category_consistent": "yes" | "partial" | "no" | "unclear",',
    '  "description_consistent": "yes" | "partial" | "no" | "unclear",',
    '  "inconsistency_score": number 0..100,',
    '  "explanation": string,',
    '  "user_warning": string',
    '}',
  ].join('\n');

  let aiRes = null;
  try {
    aiRes = await callAiStructuredJsonWithFallback({
      taskName: 'submission_evidence_gate',
      prompt,
      parts: [{ inline_data: { mime_type: mimeType, data: buf.toString('base64') } }],
      maxOutputTokens: 400,
      groqClient,
      fetchImpl,
      bypassCooldown: false,
      timeoutMs: 35000,
    });
  } catch (err) {
    // Do not block submissions solely due to external AI outage; flag for manual review
    return {
      checked: false,
      validation_status: 'UNCERTAIN',
      consistency_status: 'UNCERTAIN',
      clarification_needed: true,
      is_civic_issue: true,
      error_code: err?.code || 'AI_UNAVAILABLE',
    };
  }

  const parsed = aiRes?.data || {};
  const conf = Number.isFinite(Number(parsed.confidence_score))
    ? Math.min(1, Math.max(0, Number(parsed.confidence_score)))
    : 0.7;
  const valStatus = normalizeValidationStatus({
    rawStatus: parsed.validation_status,
    isCivicIssue: parsed.is_civic_issue !== false,
    confidenceScore: conf,
    lowConfidence: conf < env.aiConfidenceThreshold,
  });
  const conStatus = ['CONSISTENT', 'MISMATCH', 'UNCERTAIN'].includes(
    String(parsed.consistency_status || '').toUpperCase()
  )
    ? String(parsed.consistency_status).toUpperCase()
    : 'UNCERTAIN';

  const explanation = String(parsed.explanation || '').trim().slice(0, 600);

  if (valStatus === 'NON_CIVIC') {
    throw new AppError(NON_CIVIC_WARNING_MESSAGE, 422, 'NON_CIVIC_IMAGE_REJECTED', {
      validation_status: 'NON_CIVIC',
      consistency_status: conStatus,
      confidence_score: conf,
      explanation: explanation || NON_CIVIC_WARNING_MESSAGE,
      provider_used: aiRes.provider_used,
      fallback_used: aiRes.fallback_used,
    });
  }

  if (existingAiRecord?.id) {
    await query(
      `UPDATE issue_ai_analysis
       SET validation_status = $1,
           consistency_status = $2,
           image_sha256 = COALESCE(image_sha256, $3),
           updated_at = NOW()
       WHERE id = $4`,
      [valStatus, conStatus, sha256, existingAiRecord.id]
    ).catch(() => {});
  }

  const precomputedFraudData = {
    detected_objects_and_conditions: Array.isArray(parsed.detected_objects_and_conditions)
      ? parsed.detected_objects_and_conditions
      : [],
    category_consistent:
      parsed.category_consistent ||
      (conStatus === 'MISMATCH' ? 'no' : conStatus === 'CONSISTENT' ? 'yes' : 'unclear'),
    description_consistent:
      parsed.description_consistent ||
      (conStatus === 'MISMATCH' ? 'no' : conStatus === 'CONSISTENT' ? 'yes' : 'unclear'),
    inconsistency_score: Number.isFinite(Number(parsed.inconsistency_score))
      ? Math.max(0, Math.min(100, Math.round(Number(parsed.inconsistency_score))))
      : conStatus === 'MISMATCH'
      ? 85
      : conStatus === 'CONSISTENT'
      ? 8
      : 40,
    confidence: conf,
    explanation: explanation || 'AI vision verification completed.',
  };

  return {
    checked: true,
    validation_status: valStatus,
    consistency_status: conStatus,
    clarification_needed: Boolean(parsed.clarification_needed || valStatus === 'UNCERTAIN'),
    is_civic_issue: valStatus !== 'NON_CIVIC',
    confidence_score: conf,
    explanation,
    provider_used: aiRes.provider_used,
    fallback_used: aiRes.fallback_used,
    precomputed_fraud_ai: {
      provider_used: aiRes.provider_used || 'gemini',
      fallback_used: Boolean(aiRes.fallback_used),
      data: precomputedFraudData,
    },
  };
};

module.exports = {
  ALLOWED_DETECTED_TYPES,
  NON_CIVIC_WARNING_MESSAGE,
  classifyGeminiHttpError,
  classifyGroqError,
  shouldTriggerGroqFallback,
  getGeminiQuotaState,
  markGeminiQuotaExhausted,
  resetGeminiQuotaState,
  parseGeminiGenerateContentBody,
  callGeminiVisionApi,
  callGeminiStructuredJson,
  callGroqStructuredJson,
  callAiStructuredJsonWithFallback,
  validateGeminiPayload,
  getAiStatus,
  analyzeIssueImage,
  confirmAiAnalysis,
  getUserAiAnalyses,
  improveComplaintDescription,
  recordDescriptionImprovementAction,
  getOrGenerateIssueSummary,
  generateDashboardInsights,
  validateEvidenceForIssueSubmission,
};
