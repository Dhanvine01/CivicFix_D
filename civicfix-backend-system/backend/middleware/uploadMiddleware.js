const fs = require('fs/promises');
const path = require('path');
const crypto = require('crypto');
const multer = require('multer');
const env = require('../config/env');
const { AppError } = require('../utils/response');
const {
  ALLOWED_EXTENSIONS,
  ensureUploadsDirectory,
  verifyImageSignature,
  deleteUploadSafely,
} = require('../services/fileService');

// Includes image/pjpeg and application/octet-stream to stay 100% compatible with
// Android CameraX / Gallery / Retrofit MultipartBody uploads; real file format
// is strictly enforced via binary magic-byte inspection right after upload.
const ACCEPTED_UPLOAD_MIMES = new Set([
  'image/jpeg',
  'image/jpg',
  'image/pjpeg',
  'image/png',
  'image/webp',
  'application/octet-stream',
]);

const EXT_BY_VERIFIED_MIME = Object.freeze({
  'image/jpeg': '.jpg',
  'image/png': '.png',
  'image/webp': '.webp',
});

ensureUploadsDirectory();

const createDiskUploader = (filePrefix) => {
  const storage = multer.diskStorage({
    destination: (req, file, cb) => {
      ensureUploadsDirectory();
      cb(null, env.uploadsDir);
    },
    filename: (req, file, cb) => {
      const ext = path.extname(file.originalname || '').toLowerCase();
      // Temporary placeholder extension if Android gallery URI had none;
      // normalized immediately after binary magic-byte verification.
      const safeExt = ALLOWED_EXTENSIONS.has(ext) ? ext : '.img';
      const uniqueName = `${filePrefix}-${Date.now()}-${crypto.randomUUID()}${safeExt}`;
      cb(null, uniqueName);
    },
  });

  const fileFilter = (req, file, cb) => {
    const ext = path.extname(file.originalname || '').toLowerCase();
    const mime = (file.mimetype || '').toLowerCase();

    const mimeAcceptable = ACCEPTED_UPLOAD_MIMES.has(mime);
    const extAcceptable = ext === '' || ALLOWED_EXTENSIONS.has(ext);

    if (!mimeAcceptable || !extAcceptable) {
      return cb(
        new AppError(
          'Invalid image format. Only JPEG, JPG, PNG, and WebP images are allowed.',
          400,
          'INVALID_FILE_TYPE'
        )
      );
    }

    return cb(null, true);
  };

  return multer({
    storage,
    fileFilter,
    limits: {
      fileSize: env.uploadMaxSizeBytes,
      files: 1,
    },
  });
};

const issueUploader = createDiskUploader('issue');
const resolutionUploader = createDiskUploader('resolution');
const aiUploader = createDiskUploader('ai');

const createImageUploadMiddleware = (uploader, { fieldName = 'image', required = false } = {}) =>
  (req, res, next) => {
    const contentType = req.headers['content-type'] || '';
    if (!contentType.toLowerCase().includes('multipart/form-data')) {
      if (required) {
        return next(
          new AppError(
            `A multipart/form-data request with image field "${fieldName}" is required.`,
            400,
            'IMAGE_REQUIRED'
          )
        );
      }
      return next();
    }

    uploader.single(fieldName)(req, res, async (err) => {
      if (err) {
        if (err instanceof multer.MulterError) {
          if (err.code === 'LIMIT_FILE_SIZE') {
            return next(
              new AppError(
                `Uploaded image exceeds the maximum allowed size of ${env.uploadMaxSizeMb} MB.`,
                400,
                'FILE_TOO_LARGE'
              )
            );
          }
          return next(new AppError(`File upload error: ${err.message}`, 400, 'UPLOAD_ERROR'));
        }
        return next(err);
      }

      if (!req.file) {
        if (required) {
          return next(
            new AppError(`Image file under field "${fieldName}" is required.`, 400, 'IMAGE_REQUIRED')
          );
        }
        return next();
      }

      try {
        ensureUploadsDirectory();
        const detectedMime = await verifyImageSignature(req.file.path);
        if (!detectedMime) {
          await deleteUploadSafely(req.file.path);
          return next(
            new AppError(
              'Uploaded file failed image signature verification. Please upload a valid JPEG, PNG, or WebP image.',
              400,
              'INVALID_IMAGE_CONTENT'
            )
          );
        }

        // Normalize extension to match verified magic bytes (critical for extensionless Android URIs)
        const expectedExt = EXT_BY_VERIFIED_MIME[detectedMime];
        const currentExt = path.extname(req.file.filename).toLowerCase();
        const needsRename =
          !ALLOWED_EXTENSIONS.has(currentExt) ||
          (detectedMime === 'image/png' && currentExt !== '.png') ||
          (detectedMime === 'image/webp' && currentExt !== '.webp') ||
          (detectedMime === 'image/jpeg' && currentExt !== '.jpg' && currentExt !== '.jpeg');

        if (needsRename && expectedExt) {
          const baseName = path.basename(req.file.filename, currentExt);
          const nextFilename = `${baseName}${expectedExt}`;
          const nextPath = path.resolve(env.uploadsDir, nextFilename);
          if (nextPath.startsWith(path.resolve(env.uploadsDir) + path.sep)) {
            await fs.rename(req.file.path, nextPath);
            req.file.filename = nextFilename;
            req.file.path = nextPath;
          }
        }

        req.file.verifiedMime = detectedMime;
        return next();
      } catch (verifyErr) {
        await deleteUploadSafely(req.file.path);
        if (verifyErr && verifyErr.code === 'ENOENT') {
          return next(
            new AppError(
              'Uploaded image file could not be processed. Please retry uploading the image.',
              400,
              'UPLOAD_FILE_MISSING'
            )
          );
        }
        return next(verifyErr);
      }
    });
  };

const uploadIssueImage = createImageUploadMiddleware(issueUploader, {
  fieldName: 'image',
  required: false,
});

const uploadResolutionImage = createImageUploadMiddleware(resolutionUploader, {
  fieldName: 'image',
  required: true,
});

const uploadOptionalEvidenceImage = createImageUploadMiddleware(resolutionUploader, {
  fieldName: 'image',
  required: false,
});

const uploadAiAnalysisImage = createImageUploadMiddleware(aiUploader, {
  fieldName: 'image',
  required: true,
});

const validateUploadedImage = (req, res, next) => next();

module.exports = {
  uploadIssueImage,
  uploadSingleImage: uploadIssueImage,
  validateUploadedImage,
  uploadResolutionImage,
  uploadOptionalEvidenceImage,
  uploadAiAnalysisImage,
};

