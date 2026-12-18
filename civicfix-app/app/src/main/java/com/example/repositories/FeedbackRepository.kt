package com.example.repositories

import com.example.models.AccountabilityData
import com.example.models.CreateFeedbackRequest
import com.example.models.DepartmentRatingSummary
import com.example.models.FeedbackItem
import com.example.models.IssueFeedbackData
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.safeApiCall
import com.example.utils.SessionManager

/**
 * Repository for Feature 10: Citizen Feedback (/api/feedback/...) and Public Accountability
 * (/api/analytics/accountability).
 */
class FeedbackRepository(
    private val sessionManager: SessionManager = ApiClient.getSessionManager()
) {

    suspend fun submitFeedback(
        issueId: Int,
        resolutionRating: Int,
        serviceRating: Int? = null,
        comment: String? = null,
        isPublicComment: Boolean = true
    ): ApiResult<FeedbackItem> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().submitFeedback(
                CreateFeedbackRequest(
                    issueId = issueId,
                    resolutionRating = resolutionRating.coerceIn(1, 5),
                    serviceRating = serviceRating?.coerceIn(1, 5),
                    feedbackComment = comment?.trim()?.takeIf { it.isNotEmpty() },
                    isPublicComment = isPublicComment
                )
            )
        }
    }

    suspend fun getMyFeedback(page: Int = 1, limit: Int = 25): ApiResult<List<FeedbackItem>> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getMyFeedback(page = page, limit = limit)
        }
    }

    suspend fun getDepartmentRatings(): ApiResult<List<DepartmentRatingSummary>> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getDepartmentFeedbackRatings()
        }
    }

    suspend fun getIssueFeedback(issueId: Int): ApiResult<IssueFeedbackData> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getIssueFeedback(issueId)
        }
    }

    suspend fun getPublicAccountability(): ApiResult<AccountabilityData> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getPublicAccountability()
        }
    }
}
