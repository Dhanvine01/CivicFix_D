package com.example.utils

import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.util.Locale

/**
 * Feature 11: Multilingual Support (English + Kannada) using AndroidX AppCompat per-app locales.
 * Preserves citizen-entered complaint text untouched and persists the UI language tag cleanly.
 */
object LocaleHelper {

    const val LANG_ENGLISH = "en"
    const val LANG_KANNADA = "kn"

    const val VOICE_ENGLISH = "en-IN"
    const val VOICE_KANNADA = "kn-IN"

    fun normalizeLanguageTag(raw: String?): String {
        val cleaned = raw?.trim()?.lowercase(Locale.US).orEmpty()
        return if (cleaned == LANG_KANNADA || cleaned.startsWith("kn-") || cleaned.startsWith("kn_")) {
            LANG_KANNADA
        } else {
            LANG_ENGLISH
        }
    }

    fun applyLanguage(tag: String) {
        val normalized = normalizeLanguageTag(tag)
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(normalized))
    }

    fun getVoiceLocaleForAppLanguage(appLanguageTag: String?): String {
        return if (normalizeLanguageTag(appLanguageTag) == LANG_KANNADA) {
            VOICE_KANNADA
        } else {
            VOICE_ENGLISH
        }
    }

    fun getDisplayLabel(languageTag: String?): String {
        return if (normalizeLanguageTag(languageTag) == LANG_KANNADA) {
            "ಕನ್ನಡ (Kannada)"
        } else {
            "English"
        }
    }
}
