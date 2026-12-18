package com.example.network

import com.example.utils.SessionManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.Interceptor
import okhttp3.Response
import org.json.JSONObject

/**
 * Global event bus notified whenever the backend rejects a stored JWT with 401 Unauthorized
 * or immediately revokes access via 403 ACCOUNT_INACTIVE / DEPARTMENT_INACTIVE / LEGACY_ADMIN_MIGRATION_REQUIRED.
 */
object SessionExpiryBus {
    private val _sessionExpired = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val sessionExpired: SharedFlow<Unit> = _sessionExpired.asSharedFlow()

    @Volatile
    var lastRevocationMessage: String? = null
        private set

    fun notifyExpired(reason: String? = null) {
        lastRevocationMessage = reason
        _sessionExpired.tryEmit(Unit)
    }

    fun consumeRevocationMessage(): String? {
        val msg = lastRevocationMessage
        lastRevocationMessage = null
        return msg
    }

    fun consumeReason(): String? = consumeRevocationMessage()
}

/**
 * Intercepts HTTP 401 and immediate-revocation HTTP 403 responses (ACCOUNT_INACTIVE,
 * DEPARTMENT_INACTIVE, LEGACY_ADMIN_MIGRATION_REQUIRED) on authenticated requests so invalid
 * or revoked sessions clear encrypted tokens immediately and return cleanly to LoginActivity.
 */
class UnauthorizedInterceptor(private val sessionManager: SessionManager) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response = chain.proceed(request)

        val path = request.url.encodedPath
        val isPublicAuthCall = path.endsWith("/api/auth/login") ||
            path.endsWith("/api/auth/register")

        if (isPublicAuthCall || !sessionManager.isLoggedIn()) {
            return response
        }

        if (response.code == 401) {
            sessionManager.clearSession()
            SessionExpiryBus.notifyExpired(null)
        } else if (response.code == 403) {
            val revocation = parseRevocationReason(response)
            if (revocation != null) {
                sessionManager.clearSession()
                SessionExpiryBus.notifyExpired(revocation)
            }
        }

        return response
    }

    private fun parseRevocationReason(response: Response): String? {
        return try {
            val peeked = response.peekBody(4096).string()
            val json = JSONObject(peeked)
            val code = json.optJSONObject("error")?.optString("code").orEmpty()
            if (code in REVOCATION_CODES) {
                json.optString("message").takeIf { it.isNotBlank() } ?: defaultReasonForCode(code)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun defaultReasonForCode(code: String): String = when (code) {
        "ACCOUNT_INACTIVE" -> "Your account has been deactivated by an administrator."
        "DEPARTMENT_INACTIVE" -> "Your assigned municipal department is currently inactive."
        "LEGACY_ADMIN_MIGRATION_REQUIRED" -> "Your legacy admin account requires role migration before signing in."
        else -> "Your session is no longer authorized. Please sign in again."
    }

    companion object {
        private val REVOCATION_CODES = setOf(
            "ACCOUNT_INACTIVE",
            "DEPARTMENT_INACTIVE",
            "LEGACY_ADMIN_MIGRATION_REQUIRED"
        )
    }
}
