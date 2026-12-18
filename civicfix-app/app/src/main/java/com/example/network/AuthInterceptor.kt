package com.example.network

import com.example.utils.SessionManager
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Attaches the stored JWT Bearer token to all outgoing API and authenticated image requests.
 */
class AuthInterceptor(private val sessionManager: SessionManager) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val builder = original.newBuilder()

        if (original.header("Authorization").isNullOrBlank()) {
            val token = sessionManager.getToken()
            if (!token.isNullOrBlank()) {
                builder.header("Authorization", "Bearer $token")
            }
        }

        return chain.proceed(builder.build())
    }
}
