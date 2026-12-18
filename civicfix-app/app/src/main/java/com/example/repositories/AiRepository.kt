package com.example.repositories

import com.example.models.AiAnalysisResult
import com.example.models.AiConfirmRequest
import com.example.models.AiStatusData
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.safeApiCall
import com.example.utils.SessionManager
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File

/**
 * Repository for Feature 1: Backend-hosted Gemini AI Issue Detection (/api/ai/...).
 * Android never holds a Gemini API key — all analysis runs server-side with manual fallback.
 */
class AiRepository(
    private val sessionManager: SessionManager = ApiClient.getSessionManager()
) {

    suspend fun getAiStatus(): ApiResult<AiStatusData> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getAiStatus()
        }
    }

    suspend fun analyzeImage(imageFile: File): ApiResult<AiAnalysisResult> {
        val reqBody = imageFile.asRequestBody("image/jpeg".toMediaType())
        val part = MultipartBody.Part.createFormData("image", imageFile.name, reqBody)
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().analyzeIssueImage(part)
        }
    }

    suspend fun confirmAnalysis(
        analysisId: Int,
        action: String,
        finalCategoryId: Int? = null
    ): ApiResult<AiAnalysisResult> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().confirmAiAnalysis(
                analysisId = analysisId,
                request = AiConfirmRequest(
                    action = action,
                    finalCategoryId = finalCategoryId
                )
            )
        }
    }

    suspend fun getMyAnalyses(page: Int = 1, limit: Int = 20): ApiResult<List<AiAnalysisResult>> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getMyAiAnalyses(page = page, limit = limit)
        }
    }
}
