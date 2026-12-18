package com.example.utils

import java.net.URI

/**
 * Input validation rules aligned strictly with backend/utils/validators.js.
 */
object ValidationUtils {
    private val EMAIL_REGEX = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
    private val PHONE_REGEX = Regex("^[0-9+\\-\\s()]+$")

    fun isValidName(name: String): Boolean {
        val trimmed = name.trim()
        return trimmed.length in 2..120
    }

    fun isValidEmail(email: String): Boolean {
        val trimmed = email.trim()
        return trimmed.isNotEmpty() && trimmed.length <= 255 && EMAIL_REGEX.matches(trimmed)
    }

    fun isValidPassword(password: String): Boolean {
        return password.length in 8..128
    }

    fun isValidOptionalPhone(phone: String?): Boolean {
        val trimmed = phone?.trim().orEmpty()
        if (trimmed.isEmpty()) return true
        return trimmed.length in 7..20 && PHONE_REGEX.matches(trimmed)
    }

    fun isValidBaseUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        val normalized = SessionManager.normalizeBaseUrl(trimmed)
        return try {
            val uri = URI(normalized)
            val schemeValid = uri.scheme.equals("http", ignoreCase = true) ||
                uri.scheme.equals("https", ignoreCase = true)
            val hostValid = !uri.host.isNullOrBlank()
            schemeValid && hostValid
        } catch (_: Exception) {
            false
        }
    }

    fun isValidIssueTitle(title: String): Boolean {
        val trimmed = title.trim()
        return trimmed.length in 5..200
    }

    fun isValidIssueDescription(description: String): Boolean {
        val trimmed = description.trim()
        return trimmed.length in 10..5000
    }

    fun isValidAddress(address: String): Boolean {
        val trimmed = address.trim()
        return trimmed.length in 3..500
    }

    /**
     * Ensures real, finite GPS coordinates within WGS-84 bounds and rejects uninitialized (0.0, 0.0).
     */
    fun isValidCoordinates(latitude: Double?, longitude: Double?): Boolean {
        if (latitude == null || longitude == null) return false
        if (!latitude.isFinite() || !longitude.isFinite()) return false
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return false
        if (kotlin.math.abs(latitude) < 1e-6 && kotlin.math.abs(longitude) < 1e-6) return false
        return true
    }
}
