package com.example.repositories

import com.example.models.CreateCommentRequest
import com.example.models.CreateModerationReportRequest
import com.example.models.DeletedCommentData
import com.example.models.FeedComment
import com.example.models.Issue
import com.example.models.ModerationReportItem
import com.example.models.PaginationMeta
import com.example.models.SupportToggleData
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.safeApiCall
import com.example.utils.SessionManager

data class PaginatedFeedComments(
    val items: List<FeedComment>,
    val pagination: PaginationMeta
)

/**
 * Repository for Feature 3: CivicFeed (/api/feed/...) — public community feed,
 * support/upvotes, comments, abuse reporting, and sanitized sharing.
 */
class FeedRepository(
    private val sessionManager: SessionManager = ApiClient.getSessionManager()
) {

    suspend fun getFeed(
        tab: String = "latest",
        latitude: Double? = null,
        longitude: Double? = null,
        radiusKm: Double? = null,
        categoryId: Int? = null,
        status: String? = null,
        locality: String? = null,
        search: String? = null,
        departmentId: Int? = null,
        jurisdictionId: Int? = null,
        page: Int = 1,
        limit: Int = 20
    ): ApiResult<PaginatedIssues> {
        val cleanStatus = status?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) }
        val cleanSearch = search?.trim()?.takeIf { it.isNotEmpty() }
        val cleanLocality = locality?.trim()?.takeIf { it.isNotEmpty() }
        val result = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getCivicFeed(
                tab = tab,
                latitude = latitude,
                longitude = longitude,
                radiusKm = radiusKm,
                categoryId = categoryId,
                status = cleanStatus,
                locality = cleanLocality,
                search = cleanSearch,
                departmentId = departmentId,
                jurisdictionId = jurisdictionId,
                page = page,
                limit = limit
            )
        }
        return when (result) {
            is ApiResult.Success -> ApiResult.Success(
                data = PaginatedIssues(
                    items = result.data,
                    pagination = result.meta?.pagination ?: PaginationMeta(
                        page = page,
                        limit = limit,
                        total = result.data.size
                    )
                ),
                message = result.message,
                meta = result.meta
            )
            is ApiResult.Error -> result
        }
    }

    suspend fun getFeedIssueDetail(issueId: Int): ApiResult<Issue> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getFeedIssueDetail(issueId)
        }
    }

    suspend fun getSharedIssue(shareToken: String): ApiResult<Issue> {
        val cleanToken = shareToken.trim()
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getSharedIssue(cleanToken)
        }
    }

    suspend fun toggleSupport(issueId: Int, currentlySupported: Boolean): ApiResult<SupportToggleData> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            if (currentlySupported) {
                ApiClient.getService().unsupportFeedIssue(issueId)
            } else {
                ApiClient.getService().supportFeedIssue(issueId)
            }
        }
    }

    suspend fun getComments(issueId: Int, page: Int = 1, limit: Int = 30): ApiResult<PaginatedFeedComments> {
        val res = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getFeedComments(issueId, page, limit)
        }
        return when (res) {
            is ApiResult.Success -> ApiResult.Success(
                data = PaginatedFeedComments(
                    items = res.data,
                    pagination = res.meta?.pagination ?: PaginationMeta(page = page, limit = limit, total = res.data.size)
                ),
                message = res.message,
                meta = res.meta
            )
            is ApiResult.Error -> res
        }
    }

    suspend fun addComment(issueId: Int, content: String): ApiResult<FeedComment> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().createFeedComment(issueId, CreateCommentRequest(content.trim()))
        }
    }

    suspend fun deleteComment(commentId: Int): ApiResult<DeletedCommentData> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().deleteFeedComment(commentId)
        }
    }

    suspend fun reportAbuse(
        targetType: String,
        issueId: Int? = null,
        commentId: Int? = null,
        reason: String,
        details: String? = null
    ): ApiResult<ModerationReportItem> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().createModerationReport(
                CreateModerationReportRequest(
                    targetType = targetType,
                    issueId = issueId,
                    commentId = commentId,
                    reason = reason.trim(),
                    details = details?.trim()?.takeIf { it.isNotEmpty() }
                )
            )
        }
    }

    fun buildShareUrl(shareToken: String): String {
        val base = sessionManager.getBaseUrl().trimEnd('/')
        return "$base/api/issues/shared/$shareToken"
    }
}
