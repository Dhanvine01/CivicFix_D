package com.example.repositories

import com.example.models.AdminDashboardData
import com.example.models.AdminIssueDetail
import com.example.models.Category
import com.example.models.Issue
import com.example.models.PaginationMeta
import com.example.models.UpdateStatusRequest
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.safeApiCall
import com.example.utils.SessionManager

data class PaginatedAdminIssues(
    val items: List<Issue>,
    val pagination: PaginationMeta,
    val escalationThresholdHours: Int? = null
)

/**
 * Repository for all verified /api/admin endpoints (requires role == "admin").
 */
class AdminRepository(
    private val sessionManager: SessionManager = ApiClient.getSessionManager()
) {

    suspend fun getDashboard(): ApiResult<AdminDashboardData> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getAdminDashboard()
        }
    }

    suspend fun getCategories(): ApiResult<List<Category>> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getCategories()
        }
    }

    suspend fun getAdminIssues(
        page: Int = 1,
        limit: Int = 20,
        status: String? = null,
        categoryId: Int? = null,
        search: String? = null
    ): ApiResult<PaginatedAdminIssues> {
        val cleanStatus = status?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) }
        val cleanSearch = search?.trim()?.takeIf { it.isNotEmpty() }
        val res = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getAdminIssues(
                page = page,
                limit = limit,
                status = cleanStatus,
                categoryId = categoryId,
                search = cleanSearch,
                sortBy = "submitted_at",
                sortOrder = "desc"
            )
        }
        return wrapPagedIssues(res, page, limit)
    }

    suspend fun getOverdueIssues(
        page: Int = 1,
        limit: Int = 20,
        status: String? = null,
        categoryId: Int? = null
    ): ApiResult<PaginatedAdminIssues> {
        val cleanStatus = status?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) }
        val res = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getOverdueIssues(
                page = page,
                limit = limit,
                status = cleanStatus,
                categoryId = categoryId
            )
        }
        return wrapPagedIssues(res, page, limit)
    }

    suspend fun getEscalatedIssues(
        page: Int = 1,
        limit: Int = 20,
        categoryId: Int? = null
    ): ApiResult<PaginatedAdminIssues> {
        val res = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getEscalatedIssues(
                page = page,
                limit = limit,
                categoryId = categoryId
            )
        }
        return wrapPagedIssues(res, page, limit)
    }

    suspend fun getAdminIssueDetail(issueId: Int): ApiResult<AdminIssueDetail> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getAdminIssueDetail(issueId)
        }
    }

    suspend fun updateIssueStatus(
        issueId: Int,
        status: String,
        remarks: String?,
        assignedDepartment: String?
    ): ApiResult<Issue> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().updateAdminIssueStatus(
                id = issueId,
                request = UpdateStatusRequest(
                    status = status,
                    remarks = remarks?.trim()?.takeIf { it.isNotEmpty() },
                    assignedDepartment = assignedDepartment?.trim()?.takeIf { it.isNotEmpty() }
                )
            )
        }
    }

    private fun wrapPagedIssues(
        res: ApiResult<List<Issue>>,
        page: Int,
        limit: Int
    ): ApiResult<PaginatedAdminIssues> {
        return when (res) {
            is ApiResult.Success -> ApiResult.Success(
                data = PaginatedAdminIssues(
                    items = res.data,
                    pagination = res.meta?.pagination ?: PaginationMeta(
                        page = page,
                        limit = limit,
                        total = res.data.size
                    ),
                    escalationThresholdHours = res.meta?.escalationThresholdHours
                ),
                message = res.message,
                meta = res.meta
            )
            is ApiResult.Error -> res
        }
    }
}
