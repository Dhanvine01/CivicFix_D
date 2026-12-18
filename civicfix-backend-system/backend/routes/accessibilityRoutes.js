const express = require('express');
const router = express.Router();
const { sendSuccess, sendCreated } = require('../utils/response');
const { authenticate, optionalAuthenticate } = require('../middleware/authMiddleware');
const { uploadSingleImage, validateUploadedImage } = require('../middleware/uploadMiddleware');
const { toRelativeImagePath } = require('../services/fileService');
const {
  SUPPORTED_LANGUAGES,
  translateTextWithGeminiOrLexicon,
  createVoiceComplaintDraft,
  updateVoiceComplaintDraft,
  getVoiceComplaintDraftById,
  listVoiceComplaintDrafts,
} = require('../services/multilingualService');
const {
  saveOfflineIssueDraft,
  listOfflineIssueDrafts,
  deleteOfflineIssueDraft,
} = require('../services/offlineSyncService');
const { createIssue } = require('../services/issueService');

/* ============================================================================
 * FEATURE 11 & 12: MULTILINGUAL & VOICE-BASED COMPLAINTS
 * ============================================================================ */

// GET /api/languages - List supported languages (en, kn) and speech capabilities
router.get('/languages', optionalAuthenticate, (_req, res) => {
  return sendSuccess(
    res,
    {
      default_language: 'en',
      languages: SUPPORTED_LANGUAGES,
      supported_languages: SUPPORTED_LANGUAGES,
      speech_to_text_requirements: {
        supported_locales: ['en-IN', 'kn-IN'],
        client_engine: 'Android SpeechRecognizer / Google Speech Services',
        requires_citizen_review_before_submit: true,
      },
    },
    'Supported languages retrieved successfully.'
  );
});

// POST /api/languages/translate & POST /api/translate/preview - Non-destructive civic text translation helper
const translateTextHandler = async (req, res, next) => {
  try {
    const { title, description, source_language, target_language } = req.body;
    const result = await translateTextWithGeminiOrLexicon({
      title: title || '',
      description: description || '',
      sourceLanguage: source_language,
      targetLanguage: target_language || 'en',
    });
    return sendSuccess(res, result, 'Civic text translation processed (original preserved).');
  } catch (err) {
    return next(err);
  }
};
router.post('/languages/translate', authenticate, translateTextHandler);
router.post('/translate/preview', authenticate, translateTextHandler);

// POST /api/voice/drafts - Create a voice complaint draft from speech-to-text transcript
router.post('/voice/drafts', authenticate, async (req, res, next) => {
  try {
    const result = await createVoiceComplaintDraft(req.user.id, req.body);
    const rawDraft = result.draft || result;
    const draft = {
      ...rawDraft,
      requires_user_confirmation: true,
    };
    return sendCreated(
      res,
      { ...result, draft, requires_user_confirmation: true },
      'Voice complaint draft created for citizen review.'
    );
  } catch (err) {
    return next(err);
  }
});

// GET /api/voice/drafts - List authenticated user's voice complaint drafts
router.get('/voice/drafts', authenticate, async (req, res, next) => {
  try {
    const drafts = await listVoiceComplaintDrafts(req.user.id);
    return sendSuccess(res, { drafts }, 'Voice complaint drafts retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

// GET /api/voice/drafts/:id
router.get('/voice/drafts/:id', authenticate, async (req, res, next) => {
  try {
    const draft = await getVoiceComplaintDraftById(req.user.id, Number(req.params.id));
    return sendSuccess(res, { draft }, 'Voice complaint draft retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

// PATCH /api/voice/drafts/:id - Citizen reviews/edits voice draft before submitting complaint
router.patch('/voice/drafts/:id', authenticate, async (req, res, next) => {
  try {
    const draft = await updateVoiceComplaintDraft(
      req.user.id,
      Number(req.params.id),
      req.body
    );
    return sendSuccess(res, { draft }, 'Voice complaint draft updated and marked reviewed.');
  } catch (err) {
    return next(err);
  }
});

/* ============================================================================
 * FEATURE 13: OFFLINE REPORTING & IDEMPOTENT SYNC
 * ============================================================================ */

// POST /api/offline/drafts - Save an unsynced draft on the server (explicitly labeled is_submitted: false)
router.post(
  '/offline/drafts',
  authenticate,
  uploadSingleImage,
  validateUploadedImage,
  async (req, res, next) => {
    try {
      const imagePath = req.file ? toRelativeImagePath(req.file.filename) : req.body.image_path;
      const result = await saveOfflineIssueDraft(req.user.id, {
        ...req.body,
        image_path: imagePath,
      });

      const rawDraft = result.draft || result;
      const draft = {
        ...rawDraft,
        is_submitted: Boolean(result.is_submitted),
      };
      return sendCreated(
        res,
        { ...result, draft },
        result.already_synced
          ? 'This client_sync_id was already submitted as an official complaint.'
          : 'Offline draft saved (not yet submitted as a complaint).'
      );
    } catch (err) {
      return next(err);
    }
  }
);

// GET /api/offline/drafts - List authenticated user's offline drafts
router.get('/offline/drafts', authenticate, async (req, res, next) => {
  try {
    const drafts = await listOfflineIssueDrafts(req.user.id, {
      includeSynced: String(req.query.include_synced).toLowerCase() === 'true',
    });
    return sendSuccess(res, { drafts }, 'Offline drafts retrieved successfully.');
  } catch (err) {
    return next(err);
  }
});

// DELETE /api/offline/drafts/:clientSyncId - Delete an authenticated user's offline draft
router.delete('/offline/drafts/:clientSyncId', authenticate, async (req, res, next) => {
  try {
    const deleted = await deleteOfflineIssueDraft(req.user.id, req.params.clientSyncId);
    return sendSuccess(res, { deleted, client_sync_id: deleted.client_sync_id }, 'Offline draft deleted.');
  } catch (err) {
    return next(err);
  }
});

// POST /api/offline/sync - Idempotent sync of single or batch offline complaints via client_sync_id
router.post(
  '/offline/sync',
  authenticate,
  uploadSingleImage,
  validateUploadedImage,
  async (req, res, next) => {
    try {
      let items = [];
      if (Array.isArray(req.body.items)) {
        items = req.body.items;
      } else if (typeof req.body.items === 'string') {
        items = JSON.parse(req.body.items);
      } else if (req.body.client_sync_id) {
        items = [req.body];
      }

      const results = [];
      for (let i = 0; i < items.length; i += 1) {
        const itemPayload = items[i];
        const issue = await createIssue({
          user: req.user,
          payload: {
            ...itemPayload,
            input_mode: itemPayload.input_mode || 'offline_sync',
          },
          uploadedFile: i === 0 ? req.file || null : null,
        });
        results.push({
          client_sync_id: itemPayload.client_sync_id || null,
          already_synced: Boolean(issue.already_synced),
          idempotent_replay: Boolean(issue.already_synced),
          is_submitted: true,
          issue,
        });
      }

      const first = results[0] || null;
      const allReplays = results.length > 0 && results.every((r) => r.already_synced);
      const statusCode = allReplays ? 200 : 201;

      return sendSuccess(
        res,
        {
          synced_count: results.length,
          idempotent_replay: Boolean(first && first.already_synced),
          already_synced: Boolean(first && first.already_synced),
          issue: first ? first.issue : null,
          results,
        },
        allReplays
          ? 'Idempotent replay: offline complaint was already synchronized.'
          : 'Offline complaint synchronization completed.',
        statusCode
      );
    } catch (err) {
      return next(err);
    }
  }
);

module.exports = router;
