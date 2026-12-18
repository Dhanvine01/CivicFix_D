const crypto = require('crypto');
const fs = require('fs');
const fsp = require('fs/promises');
const jpeg = require('jpeg-js');
const { PNG } = require('pngjs');

/**
 * Pure-JS Image Forensics & Perceptual Hashing (dHash + EXIF GPS/Software parser + SHA-256).
 * Avoids native C++ dependencies while accurately detecting exact duplicates,
 * resized/recompressed visual matches, low-resolution images, and EXIF GPS metadata.
 */

function computeFileSha256(buffer) {
  return crypto.createHash('sha256').update(buffer).digest('hex');
}

function decodeImagePixels(buffer) {
  if (!buffer || buffer.length < 8) return null;

  // JPEG magic: FF D8 FF
  if (buffer[0] === 0xff && buffer[1] === 0xd8 && buffer[2] === 0xff) {
    try {
      const decoded = jpeg.decode(buffer, { useTArray: true, formatAsRGBA: true, maxMemoryUsageInMB: 128 });
      if (decoded && decoded.width > 0 && decoded.height > 0 && decoded.data) {
        return { width: decoded.width, height: decoded.height, data: decoded.data };
      }
    } catch (_err) {
      return null;
    }
  }

  // PNG magic: 89 50 4E 47
  if (buffer[0] === 0x89 && buffer[1] === 0x50 && buffer[2] === 0x4e && buffer[3] === 0x47) {
    try {
      const decoded = PNG.sync.read(buffer);
      if (decoded && decoded.width > 0 && decoded.height > 0 && decoded.data) {
        return { width: decoded.width, height: decoded.height, data: decoded.data };
      }
    } catch (_err) {
      return null;
    }
  }

  return null;
}

/**
 * Computes a 64-bit Difference Hash (dHash) returned as a 16-char lowercase hex string.
 * Resizes the decoded image to 9x8 grayscale luminance and compares adjacent horizontal pixels,
 * making it resilient to scaling, aspect-preserving re-encoding, and JPEG compression.
 */
function computeDHashFromPixels(width, height, rgba) {
  if (!width || !height || !rgba || rgba.length < width * height * 4) return null;

  const targetW = 9;
  const targetH = 8;
  const gray = new Float64Array(targetW * targetH);

  for (let y = 0; y < targetH; y += 1) {
    const srcY0 = Math.floor((y * height) / targetH);
    const srcY1 = Math.max(srcY0 + 1, Math.floor(((y + 1) * height) / targetH));
    for (let x = 0; x < targetW; x += 1) {
      const srcX0 = Math.floor((x * width) / targetW);
      const srcX1 = Math.max(srcX0 + 1, Math.floor(((x + 1) * width) / targetW));

      let sum = 0;
      let count = 0;
      for (let sy = srcY0; sy < srcY1; sy += 1) {
        for (let sx = srcX0; sx < srcX1; sx += 1) {
          const idx = (sy * width + sx) * 4;
          const r = rgba[idx];
          const g = rgba[idx + 1];
          const b = rgba[idx + 2];
          sum += 0.299 * r + 0.587 * g + 0.114 * b;
          count += 1;
        }
      }
      gray[y * targetW + x] = count > 0 ? sum / count : 0;
    }
  }

  let bits = 0n;
  let bitIndex = 63n;
  for (let y = 0; y < targetH; y += 1) {
    for (let x = 0; x < targetW - 1; x += 1) {
      const left = gray[y * targetW + x];
      const right = gray[y * targetW + x + 1];
      if (left > right) {
        bits |= 1n << bitIndex;
      }
      bitIndex -= 1n;
    }
  }
  return bits.toString(16).padStart(16, '0');
}

function computeHammingSimilarity(hashA, hashB) {
  if (!hashA || !hashB) return null;
  const aClean = String(hashA).trim().toLowerCase();
  const bClean = String(hashB).trim().toLowerCase();
  if (!/^[0-9a-f]{16}$/.test(aClean) || !/^[0-9a-f]{16}$/.test(bClean)) return null;

  let xor = BigInt(`0x${aClean}`) ^ BigInt(`0x${bClean}`);
  let diffBits = 0;
  while (xor > 0n) {
    if ((xor & 1n) === 1n) diffBits += 1;
    xor >>= 1n;
  }
  const similarity = (64 - diffBits) / 64;
  return {
    diffBits,
    similarity: Number(similarity.toFixed(4)),
    score100: Number((similarity * 100).toFixed(2)),
  };
}

/**
 * Pure-JS JPEG APP1 EXIF GPS & metadata parser (no external C++ addon required).
 */
function parseExifFromJpegBuffer(buffer) {
  const empty = {
    present: false,
    latitude: null,
    longitude: null,
    capturedAt: null,
    software: null,
  };
  if (!buffer || buffer.length < 24 || buffer[0] !== 0xff || buffer[1] !== 0xd8) {
    return empty;
  }

  let offset = 2;
  while (offset + 4 < buffer.length) {
    if (buffer[offset] !== 0xff) break;
    const marker = buffer[offset + 1];
    if (marker === 0xda || marker === 0xd9) break; // SOS / EOI
    if (marker === 0x00 || (marker >= 0xd0 && marker <= 0xd7)) {
      offset += 2;
      continue;
    }
    const segLen = buffer.readUInt16BE(offset + 2);
    if (segLen < 2 || offset + 2 + segLen > buffer.length) break;

    if (marker === 0xe1 && buffer.slice(offset + 4, offset + 10).toString('ascii') === 'Exif\0\0') {
      const tiffStart = offset + 10;
      if (tiffStart + 8 >= buffer.length) break;
      const endian = buffer.slice(tiffStart, tiffStart + 2).toString('ascii');
      const little = endian === 'II';
      if (!little && endian !== 'MM') break;

      const u16 = (pos) => (little ? buffer.readUInt16LE(pos) : buffer.readUInt16BE(pos));
      const u32 = (pos) => (little ? buffer.readUInt32LE(pos) : buffer.readUInt32BE(pos));

      const readStr = (valOffset, count) => {
        const start = count <= 4 ? valOffset : tiffStart + u32(valOffset);
        if (start < 0 || start + count > buffer.length) return null;
        return buffer.slice(start, start + count).toString('ascii').replace(/\0+$/, '').trim() || null;
      };

      const readRationals3 = (valOffset, count) => {
        if (count < 3) return null;
        const start = tiffStart + u32(valOffset);
        if (start < 0 || start + 24 > buffer.length) return null;
        const vals = [];
        for (let i = 0; i < 3; i += 1) {
          const num = u32(start + i * 8);
          const den = u32(start + i * 8 + 4);
          if (den === 0) return null;
          vals.push(num / den);
        }
        return vals[0] + vals[1] / 60 + vals[2] / 3600;
      };

      const ifd0Offset = u32(tiffStart + 4);
      const ifd0Pos = tiffStart + ifd0Offset;
      if (ifd0Pos + 2 > buffer.length) break;
      const entries = u16(ifd0Pos);

      let gpsIfdOffset = null;
      let exifIfdOffset = null;
      let software = null;
      let dateTime = null;

      for (let i = 0; i < entries; i += 1) {
        const entPos = ifd0Pos + 2 + i * 12;
        if (entPos + 12 > buffer.length) break;
        const tag = u16(entPos);
        const count = u32(entPos + 4);
        const valOff = entPos + 8;
        if (tag === 0x8825) gpsIfdOffset = u32(valOff);
        else if (tag === 0x8769) exifIfdOffset = u32(valOff);
        else if (tag === 0x0131) software = readStr(valOff, count);
        else if (tag === 0x0132) dateTime = readStr(valOff, count);
      }

      if (exifIfdOffset !== null) {
        const exifPos = tiffStart + exifIfdOffset;
        if (exifPos + 2 <= buffer.length) {
          const exCount = u16(exifPos);
          for (let i = 0; i < exCount; i += 1) {
            const entPos = exifPos + 2 + i * 12;
            if (entPos + 12 > buffer.length) break;
            if (u16(entPos) === 0x9003) {
              dateTime = readStr(entPos + 8, u32(entPos + 4)) || dateTime;
            }
          }
        }
      }

      let lat = null;
      let latRef = 'N';
      let lng = null;
      let lngRef = 'E';

      if (gpsIfdOffset !== null) {
        const gpsPos = tiffStart + gpsIfdOffset;
        if (gpsPos + 2 <= buffer.length) {
          const gCount = u16(gpsPos);
          for (let i = 0; i < gCount; i += 1) {
            const entPos = gpsPos + 2 + i * 12;
            if (entPos + 12 > buffer.length) break;
            const tag = u16(entPos);
            const count = u32(entPos + 4);
            const valOff = entPos + 8;
            if (tag === 0x0001) latRef = readStr(valOff, count) || 'N';
            else if (tag === 0x0002) lat = readRationals3(valOff, count);
            else if (tag === 0x0003) lngRef = readStr(valOff, count) || 'E';
            else if (tag === 0x0004) lng = readRationals3(valOff, count);
          }
        }
      }

      if (lat !== null && lng !== null) {
        if (latRef.toUpperCase() === 'S') lat = -Math.abs(lat);
        if (lngRef.toUpperCase() === 'W') lng = -Math.abs(lng);
      } else {
        lat = null;
        lng = null;
      }

      let parsedDate = null;
      if (dateTime) {
        const m = dateTime.match(/^(\d{4}):(\d{2}):(\d{2})\s+(\d{2}):(\d{2}):(\d{2})$/);
        if (m) {
          const iso = `${m[1]}-${m[2]}-${m[3]}T${m[4]}:${m[5]}:${m[6]}Z`;
          if (!Number.isNaN(new Date(iso).getTime())) parsedDate = iso;
        }
      }

      return {
        present: Boolean(lat !== null || software || parsedDate),
        latitude: lat !== null ? Number(lat.toFixed(7)) : null,
        longitude: lng !== null ? Number(lng.toFixed(7)) : null,
        capturedAt: parsedDate,
        software,
      };
    }

    offset += 2 + segLen;
  }

  return empty;
}

/**
 * Utility used in controlled demo/testing scenarios to embed valid EXIF GPS APP1
 * metadata into an existing downloaded JPEG without modifying image pixels.
 */
function embedExifGpsInJpegBuffer(jpegBuffer, latitude, longitude, software = null) {
  if (!jpegBuffer || jpegBuffer[0] !== 0xff || jpegBuffer[1] !== 0xd8) {
    throw new Error('Input must be a valid JPEG buffer.');
  }

  const toDms = (deg) => {
    const abs = Math.abs(deg);
    const d = Math.floor(abs);
    const mFloat = (abs - d) * 60;
    const m = Math.floor(mFloat);
    const s = Math.round((mFloat - m) * 60 * 100);
    return [
      [d, 1],
      [m, 1],
      [s, 100],
    ];
  };

  const parts = [];
  const pushU16 = (b, v) => b.writeUInt16BE(v, 0);
  const pushU32 = (b, v) => b.writeUInt32BE(v, 0);

  // Build TIFF Big Endian ("MM")
  const swBytes = software ? Buffer.from(`${software}\0`, 'ascii') : null;
  const ifd0EntryCount = swBytes ? 2 : 1;
  const tiffHeaderSize = 8;
  const ifd0Size = 2 + ifd0EntryCount * 12 + 4;
  const swOffset = tiffHeaderSize + ifd0Size;
  const swPaddedLen = swBytes && swBytes.length > 4 ? swBytes.length : 0;
  const gpsIfdOffset = swOffset + swPaddedLen;
  const gpsEntryCount = 4;
  const gpsIfdSize = 2 + gpsEntryCount * 12 + 4;
  const latDataOffset = gpsIfdOffset + gpsIfdSize;
  const lngDataOffset = latDataOffset + 24;
  const totalTiffLen = lngDataOffset + 24;

  const tiff = Buffer.alloc(totalTiffLen, 0);
  tiff.write('MM', 0, 'ascii');
  tiff.writeUInt16BE(42, 2);
  tiff.writeUInt32BE(tiffHeaderSize, 4);

  // IFD0
  tiff.writeUInt16BE(ifd0EntryCount, tiffHeaderSize);
  let cursor = tiffHeaderSize + 2;
  const writeEntry = (tag, type, count, valOrOff, inlineBytes = null) => {
    tiff.writeUInt16BE(tag, cursor);
    tiff.writeUInt16BE(type, cursor + 2);
    tiff.writeUInt32BE(count, cursor + 4);
    if (inlineBytes) {
      inlineBytes.copy(tiff, cursor + 8, 0, Math.min(4, inlineBytes.length));
    } else {
      tiff.writeUInt32BE(valOrOff, cursor + 8);
    }
    cursor += 12;
  };

  if (swBytes) {
    if (swBytes.length <= 4) {
      writeEntry(0x0131, 2, swBytes.length, 0, swBytes);
    } else {
      writeEntry(0x0131, 2, swBytes.length, swOffset);
      swBytes.copy(tiff, swOffset);
    }
  }
  writeEntry(0x8825, 4, 1, gpsIfdOffset);
  tiff.writeUInt32BE(0, cursor); // next IFD

  // GPS IFD
  tiff.writeUInt16BE(gpsEntryCount, gpsIfdOffset);
  cursor = gpsIfdOffset + 2;
  const latRef = Buffer.from(latitude >= 0 ? 'N\0\0\0' : 'S\0\0\0', 'ascii');
  const lngRef = Buffer.from(longitude >= 0 ? 'E\0\0\0' : 'W\0\0\0', 'ascii');
  writeEntry(0x0001, 2, 2, 0, latRef);
  writeEntry(0x0002, 5, 3, latDataOffset);
  writeEntry(0x0003, 2, 2, 0, lngRef);
  writeEntry(0x0004, 5, 3, lngDataOffset);
  tiff.writeUInt32BE(0, cursor);

  const writeRat3 = (pos, dms) => {
    for (let i = 0; i < 3; i += 1) {
      tiff.writeUInt32BE(dms[i][0], pos + i * 8);
      tiff.writeUInt32BE(dms[i][1], pos + i * 8 + 4);
    }
  };
  writeRat3(latDataOffset, toDms(latitude));
  writeRat3(lngDataOffset, toDms(longitude));

  const exifPrefix = Buffer.from('Exif\0\0', 'ascii');
  const app1Header = Buffer.alloc(4);
  app1Header.writeUInt16BE(0xffe1, 0);
  app1Header.writeUInt16BE(2 + exifPrefix.length + tiff.length, 2);

  // Insert right after SOI (FF D8), replacing no scan data
  return Buffer.concat([jpegBuffer.slice(0, 2), app1Header, exifPrefix, tiff, jpegBuffer.slice(2)]);
}

async function analyzeImageFile(filePath) {
  if (!filePath || !fs.existsSync(filePath)) {
    return null;
  }
  const buffer = await fsp.readFile(filePath);
  return analyzeImageBuffer(buffer);
}

function analyzeImageBuffer(buffer) {
  if (!buffer || buffer.length === 0) return null;
  const sha256 = computeFileSha256(buffer);
  const pixels = decodeImagePixels(buffer);
  const phash = pixels ? computeDHashFromPixels(pixels.width, pixels.height, pixels.data) : null;
  const exif = parseExifFromJpegBuffer(buffer);

  let quality = 'good';
  if (!pixels) {
    quality = 'unreadable';
  } else if (pixels.width < 120 || pixels.height < 120 || buffer.length < 3072) {
    quality = 'low_resolution';
  }

  return {
    sha256,
    phash,
    width: pixels?.width || null,
    height: pixels?.height || null,
    sizeBytes: buffer.length,
    quality,
    exif,
  };
}

module.exports = {
  computeFileSha256,
  computeDHashFromPixels,
  computeHammingSimilarity,
  parseExifFromJpegBuffer,
  embedExifGpsInJpegBuffer,
  analyzeImageFile,
  analyzeImageBuffer,
};
