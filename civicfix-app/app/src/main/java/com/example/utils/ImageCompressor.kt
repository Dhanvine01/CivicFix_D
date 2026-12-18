package com.example.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

data class CompressedImageResult(
    val file: File,
    val sizeBytes: Long,
    val width: Int,
    val height: Int
)

internal enum class SupportedImageFormat {
    JPEG,
    PNG,
    WEBP,
    HEIF,
    BMP,
    GIF
}

/**
 * Reliable, EXIF-safe image reader and JPEG compressor for Camera captures and Gallery/Photo Picker URIs.
 *
 * Key reliability guarantees:
 * 1. Opens any content:// URI at most ONCE via ContentResolver (with AssetFileDescriptor fallback) and
 *    copies it into a private cache staging file so transient Photo Picker / cloud provider URIs never fail
 *    on repeated opens or non-seekable EXIF reads.
 * 2. Validates magic bytes to reject non-images early.
 * 3. Uses ImageDecoder on Android 9+ (native JPEG/PNG/WebP/HEIC + automatic EXIF orientation) with a
 *    local-file BitmapFactory + ExifInterface fallback for API 24-27 and edge-case OEM decoders.
 * 4. Composites transparent PNG/WebP images onto an opaque white background prior to JPEG encoding.
 * 5. Enforces valid JPEG magic bytes (FF D8 FF) and size strictly under the backend's 5 MB upload ceiling.
 */
object ImageCompressor {

    private const val MAX_DIMENSION_PX = 1600
    private const val TARGET_MAX_BYTES = 4_500_000L // Safe ceiling below backend's 5 MB hard limit
    internal const val HARD_MAX_BYTES = 5_000_000L
    private const val MAX_STAGED_INPUT_BYTES = 50L * 1024L * 1024L // 50 MB raw stream safeguard

    fun createTempCameraFile(context: Context): File {
        val cameraDir = File(context.cacheDir, "camera").apply { mkdirs() }
        val uniqueSuffix = UUID.randomUUID().toString().take(8)
        return File(cameraDir, "capture_${System.currentTimeMillis()}_$uniqueSuffix.jpg")
    }

    /**
     * Copies a content:// or file:// URI once into private app cache, then decodes, orients, and
     * compresses it into a valid JPEG under 5 MB.
     */
    suspend fun compressToJpeg(context: Context, sourceUri: Uri): CompressedImageResult =
        withContext(Dispatchers.IO) {
            val stagedFile = stageUriToTempFile(context, sourceUri)
            try {
                compressFileToJpegInternal(context, stagedFile)
            } finally {
                runCatching { stagedFile.delete() }
            }
        }

    /**
     * Directly compresses a local file (e.g., from TakePicture camera capture) without round-tripping
     * through FileProvider/ContentResolver.
     */
    suspend fun compressFileToJpeg(
        context: Context,
        sourceFile: File,
        deleteSourceAfter: Boolean = false
    ): CompressedImageResult = withContext(Dispatchers.IO) {
        try {
            if (!sourceFile.exists() || sourceFile.length() <= 0L) {
                throw IOException("Captured photo file is empty or missing. Please try again.")
            }
            compressFileToJpegInternal(context, sourceFile)
        } finally {
            if (deleteSourceAfter) {
                runCatching { sourceFile.delete() }
            }
        }
    }

    /**
     * Checks that a local file exists, is non-empty, within the 5 MB limit, and starts with JPEG magic bytes.
     */
    fun isValidJpegFile(file: File): Boolean {
        if (!file.exists() || file.length() !in 1..HARD_MAX_BYTES) return false
        return try {
            val header = readHeaderBytes(file)
            detectImageFormat(header) == SupportedImageFormat.JPEG
        } catch (_: Exception) {
            false
        }
    }

    fun formatFileSize(bytes: Long): String {
        return when {
            bytes >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
            bytes >= 1024L -> "${(bytes / 1024.0).roundToInt()} KB"
            else -> "$bytes B"
        }
    }

    internal fun calculateInSampleSize(width: Int, height: Int, maxEdge: Int): Int {
        if (width <= 0 || height <= 0 || maxEdge <= 0) return 1
        var inSampleSize = 1
        var longest = max(width, height)
        while (longest / 2 >= maxEdge) {
            inSampleSize *= 2
            longest /= 2
        }
        return inSampleSize
    }

    internal fun detectImageFormat(header: ByteArray): SupportedImageFormat? {
        if (header.size < 3) return null

        // JPEG: FF D8 FF
        if (header[0] == 0xFF.toByte() &&
            header[1] == 0xD8.toByte() &&
            header[2] == 0xFF.toByte()
        ) {
            return SupportedImageFormat.JPEG
        }

        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (header.size >= 8 &&
            header[0] == 0x89.toByte() &&
            header[1] == 0x50.toByte() &&
            header[2] == 0x4E.toByte() &&
            header[3] == 0x47.toByte() &&
            header[4] == 0x0D.toByte() &&
            header[5] == 0x0A.toByte() &&
            header[6] == 0x1A.toByte() &&
            header[7] == 0x0A.toByte()
        ) {
            return SupportedImageFormat.PNG
        }

        // WebP: RIFF....WEBP
        if (header.size >= 12 &&
            header[0] == 'R'.code.toByte() &&
            header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() &&
            header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() &&
            header[9] == 'E'.code.toByte() &&
            header[10] == 'B'.code.toByte() &&
            header[11] == 'P'.code.toByte()
        ) {
            return SupportedImageFormat.WEBP
        }

        // HEIC / HEIF / AVIF: ISO BMFF box "....ftyp<brand>"
        if (header.size >= 12 &&
            header[4] == 'f'.code.toByte() &&
            header[5] == 't'.code.toByte() &&
            header[6] == 'y'.code.toByte() &&
            header[7] == 'p'.code.toByte()
        ) {
            val brand = String(header, 8, 4, Charsets.US_ASCII).lowercase(Locale.US)
            if (brand in setOf("heic", "heix", "hevc", "hevx", "mif1", "msf1", "avif", "avis")) {
                return SupportedImageFormat.HEIF
            }
        }

        // GIF: GIF87a / GIF89a
        if (header.size >= 6 &&
            header[0] == 'G'.code.toByte() &&
            header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() &&
            header[3] == '8'.code.toByte() &&
            (header[4] == '7'.code.toByte() || header[4] == '9'.code.toByte()) &&
            header[5] == 'a'.code.toByte()
        ) {
            return SupportedImageFormat.GIF
        }

        // BMP: BM
        if (header[0] == 'B'.code.toByte() && header[1] == 'M'.code.toByte()) {
            return SupportedImageFormat.BMP
        }

        return null
    }

    private fun stageUriToTempFile(context: Context, sourceUri: Uri): File {
        val stagedDir = File(context.cacheDir, "staged_uploads").apply { mkdirs() }
        val stagedFile = File(
            stagedDir,
            "stage_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.tmp"
        )

        val inputStream = openUriInputStream(context, sourceUri)
            ?: throw IOException("Unable to open the selected image. Please try choosing it again.")

        var totalBytes = 0L
        try {
            inputStream.use { input ->
                FileOutputStream(stagedFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        totalBytes += read
                        if (totalBytes > MAX_STAGED_INPUT_BYTES) {
                            throw IOException("Selected image file is too large to process (max 50 MB raw).")
                        }
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            }
        } catch (e: IOException) {
            runCatching { stagedFile.delete() }
            throw e
        } catch (e: SecurityException) {
            runCatching { stagedFile.delete() }
            throw IOException("Permission to read the selected image expired. Please choose the photo again.", e)
        } catch (e: Exception) {
            runCatching { stagedFile.delete() }
            throw IOException("Failed to read the selected image from storage.", e)
        }

        if (totalBytes <= 0L || !stagedFile.exists() || stagedFile.length() <= 0L) {
            runCatching { stagedFile.delete() }
            throw IOException("Selected image is empty or could not be downloaded from cloud storage.")
        }

        return stagedFile
    }

    private fun openUriInputStream(context: Context, uri: Uri): InputStream? {
        if ("file".equals(uri.scheme, ignoreCase = true)) {
            val path = uri.path ?: return null
            val localFile = File(path)
            return if (localFile.exists() && localFile.canRead()) FileInputStream(localFile) else null
        }

        val resolver = context.contentResolver
        try {
            resolver.openInputStream(uri)?.let { return it }
        } catch (se: SecurityException) {
            throw IOException("Access to the selected image was denied. Please pick the photo again.", se)
        } catch (_: Exception) {
            // Fall through to openAssetFileDescriptor fallback
        }

        return try {
            resolver.openAssetFileDescriptor(uri, "r")?.createInputStream()
        } catch (se: SecurityException) {
            throw IOException("Access to the selected image was denied. Please pick the photo again.", se)
        } catch (_: Exception) {
            null
        }
    }

    private fun compressFileToJpegInternal(context: Context, sourceFile: File): CompressedImageResult {
        val header = readHeaderBytes(sourceFile)
        val detectedFormat = detectImageFormat(header)
            ?: throw IOException("Unsupported file format. Please select a JPEG, PNG, WebP, or HEIC photo.")

        var bitmap = decodeLocalImage(sourceFile, detectedFormat)
            ?: throw IOException("Unable to decode the selected image. The file may be corrupted or unsupported.")

        try {
            // Flatten transparency (PNG/WebP) onto white background so JPEG never turns alpha black
            if (bitmap.hasAlpha()) {
                bitmap = flattenAlphaOntoWhite(bitmap)
            }

            // Ensure longest side does not exceed MAX_DIMENSION_PX
            bitmap = scaleDownIfNeeded(bitmap, MAX_DIMENSION_PX)

            val uploadsDir = File(context.cacheDir, "uploads").apply { mkdirs() }
            val uniqueSuffix = UUID.randomUUID().toString().take(8)
            val outputFile = File(uploadsDir, "issue_upload_${System.currentTimeMillis()}_$uniqueSuffix.jpg")

            val qualitySteps = intArrayOf(88, 82, 74, 66, 58, 50, 42)
            var finalSize = Long.MAX_VALUE

            for (quality in qualitySteps) {
                writeJpeg(bitmap, outputFile, quality)
                finalSize = outputFile.length()
                if (finalSize in 1..TARGET_MAX_BYTES) {
                    break
                }
            }

            if (finalSize > TARGET_MAX_BYTES) {
                bitmap = scaleDownIfNeeded(bitmap, 1080)
                writeJpeg(bitmap, outputFile, 72)
                finalSize = outputFile.length()
            }

            if (finalSize > TARGET_MAX_BYTES) {
                bitmap = scaleDownIfNeeded(bitmap, 800)
                writeJpeg(bitmap, outputFile, 65)
                finalSize = outputFile.length()
            }

            if (finalSize <= 0L || finalSize > HARD_MAX_BYTES || !isValidJpegFile(outputFile)) {
                runCatching { outputFile.delete() }
                throw IOException("Image remains larger than the 5 MB upload limit after compression.")
            }

            // Preserve EXIF GPS & capture timestamp metadata for backend location-consistency verification
            copyExifGpsAndTimestamp(sourceFile, outputFile)

            return CompressedImageResult(
                file = outputFile,
                sizeBytes = outputFile.length(),
                width = bitmap.width,
                height = bitmap.height
            )
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    private fun copyExifGpsAndTimestamp(sourceFile: File, destFile: File) {
        runCatching {
            val srcExif = ExifInterface(sourceFile.absolutePath)
            val destExif = ExifInterface(destFile.absolutePath)
            val tags = listOf(
                ExifInterface.TAG_GPS_LATITUDE,
                ExifInterface.TAG_GPS_LATITUDE_REF,
                ExifInterface.TAG_GPS_LONGITUDE,
                ExifInterface.TAG_GPS_LONGITUDE_REF,
                ExifInterface.TAG_DATETIME_ORIGINAL
            )
            var copiedAny = false
            tags.forEach { tag ->
                val v = srcExif.getAttribute(tag)
                if (!v.isNullOrBlank()) {
                    destExif.setAttribute(tag, v)
                    copiedAny = true
                }
            }
            if (copiedAny) {
                destExif.saveAttributes()
            }
        }
    }

    private fun decodeLocalImage(file: File, format: SupportedImageFormat): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val source = ImageDecoder.createSource(file)
                return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                    val srcW = info.size.width
                    val srcH = info.size.height
                    val longest = max(srcW, srcH)
                    if (longest > MAX_DIMENSION_PX) {
                        val ratio = MAX_DIMENSION_PX.toFloat() / longest.toFloat()
                        val targetW = max(1, (srcW * ratio).roundToInt())
                        val targetH = max(1, (srcH * ratio).roundToInt())
                        decoder.setTargetSize(targetW, targetH)
                    }
                }
            } catch (_: Throwable) {
                // Fall back to BitmapFactory + ExifInterface below
                if (format == SupportedImageFormat.HEIF) {
                    // Continue trying BitmapFactory as some devices register HEIF codec in Skia
                }
            }
        }

        val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOptions)
        if (boundsOptions.outWidth <= 0 || boundsOptions.outHeight <= 0) {
            return null
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(
                boundsOptions.outWidth,
                boundsOptions.outHeight,
                MAX_DIMENSION_PX
            )
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOptions) ?: return null
        val orientation = readExifOrientationFromFile(file)
        return applyExifTransform(decoded, orientation)
    }

    private fun readHeaderBytes(file: File): ByteArray {
        val header = ByteArray(16)
        val bytesRead = FileInputStream(file).use { input ->
            input.read(header)
        }
        return if (bytesRead <= 0) ByteArray(0) else header.copyOf(bytesRead)
    }

    private fun readExifOrientationFromFile(file: File): Int {
        return try {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
    }

    private fun flattenAlphaOntoWhite(source: Bitmap): Bitmap {
        val opaque = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(opaque)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(source, 0f, 0f, null)
        if (opaque !== source) {
            source.recycle()
        }
        return opaque
    }

    private fun writeJpeg(bitmap: Bitmap, destination: File, quality: Int) {
        FileOutputStream(destination).use { out ->
            val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (!ok) throw IOException("Failed to encode JPEG image.")
            out.flush()
        }
    }

    private fun applyExifTransform(source: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
            else -> return source
        }
        val transformed = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        if (transformed !== source) {
            source.recycle()
        }
        return transformed
    }

    private fun scaleDownIfNeeded(source: Bitmap, maxEdge: Int): Bitmap {
        val longest = max(source.width, source.height)
        if (longest <= maxEdge) return source
        val ratio = maxEdge.toFloat() / longest.toFloat()
        val targetW = max(1, (source.width * ratio).roundToInt())
        val targetH = max(1, (source.height * ratio).roundToInt())
        val scaled = Bitmap.createScaledBitmap(source, targetW, targetH, true)
        if (scaled !== source) {
            source.recycle()
        }
        return scaled
    }
}
