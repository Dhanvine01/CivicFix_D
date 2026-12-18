const db = require('../config/db');
const { AppError } = require('../utils/response');

const saveOfflineIssueDraft = async (userId, payload = {}, executor = db) => {
  const clientSyncId = String(payload.client_sync_id || '').trim();
  if (!clientSyncId || clientSyncId.length < 4 || clientSyncId.length > 120) {
    throw new AppError(
      'client_sync_id (4-120 chars) is required for offline draft management.',
      400,
      'INVALID_CLIENT_SYNC_ID'
    );
  }

  const existingIssue = await executor.query(
    `SELECT id, complaint_reference, status, submitted_at, synced_at
     FROM issues
     WHERE user_id = $1 AND client_sync_id = $2`,
    [userId, clientSyncId]
  );
  if (existingIssue.rows.length > 0) {
    return {
      already_synced: true,
      is_submitted: true,
      sync_status: 'synced',
      synced_issue: existingIssue.rows[0],
      draft: null,
    };
  }

  const syncStatus = payload.sync_status === 'ready_to_sync' ? 'ready_to_sync' : 'draft';
  const categoryId = payload.category_id ? Number(payload.category_id) : null;
  const title = payload.title ? String(payload.title).trim() : null;
  const description = payload.description ? String(payload.description).trim() : null;
  const originalLanguage = ['en', 'kn'].includes(String(payload.original_language || '').toLowerCase())
    ? String(payload.original_language).toLowerCase()
    : 'en';
  const inputMode = ['text', 'voice', 'offline_sync'].includes(payload.input_mode)
    ? payload.input_mode
    : 'offline_sync';
  const voiceTranscript = payload.voice_transcript || payload.raw_voice_transcript || null;
  const latitude =
    payload.latitude !== undefined && payload.latitude !== null && payload.latitude !== ''
      ? Number(payload.latitude)
      : null;
  const longitude =
    payload.longitude !== undefined && payload.longitude !== null && payload.longitude !== ''
      ? Number(payload.longitude)
      : null;
  const address = payload.address ? String(payload.address).trim() : null;
  const locality = payload.locality ? String(payload.locality).trim() : null;
  const jurisdictionId = payload.jurisdiction_id ? Number(payload.jurisdiction_id) : null;
  const imagePath = payload.image_path || payload.image_url || null;
  const isPublic = payload.is_public !== undefined ? Boolean(payload.is_public) : true;
  const clientCreatedAt = payload.client_created_at
    ? new Date(payload.client_created_at).toISOString()
    : new Date().toISOString();

  const upsertRes = await executor.query(
    `INSERT INTO offline_issue_drafts (
       user_id,
       client_sync_id,
       category_id,
       title,
       description,
       original_language,
       input_mode,
       voice_transcript,
       latitude,
       longitude,
       address,
       locality,
       jurisdiction_id,
       image_path,
       is_public,
       client_created_at,
       sync_status
     )
     VALUES ($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15,$16,$17)
     ON CONFLICT (user_id, client_sync_id)
     DO UPDATE SET
       category_id = COALESCE(EXCLUDED.category_id, offline_issue_drafts.category_id),
       title = COALESCE(EXCLUDED.title, offline_issue_drafts.title),
       description = COALESCE(EXCLUDED.description, offline_issue_drafts.description),
       original_language = EXCLUDED.original_language,
       input_mode = EXCLUDED.input_mode,
       voice_transcript = COALESCE(EXCLUDED.voice_transcript, offline_issue_drafts.voice_transcript),
       latitude = COALESCE(EXCLUDED.latitude, offline_issue_drafts.latitude),
       longitude = COALESCE(EXCLUDED.longitude, offline_issue_drafts.longitude),
       address = COALESCE(EXCLUDED.address, offline_issue_drafts.address),
       locality = COALESCE(EXCLUDED.locality, offline_issue_drafts.locality),
       jurisdiction_id = COALESCE(EXCLUDED.jurisdiction_id, offline_issue_drafts.jurisdiction_id),
       image_path = COALESCE(EXCLUDED.image_path, offline_issue_drafts.image_path),
       is_public = EXCLUDED.is_public,
       sync_status = CASE
         WHEN offline_issue_drafts.sync_status = 'synced' THEN 'synced'
         ELSE EXCLUDED.sync_status
       END,
       updated_at = CURRENT_TIMESTAMP
     RETURNING *`,
    [
      userId,
      clientSyncId,
      categoryId,
      title,
      description,
      originalLanguage,
      inputMode,
      voiceTranscript,
      latitude,
      longitude,
      address,
      locality,
      jurisdictionId,
      imagePath,
      isPublic,
      clientCreatedAt,
      syncStatus,
    ]
  );

  const draft = upsertRes.rows[0];
  return {
    already_synced: draft.sync_status === 'synced',
    is_submitted: draft.sync_status === 'synced',
    sync_status: draft.sync_status,
    draft,
  };
};

const listOfflineIssueDrafts = async (userId, { includeSynced = false } = {}, executor = db) => {
  const filter = includeSynced ? '' : `AND sync_status <> 'synced'`;
  const result = await executor.query(
    `SELECT
       d.*,
       (d.sync_status = 'synced' AND d.synced_issue_id IS NOT NULL) AS is_submitted
     FROM offline_issue_drafts d
     WHERE d.user_id = $1
       ${filter}
     ORDER BY d.updated_at DESC`,
    [userId]
  );
  return result.rows;
};

const deleteOfflineIssueDraft = async (userId, clientSyncId, executor = db) => {
  const cleanId = String(clientSyncId || '').trim();
  if (!cleanId) {
    throw new AppError('client_sync_id is required.', 400, 'INVALID_CLIENT_SYNC_ID');
  }
  const result = await executor.query(
    `DELETE FROM offline_issue_drafts
     WHERE user_id = $1 AND client_sync_id = $2
     RETURNING id, client_sync_id, sync_status`,
    [userId, cleanId]
  );
  if (result.rows.length === 0) {
    throw new AppError('Offline draft not found.', 404, 'OFFLINE_DRAFT_NOT_FOUND');
  }
  return result.rows[0];
};

module.exports = {
  saveOfflineIssueDraft,
  listOfflineIssueDrafts,
  deleteOfflineIssueDraft,
};
