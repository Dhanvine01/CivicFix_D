package com.example.repositories

import com.example.models.Category
import com.example.models.CitizenIssuesSummaryData
import com.example.models.ConfirmResolutionRequest
import com.example.models.DeletedIssueData
import com.example.models.DisputeResolutionRequest
import com.example.models.DuplicateCheckData
import com.example.models.Issue
import com.example.models.IssueTimelineData
import com.example.models.PaginationMeta
import com.example.models.ReopenIssueRequest
import com.example.models.ResolutionEvidenceItem
import com.example.models.StatusHistoryItem
import com.example.models.SupportToggleData
import com.example.models.UpdateIssueJurisdictionRequest
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.safeApiCall
import com.example.utils.SessionManager
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.MultipartBody
import okhttp3.RequestBody

data class CitizenDashboardSummary(
    val total: Int = 0,
    val pending: Int = 0,
    val verified: Int = 0,
    val assigned: Int = 0,
    val inProgress: Int = 0,
    val resolved: Int = 0,
    val closed: Int = 0,
    val rejected: Int = 0,
    val escalated: Int = 0,
    val unreadNotifications: Int = 0,
    val recentComplaints: List<Issue> = emptyList()
)

data class PaginatedIssues(
    val items: List<Issue>,
    val pagination: PaginationMeta
)

/**
 * Repository for citizen issue endpoints verified against CivicFix Backend V2/V2.1 (/api/issues/...).
 */
class IssueRepository(
    private val sessionManager: SessionManager = ApiClient.getSessionManager()
) {

    suspend fun getCitizenDashboardData(): ApiResult<CitizenDashboardSummary> {
        val baseUrl = sessionManager.getBaseUrl()
        val res = safeApiCall(baseUrl) {
            ApiClient.getService().getMyIssuesSummary()
        }
        return when (res) {
            is ApiResult.Success -> ApiResult.Success(
                data = CitizenDashboardSummary(
                    total = res.data.totalCount,
                    pending = res.data.pendingCount,
                    verified = res.data.verifiedCount,
                    assigned = res.data.assignedCount,
                    inProgress = res.data.inProgressCount,
                    resolved = res.data.resolvedCount,
                    closed = res.data.closedCount,
                    rejected = res.data.rejectedCount,
                    escalated = res.data.escalatedCount,
                    unreadNotifications = res.data.unreadNotifications,
                    recentComplaints = res.data.recentIssues
                ),
                message = res.message,
                meta = res.meta
            )
            is ApiResult.Error -> res
        }
    }

    suspend fun getCategories(lang: String? = sessionManager.getAppLanguage()): ApiResult<List<Category>> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getCategories(lang = lang?.takeIf { it.isNotBlank() })
        }
    }

    suspend fun getMyIssues(
        page: Int = 1,
        limit: Int = 20,
        status: String? = null,
        priorityLevel: String? = null,
        categoryId: Int? = null,
        search: String? = null
    ): ApiResult<PaginatedIssues> {
        val cleanStatus = status?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) }
        val cleanPriority = priorityLevel?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) }
        val cleanSearch = search?.trim()?.takeIf { it.isNotEmpty() }
        val result = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getMyIssues(
                page = page,
                limit = limit,
                status = cleanStatus,
                priorityLevel = cleanPriority,
                categoryId = categoryId,
                search = cleanSearch,
                sortBy = "submitted_at",
                sortOrder = "desc"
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

    suspend fun createIssue(
        categoryId: RequestBody,
        title: RequestBody,
        description: RequestBody,
        latitude: RequestBody,
        longitude: RequestBody,
        address: RequestBody,
        image: MultipartBody.Part?,
        locality: RequestBody? = null,
        isPublic: RequestBody? = null,
        isAnonymous: RequestBody? = null,
        aiAnalysisId: RequestBody? = null,
        originalLanguage: RequestBody? = null,
        voiceDraftId: RequestBody? = null,
        jurisdictionId: RequestBody? = null,
        clientSyncId: RequestBody? = null,
        capturedOfflineAt: RequestBody? = null
    ): ApiResult<Issue> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().createIssue(
                categoryId = categoryId,
                title = title,
                description = description,
                latitude = latitude,
                longitude = longitude,
                address = address,
                image = image,
                locality = locality,
                isPublic = isPublic,
                isAnonymous = isAnonymous,
                aiAnalysisId = aiAnalysisId,
                originalLanguage = originalLanguage,
                voiceDraftId = voiceDraftId,
                jurisdictionId = jurisdictionId,
                clientSyncId = clientSyncId,
                capturedOfflineAt = capturedOfflineAt
            )
        }
    }

    suspend fun checkDuplicates(
        latitude: Double,
        longitude: Double,
        categoryId: Int,
        title: String? = null,
        description: String? = null,
        locality: String? = null
    ): ApiResult<DuplicateCheckData> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().checkDuplicateIssues(
                latitude = latitude,
                longitude = longitude,
                categoryId = categoryId,
                title = title?.trim()?.takeIf { it.isNotEmpty() },
                description = description?.trim()?.takeIf { it.isNotEmpty() },
                locality = locality?.trim()?.takeIf { it.isNotEmpty() }
            )
        }
    }

    suspend fun supportIssue(issueId: Int): ApiResult<SupportToggleData> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().supportIssue(issueId)
        }
    }

    suspend fun unsupportIssue(issueId: Int): ApiResult<SupportToggleData> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().unsupportIssue(issueId)
        }
    }

    suspend fun getIssueById(issueId: Int): ApiResult<Issue> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getIssueById(issueId)
        }
    }

    suspend fun getIssueHistory(issueId: Int): ApiResult<List<StatusHistoryItem>> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getIssueHistory(issueId)
        }
    }

    suspend fun getIssueEvidence(issueId: Int): ApiResult<List<ResolutionEvidenceItem>> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getIssueEvidence(issueId)
        }
    }

    suspend fun getIssueTimeline(issueId: Int): ApiResult<IssueTimelineData> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getIssueTimeline(issueId)
        }
    }

    suspend fun updateIssueJurisdiction(
        issueId: Int,
        jurisdictionId: Int,
        remarks: String? = null
    ): ApiResult<Issue> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().updateIssueJurisdiction(
                id = issueId,
                request = UpdateIssueJurisdictionRequest(
                    jurisdictionId = jurisdictionId,
                    remarks = remarks?.trim()?.takeIf { it.isNotEmpty() }
                )
            )
        }
    }

    suspend fun confirmResolution(issueId: Int, notes: String?): ApiResult<Issue> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().confirmResolution(
                id = issueId,
                request = ConfirmResolutionRequest(notes = notes?.trim()?.takeIf { it.isNotEmpty() })
            )
        }
    }

    suspend fun disputeResolution(issueId: Int, reason: String): ApiResult<Issue> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().disputeResolution(
                id = issueId,
                request = DisputeResolutionRequest(reason = reason.trim())
            )
        }
    }

    suspend fun reopenResolvedIssue(issueId: Int, remarks: String?): ApiResult<Issue> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().reopenResolvedIssue(
                id = issueId,
                request = ReopenIssueRequest(
                    reopen = true,
                    remarks = remarks?.trim()?.takeIf { it.isNotEmpty() }
                )
            )
        }
    }

    suspend fun updatePendingIssue(
        issueId: Int,
        title: RequestBody? = null,
        description: RequestBody? = null,
        address: RequestBody? = null,
        categoryId: RequestBody? = null
    ): ApiResult<Issue> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().updatePendingIssue(
                id = issueId,
                categoryId = categoryId,
                title = title,
                description = description,
                address = address
            )
        }
    }

    suspend fun deleteIssue(issueId: Int): ApiResult<DeletedIssueData> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().deleteIssue(issueId)
        }
    }
}
