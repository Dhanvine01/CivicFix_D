package com.example.repositories

import com.example.models.AccountLifecycleRequest
import com.example.models.AdminDashboardData
import com.example.models.AdminIssueDetail
import com.example.models.AssignIssueRequest
import com.example.models.AuditChainVerificationData
import com.example.models.CitizenFullProfileData
import com.example.models.CitizenRecognitionItem
import com.example.models.CreateDepartmentAdminRequest
import com.example.models.CreateDepartmentRequest
import com.example.models.CreateRecognitionCategoryRequest
import com.example.models.Department
import com.example.models.DepartmentAdminAccount
import com.example.models.DepartmentAnalyticsLeaderboardData
import com.example.models.FeedComment
import com.example.models.Issue
import com.example.models.ManualTrustActionRequest
import com.example.models.ManualTrustActionResult
import com.example.models.ModerateCommentRequest
import com.example.models.ModerationReportItem
import com.example.models.NominateCitizenRequest
import com.example.models.PaginationMeta
import com.example.models.PriorityFactorsRequest
import com.example.models.ReassignIssueRequest
import com.example.models.RecognitionCandidatesCompareData
import com.example.models.RecognitionCategoryItem
import com.example.models.RecognitionDecisionRequest
import com.example.models.RecognitionsListData
import com.example.models.RejectIssueRequest
import com.example.models.ResolutionEvidenceItem
import com.example.models.ReviewModerationReportRequest
import com.example.models.SuperAdminUsersDirectoryData
import com.example.models.UpdateDepartmentAdminRequest
import com.example.models.UpdateDepartmentRequest
import com.example.models.UpdateStatusRequest
import com.example.models.VerifyIssueRequest
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.safeApiCall
import com.example.utils.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File

/**
 * Repository for V2.1 Super Administrator global governance endpoints (/api/super-admin/...
 * and super_admin-authorized /api/admin/... operations).
 */
class SuperAdminRepository(
    private val sessionManager: SessionManager = ApiClient.getSessionManager()
) {

    suspend fun getDashboard(): ApiResult<AdminDashboardData> =
        safeApiCall(sessionManager.getBaseUrl()) { ApiClient.getService().getSuperAdminDashboard() }

    suspend fun getGlobalIssues(
        page: Int = 1,
        limit: Int = 20,
        status: String? = null,
        priorityLevel: String? = null,
        categoryId: Int? = null,
        departmentId: Int? = null,
        search: String? = null,
        unassignedOnly: Boolean = false
    ): ApiResult<PaginatedAdminIssues> {
        val cleanStatus = status?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) }
        val cleanPriority = priorityLevel?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) }
        val cleanSearch = search?.trim()?.takeIf { it.isNotEmpty() }
        val res = safeApiCall(sessionManager.getBaseUrl()) {
            if (unassignedOnly) {
                ApiClient.getService().getSuperAdminUnassignedIssues(
                    page = page,
                    limit = limit,
                    status = cleanStatus,
                    priorityLevel = cleanPriority,
                    categoryId = categoryId,
                    search = cleanSearch
                )
            } else {
                ApiClient.getService().getSuperAdminIssues(
                    page = page,
                    limit = limit,
                    status = cleanStatus,
                    priorityLevel = cleanPriority,
                    categoryId = categoryId,
                    departmentId = departmentId,
                    search = cleanSearch,
                    sortBy = "submitted_at",
                    sortOrder = "desc"
                )
            }
        }
        return wrapPaged(res, page, limit)
    }

    suspend fun getEscalations(page: Int = 1, limit: Int = 20): ApiResult<PaginatedAdminIssues> {
        val res = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getSuperAdminEscalations(page = page, limit = limit)
        }
        return wrapPaged(res, page, limit)
    }

    suspend fun getOverdue(page: Int = 1, limit: Int = 20): ApiResult<PaginatedAdminIssues> {
        val res = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getSuperAdminOverdue(page = page, limit = limit)
        }
        return wrapPaged(res, page, limit)
    }

    suspend fun getIssueDetail(issueId: Int): ApiResult<AdminIssueDetail> =
        safeApiCall(sessionManager.getBaseUrl()) { ApiClient.getService().getSuperAdminIssueDetail(issueId) }

    suspend fun verifyIssue(issueId: Int, remarks: String?): ApiResult<Issue> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().verifyIssue(
                id = issueId,
                request = VerifyIssueRequest(remarks = remarks?.trim()?.takeIf { it.isNotEmpty() })
            )
        }

    suspend fun assignIssue(
        issueId: Int,
        departmentId: Int,
        adminId: Int?,
        remarks: String?,
        useWorkloadBalancer: Boolean? = null
    ): ApiResult<Issue> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().assignIssue(
                id = issueId,
                request = AssignIssueRequest(
                    departmentId = departmentId,
                    assignedAdminId = if (useWorkloadBalancer == true) null else adminId,
                    remarks = remarks?.trim()?.takeIf { it.isNotEmpty() },
                    useWorkloadBalancer = useWorkloadBalancer
                )
            )
        }

    suspend fun reassignIssue(
        issueId: Int,
        departmentId: Int,
        adminId: Int,
        reason: String,
        remarks: String?
    ): ApiResult<Issue> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().reassignIssue(
                id = issueId,
                request = ReassignIssueRequest(
                    departmentId = departmentId,
                    assignedAdminId = adminId,
                    reason = reason.trim(),
                    remarks = remarks?.trim()?.takeIf { it.isNotEmpty() }
                )
            )
        }

    suspend fun rejectIssue(issueId: Int, reason: String): ApiResult<Issue> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().rejectIssue(
                id = issueId,
                request = RejectIssueRequest(reason = reason.trim())
            )
        }

    suspend fun updateStatus(
        issueId: Int,
        status: String,
        remarks: String?,
        assignedDepartment: String? = null,
        departmentId: Int? = null
    ): ApiResult<Issue> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().updateAdminIssueStatus(
                id = issueId,
                request = UpdateStatusRequest(
                    status = status,
                    remarks = remarks?.trim()?.takeIf { it.isNotEmpty() },
                    assignedDepartment = assignedDepartment?.trim()?.takeIf { it.isNotEmpty() },
                    departmentId = departmentId
                )
            )
        }

    suspend fun uploadEvidence(
        issueId: Int,
        imageFile: File,
        notes: String?,
        markResolved: Boolean,
        clientUploadId: String = java.util.UUID.randomUUID().toString()
    ): ApiResult<ResolutionEvidenceItem> {
        val imagePart = MultipartBody.Part.createFormData(
            "image",
            imageFile.name,
            imageFile.asRequestBody("image/jpeg".toMediaType())
        )
        val plain = "text/plain".toMediaType()
        val notesPart = notes?.trim()?.takeIf { it.isNotEmpty() }?.toRequestBody(plain)
        val markResolvedPart = markResolved.toString().toRequestBody(plain)
        val uploadIdPart = clientUploadId.toRequestBody(plain)
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().uploadResolutionEvidence(
                id = issueId,
                image = imagePart,
                notes = notesPart,
                markResolved = markResolvedPart,
                clientUploadId = uploadIdPart
            )
        }
    }

    suspend fun updatePriorityFactors(
        issueId: Int,
        severityLevel: String?,
        publicSafetyImpact: Int?,
        remarks: String?
    ): ApiResult<Issue> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().updatePriorityFactors(
                id = issueId,
                request = PriorityFactorsRequest(
                    severityLevel = severityLevel?.takeIf { it.isNotBlank() },
                    publicSafetyImpact = publicSafetyImpact,
                    remarks = remarks?.trim()?.takeIf { it.isNotEmpty() }
                )
            )
        }

    // Departments Management
    suspend fun getDepartments(includeInactive: Boolean = true): ApiResult<List<Department>> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getSuperAdminDepartments(includeInactive = includeInactive)
        }

    suspend fun createDepartment(request: CreateDepartmentRequest): ApiResult<Department> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().createSuperAdminDepartment(request)
        }

    suspend fun updateDepartment(id: Int, request: UpdateDepartmentRequest): ApiResult<Department> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().updateSuperAdminDepartment(id, request)
        }

    suspend fun getDepartmentAnalyticsLeaderboard(
        dateFrom: String? = null,
        dateTo: String? = null
    ): ApiResult<DepartmentAnalyticsLeaderboardData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getSuperAdminDepartmentAnalytics(
                dateFrom = dateFrom?.trim()?.takeIf { it.isNotEmpty() },
                dateTo = dateTo?.trim()?.takeIf { it.isNotEmpty() }
            )
        }

    // Department Admin Account Management
    suspend fun getDepartmentAdmins(
        departmentId: Int? = null,
        isActive: Boolean? = null,
        search: String? = null
    ): ApiResult<List<DepartmentAdminAccount>> {
        val res = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getSuperAdminDepartmentAdmins(
                departmentId = departmentId,
                isActive = isActive,
                search = search?.trim()?.takeIf { it.isNotEmpty() },
                page = 1,
                limit = 100
            )
        }
        return when (res) {
            is ApiResult.Success -> ApiResult.Success(
                data = res.data.distinctBy { it.id },
                message = res.message,
                meta = res.meta
            )
            is ApiResult.Error -> res
        }
    }

    suspend fun createDepartmentAdmin(request: CreateDepartmentAdminRequest): ApiResult<DepartmentAdminAccount> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().createDepartmentAdmin(request)
        }

    suspend fun updateDepartmentAdmin(
        id: Int,
        request: UpdateDepartmentAdminRequest
    ): ApiResult<DepartmentAdminAccount> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().updateDepartmentAdmin(id, request)
        }

    suspend fun activateDepartmentAdmin(id: Int, reason: String? = null): ApiResult<DepartmentAdminAccount> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().activateDepartmentAdmin(id, AccountLifecycleRequest(reason))
        }

    suspend fun deactivateDepartmentAdmin(id: Int, reason: String? = null): ApiResult<DepartmentAdminAccount> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().deactivateDepartmentAdmin(id, AccountLifecycleRequest(reason))
        }

    // Moderation Queue
    suspend fun getModerationReports(status: String? = null, page: Int = 1): ApiResult<List<ModerationReportItem>> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getSuperAdminModerationReports(status = status, page = page, limit = 30)
        }

    suspend fun reviewModerationReport(
        reportId: Int,
        status: String,
        reviewNotes: String?
    ): ApiResult<ModerationReportItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().reviewModerationReport(
                reportId = reportId,
                request = ReviewModerationReportRequest(status = status, reviewNotes = reviewNotes?.trim())
            )
        }

    suspend fun moderateComment(
        commentId: Int,
        moderationStatus: String,
        reason: String?
    ): ApiResult<FeedComment> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().moderateComment(
                commentId = commentId,
                request = ModerateCommentRequest(moderationStatus = moderationStatus, reason = reason?.trim())
            )
        }

    // Global Audit Logs & SHA-256 Chain Verification
    suspend fun getAuditLogs(
        action: String? = null,
        departmentId: Int? = null,
        page: Int = 1,
        limit: Int = 30
    ): ApiResult<PaginatedAuditLogs> {
        val res = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getSuperAdminAuditLogs(
                action = action?.trim()?.takeIf { it.isNotEmpty() },
                departmentId = departmentId,
                page = page,
                limit = limit
            )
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

    suspend fun verifyAuditChain(): ApiResult<AuditChainVerificationData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().verifySuperAdminAuditChain()
        }

    // Citizen Management Directory, Manual Trust & Recognition Management
    suspend fun getUsersDirectory(
        role: String? = null,
        citizenOnly: Boolean = false,
        search: String? = null,
        locality: String? = null,
        trustStatus: String? = null,
        sortBy: String = "verified_impact",
        sortOrder: String = "desc",
        page: Int = 1,
        limit: Int = 20
    ): ApiResult<SuperAdminUsersDirectoryData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getSuperAdminUsersDirectory(
                role = role?.takeIf { it.isNotBlank() },
                citizenOnly = if (citizenOnly) true else null,
                search = search?.trim()?.takeIf { it.isNotEmpty() },
                locality = locality?.trim()?.takeIf { it.isNotEmpty() },
                trustStatus = trustStatus?.takeIf { it.isNotBlank() },
                sortBy = sortBy,
                sortOrder = sortOrder,
                page = page,
                limit = limit
            )
        }

    suspend fun getCitizenFullProfile(userId: Int): ApiResult<CitizenFullProfileData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getSuperAdminCitizenProfile(userId)
        }

    suspend fun updateCitizenManualTrustStatus(
        userId: Int,
        action: String,
        reason: String,
        privateAdminNotes: String? = null
    ): ApiResult<ManualTrustActionResult> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().updateCitizenManualTrustStatus(
                userId = userId,
                request = ManualTrustActionRequest(
                    action = action,
                    reason = reason.trim(),
                    privateAdminNotes = privateAdminNotes?.trim()?.takeIf { it.isNotEmpty() }
                )
            )
        }

    suspend fun getRecognitionCategories(activeOnly: Boolean = false): ApiResult<List<RecognitionCategoryItem>> {
        return when (
            val res = safeApiCall(sessionManager.getBaseUrl()) {
                ApiClient.getService().getRecognitionCategories(activeOnly = if (activeOnly) true else null)
            }
        ) {
            is ApiResult.Success -> ApiResult.Success(res.data.categories, res.message, res.meta)
            is ApiResult.Error -> res
        }
    }

    suspend fun createRecognitionCategory(request: CreateRecognitionCategoryRequest): ApiResult<RecognitionCategoryItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().createRecognitionCategory(request)
        }

    suspend fun compareRecognitionCandidates(
        timeframe: String = "all",
        locality: String? = null,
        categoryId: Int? = null,
        limit: Int = 20
    ): ApiResult<RecognitionCandidatesCompareData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().compareRecognitionCandidates(
                timeframe = timeframe,
                locality = locality?.trim()?.takeIf { it.isNotEmpty() },
                categoryId = categoryId,
                limit = limit
            )
        }

    suspend fun getRecognitions(
        status: String? = null,
        categoryId: Int? = null,
        citizenId: Int? = null,
        year: Int? = null,
        page: Int = 1,
        limit: Int = 25
    ): ApiResult<RecognitionsListData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getSuperAdminRecognitions(
                status = status?.takeIf { it.isNotBlank() },
                categoryId = categoryId,
                citizenId = citizenId,
                year = year,
                page = page,
                limit = limit
            )
        }

    suspend fun nominateCitizenForRecognition(request: NominateCitizenRequest): ApiResult<CitizenRecognitionItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().nominateCitizenForRecognition(request)
        }

    suspend fun decideOrAwardRecognition(
        recognitionId: Int,
        status: String,
        reason: String? = null,
        privateAdminNotes: String? = null
    ): ApiResult<CitizenRecognitionItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().decideOrAwardRecognition(
                recognitionId = recognitionId,
                request = RecognitionDecisionRequest(
                    status = status,
                    reason = reason?.trim()?.takeIf { it.isNotEmpty() },
                    privateAdminNotes = privateAdminNotes?.trim()?.takeIf { it.isNotEmpty() }
                )
            )
        }

    suspend fun downloadCertificatePdf(recognitionId: Int, cacheDir: File): ApiResult<File> =
        withContext(Dispatchers.IO) {
            try {
                val resp = ApiClient.getService().downloadSuperAdminCertificatePdf(recognitionId)
                if (!resp.isSuccessful || resp.body() == null) {
                    return@withContext ApiResult.Error("Could not download certificate PDF (HTTP ${resp.code()}).")
                }
                val certDir = File(cacheDir, "certificates").apply { mkdirs() }
                val outFile = File(certDir, "civicfix_recognition_$recognitionId.pdf")
                resp.body()!!.byteStream().use { input ->
                    outFile.outputStream().use { output -> input.copyTo(output) }
                }
                ApiResult.Success(outFile)
            } catch (e: Exception) {
                ApiResult.Error(e.message ?: "Failed to save certificate PDF.")
            }
        }

    private fun wrapPaged(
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
