const fsp = require('fs/promises');
const issueService = require('../services/issueService');
const duplicateService = require('../services/duplicateService');
const resolutionService = require('../services/resolutionService');
const feedService = require('../services/feedService');
const jurisdictionService = require('../services/jurisdictionService');
const transparencyService = require('../services/transparencyService');
const { sendSuccess, sendCreated, sendPaginated, AppError } = require('../utils/response');

const createIssue = async (req, res, next) => {
  try {
    const issue = await issueService.createIssue({
      user: req.user,
      payload: req.body,
      uploadedFile: req.file || null,
    });
    if (issue.already_synced) {
      return sendSuccess(
        res,
        issue,
        'Offline complaint was already synchronized idempotently.'
      );
    }
    return sendCreated(res, issue, 'Civic complaint submitted successfully.');
  } catch (err) {
    return next(err);
  }
};

const getMyIssues = async (req, res, next) => {
  try {
    const { items, pagination } = await issueService.getMyIssues(req.user.id, req.query);
    return sendPaginated(res, items, pagination, 'Your submitted complaints retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const getMyIssuesSummary = async (req, res, next) => {
  try {
    const summary = await issueService.getMyIssuesSummary(req.user.id);
    return sendSuccess(res, summary, 'Citizen complaint dashboard summary retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const getAllIssues = async (req, res, next) => {
  try {
    const { items, pagination } = await issueService.getAllIssues(req.user, req.query);
    return sendPaginated(res, items, pagination, 'Complaints retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const getIssueById = async (req, res, next) => {
  try {
    const issue = await issueService.getIssueById(Number(req.params.id), req.user);
    return sendSuccess(res, issue, 'Complaint details retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const updateIssue = async (req, res, next) => {
  try {
    const updated = await issueService.updateIssue({
      issueId: Number(req.params.id),
      user: req.user,
      payload: req.body,
      uploadedFile: req.file || null,
    });
    return sendSuccess(res, updated, 'Complaint updated successfully.');
  } catch (err) {
    return next(err);
  }
};

const deleteIssue = async (req, res, next) => {
  try {
    const deleted = await issueService.deleteIssue({
      issueId: Number(req.params.id),
      user: req.user,
    });
    return sendSuccess(res, deleted, 'Complaint deleted successfully.');
  } catch (err) {
    return next(err);
  }
};

const getIssueImage = async (req, res, next) => {
  try {
    const fileInfo = await issueService.getIssueImageFile({
      issueId: Number(req.params.id),
      requester: req.user,
      variant: req.query.variant || null,
    });
    res.setHeader('Content-Type', fileInfo.contentType);
    if (fileInfo.meta) {
      res.setHeader('X-Privacy-Redacted', String(Boolean(fileInfo.meta.privacy_redacted)));
    }
    res.setHeader('X-Content-Type-Options', 'nosniff');
    res.setHeader('Cache-Control', 'private, max-age=300');
    return res.sendFile(fileInfo.resolvedPath, (err) => {
      if (err && !res.headersSent) {
        if (err.code === 'ENOENT') {
          return next(
            new AppError(
              'The requested image file does not exist on the server.',
              404,
              'IMAGE_FILE_NOT_FOUND'
            )
          );
        }
        return next(err);
      }
      return undefined;
    });
  } catch (err) {
    return next(err);
  }
};

const checkDuplicates = async (req, res, next) => {
  try {
    const source = req.method === 'POST' ? req.body : req.query;
    let imageBuffer = null;
    if (req.file && req.file.path) {
      imageBuffer = await fsp.readFile(req.file.path).catch(() => null);
      await fsp.unlink(req.file.path).catch(() => {});
    }
    const result = await duplicateService.findPotentialDuplicates({
      latitude: source.latitude,
      longitude: source.longitude,
      categoryId: Number(source.category_id),
      title: source.title || '',
      description: source.description || '',
      locality: source.locality || '',
      imagePhash: source.image_phash || null,
      imageSha256: source.image_sha256 || null,
      imageBuffer,
      radiusMeters: source.radius_meters,
      windowDays: source.window_days,
      requesterId: req.user ? req.user.id : null,
      useAiSemantic: String(source.use_ai).toLowerCase() === 'true',
    });
    return sendSuccess(res, result, 'Duplicate check completed successfully.');
  } catch (err) {
    return next(err);
  }
};

const getIssueHistory = async (req, res, next) => {
  try {
    const issue = await issueService.getIssueById(Number(req.params.id), req.user);
    return sendSuccess(
      res,
      issue.status_history || [],
      'Complaint status history retrieved successfully.'
    );
  } catch (err) {
    return next(err);
  }
};

const supportIssue = async (req, res, next) => {
  try {
    const result = await feedService.supportIssue({
      issueId: Number(req.params.id),
      userId: req.user.id,
    });
    const statusCode = result.already_supported ? 200 : 201;
    return sendSuccess(
      res,
      result,
      result.already_supported
        ? 'You have already supported this complaint.'
        : 'Complaint supported successfully.',
      statusCode
    );
  } catch (err) {
    return next(err);
  }
};

const unsupportIssue = async (req, res, next) => {
  try {
    const result = await feedService.unsupportIssue({
      issueId: Number(req.params.id),
      userId: req.user.id,
    });
    return sendSuccess(res, result, 'Support removed successfully.');
  } catch (err) {
    return next(err);
  }
};

const getResolutionEvidence = async (req, res, next) => {
  try {
    const result = await resolutionService.getIssueResolutionEvidence({
      issueId: Number(req.params.id),
      requester: req.user,
    });
    return sendSuccess(res, result, 'Resolution evidence retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const getResolutionEvidenceImage = async (req, res, next) => {
  try {
    const fileInfo = await resolutionService.getResolutionEvidenceImageFile({
      issueId: Number(req.params.id),
      evidenceId: Number(req.params.evidenceId),
      requester: req.user,
      variant: req.query.variant || null,
    });
    res.setHeader('Content-Type', fileInfo.contentType);
    res.setHeader('X-Content-Type-Options', 'nosniff');
    res.setHeader('Cache-Control', 'private, max-age=300');
    return res.sendFile(fileInfo.resolvedPath, (err) => {
      if (err && !res.headersSent) {
        if (err.code === 'ENOENT') {
          return next(
            new AppError(
              'The requested image file does not exist on the server.',
              404,
              'IMAGE_FILE_NOT_FOUND'
            )
          );
        }
        return next(err);
      }
      return undefined;
    });
  } catch (err) {
    return next(err);
  }
};

const confirmResolution = async (req, res, next) => {
  try {
    const result = await resolutionService.confirmResolution({
      issueId: Number(req.params.id),
      userId: req.user.id,
      notes: req.body ? req.body.notes : null,
    });
    return sendSuccess(res, result, 'Resolution confirmed and complaint closed.');
  } catch (err) {
    return next(err);
  }
};

const disputeResolution = async (req, res, next) => {
  try {
    const result = await resolutionService.disputeResolution({
      issueId: Number(req.params.id),
      userId: req.user.id,
      reason: req.body.reason,
    });
    return sendSuccess(
      res,
      result,
      'Resolution disputed; complaint reopened and escalated for review.'
    );
  } catch (err) {
    return next(err);
  }
};

const getSharedIssue = async (req, res, next) => {
  try {
    const shared = await issueService.getSharedIssueByToken(req.params.shareToken);
    return sendSuccess(res, shared, 'Shared public complaint retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const getIssueTimeline = async (req, res, next) => {
  try {
    const timeline = await transparencyService.getIssueEvidenceTimeline(
      Number(req.params.id),
      req.user || null
    );
    return sendSuccess(res, timeline, 'Complaint evidence timeline retrieved successfully.');
  } catch (err) {
    return next(err);
  }
};

const updateIssueJurisdiction = async (req, res, next) => {
  try {
    const result = await jurisdictionService.updateIssueJurisdiction(
      Number(req.params.id),
      req.user,
      { jurisdiction_id: req.body.jurisdiction_id }
    );
    return sendSuccess(res, result, 'Complaint jurisdiction updated successfully.');
  } catch (err) {
    return next(err);
  }
};

module.exports = {
  createIssue,
  getMyIssues,
  getMyIssuesSummary,
  getAllIssues,
  getIssueById,
  updateIssue,
  deleteIssue,
  getIssueImage,
  checkDuplicates,
  getResolutionEvidence,
  getResolutionEvidenceImage,
  confirmResolution,
  disputeResolution,
  getSharedIssue,
  getIssueTimeline,
  getIssueHistory,
  supportIssue,
  unsupportIssue,
  updateIssueJurisdiction,
};
