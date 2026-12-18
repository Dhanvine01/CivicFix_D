const crypto = require('crypto');
const { spawn } = require('child_process');
const fs = require('fs');
const fsp = require('fs/promises');
const path = require('path');
const readline = require('readline');
const jpeg = require('jpeg-js');
const env = require('../config/env');
const { AppError } = require('../utils/response');
const { resolveSafeUploadPath } = require('./fileService');

const REDACTED_SUBDIR = 'redacted';
const DETECTOR_SCRIPT = path.resolve(__dirname, '..', 'cv', 'privacy_detector.py');
const PYTHON_EXECUTABLE = (process.env.PRIVACY_PYTHON_BIN || 'python').trim();
const DETECTOR_VERSION = 'v2_yunet_yolov9_rapidocr';

const getRedactedDir = () => path.resolve(env.uploadsDir, REDACTED_SUBDIR);

const ensureRedactedDir = () => {
  const dir = getRedactedDir();
  if (!fs.existsSync(dir)) {
    fs.mkdirSync(dir, { recursive: true });
  }
  return dir;
};

const getRedactedPaths = (storedImagePath) => {
  const safe = resolveSafeUploadPath(storedImagePath, { mustExist: true });
  const stem = path.basename(safe.fileName, path.extname(safe.fileName));
  const redactedDir = ensureRedactedDir();
  const redactedFileName = `${stem}.redacted.jpg`;
  const redactedPath = path.resolve(redactedDir, redactedFileName);
  const metaPath = path.resolve(redactedDir, `${stem}.redacted.json`);
  if (!redactedPath.startsWith(redactedDir + path.sep)) {
    throw new Error('Invalid redacted image path resolution.');
  }
  return {
    originalPath: safe.resolvedPath,
    originalContentType: safe.contentType,
    fileName: safe.fileName,
    redactedRelativePath: `uploads/${REDACTED_SUBDIR}/${redactedFileName}`,
    redactedPath,
    metaPath,
  };
};

// ============================================================================
// Persistent Python CV Worker Bridge (YuNet ONNX + YOLOv9 License Plate + RapidOCR)
// Keeps ONNX weights resident in memory across requests (~150ms/image) with
// clean sequential queueing and automatic recovery if a worker exits.
// ============================================================================
let workerProc = null;
let workerRl = null;
let workerReadyPromise = null;
let workerQueue = Promise.resolve();
let nextReqId = 1;
const pendingCallbacks = new Map();

const unrefWorkerHandles = (proc) => {
  try {
    proc?.unref?.();
    proc?.stdin?.unref?.();
    proc?.stdout?.unref?.();
    proc?.stderr?.unref?.();
  } catch {
    // ignore on platforms/handles without unref
  }
};

const refWorkerHandles = (proc) => {
  try {
    proc?.ref?.();
    proc?.stdin?.ref?.();
    proc?.stdout?.ref?.();
    proc?.stderr?.ref?.();
  } catch {
    // ignore
  }
};

const resetWorkerState = (errMsg = 'CV privacy worker exited.') => {
  for (const [, cb] of pendingCallbacks.entries()) {
    cb.reject(new Error(errMsg));
  }
  pendingCallbacks.clear();
  try {
    workerRl?.close();
  } catch {
    // ignore
  }
  workerRl = null;
  workerProc = null;
  workerReadyPromise = null;
};

const shutdownPrivacyWorker = async () => {
  const proc = workerProc;
  resetWorkerState('CV privacy worker shut down.');
  if (proc && !proc.killed) {
    try {
      proc.stdin?.end?.();
      proc.kill();
    } catch {
      // ignore
    }
  }
};

const ensureWorker = () => {
  if (workerProc && workerReadyPromise) {
    return workerReadyPromise;
  }

  workerReadyPromise = new Promise((resolve, reject) => {
    const proc = spawn(PYTHON_EXECUTABLE, [DETECTOR_SCRIPT, '--worker'], {
      cwd: path.resolve(__dirname, '..'),
      stdio: ['pipe', 'pipe', 'pipe'],
    });
    workerProc = proc;

    let bootResolved = false;
    const bootTimer = setTimeout(() => {
      if (!bootResolved) {
        bootResolved = true;
        proc.kill();
        resetWorkerState('CV privacy worker startup timed out.');
        reject(new Error('CV privacy worker startup timed out.'));
      }
    }, 35000);

    const rl = readline.createInterface({ input: proc.stdout, crlfDelay: Infinity });
    workerRl = rl;
    rl.on('line', (line) => {
      let msg;
      try {
        msg = JSON.parse(line);
      } catch {
        return;
      }
      if (!bootResolved && msg.ready) {
        bootResolved = true;
        clearTimeout(bootTimer);
        if (pendingCallbacks.size === 0) unrefWorkerHandles(proc);
        resolve(proc);
        return;
      }
      if (msg.id && pendingCallbacks.has(msg.id)) {
        const { resolve: cbResolve, reject: cbReject, timer } = pendingCallbacks.get(msg.id);
        clearTimeout(timer);
        pendingCallbacks.delete(msg.id);
        if (pendingCallbacks.size === 0) unrefWorkerHandles(proc);
        if (msg.ok) {
          cbResolve(msg);
        } else {
          cbReject(new Error(msg.error || 'CV privacy worker processing error.'));
        }
      }
    });

    proc.stderr.on('data', () => {
      // Ignore noisy ONNX Runtime info/warn messages unless worker crashes
    });

    proc.on('error', (err) => {
      if (!bootResolved) {
        bootResolved = true;
        clearTimeout(bootTimer);
        reject(err);
      }
      resetWorkerState(err.message);
    });

    proc.on('exit', (code) => {
      if (!bootResolved) {
        bootResolved = true;
        clearTimeout(bootTimer);
        reject(new Error(`CV privacy worker exited during boot (code=${code}).`));
      }
      resetWorkerState(`CV privacy worker exited (code=${code}).`);
    });
  });

  return workerReadyPromise;
};

const runCvWorker = (inputPath, outputPath, extraBoxes = []) => {
  const job = workerQueue.then(async () => {
    const proc = await ensureWorker();
    refWorkerHandles(proc);
    const id = nextReqId++;
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        pendingCallbacks.delete(id);
        if (pendingCallbacks.size === 0) unrefWorkerHandles(proc);
        reject(new Error('CV privacy detection timed out.'));
      }, 45000);
      pendingCallbacks.set(id, { resolve, reject, timer });
      const payload = JSON.stringify({
        id,
        input_path: inputPath,
        output_path: outputPath,
        extra_boxes: extraBoxes,
      });
      proc.stdin.write(`${payload}\n`, (writeErr) => {
        if (writeErr) {
          clearTimeout(timer);
          pendingCallbacks.delete(id);
          if (pendingCallbacks.size === 0) unrefWorkerHandles(proc);
          reject(writeErr);
        }
      });
    });
  });
  workerQueue = job.catch(() => {});
  return job;
};

// Exported utility for unit test compatibility and pure-JS overlay helpers
const detectSensitiveRegionsHeuristic = (width, height, rgba) => {
  if (!width || !height || width < 32 || height < 32 || !rgba) return [];
  const maxGrid = 96;
  const scale = Math.min(1, maxGrid / Math.max(width, height));
  const gw = Math.max(16, Math.round(width * scale));
  const gh = Math.max(16, Math.round(height * scale));
  const cellW = width / gw;
  const cellH = height / gh;
  const skinMask = new Uint8Array(gw * gh);
  const plateMask = new Uint8Array(gw * gh);
  const lumGrid = new Float32Array(gw * gh);

  for (let gy = 0; gy < gh; gy += 1) {
    const py = Math.min(height - 1, Math.floor((gy + 0.5) * cellH));
    for (let gx = 0; gx < gw; gx += 1) {
      const px = Math.min(width - 1, Math.floor((gx + 0.5) * cellW));
      const idx = (py * width + px) * 4;
      const r = rgba[idx], g = rgba[idx + 1], b = rgba[idx + 2];
      const y = 0.299 * r + 0.587 * g + 0.114 * b;
      const cb = 128 - 0.168736 * r - 0.331264 * g + 0.5 * b;
      const cr = 128 + 0.5 * r - 0.418688 * g - 0.081312 * b;
      const idxG = gy * gw + gx;
      lumGrid[idxG] = y;
      if (gy < gh * 0.78 && y >= 60 && y <= 235 && cb >= 77 && cb <= 127 && cr >= 133 && cr <= 173 && r > g && r > b && r - Math.min(g, b) >= 15) {
        skinMask[idxG] = 1;
      }
      const maxCh = Math.max(r, g, b), minCh = Math.min(r, g, b);
      if ((y > 175 && maxCh - minCh < 35) || (r > 175 && g > 145 && b < 110 && r - b > 65)) {
        plateMask[idxG] = 1;
      }
    }
  }
  const regions = [];
  const totalCells = gw * gh;
  const extract = (mask, kind) => {
    const visited = new Uint8Array(gw * gh);
    for (let i = 0; i < mask.length; i += 1) {
      if (!mask[i] || visited[i]) continue;
      const queue = [i];
      visited[i] = 1;
      let minX = i % gw, maxX = minX, minY = Math.floor(i / gw), maxY = minY, count = 0;
      for (let q = 0; q < queue.length; q += 1) {
        const cur = queue[q];
        count += 1;
        const cx = cur % gw, cy = Math.floor(cur / gw);
        minX = Math.min(minX, cx); maxX = Math.max(maxX, cx);
        minY = Math.min(minY, cy); maxY = Math.max(maxY, cy);
        for (const n of [cx + 1 < gw ? cur + 1 : -1, cx - 1 >= 0 ? cur - 1 : -1, cy + 1 < gh ? cur + gw : -1, cy - 1 >= 0 ? cur - gw : -1]) {
          if (n >= 0 && mask[n] && !visited[n]) { visited[n] = 1; queue.push(n); }
        }
      }
      const bw = maxX - minX + 1, bh = maxY - minY + 1;
      const boxAreaRatio = (bw * bh) / totalCells, fillRatio = count / (bw * bh), aspect = bw / Math.max(1, bh);
      if (kind === 'face' && count >= 10 && boxAreaRatio >= 0.004 && boxAreaRatio <= 0.14 && aspect >= 0.55 && aspect <= 1.6 && fillRatio >= 0.42) {
        regions.push({ type: 'face', source: 'heuristic_skin_cv', xmin: Math.max(0, Math.floor((minX - 0.5) * cellW)), ymin: Math.max(0, Math.floor((minY - 0.5) * cellH)), xmax: Math.min(width - 1, Math.ceil((maxX + 1.5) * cellW)), ymax: Math.min(height - 1, Math.ceil((maxY + 1.5) * cellH)) });
      } else if (kind === 'license_plate' && count >= 8 && boxAreaRatio >= 0.0025 && boxAreaRatio <= 0.06 && aspect >= 2.0 && aspect <= 6.2 && fillRatio >= 0.45) {
        regions.push({ type: 'license_plate', source: 'heuristic_plate_cv', xmin: Math.max(0, Math.floor((minX - 0.5) * cellW)), ymin: Math.max(0, Math.floor((minY - 0.5) * cellH)), xmax: Math.min(width - 1, Math.ceil((maxX + 1.5) * cellW)), ymax: Math.min(height - 1, Math.ceil((maxY + 1.5) * cellH)) });
      }
    }
  };
  extract(skinMask, 'face');
  extract(plateMask, 'license_plate');
  return regions.slice(0, 12);
};

const blurRegionsInRgba = (width, height, rgba, regions = []) => {
  if (!Array.isArray(regions) || regions.length === 0) return 0;
  let blurredCount = 0;
  for (const box of regions) {
    const x0 = Math.max(0, Math.min(width - 1, Math.floor(box.xmin)));
    const y0 = Math.max(0, Math.min(height - 1, Math.floor(box.ymin)));
    const x1 = Math.max(x0 + 1, Math.min(width, Math.ceil(box.xmax)));
    const y1 = Math.max(y0 + 1, Math.min(height, Math.ceil(box.ymax)));
    const boxW = x1 - x0, boxH = y1 - y0;
    if (boxW < 4 || boxH < 4) continue;
    const blockSize = Math.max(6, Math.round(Math.min(boxW, boxH) / 6));
    for (let by = y0; by < y1; by += blockSize) {
      const byEnd = Math.min(y1, by + blockSize);
      for (let bx = x0; bx < x1; bx += blockSize) {
        const bxEnd = Math.min(x1, bx + blockSize);
        let sumR = 0, sumG = 0, sumB = 0, pixels = 0;
        for (let py = by; py < byEnd; py += 1) {
          for (let px = bx; px < bxEnd; px += 1) {
            const idx = (py * width + px) * 4;
            sumR += rgba[idx]; sumG += rgba[idx + 1]; sumB += rgba[idx + 2]; pixels += 1;
          }
        }
        if (pixels === 0) continue;
        const avgR = Math.round(sumR / pixels), avgG = Math.round(sumG / pixels), avgB = Math.round(sumB / pixels);
        for (let py = by; py < byEnd; py += 1) {
          for (let px = bx; px < bxEnd; px += 1) {
            const idx = (py * width + px) * 4;
            rgba[idx] = avgR; rgba[idx + 1] = avgG; rgba[idx + 2] = avgB; rgba[idx + 3] = 255;
          }
        }
      }
    }
    blurredCount += 1;
  }
  return blurredCount;
};

/**
 * Generates or returns the cached privacy-protected public derivative of an uploaded image.
 * Strictly fails CLOSED: never returns or exposes the unprocessed original on failure.
 */
const ensureRedactedImage = async (
  storedImagePath,
  { extraRegions = [], forceRegenerate = false } = {}
) => {
  const paths = getRedactedPaths(storedImagePath);
  const origStat = await fsp.stat(paths.originalPath);

  if (!forceRegenerate && fs.existsSync(paths.redactedPath) && fs.existsSync(paths.metaPath)) {
    try {
      const metaRaw = JSON.parse(await fsp.readFile(paths.metaPath, 'utf8'));
      if (
        metaRaw?.detector_version === DETECTOR_VERSION &&
        metaRaw?.source_mtime_ms === origStat.mtimeMs &&
        metaRaw?.source_size === origStat.size &&
        metaRaw?.processing_status !== 'failed'
      ) {
        return {
          resolvedPath: paths.redactedPath,
          redactedRelativePath: paths.redactedRelativePath,
          contentType: 'image/jpeg',
          fileName: path.basename(paths.redactedPath),
          exists: true,
          meta: metaRaw,
        };
      }
    } catch (_ignore) {
      // Regenerate below if cache metadata invalid or stale
    }
  }

  let cvResult;
  try {
    cvResult = await runCvWorker(paths.originalPath, paths.redactedPath, extraRegions);
  } catch (cvErr) {
    // Fail closed: record failure metadata cleanly & NEVER serve unprocessed original!
    const failMeta = {
      detector_version: DETECTOR_VERSION,
      processing_status: 'failed',
      privacy_redacted: false,
      error: String(cvErr?.message || 'Privacy detector failure').slice(0, 300),
      source_mtime_ms: origStat.mtimeMs,
      source_size: origStat.size,
      generated_at: new Date().toISOString(),
    };
    await fsp.writeFile(paths.metaPath, JSON.stringify(failMeta, null, 2)).catch(() => {});
    throw new AppError(
      'Privacy protection processing failed. Public access to this photograph is withheld until processed.',
      503,
      'PRIVACY_PROCESSING_FAILED'
    );
  }

  const appliedCount = Number(cvResult.redacted_regions_count || 0);
  const facesDetected = Number(cvResult.faces_detected || 0);
  const platesDetected = Number(cvResult.plates_detected || 0);
  const sourceSha256 = crypto
    .createHash('sha256')
    .update(await fsp.readFile(paths.originalPath))
    .digest('hex');

  const meta = {
    detector_version: DETECTOR_VERSION,
    processing_status: appliedCount > 0 ? 'completed_redacted' : 'completed_clean',
    privacy_redacted: appliedCount > 0,
    exif_stripped: true,
    method:
      appliedCount > 0
        ? 'yunet_yolov9_rapidocr_mosaic_gaussian_and_exif_strip'
        : 'yunet_yolov9_rapidocr_verified_clean_exif_strip',
    faces_detected: facesDetected,
    plates_detected: platesDetected,
    redacted_regions_count: appliedCount,
    regions: Array.isArray(cvResult.regions) ? cvResult.regions : [],
    width: cvResult.width,
    height: cvResult.height,
    source_sha256: sourceSha256,
    source_mtime_ms: origStat.mtimeMs,
    source_size: origStat.size,
    generated_at: new Date().toISOString(),
  };
  await fsp.writeFile(paths.metaPath, JSON.stringify(meta, null, 2));

  return {
    resolvedPath: paths.redactedPath,
    redactedRelativePath: paths.redactedRelativePath,
    contentType: 'image/jpeg',
    fileName: path.basename(paths.redactedPath),
    exists: true,
    meta,
  };
};

module.exports = {
  getRedactedDir,
  getRedactedPaths,
  detectSensitiveRegionsHeuristic,
  blurRegionsInRgba,
  ensureRedactedImage,
  shutdownPrivacyWorker,
};
