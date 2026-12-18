const db = require('../config/db');
const env = require('../config/env');
const { AppError } = require('../utils/response');

const SUPPORTED_LANGUAGES = [
  {
    code: 'en',
    name: 'English',
    native_name: 'English',
    speech_locale: 'en-IN',
    is_default: true,
    direction: 'ltr',
  },
  {
    code: 'kn',
    name: 'Kannada',
    native_name: 'ಕನ್ನಡ',
    speech_locale: 'kn-IN',
    is_default: false,
    direction: 'ltr',
  },
];

const KANNADA_UNICODE_REGEX = /[\u0C80-\u0CFF]/;

const detectLanguageCode = (text, explicitLanguageCode = null) => {
  if (explicitLanguageCode && ['en', 'kn'].includes(String(explicitLanguageCode).toLowerCase())) {
    return String(explicitLanguageCode).toLowerCase();
  }
  if (typeof text === 'string' && KANNADA_UNICODE_REGEX.test(text)) {
    return 'kn';
  }
  return 'en';
};

const KANNADA_CIVIC_LEXICON = [
  { kn: 'ರಸ್ತೆ ಗುಂಡಿ', en: 'road pothole' },
  { kn: 'ಗುಂಡಿ', en: 'pothole' },
  { kn: 'ರಸ್ತೆ ಹಾನಿ', en: 'road damage' },
  { kn: 'ರಸ್ತೆ', en: 'road' },
  { kn: 'ಕಸ', en: 'garbage' },
  { kn: 'ತ್ಯಾಜ್ಯ', en: 'waste' },
  { kn: 'ನೀರು ಸೋರಿಕೆ', en: 'water leakage' },
  { kn: 'ಕುಡಿಯುವ ನೀರು', en: 'drinking water' },
  { kn: 'ನೀರು', en: 'water' },
  { kn: 'ಬೀದಿ ದೀಪ', en: 'streetlight' },
  { kn: 'ದೀಪ', en: 'light' },
  { kn: 'ಚರಂಡಿ', en: 'drainage' },
  { kn: 'ಒಳಚರಂಡಿ', en: 'sewage drainage' },
  { kn: 'ಸಂಚಾರ ಸಂಕೇತ', en: 'traffic signal' },
  { kn: 'ಸಂಚಾರ', en: 'traffic' },
  { kn: 'ಅಪಾಯ', en: 'public safety hazard' },
  { kn: 'ಮರ ಬಿದ್ದಿದೆ', en: 'fallen tree' },
  { kn: 'ವಿದ್ಯುತ್ ತಂತಿ', en: 'electric wire' },
  { kn: 'ಸಮಸ್ಯೆ', en: 'issue' },
  { kn: 'ದೂರು', en: 'complaint' },
  { kn: 'ತುರ್ತು', en: 'urgent' },
  { kn: 'ದಯವಿಟ್ಟು ಸರಿಪಡಿಸಿ', en: 'please repair' },
  { kn: 'ಇಂದಿರಾನಗರ', en: 'indiranagar' },
  { kn: 'ಕೋರಮಂಗಲ', en: 'koramangala' },
  { kn: 'ಜಯನಗರ', en: 'jayanagar' },
  { kn: 'ಮಲ್ಲೇಶ್ವರಂ', en: 'malleshwaram' },
  { kn: 'ವೈಟ್‌ಫೀಲ್ಡ್', en: 'whitefield' },
  { kn: 'ಬೆಂಗಳೂರು', en: 'bengaluru' },
  { kn: 'ಮೈಸೂರು', en: 'mysuru' },
  { kn: 'ಶಿವಾಜಿನಗರ', en: 'shivajinagar' },
  { kn: 'ಮೇಜಿಸ್ಟಿಕ್', en: 'majestic' },
  { kn: 'ರಾಜಾಜಿನಗರ', en: 'rajajinagar' },
  { kn: 'ಯಶವಂತಪುರ', en: 'yeshwanthpur' },
  { kn: 'ಬನಶಂಕರಿ', en: 'banashankari' },
  { kn: 'ಹೆಬ್ಬಾಳ', en: 'hebbal' },
  { kn: 'ಮಾರತ್ತಹಳ್ಳಿ', en: 'marathahalli' },
  { kn: 'ಮಂಗಳೂರು', en: 'mangalore' },
  { kn: 'ವಾಮಂಜೂರು', en: 'vamanjoor' },
  { kn: 'ಶೇಣಿ', en: 'sheni' },
  { kn: 'ಪೆರ್ಲ', en: 'perla' },
  { kn: 'ಬೋಂಡಂತಿಲ', en: 'bondanthila' },
  { kn: 'ಶೌಚಾಲಯ', en: 'toilet' },
  { kn: 'ಜಲಾವೃತ', en: 'waterlogging' },
  { kn: 'ವಾರ್ಡ್', en: 'ward' },
];

const LOCALITY_PHONETIC_ALIASES = Object.freeze({
  bengaluru: ['bangalore', 'ಬೆಂಗಳೂರು'],
  bangalore: ['bengaluru', 'ಬೆಂಗಳೂರು'],
  mysuru: ['mysore', 'ಮೈಸೂರು'],
  mysore: ['mysuru', 'ಮೈಸೂರು'],
  shivajinagar: ['shivaji nagar', 'ಶಿವಾಜಿನಗರ'],
  indiranagar: ['indira nagar', 'ಇಂದಿರಾನಗರ'],
  koramangala: ['ಕೋರಮಂಗಲ'],
  jayanagar: ['jaya nagar', 'ಜಯನಗರ'],
  malleshwaram: ['malleswaram', 'ಮಲ್ಲೇಶ್ವರಂ'],
  whitefield: ['ವೈಟ್‌ಫೀಲ್ಡ್'],
  pothole: ['potholes', 'gundi', 'ಗುಂಡಿ', 'ರಸ್ತೆ ಗುಂಡಿ'],
  road: ['roads', 'rasthe', 'ರಸ್ತೆ'],
  garbage: ['waste', 'trash', 'kasa', 'ಕಸ', 'ತ್ಯಾಜ್ಯ'],
  water: ['neeru', 'leakage', 'ನೀರು', 'ನೀರು ಸೋರಿಕೆ'],
  streetlight: ['street light', 'lamp', 'ದೀಪ', 'ಬೀದಿ ದೀಪ'],
  drainage: ['drain', 'sewage', 'charandi', 'ಚರಂಡಿ', 'ಒಳಚರಂಡಿ'],
});

/**
 * Expands a citizen search query into cross-script equivalents (Kannada <-> English)
 * and common municipal locality aliases so bilingual search works seamlessly.
 */
const expandMultilingualSearchTerms = (rawQuery = '') => {
  const clean = String(rawQuery || '').trim();
  if (!clean) return [];

  const lower = clean.toLowerCase();
  const terms = new Set([clean]);

  // Direct lexicon matches (Kannada <-> English)
  for (const entry of KANNADA_CIVIC_LEXICON) {
    if (clean.includes(entry.kn)) {
      terms.add(entry.en);
      terms.add(clean.split(entry.kn).join(entry.en).trim());
    }
    const enTokens = entry.en.toLowerCase().split(/\s+/);
    if (enTokens.some((tok) => tok.length >= 3 && lower.includes(tok))) {
      terms.add(entry.kn);
    }
  }

  // Phonetic / civic synonyms
  for (const [key, aliases] of Object.entries(LOCALITY_PHONETIC_ALIASES)) {
    if (lower.includes(key) || aliases.some((a) => clean.includes(a) || lower.includes(a.toLowerCase()))) {
      terms.add(key);
      for (const alias of aliases) {
        terms.add(alias);
      }
    }
  }

  return Array.from(terms).filter((t) => t.length >= 2).slice(0, 8);
};

const KANGLISH_CIVIC_REPLACEMENTS = [
  [/\brasthe\s+gundi\b|\braste\s+gundi\b/gi, 'road pothole'],
  [/\bgundi\b/gi, 'pothole'],
  [/\brasthe\b|\braste\b/gi, 'road'],
  [/\bbeedhi\s*deepa\b|\bbidhi\s*dipa\b|\bdeepa\b/gi, 'streetlight'],
  [/\bkasa\b|\btyajya\b|\bthajya\b/gi, 'garbage'],
  [/\bcharandi\b|\bolacharandi\b|\bchaurandi\b/gi, 'drainage'],
  [/\bneeru\s+sorike\b|\bniru\s+sorike\b/gi, 'water leakage'],
  [/\bkudiyuva\s+neeru\b/gi, 'drinking water'],
  [/\bneeru\b|\bniru\b/gi, 'water'],
  [/\btumba\b|\bthumba\b/gi, 'very'],
  [/\bhattira\b|\bhatira\b|\bhathira\b/gi, 'near'],
  [/\bmundhe\b|\bmunde\b/gi, 'in front of'],
  [/\bsaripadisi\b|\bsari\s+madisi\b/gi, 'please repair'],
  [/\bthondare\b|\btondare\b/gi, 'problem'],
  [/\bsamasye\b/gi, 'issue'],
  [/\bide\b|\bidhe\b/gi, 'exists'],
  [/\billa\b/gi, 'not working'],
  [/\bhange\b|\bhage\b/gi, 'like this'],
  [/\bmatte\b/gi, 'and'],
  [/\bavashyaka\b|\bthurthu\b|\bturthu\b/gi, 'urgent'],
];

const hasKanglishCivicTokens = (text = '') =>
  KANGLISH_CIVIC_REPLACEMENTS.some(([rx]) => rx.test(text));

const normalizeKanglishToCivicEnglish = (text = '') => {
  let working = String(text || '').trim();
  if (!working) return '';
  for (const [rx, replacement] of KANGLISH_CIVIC_REPLACEMENTS) {
    working = working.replace(rx, replacement);
  }
  return working.replace(/\s+/g, ' ').trim();
};

const inferCategoryHintFromText = (text = '') => {
  const lower = `${String(text || '').toLowerCase()} ${normalizeKanglishToCivicEnglish(text).toLowerCase()} ${dictionaryFallbackTranslateToEnglish(text).toLowerCase()}`;
  if (/(pothole|crater|ಗುಂಡಿ)/i.test(lower)) return 'Roads and Potholes';
  if (/(garbage|waste|trash|bin|dump|ಕಸ|ತ್ಯಾಜ್ಯ|kasa)/i.test(lower)) return 'Waste Management';
  if (/(waterlog|flood|stagnant rainwater|ಜಲಾವೃತ)/i.test(lower)) return 'Waterlogging';
  if (/(drain|sewage|gutter|culvert|manhole|ಚರಂಡಿ)/i.test(lower)) return 'Drainage Problems';
  if (/(water|pipe|leak|drinking water|tap|ನೀರು)/i.test(lower)) return 'Water Supply';
  if (/(streetlight|street light|lamp|bulb|pole|ದೀಪ)/i.test(lower)) return 'Streetlights';
  if (/(toilet|sanitation|hygiene|washroom|ಶೌಚಾಲಯ)/i.test(lower)) return 'Public Sanitation';
  if (/(asphalt|road|pavement|ರಸ್ತೆ)/i.test(lower)) return 'Roads and Potholes';
  return 'Other';
};

const dictionaryFallbackTranslateToEnglish = (text = '') => {
  if (!text || typeof text !== 'string') return '';
  let working = text.trim();
  const matchedTerms = [];
  for (const entry of KANNADA_CIVIC_LEXICON) {
    if (working.includes(entry.kn)) {
      matchedTerms.push(entry.en);
      working = working.split(entry.kn).join(entry.en);
    }
  }
  const kanglishNormalized = normalizeKanglishToCivicEnglish(working);
  if (kanglishNormalized !== working) {
    matchedTerms.push('kanglish_civic');
    working = kanglishNormalized;
  }
  if (matchedTerms.length === 0 && KANNADA_UNICODE_REGEX.test(text)) {
    return `[Kannada submission preserved; manual/AI translation pending] ${text.trim()}`;
  }
  return working.replace(/\s+/g, ' ').trim();
};

const translateTextWithGeminiOrLexicon = async ({
  title,
  description,
  sourceLanguage,
  targetLanguage = 'en',
}) => {
  const combinedRaw = `${title || ''} ${description || ''}`.trim();
  const containsKannadaScript = KANNADA_UNICODE_REGEX.test(combinedRaw);
  const containsKanglish = !containsKannadaScript && hasKanglishCivicTokens(combinedRaw);
  const srcLang = detectLanguageCode(combinedRaw, sourceLanguage);
  const tgtLang = (targetLanguage || 'en').toLowerCase();

  if (srcLang === tgtLang && !containsKanglish) {
    return {
      original_language: srcLang,
      original_title: title,
      original_description: description,
      translated_language: tgtLang,
      translated_title: title,
      translated_description: description,
      translation_provider: 'identity',
    };
  }

  if (env.isGeminiConfigured || env.isGroqConfigured) {
    const { callAiStructuredJsonWithFallback } = require('./aiService');
    const prompt = [
      'You are a civic complaint normalizer and translator for CivicFix (supporting Kannada, Kanglish code-mixed Kannada-English speech, and English).',
      `Translate and normalize the following complaint to clean ${tgtLang === 'en' ? 'English' : 'Kannada'}.`,
      'Preserve exact location names (like Mangalore, Vamanjoor, SJEC, Sheni, Perla), ward numbers, landmarks, and factual meaning. Never invent facts.',
      'Return strict JSON with keys "translated_title" and "translated_description".',
      `Title: ${title || ''}`,
      `Description: ${description || ''}`,
    ].join('\n');

    try {
      const res = await callAiStructuredJsonWithFallback({
        taskName: 'multilingual_translate',
        prompt,
        temperature: 0.1,
        timeoutMs: 12000,
      });
      const parsed = res.data;
      if (parsed && parsed.translated_title && parsed.translated_description) {
        return {
          original_language: containsKanglish && !containsKannadaScript ? 'kn' : srcLang,
          original_title: title,
          original_description: description,
          translated_language: tgtLang,
          translated_title: String(parsed.translated_title).trim(),
          translated_description: String(parsed.translated_description).trim(),
          translation_provider: `${res.provider_used}:${res.model_used}`,
        };
      }
    } catch (_err) {
      // Fall back to deterministic lexicon preserving original text untouched
    }
  }

  if (tgtLang === 'en' && (srcLang === 'kn' || containsKanglish)) {
    return {
      original_language: 'kn',
      original_title: title,
      original_description: description,
      translated_language: 'en',
      translated_title: dictionaryFallbackTranslateToEnglish(title),
      translated_description: dictionaryFallbackTranslateToEnglish(description),
      translation_provider: containsKanglish ? 'kanglish_civic_lexicon_fallback' : 'civic_lexicon_fallback',
    };
  }

  return {
    original_language: srcLang,
    original_title: title,
    original_description: description,
    translated_language: tgtLang,
    translated_title: title,
    translated_description: description,
    translation_provider: 'preserved_original',
  };
};

const getCategoriesWithTranslations = async (languageCode = 'en', executor = db) => {
  const lang = ['en', 'kn'].includes(String(languageCode).toLowerCase())
    ? String(languageCode).toLowerCase()
    : 'en';

  const result = await executor.query(
    `SELECT
       c.id,
       c.category_name,
       c.category_name AS name,
       c.description,
       c.is_active,
       c.created_at,
       COALESCE(ct.translated_name, c.category_name) AS localized_name,
       COALESCE(ct.translated_description, c.description) AS localized_description,
       $1::text AS language_code,
       COALESCE(
         (
           SELECT jsonb_object_agg(
             ct_all.language_code,
             jsonb_build_object(
               'name', ct_all.translated_name,
               'description', ct_all.translated_description
             )
           )
           FROM category_translations ct_all
           WHERE ct_all.category_id = c.id
         ),
         '{}'::jsonb
       ) AS translations
     FROM categories c
     LEFT JOIN category_translations ct
       ON ct.category_id = c.id AND ct.language_code = $1
     WHERE c.is_active = TRUE
     ORDER BY c.id ASC`,
    [lang]
  );

  return result.rows;
};

const sanitizeVoiceTranscript = (rawTranscript = '') => {
  if (typeof rawTranscript !== 'string') return '';
  return rawTranscript
    .replace(/[\u0000-\u001F\u007F]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
};

const deriveSuggestedTitleFromTranscript = (sanitizedTranscript, languageCode = 'en') => {
  if (!sanitizedTranscript) return '';
  const firstClause = sanitizedTranscript.split(/[.!?।\n]/)[0].trim();
  if (firstClause.length >= 5 && firstClause.length <= 120) {
    return firstClause;
  }
  const words = sanitizedTranscript.split(' ').slice(0, 10).join(' ');
  if (words.length >= 5) {
    return words.slice(0, 120);
  }
  return languageCode === 'kn'
    ? `ಧ್ವನಿ ದೂರು: ${sanitizedTranscript}`.slice(0, 120)
    : `Voice Complaint: ${sanitizedTranscript}`.slice(0, 120);
};

const createVoiceComplaintDraft = async (
  userId,
  payload = {},
  executor = db
) => {
  const rawTranscript = typeof payload.raw_transcript === 'string'
    ? payload.raw_transcript
    : payload.transcript;
  const sanitized = sanitizeVoiceTranscript(rawTranscript);

  if (!sanitized || sanitized.length < 5) {
    throw new AppError(
      'Voice transcript must contain at least 5 characters of valid text.',
      400,
      'INVALID_VOICE_TRANSCRIPT'
    );
  }

  const languageCode = detectLanguageCode(sanitized, payload.language_code);
  const suggestedTitle =
    payload.reviewed_title && String(payload.reviewed_title).trim().length >= 5
      ? String(payload.reviewed_title).trim()
      : deriveSuggestedTitleFromTranscript(sanitized, languageCode);
  const suggestedDescription =
    payload.reviewed_description && String(payload.reviewed_description).trim().length >= 10
      ? String(payload.reviewed_description).trim()
      : sanitized.length >= 10
      ? sanitized
      : `${sanitized} (${languageCode === 'kn' ? 'ಧ್ವನಿ ದೂರು' : 'Voice report'})`;

  const translation = await translateTextWithGeminiOrLexicon({
    title: suggestedTitle,
    description: suggestedDescription,
    sourceLanguage: languageCode,
    targetLanguage: 'en',
  });

  const confidenceScore =
    payload.confidence_score !== undefined && payload.confidence_score !== null
      ? Math.max(0, Math.min(1, Number(payload.confidence_score)))
      : null;

  const insertResult = await executor.query(
    `INSERT INTO voice_complaint_drafts (
       user_id,
       language_code,
       raw_transcript,
       sanitized_transcript,
       reviewed_title,
       reviewed_description,
       translated_title,
       translated_description,
       translated_language,
       confidence_score,
       transcription_source,
       status
     )
     VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, 'pending_review')
     RETURNING *`,
    [
      userId,
      languageCode,
      rawTranscript.trim(),
      sanitized,
      suggestedTitle,
      suggestedDescription,
      translation.translated_title,
      translation.translated_description,
      translation.translated_language,
      confidenceScore,
      payload.transcription_source || payload.speech_engine || 'android_speech_recognizer',
    ]
  );

  return {
    draft: insertResult.rows[0],
    requires_citizen_review: true,
    suggested_category_hint: inferCategoryHintFromText(`${sanitized} ${translation.translated_description || ''}`),
    normalized_english_preview: translation.translated_description || suggestedDescription,
    speech_requirements: {
      supported_locales: ['en-IN', 'kn-IN'],
      recommended_android_provider: 'android.speech.SpeechRecognizer',
    },
  };
};

const updateVoiceComplaintDraft = async (
  userId,
  draftId,
  payload = {},
  executor = db
) => {
  const existing = await executor.query(
    `SELECT * FROM voice_complaint_drafts WHERE id = $1 AND user_id = $2`,
    [draftId, userId]
  );
  if (existing.rows.length === 0) {
    throw new AppError('Voice complaint draft not found.', 404, 'VOICE_DRAFT_NOT_FOUND');
  }
  const draft = existing.rows[0];
  if (draft.status === 'submitted') {
    throw new AppError(
      'This voice complaint draft has already been submitted as an issue.',
      409,
      'VOICE_DRAFT_ALREADY_SUBMITTED'
    );
  }

  const reviewedTitle = payload.reviewed_title
    ? String(payload.reviewed_title).trim()
    : draft.reviewed_title;
  const reviewedDescription = payload.reviewed_description
    ? String(payload.reviewed_description).trim()
    : draft.reviewed_description;
  const languageCode = detectLanguageCode(
    `${reviewedTitle} ${reviewedDescription}`,
    payload.language_code || draft.language_code
  );

  if (!reviewedTitle || reviewedTitle.length < 5) {
    throw new AppError('Reviewed title must be at least 5 characters.', 400, 'VALIDATION_ERROR');
  }
  if (!reviewedDescription || reviewedDescription.length < 10) {
    throw new AppError(
      'Reviewed description must be at least 10 characters.',
      400,
      'VALIDATION_ERROR'
    );
  }

  const translation = await translateTextWithGeminiOrLexicon({
    title: reviewedTitle,
    description: reviewedDescription,
    sourceLanguage: languageCode,
    targetLanguage: 'en',
  });

  const nextStatus = payload.status === 'discarded' ? 'discarded' : 'reviewed';

  const updated = await executor.query(
    `UPDATE voice_complaint_drafts
     SET language_code = $1,
         reviewed_title = $2,
         reviewed_description = $3,
         translated_title = $4,
         translated_description = $5,
         translated_language = $6,
         status = $7,
         updated_at = CURRENT_TIMESTAMP
     WHERE id = $8 AND user_id = $9
     RETURNING *`,
    [
      languageCode,
      reviewedTitle,
      reviewedDescription,
      translation.translated_title,
      translation.translated_description,
      translation.translated_language,
      nextStatus,
      draftId,
      userId,
    ]
  );

  return updated.rows[0];
};

const getVoiceComplaintDraftById = async (userId, draftId, executor = db) => {
  const result = await executor.query(
    `SELECT * FROM voice_complaint_drafts WHERE id = $1 AND user_id = $2`,
    [draftId, userId]
  );
  if (result.rows.length === 0) {
    throw new AppError('Voice complaint draft not found.', 404, 'VOICE_DRAFT_NOT_FOUND');
  }
  return result.rows[0];
};

const listVoiceComplaintDrafts = async (userId, executor = db) => {
  const result = await executor.query(
    `SELECT *
     FROM voice_complaint_drafts
     WHERE user_id = $1
     ORDER BY updated_at DESC`,
    [userId]
  );
  return result.rows;
};

module.exports = {
  SUPPORTED_LANGUAGES,
  detectLanguageCode,
  hasKanglishCivicTokens,
  normalizeKanglishToCivicEnglish,
  inferCategoryHintFromText,
  dictionaryFallbackTranslateToEnglish,
  translateTextWithGeminiOrLexicon,
  expandMultilingualSearchTerms,
  getCategoriesWithTranslations,
  sanitizeVoiceTranscript,
  deriveSuggestedTitleFromTranscript,
  createVoiceComplaintDraft,
  updateVoiceComplaintDraft,
  getVoiceComplaintDraftById,
  listVoiceComplaintDrafts,
};
