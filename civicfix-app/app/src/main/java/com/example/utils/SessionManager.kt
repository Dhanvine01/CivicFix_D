package com.example.utils

import android.content.Context
import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatDelegate
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.example.BuildConfig
import com.example.models.User
import com.example.models.UserDepartmentInfo
import java.security.GeneralSecurityException

/**
 * Manages JWT authentication tokens and cached user session data (including V2.1 department binding)
 * using Android Keystore-backed EncryptedSharedPreferences (AES-256-GCM), plus user-configurable
 * backend Base URL settings.
 */
class SessionManager(private val appContext: Context) {

    private val securePrefs: SharedPreferences by lazy { createEncryptedPrefs(appContext) }
    private val configPrefs: SharedPreferences by lazy {
        appContext.getSharedPreferences(CONFIG_PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun createEncryptedPrefs(context: Context): SharedPreferences {
        return try {
            buildEncryptedPrefs(context)
        } catch (_: GeneralSecurityException) {
            context.deleteSharedPreferences(SECURE_PREFS_NAME)
            buildEncryptedPrefs(context)
        } catch (_: Exception) {
            context.deleteSharedPreferences(SECURE_PREFS_NAME)
            buildEncryptedPrefs(context)
        }
    }

    private fun buildEncryptedPrefs(context: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            SECURE_PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun saveSession(token: String, user: User) {
        securePrefs.edit()
            .putString(KEY_JWT_TOKEN, token)
            .putInt(KEY_USER_ID, user.id)
            .putString(KEY_USER_NAME, user.name)
            .putString(KEY_USER_EMAIL, user.email)
            .putString(KEY_USER_PHONE, user.phone ?: "")
            .putString(KEY_USER_ROLE, user.role)
            .putBoolean(KEY_USER_ACTIVE, user.isActive)
            .putInt(KEY_USER_DEPT_ID, user.departmentId ?: user.department?.id ?: -1)
            .putString(KEY_USER_DEPT_NAME, user.department?.name ?: "")
            .putString(KEY_USER_DEPT_CODE, user.department?.code ?: "")
            .apply()
    }

    fun updateCachedUser(user: User) {
        securePrefs.edit()
            .putInt(KEY_USER_ID, user.id)
            .putString(KEY_USER_NAME, user.name)
            .putString(KEY_USER_EMAIL, user.email)
            .putString(KEY_USER_PHONE, user.phone ?: "")
            .putString(KEY_USER_ROLE, user.role)
            .putBoolean(KEY_USER_ACTIVE, user.isActive)
            .putInt(KEY_USER_DEPT_ID, user.departmentId ?: user.department?.id ?: -1)
            .putString(KEY_USER_DEPT_NAME, user.department?.name ?: "")
            .putString(KEY_USER_DEPT_CODE, user.department?.code ?: "")
            .apply()
    }

    fun getToken(): String? {
        val token = securePrefs.getString(KEY_JWT_TOKEN, null)
        return token?.takeIf { it.isNotBlank() }
    }

    fun isLoggedIn(): Boolean = getToken() != null

    fun getCachedUser(): User? {
        val id = securePrefs.getInt(KEY_USER_ID, -1)
        val name = securePrefs.getString(KEY_USER_NAME, null)
        val email = securePrefs.getString(KEY_USER_EMAIL, null)
        val role = securePrefs.getString(KEY_USER_ROLE, null)
        if (id <= 0 || name.isNullOrBlank() || email.isNullOrBlank() || role.isNullOrBlank()) {
            return null
        }
        val phone = securePrefs.getString(KEY_USER_PHONE, null)?.takeIf { it.isNotBlank() }
        val deptId = securePrefs.getInt(KEY_USER_DEPT_ID, -1).takeIf { it > 0 }
        val deptName = securePrefs.getString(KEY_USER_DEPT_NAME, null)?.takeIf { it.isNotBlank() }
        val deptCode = securePrefs.getString(KEY_USER_DEPT_CODE, null)?.takeIf { it.isNotBlank() }
        val deptInfo = if (deptId != null && deptName != null) {
            UserDepartmentInfo(id = deptId, name = deptName, code = deptCode)
        } else {
            null
        }
        return User(
            id = id,
            name = name,
            email = email,
            phone = phone,
            role = role,
            isActive = securePrefs.getBoolean(KEY_USER_ACTIVE, true),
            departmentId = deptId,
            department = deptInfo
        )
    }

    fun clearSession() {
        securePrefs.edit().clear().apply()
    }

    fun getBaseUrl(): String {
        val saved = configPrefs.getString(KEY_BASE_URL, null)
        return normalizeBaseUrl(saved ?: BuildConfig.DEFAULT_BASE_URL)
    }

    fun saveBaseUrl(rawUrl: String): String {
        val normalized = normalizeBaseUrl(rawUrl)
        configPrefs.edit().putString(KEY_BASE_URL, normalized).apply()
        return normalized
    }

    fun getAppLanguage(): String {
        val saved = configPrefs.getString(KEY_APP_LANGUAGE, LocaleHelper.LANG_ENGLISH)
        return LocaleHelper.normalizeLanguageTag(saved)
    }

    fun saveAppLanguage(languageTag: String): String {
        val normalized = LocaleHelper.normalizeLanguageTag(languageTag)
        configPrefs.edit().putString(KEY_APP_LANGUAGE, normalized).apply()
        return normalized
    }

    fun getThemeMode(): String {
        val saved = configPrefs.getString(KEY_THEME_MODE, THEME_SYSTEM)
        return when (saved?.lowercase()) {
            THEME_LIGHT -> THEME_LIGHT
            THEME_DARK -> THEME_DARK
            else -> THEME_SYSTEM
        }
    }

    fun saveThemeMode(mode: String): String {
        val normalized = when (mode.lowercase()) {
            THEME_LIGHT -> THEME_LIGHT
            THEME_DARK -> THEME_DARK
            else -> THEME_SYSTEM
        }
        configPrefs.edit().putString(KEY_THEME_MODE, normalized).apply()
        applySavedTheme(normalized)
        return normalized
    }

    fun applySavedTheme(mode: String = getThemeMode()) {
        val nightMode = when (mode.lowercase()) {
            THEME_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            THEME_DARK -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        AppCompatDelegate.setDefaultNightMode(nightMode)
    }

    fun resolveAbsoluteUrl(relativeOrAbsolutePath: String?): String? {
        if (relativeOrAbsolutePath.isNullOrBlank()) return null
        val trimmed = relativeOrAbsolutePath.trim()
        val base = getBaseUrl().trimEnd('/')
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            // Upgrade http -> https if our active Server URL uses HTTPS on the same host (e.g. Cloudflare Tunnel)
            // so OkHttp never strips Authorization on an insecure->HTTPS redirect.
            if (base.startsWith("https://", ignoreCase = true) && trimmed.startsWith("http://", ignoreCase = true)) {
                val baseHost = base.removePrefix("https://").substringBefore('/').lowercase()
                val rawHost = trimmed.removePrefix("http://").substringBefore('/').lowercase()
                if (baseHost.isNotEmpty() && baseHost == rawHost) {
                    return "https://${trimmed.removePrefix("http://")}"
                }
            }
            return trimmed
        }
        val path = if (trimmed.startsWith("/")) trimmed else "/$trimmed"
        return "$base$path"
    }

    companion object {
        private const val SECURE_PREFS_NAME = "civicfix_secure_session"
        private const val CONFIG_PREFS_NAME = "civicfix_server_config"

        private const val KEY_JWT_TOKEN = "jwt_token"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_USER_NAME = "user_name"
        private const val KEY_USER_EMAIL = "user_email"
        private const val KEY_USER_PHONE = "user_phone"
        private const val KEY_USER_ROLE = "user_role"
        private const val KEY_USER_ACTIVE = "user_active"
        private const val KEY_USER_DEPT_ID = "user_dept_id"
        private const val KEY_USER_DEPT_NAME = "user_dept_name"
        private const val KEY_USER_DEPT_CODE = "user_dept_code"
        private const val KEY_BASE_URL = "api_base_url"
        private const val KEY_APP_LANGUAGE = "app_language_tag"
        private const val KEY_THEME_MODE = "app_theme_mode"

        const val THEME_SYSTEM = "system"
        const val THEME_LIGHT = "light"
        const val THEME_DARK = "dark"

        fun normalizeBaseUrl(input: String): String {
            var url = input.trim()
            if (url.isEmpty()) return BuildConfig.DEFAULT_BASE_URL
            if (!url.startsWith("http://", ignoreCase = true) &&
                !url.startsWith("https://", ignoreCase = true)
            ) {
                url = "http://$url"
            }
            url = url.trimEnd('/')
            if (url.endsWith("/api", ignoreCase = true)) {
                url = url.dropLast(4)
            }
            return "$url/"
        }
    }
}
