package com.example.utils

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Formats ISO-8601 UTC timestamps returned by PostgreSQL/Express into readable local dates.
 */
object DateFormatter {
    private val inputPatterns = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
        "yyyy-MM-dd'T'HH:mm:ssXXX"
    )

    fun formatDateTime(isoTimestamp: String?): String {
        if (isoTimestamp.isNullOrBlank()) return "—"
        val parsed = parseIso(isoTimestamp) ?: return isoTimestamp
        val out = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault())
        out.timeZone = TimeZone.getDefault()
        return out.format(parsed)
    }

    fun formatDateOnly(isoTimestamp: String?): String {
        if (isoTimestamp.isNullOrBlank()) return "—"
        val parsed = parseIso(isoTimestamp) ?: return isoTimestamp
        val out = SimpleDateFormat("dd MMM yyyy", Locale.getDefault())
        out.timeZone = TimeZone.getDefault()
        return out.format(parsed)
    }

    fun formatDate(isoTimestamp: String?): String = formatDateOnly(isoTimestamp)

    fun formatRelativeOrDate(isoTimestamp: String?): String {
        if (isoTimestamp.isNullOrBlank()) return "—"
        val parsed = parseIso(isoTimestamp) ?: return isoTimestamp
        val diffMs = System.currentTimeMillis() - parsed.time
        val minutes = diffMs / 60_000L
        return when {
            minutes < 1L -> "Just now"
            minutes < 60L -> "${minutes}m ago"
            minutes < 24L * 60L -> "${minutes / 60L}h ago"
            minutes < 7L * 24L * 60L -> "${minutes / (24L * 60L)}d ago"
            else -> formatDateOnly(isoTimestamp)
        }
    }

    private fun parseIso(raw: String): java.util.Date? {
        for (pattern in inputPatterns) {
            try {
                val sdf = SimpleDateFormat(pattern, Locale.US)
                sdf.timeZone = TimeZone.getTimeZone("UTC")
                val date = sdf.parse(raw)
                if (date != null) return date
            } catch (_: Exception) {
                // Try next ISO-8601 pattern
            }
        }
        return null
    }
}
