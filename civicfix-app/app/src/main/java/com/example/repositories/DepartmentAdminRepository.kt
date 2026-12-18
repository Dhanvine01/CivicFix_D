package com.example.repositories

import com.example.models.AdminDashboardData
import com.example.models.AdminIssueDetail
import com.example.models.AuditLogItem
import com.example.models.DepartmentPerformanceRow
import com.example.models.EscalateIssueRequest
import com.example.models.Issue
import com.example.models.PaginationMeta
import com.example.models.StartWorkRequest
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.safeApiCall
import com.example.utils.SessionManager
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File

data class PaginatedAuditLogs(
    val items: List<AuditLogItem>,
    val pagination: PaginationMeta
)

/**
 * Repository for V2.1 Department Administrator dedicated endpoints (/api/department-admin/...).
 * Backend strictly enforces SQL-level department isolation (department_id = req.user.department_id).
 */
class DepartmentAdminRepository(
    private val sessionManager: SessionManager = ApiClient.getSessionManager()
) {

    suspend fun getDashboard(): ApiResult<AdminDashboardData> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getDepartmentAdminDashboard()
        }
    }

    suspend fun getAssignedIssues(
        page: Int = 1,
        limit: Int = 20,
        status: String? = null,
        priorityLevel: String? = null,
        categoryId: Int? = null,
        search: String? = null
    ): ApiResult<PaginatedAdminIssues> {
        val cleanStatus = status?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) }
        val cleanPriority = priorityLevel?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) }
        val cleanSearch = search?.trim()?.takeIf { it.isNotEmpty() }
        val res = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getDepartmentAdminIssues(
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
        return when (res) {
            is ApiResult.Success -> ApiResult.Success(
                data = PaginatedAdminIssues(
                    items = res.data,
                    pagination = res.meta?.pagination ?: PaginationMeta(page = page, limit = limit, total = res.data.size)
                ),
                message = res.message,
                meta = res.meta
            )
            is ApiResult.Error -> res
        }
    }

    suspend fun getIssueDetail(issueId: Int): ApiResult<AdminIssueDetail> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getDepartmentAdminIssueDetail(issueId)
        }
    }

    suspend fun startWork(issueId: Int, remarks: String?): ApiResult<Issue> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().departmentAdminStartWork(
                id = issueId,
                request = StartWorkRequest(remarks = remarks?.trim()?.takeIf { it.isNotEmpty() })
            )
        }
    }

    suspend fun resolveIssueWithEvidence(
        issueId: Int,
        imageFile: File,
        notes: String?,
        clientUploadId: String = java.util.UUID.randomUUID().toString()
    ): ApiResult<Issue> {
        val imagePart = MultipartBody.Part.createFormData(
            "image",
            imageFile.name,
            imageFile.asRequestBody("image/jpeg".toMediaType())
        )
        val plain = "text/plain".toMediaType()
        val notesBody = notes?.trim()?.takeIf { it.isNotEmpty() }?.toRequestBody(plain)
        val uploadIdBody = clientUploadId.toRequestBody(plain)
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().departmentAdminResolveIssue(
                id = issueId,
                image = imagePart,
                notes = notesBody,
                clientUploadId = uploadIdBody
            )
        }
    }

    suspend fun escalateIssue(issueId: Int, reason: String): ApiResult<Issue> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().departmentAdminEscalateIssue(
                id = issueId,
                request = EscalateIssueRequest(reason = reason.trim())
            )
        }
    }

    suspend fun getAnalytics(dateFrom: String? = null, dateTo: String? = null): ApiResult<DepartmentPerformanceRow> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getDepartmentAdminAnalytics(dateFrom = dateFrom, dateTo = dateTo)
        }
    }

    suspend fun getAuditLogs(page: Int = 1, limit: Int = 30): ApiResult<PaginatedAuditLogs> {
        val res = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getDepartmentAdminAuditLogs(page = page, limit = limit)
        }
        return when (res) {
            is ApiResult.Success -> ApiResult.Success(
                data = PaginatedAuditLogs(
                    items = res.data,
                    pagination = res.meta?.pagination ?: PaginationMeta(page = page, limit = limit, total = res.data.size)
                ),
                message = res.message,
                meta = res.meta
            )
            is ApiResult.Error -> res
        }
    }
}
