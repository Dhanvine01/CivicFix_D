const fs = require('fs');
const fsp = require('fs/promises');
const path = require('path');
const env = require('../config/env');
const { AppError } = require('../utils/response');

const ALLOWED_EXTENSIONS = new Set(['.jpg', '.jpeg', '.png', '.webp']);

const MIME_BY_EXTENSION = Object.freeze({
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.png': 'image/png',
  '.webp': 'image/webp',
});

const ensureUploadsDirectory = () => {
  if (!fs.existsSync(env.uploadsDir)) {
    fs.mkdirSync(env.uploadsDir, { recursive: true });
  }
};

/**
 * Normalizes an uploaded filename into a portable relative path stored in PostgreSQL.
 * Always uses forward slashes so paths stay consistent across Windows and Linux.
 */
const toRelativeImagePath = (filename) => {
  const safeName = path.basename(String(filename || ''));
  return `uploads/${safeName}`;
};

/**
 * Safely resolves a stored relative image path strictly within backend/uploads.
 * Prevents directory traversal, null-byte injection, and cross-directory access.
 */
const resolveSafeUploadPath = (storedImagePath, { mustExist = false } = {}) => {
  ensureUploadsDirectory();

  if (!storedImagePath || typeof storedImagePath !== 'string') {
    throw new AppError('Image path is missing.', 404, 'IMAGE_NOT_FOUND');
  }

  if (storedImagePath.includes('\0')) {
    throw new AppError('Invalid image path.', 400, 'INVALID_IMAGE_PATH');
  }

  const normalizedStored = storedImagePath.replace(/\\/g, '/');
  const fileName = path.basename(normalizedStored);

  // Reject any path containing traversal segments outside expected "uploads/<filename>"
  if (
    !fileName ||
    fileName === '.' ||
    fileName === '..' ||
    (normalizedStored !== fileName && normalizedStored !== `uploads/${fileName}`)
  ) {
    throw new AppError('Access to requested image path is forbidden.', 403, 'FORBIDDEN_FILE_PATH');
  }

  const ext = path.extname(fileName).toLowerCase();
  if (!ALLOWED_EXTENSIONS.has(ext)) {
    throw new AppError('Unsupported image file extension.', 400, 'INVALID_IMAGE_TYPE');
  }

  const baseDir = path.resolve(env.uploadsDir);
  const resolvedPath = path.resolve(baseDir, fileName);

  // Strict trailing path.sep boundary check to prevent prefix-collision traversal
  if (!resolvedPath.startsWith(baseDir + path.sep)) {
    throw new AppError('Access to requested file path is forbidden.', 403, 'FORBIDDEN_FILE_PATH');
  }

  const exists = fs.existsSync(resolvedPath);
  if (mustExist && !exists) {
    throw new AppError(
      'The requested image file does not exist on the server.',
      404,
      'IMAGE_FILE_NOT_FOUND'
    );
  }

  return {
    resolvedPath,
    fileName,
    exists,
    contentType: MIME_BY_EXTENSION[ext] || 'application/octet-stream',
  };
};

/**
 * Inspects file magic bytes to verify the uploaded file is genuinely JPEG, PNG, or WebP.
 * Prevents extension/MIME-type spoofing.
 */
const verifyImageSignature = async (absoluteFilePath) => {
  const handle = await fsp.open(absoluteFilePath, 'r');
  try {
    const header = Buffer.alloc(12);
    const { bytesRead } = await handle.read(header, 0, 12, 0);
    if (bytesRead < 12) {
      return null;
    }

    // JPEG: FF D8 FF
    if (header[0] === 0xff && header[1] === 0xd8 && header[2] === 0xff) {
      return 'image/jpeg';
    }

    // PNG: 89 50 4E 47 0D 0A 1A 0A
    if (
      header[0] === 0x89 &&
      header[1] === 0x50 &&
      header[2] === 0x4e &&
      header[3] === 0x47 &&
      header[4] === 0x0d &&
      header[5] === 0x0a &&
      header[6] === 0x1a &&
      header[7] === 0x0a
    ) {
      return 'image/png';
    }

    // WebP: "RIFF" .... "WEBP"
    if (
      header.subarray(0, 4).toString('ascii') === 'RIFF' &&
      header.subarray(8, 12).toString('ascii') === 'WEBP'
    ) {
      return 'image/webp';
    }

    return null;
  } finally {
    await handle.close();
  }
};

/**
 * Safely deletes an image file confined inside backend/uploads.
 */
const deleteUploadSafely = async (fileOrRelativePath) => {
  if (!fileOrRelativePath) return;

  try {
    const baseDir = path.resolve(env.uploadsDir);
    let targetPath;

    if (path.isAbsolute(fileOrRelativePath)) {
      targetPath = path.resolve(fileOrRelativePath);
    } else {
      targetPath = resolveSafeUploadPath(fileOrRelativePath).resolvedPath;
    }

    if (!targetPath.startsWith(baseDir + path.sep)) {
      return;
    }

    await fsp.unlink(targetPath);

    // Clean up corresponding privacy-redacted cache files if removing an original image
    if (!targetPath.includes(`${path.sep}redacted${path.sep}`)) {
      const stem = path.basename(targetPath, path.extname(targetPath));
      const redactedDir = path.resolve(baseDir, 'redacted');
      await fsp.unlink(path.resolve(redactedDir, `${stem}.redacted.jpg`)).catch(() => {});
      await fsp.unlink(path.resolve(redactedDir, `${stem}.redacted.json`)).catch(() => {});
    }
  } catch (err) {
    if (err.code !== 'ENOENT') {
      console.error('[CivicFix File] Failed to delete file:', err.message);
    }
  }
};

/**
 * Builds consistent image availability metadata without mutating stored database paths.
 * When a legacy record's file is missing from disk, returns null URLs and image_available=false
 * so clients render placeholders directly instead of triggering repeated HTTP 404 image fetches.
 */
const buildIssueImageMeta = (row) => {
  if (!row || !row.image_path) {
    return {
      has_image: false,
      image_available: false,
      image_url: null,
      public_image_url: null,
    };
  }

  let existsOnDisk = false;
  try {
    existsOnDisk = Boolean(resolveSafeUploadPath(row.image_path).exists);
  } catch {
    existsOnDisk = false;
  }

  return {
    has_image: existsOnDisk,
    image_available: existsOnDisk,
    image_url: existsOnDisk ? `/api/issues/${row.id}/image` : null,
    public_image_url: row.is_public && existsOnDisk ? `/api/feed/issues/${row.id}/image` : null,
  };
};

module.exports = {
  ALLOWED_EXTENSIONS,
  MIME_BY_EXTENSION,
  ensureUploadsDirectory,
  toRelativeImagePath,
  resolveSafeUploadPath,
  verifyImageSignature,
  deleteUploadSafely,
  buildIssueImageMeta,
};
