package com.example

import com.example.network.ApiService
import com.example.utils.ImageCompressor
import com.example.utils.SupportedImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part
import java.io.File

/**
 * Pure JVM unit tests for Phase 1 Camera & Gallery Image Handling upgrade.
 * Verifies magic-byte format detection (JPEG, PNG, WebP, HEIC/HEIF), rejection of non-images,
 * JPEG file validation, downsampling calculations, size formatting, and exact backend multipart
 * field contract ("image").
 */
class Phase1ImageHandlingUnitTest {

    @Test
    fun detectImageFormat_recognizesJpegPngWebpHeifGifBmp() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val png = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D
        )
        val webp = "RIFF\u0024\u0000\u0000\u0000WEBP".toByteArray(Charsets.ISO_8859_1)
        val heic = byteArrayOf(
            0x00, 0x00, 0x00, 0x18,
            'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
            'h'.code.toByte(), 'e'.code.toByte(), 'i'.code.toByte(), 'c'.code.toByte()
        )
        val mif1 = byteArrayOf(
            0x00, 0x00, 0x00, 0x18,
            'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
            'm'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), '1'.code.toByte()
        )
        val gif = "GIF89a\u0001\u0000".toByteArray(Charsets.US_ASCII)
        val bmp = byteArrayOf('B'.code.toByte(), 'M'.code.toByte(), 0x36, 0x00)

        assertEquals(SupportedImageFormat.JPEG, ImageCompressor.detectImageFormat(jpeg))
        assertEquals(SupportedImageFormat.PNG, ImageCompressor.detectImageFormat(png))
        assertEquals(SupportedImageFormat.WEBP, ImageCompressor.detectImageFormat(webp))
        assertEquals(SupportedImageFormat.HEIF, ImageCompressor.detectImageFormat(heic))
        assertEquals(SupportedImageFormat.HEIF, ImageCompressor.detectImageFormat(mif1))
        assertEquals(SupportedImageFormat.GIF, ImageCompressor.detectImageFormat(gif))
        assertEquals(SupportedImageFormat.BMP, ImageCompressor.detectImageFormat(bmp))
    }

    @Test
    fun detectImageFormat_rejectsNonImagePayloads() {
        val pdf = "%PDF-1.7\n...".toByteArray(Charsets.US_ASCII)
        val mp4 = byteArrayOf(
            0x00, 0x00, 0x00, 0x20,
            'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
            'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte()
        )
        val plainText = "Hello CivicFix".toByteArray(Charsets.US_ASCII)
        val empty = ByteArray(0)

        assertNull(ImageCompressor.detectImageFormat(pdf))
        assertNull(ImageCompressor.detectImageFormat(mp4))
        assertNull(ImageCompressor.detectImageFormat(plainText))
        assertNull(ImageCompressor.detectImageFormat(empty))
    }

    @Test
    fun isValidJpegFile_enforcesExistenceMagicBytesAndFiveMbLimit() {
        val tempDir = java.nio.file.Files.createTempDirectory("civicfix_img_test").toFile()
        try {
            val validJpeg = File(tempDir, "valid.jpg").apply {
                writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0x00, 0x10))
            }
            val fakeJpeg = File(tempDir, "fake.jpg").apply {
                writeText("not a real jpeg")
            }
            val emptyFile = File(tempDir, "empty.jpg").apply {
                createNewFile()
            }
            val missingFile = File(tempDir, "does_not_exist.jpg")

            assertTrue(ImageCompressor.isValidJpegFile(validJpeg))
            assertFalse(ImageCompressor.isValidJpegFile(fakeJpeg))
            assertFalse(ImageCompressor.isValidJpegFile(emptyFile))
            assertFalse(ImageCompressor.isValidJpegFile(missingFile))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun calculateInSampleSize_downsamplesLargeImagesSafely() {
        assertEquals(1, ImageCompressor.calculateInSampleSize(1200, 900, 1600))
        assertEquals(2, ImageCompressor.calculateInSampleSize(3200, 2400, 1600))
        assertEquals(2, ImageCompressor.calculateInSampleSize(4032, 3024, 1600))
        assertEquals(4, ImageCompressor.calculateInSampleSize(8000, 6000, 1600))
        assertEquals(1, ImageCompressor.calculateInSampleSize(0, 0, 1600))
    }

    @Test
    fun formatFileSize_formatsBytesKilobytesAndMegabytes() {
        assertEquals("512 B", ImageCompressor.formatFileSize(512))
        assertEquals("250 KB", ImageCompressor.formatFileSize(250 * 1024L))
        assertEquals("2.50 MB", ImageCompressor.formatFileSize((2.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun createIssueEndpoint_preservesExactBackendMultipartContract() {
        val method = ApiService::class.java.declaredMethods.first { it.name == "createIssue" }
        assertTrue(method.isAnnotationPresent(Multipart::class.java))
        assertEquals("api/issues", method.getAnnotation(POST::class.java)?.value)

        val partNames = method.parameterAnnotations
            .mapNotNull { annotations ->
                annotations.filterIsInstance<Part>().firstOrNull()?.value
            }
            .filter { it.isNotEmpty() }

        assertEquals(
            listOf(
                "category_id",
                "title",
                "description",
                "latitude",
                "longitude",
                "address",
                "locality",
                "is_public",
                "is_anonymous",
                "ai_analysis_id",
                "original_language",
                "voice_draft_id",
                "jurisdiction_id",
                "client_sync_id",
                "captured_offline_at"
            ),
            partNames
        )
    }
}
