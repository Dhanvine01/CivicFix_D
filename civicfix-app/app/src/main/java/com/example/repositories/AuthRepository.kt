package com.example.repositories

import com.example.models.AuthData
import com.example.models.HealthData
import com.example.models.LoginRequest
import com.example.models.RegisterRequest
import com.example.models.UpdateProfileRequest
import com.example.models.User
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.safeApiCall
import com.example.utils.SessionManager

/**
 * Repository encapsulating all authentication, profile, and server health API operations.
 */
class AuthRepository(
    private val sessionManager: SessionManager = ApiClient.getSessionManager()
) {

    fun isLoggedIn(): Boolean = sessionManager.isLoggedIn()

    fun getCachedUser(): User? = sessionManager.getCachedUser()

    fun getBaseUrl(): String = sessionManager.getBaseUrl()

    fun saveBaseUrl(rawUrl: String): String {
        val saved = sessionManager.saveBaseUrl(rawUrl)
        ApiClient.reset()
        return saved
    }

    fun logout() {
        sessionManager.clearSession()
    }

    suspend fun login(email: String, password: String): ApiResult<AuthData> {
        val result = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().login(
                LoginRequest(
                    email = email.trim(),
                    password = password
                )
            )
        }
        if (result is ApiResult.Success) {
            sessionManager.saveSession(result.data.token, result.data.user)
        }
        return result
    }

    suspend fun register(
        name: String,
        email: String,
        password: String,
        phone: String?
    ): ApiResult<AuthData> {
        val cleanPhone = phone?.trim()?.takeIf { it.isNotEmpty() }
        val result = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().register(
                RegisterRequest(
                    name = name.trim(),
                    email = email.trim(),
                    password = password,
                    phone = cleanPhone
                )
            )
        }
        if (result is ApiResult.Success) {
            sessionManager.saveSession(result.data.token, result.data.user)
        }
        return result
    }

    suspend fun fetchProfile(): ApiResult<User> {
        val result = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getMe()
        }
        if (result is ApiResult.Success) {
            sessionManager.updateCachedUser(result.data)
        }
        return result
    }

    suspend fun updateProfile(
        name: String? = null,
        phone: String? = null,
        currentPassword: String? = null,
        newPassword: String? = null
    ): ApiResult<User> {
        val result = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().updateProfile(
                UpdateProfileRequest(
                    name = name?.trim(),
                    phone = phone?.trim(),
                    currentPassword = currentPassword,
                    newPassword = newPassword
                )
            )
        }
        if (result is ApiResult.Success) {
            sessionManager.updateCachedUser(result.data)
        }
        return result
    }

    suspend fun checkServerHealth(candidateRawUrl: String): ApiResult<HealthData> {
        val normalized = SessionManager.normalizeBaseUrl(candidateRawUrl)
        return safeApiCall(normalized) {
            ApiClient.createTransientService(normalized).getHealth()
        }
    }
}
