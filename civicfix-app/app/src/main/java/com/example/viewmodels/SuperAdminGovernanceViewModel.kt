package com.example.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.models.AchievementItem
import com.example.models.AdminDuplicateReviewItem
import com.example.models.AdminFraudAssessmentItem
import com.example.models.AuditChainVerificationData
import com.example.models.AuditLogItem
import com.example.models.CitizenRecognitionItem
import com.example.models.ContributionLedgerItem
import com.example.models.ContributionRuleItem
import com.example.models.CreateDepartmentAdminRequest
import com.example.models.CreateDepartmentRequest
import com.example.models.CreateGuidanceRequest
import com.example.models.CreateJurisdictionRequest
import com.example.models.CreateRecognitionCategoryRequest
import com.example.models.CreateSlaPolicyRequest
import com.example.models.Department
import com.example.models.DepartmentAdminAccount
import com.example.models.DepartmentAnalyticsLeaderboardData
import com.example.models.DepartmentLeaderboardSummary
import com.example.models.DepartmentPerformanceRow
import com.example.models.DirectorySummary
import com.example.models.DirectoryUserItem
import com.example.models.FeedComment
import com.example.models.FraudFlagItem
import com.example.models.GuidanceArticle
import com.example.models.HotspotAlertItem
import com.example.models.JurisdictionItem
import com.example.models.JurisdictionsListData
import com.example.models.ManualTrustActionResult
import com.example.models.ModerationReportItem
import com.example.models.NominateCitizenRequest
import com.example.models.PredictiveHotspotItem
import com.example.models.PredictiveHotspotsData
import com.example.models.RecognitionCandidateItem
import com.example.models.RecognitionCandidatesCompareData
import com.example.models.RecognitionCategoryItem
import com.example.models.RecognitionsListData
import com.example.models.SlaEvaluateResult
import com.example.models.SlaOverviewData
import com.example.models.SlaPolicyItem
import com.example.models.SuperAdminUsersDirectoryData
import com.example.models.UpdateContributionRuleRequest
import com.example.models.UpdateDepartmentAdminRequest
import com.example.models.UpdateDepartmentRequest
import com.example.models.UpdateGuidanceRequest
import com.example.models.UpdateJurisdictionRequest
import com.example.models.UpdateSlaPolicyRequest
import com.example.models.VerificationQueueItem
import com.example.models.VerificationScoreWeights
import com.example.models.WardDashboardData
import com.example.network.ApiResult
import com.example.repositories.PaginatedAuditLogs
import com.example.repositories.SuperAdminRepository
import com.example.repositories.V3CivicRepository
import com.example.repositories.V4EnhancementsRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class GovernanceSection {
    LEADERBOARD,
    CITIZENS,
    RECOGNITION,
    DEPARTMENTS,
    DEPT_ADMINS,
    MODERATION,
    AUDIT_LOGS,
    WARDS_JURISDICTIONS,
    SLA_MANAGEMENT,
    FRAUD_REVIEW,
    RULES_GUIDANCE,
    VERIFICATION_TRUST
}

data class SuperAdminGovernanceUiState(
    val activeSection: GovernanceSection = GovernanceSection.LEADERBOARD,
    val isLoading: Boolean = false,
    val isSubmitting: Boolean = false,
    val errorMessage: String? = null,
    val leaderboardSummary: DepartmentLeaderboardSummary? = null,
    val leaderboardRows: List<DepartmentPerformanceRow> = emptyList(),
    val departments: List<Department> = emptyList(),
    val deptAdmins: List<DepartmentAdminAccount> = emptyList(),
    val moderationReports: List<ModerationReportItem> = emptyList(),
    val auditLogs: List<AuditLogItem> = emptyList(),
    val auditVerification: AuditChainVerificationData? = null,
    val selectedDateRangeTag: String = "ALL",
    val selectedAuditAction: String? = null,
    val auditCurrentPage: Int = 1,
    val auditHasMore: Boolean = false,
    // V3 Super Admin Governance state
    val wardDashboard: WardDashboardData? = null,
    val jurisdictions: List<JurisdictionItem> = emptyList(),
    val hotspotAlerts: List<HotspotAlertItem> = emptyList(),
    val predictiveHotspots: List<PredictiveHotspotItem> = emptyList(),
    val slaOverview: SlaOverviewData? = null,
    val slaPolicies: List<SlaPolicyItem> = emptyList(),
    val slaLastEvaluation: SlaEvaluateResult? = null,
    val fraudFlags: List<FraudFlagItem> = emptyList(),
    val contributionRules: List<ContributionRuleItem> = emptyList(),
    val guidanceArticles: List<GuidanceArticle> = emptyList(),
    // V4 Trust & Verification Governance state
    val verificationQueue: List<VerificationQueueItem> = emptyList(),
    val verificationWeights: VerificationScoreWeights? = null,
    val achievementRules: List<AchievementItem> = emptyList(),
    val adminDuplicateReviews: List<AdminDuplicateReviewItem> = emptyList(),
    val adminFraudAssessments: List<AdminFraudAssessmentItem> = emptyList(),
    // Citizen Management Directory state
    val directoryUsers: List<DirectoryUserItem> = emptyList(),
    val directorySummary: DirectorySummary = DirectorySummary(),
    val directoryPage: Int = 1,
    val directoryTotalPages: Int = 1,
    val directoryTotal: Int = 0,
    val directoryRoleFilter: String? = "citizen",
    val directoryTrustFilter: String? = null,
    val directorySearch: String = "",
    val directoryLocality: String = "",
    val directorySortBy: String = "verified_impact",
    // Government Recognition & Awards state
    val recognitionCategories: List<RecognitionCategoryItem> = emptyList(),
    val recognitionCandidates: List<RecognitionCandidateItem> = emptyList(),
    val recognitions: List<CitizenRecognitionItem> = emptyList(),
    val recognitionStatusFilter: String? = null,
    val recognitionTimeframeFilter: String = "all",
    val recognitionCategoryFilterId: Int? = null,
    val recognitionLocalityFilter: String = ""
)

data class GovernanceMutationResult(
    val success: Boolean,
    val message: String? = null,
    val ignoredDuplicate: Boolean = false
)

interface GovernanceDataSource {
    suspend fun getLeaderboard(): ApiResult<DepartmentAnalyticsLeaderboardData>
    suspend fun getDepartments(includeInactive: Boolean): ApiResult<List<Department>>
    suspend fun createDepartment(request: CreateDepartmentRequest): ApiResult<Department>
    suspend fun updateDepartment(id: Int, request: UpdateDepartmentRequest): ApiResult<Department>
    suspend fun getDepartmentAdmins(): ApiResult<List<DepartmentAdminAccount>>
    suspend fun createDepartmentAdmin(request: CreateDepartmentAdminRequest): ApiResult<DepartmentAdminAccount>
    suspend fun updateDepartmentAdmin(id: Int, request: UpdateDepartmentAdminRequest): ApiResult<DepartmentAdminAccount>
    suspend fun activateDepartmentAdmin(id: Int, reason: String?): ApiResult<DepartmentAdminAccount>
    suspend fun deactivateDepartmentAdmin(id: Int, reason: String?): ApiResult<DepartmentAdminAccount>
    suspend fun getModerationReports(): ApiResult<List<ModerationReportItem>>
    suspend fun reviewModerationReport(reportId: Int, status: String, reviewNotes: String?): ApiResult<ModerationReportItem>
    suspend fun moderateComment(commentId: Int, moderationStatus: String, reason: String?): ApiResult<FeedComment>
    suspend fun getAuditLogs(page: Int, limit: Int): ApiResult<PaginatedAuditLogs>
    suspend fun verifyAuditChain(): ApiResult<AuditChainVerificationData>

    suspend fun getLeaderboard(
        dateFrom: String?,
        dateTo: String?
    ): ApiResult<DepartmentAnalyticsLeaderboardData> = getLeaderboard()

    suspend fun getAuditLogs(
        action: String?,
        page: Int,
        limit: Int
    ): ApiResult<PaginatedAuditLogs> = getAuditLogs(page, limit)

    // V3 Governance default methods (keep existing test fakes source-compatible)
    suspend fun getWardsDashboard(): ApiResult<WardDashboardData> = ApiResult.Success(WardDashboardData())
    suspend fun getJurisdictions(includeInactive: Boolean): ApiResult<JurisdictionsListData> = ApiResult.Success(JurisdictionsListData())
    suspend fun createJurisdiction(request: CreateJurisdictionRequest): ApiResult<JurisdictionItem> = ApiResult.Error("Not implemented")
    suspend fun updateJurisdiction(id: Int, request: UpdateJurisdictionRequest): ApiResult<JurisdictionItem> = ApiResult.Error("Not implemented")
    suspend fun getHotspotAlerts(status: String? = "active"): ApiResult<List<HotspotAlertItem>> = ApiResult.Success(emptyList())
    suspend fun acknowledgeHotspotAlert(alertId: Int): ApiResult<HotspotAlertItem> = ApiResult.Error("Not implemented")
    suspend fun getPredictiveHotspots(): ApiResult<PredictiveHotspotsData> = ApiResult.Success(PredictiveHotspotsData())
    suspend fun getSlaOverview(): ApiResult<SlaOverviewData> = ApiResult.Success(SlaOverviewData())
    suspend fun getSlaPolicies(includeInactive: Boolean): ApiResult<List<SlaPolicyItem>> = ApiResult.Success(emptyList())
    suspend fun createSlaPolicy(request: CreateSlaPolicyRequest): ApiResult<SlaPolicyItem> = ApiResult.Error("Not implemented")
    suspend fun updateSlaPolicy(id: Int, request: UpdateSlaPolicyRequest): ApiResult<SlaPolicyItem> = ApiResult.Error("Not implemented")
    suspend fun evaluateSla(): ApiResult<SlaEvaluateResult> = ApiResult.Error("Not implemented")
    suspend fun getFraudFlags(): ApiResult<List<FraudFlagItem>> = ApiResult.Success(emptyList())
    suspend fun reviewFraudFlag(flagId: Int, status: String, reviewNotes: String?): ApiResult<FraudFlagItem> = ApiResult.Error("Not implemented")
    suspend fun getContributionRules(): ApiResult<List<ContributionRuleItem>> = ApiResult.Success(emptyList())
    suspend fun updateContributionRule(actionCode: String, request: UpdateContributionRuleRequest): ApiResult<ContributionRuleItem> = ApiResult.Error("Not implemented")
    suspend fun getGuidanceArticles(includeUnpublished: Boolean): ApiResult<List<GuidanceArticle>> = ApiResult.Success(emptyList())
    suspend fun createGuidanceArticle(request: CreateGuidanceRequest): ApiResult<GuidanceArticle> = ApiResult.Error("Not implemented")
    suspend fun updateGuidanceArticle(id: Int, request: UpdateGuidanceRequest): ApiResult<GuidanceArticle> = ApiResult.Error("Not implemented")

    // V4 Governance default methods (keep existing test fakes source-compatible)
    suspend fun getVerificationQueue(): ApiResult<List<VerificationQueueItem>> = ApiResult.Success(emptyList())
    suspend fun getVerificationWeights(): ApiResult<VerificationScoreWeights> = ApiResult.Success(VerificationScoreWeights())
    suspend fun updateVerificationWeights(weights: VerificationScoreWeights): ApiResult<VerificationScoreWeights> = ApiResult.Error("Not implemented")
    suspend fun getAchievementRules(): ApiResult<List<AchievementItem>> = ApiResult.Success(emptyList())
    suspend fun adjustContribution(userId: Int?, pointsDelta: Int?, reason: String, reverseLedgerId: Int? = null): ApiResult<ContributionLedgerItem> =
        ApiResult.Error("Not implemented")
    suspend fun getAdminDuplicates(): ApiResult<List<AdminDuplicateReviewItem>> = ApiResult.Success(emptyList())
    suspend fun decideAdminDuplicate(matchId: Int, decision: String, reason: String?): ApiResult<Map<String, Any?>> =
        ApiResult.Error("Not implemented")
    suspend fun getAdminFraudAssessments(): ApiResult<List<AdminFraudAssessmentItem>> = ApiResult.Success(emptyList())
    suspend fun decideAdminFraud(issueId: Int, action: String, reason: String?): ApiResult<AdminFraudAssessmentItem> =
        ApiResult.Error("Not implemented")

    // Citizen Management & Government Recognition default methods (test-safe)
    suspend fun getUsersDirectory(
        role: String?,
        search: String?,
        locality: String?,
        trustStatus: String?,
        sortBy: String,
        page: Int,
        limit: Int
    ): ApiResult<SuperAdminUsersDirectoryData> = ApiResult.Success(SuperAdminUsersDirectoryData())

    suspend fun updateCitizenManualTrustStatus(
        userId: Int,
        action: String,
        reason: String,
        privateAdminNotes: String?
    ): ApiResult<ManualTrustActionResult> = ApiResult.Error("Not implemented")

    suspend fun getRecognitionCategories(): ApiResult<List<RecognitionCategoryItem>> = ApiResult.Success(emptyList())

    suspend fun createRecognitionCategory(request: CreateRecognitionCategoryRequest): ApiResult<RecognitionCategoryItem> =
        ApiResult.Error("Not implemented")

    suspend fun compareRecognitionCandidates(
        timeframe: String,
        locality: String?,
        categoryId: Int?
    ): ApiResult<RecognitionCandidatesCompareData> = ApiResult.Success(RecognitionCandidatesCompareData())

    suspend fun getRecognitions(
        status: String?,
        categoryId: Int?
    ): ApiResult<RecognitionsListData> = ApiResult.Success(RecognitionsListData())

    suspend fun nominateCitizen(request: NominateCitizenRequest): ApiResult<CitizenRecognitionItem> =
        ApiResult.Error("Not implemented")

    suspend fun decideRecognition(
        recognitionId: Int,
        status: String,
        reason: String?,
        privateAdminNotes: String?
    ): ApiResult<CitizenRecognitionItem> = ApiResult.Error("Not implemented")
}

class RepositoryGovernanceDataSource(
    private val repo: SuperAdminRepository = SuperAdminRepository(),
    private val v3Repo: V3CivicRepository = V3CivicRepository(),
    private val v4Repo: V4EnhancementsRepository = V4EnhancementsRepository()
) : GovernanceDataSource {
    override suspend fun getLeaderboard() = repo.getDepartmentAnalyticsLeaderboard()
    override suspend fun getLeaderboard(dateFrom: String?, dateTo: String?) =
        repo.getDepartmentAnalyticsLeaderboard(dateFrom = dateFrom, dateTo = dateTo)
    override suspend fun getDepartments(includeInactive: Boolean) = repo.getDepartments(includeInactive)
    override suspend fun createDepartment(request: CreateDepartmentRequest) = repo.createDepartment(request)
    override suspend fun updateDepartment(id: Int, request: UpdateDepartmentRequest) = repo.updateDepartment(id, request)
    override suspend fun getDepartmentAdmins() = repo.getDepartmentAdmins()
    override suspend fun createDepartmentAdmin(request: CreateDepartmentAdminRequest) = repo.createDepartmentAdmin(request)
    override suspend fun updateDepartmentAdmin(id: Int, request: UpdateDepartmentAdminRequest) = repo.updateDepartmentAdmin(id, request)
    override suspend fun activateDepartmentAdmin(id: Int, reason: String?) = repo.activateDepartmentAdmin(id, reason)
    override suspend fun deactivateDepartmentAdmin(id: Int, reason: String?) = repo.deactivateDepartmentAdmin(id, reason)
    override suspend fun getModerationReports() = repo.getModerationReports()
    override suspend fun reviewModerationReport(reportId: Int, status: String, reviewNotes: String?) =
        repo.reviewModerationReport(reportId, status, reviewNotes)
    override suspend fun moderateComment(commentId: Int, moderationStatus: String, reason: String?) =
        repo.moderateComment(commentId, moderationStatus, reason)
    override suspend fun getAuditLogs(page: Int, limit: Int) = repo.getAuditLogs(page = page, limit = limit)
    override suspend fun getAuditLogs(action: String?, page: Int, limit: Int) =
        repo.getAuditLogs(action = action, page = page, limit = limit)
    override suspend fun verifyAuditChain() = repo.verifyAuditChain()

    // V3 Governance delegations
    override suspend fun getWardsDashboard() = v3Repo.getWardsDashboard()
    override suspend fun getJurisdictions(includeInactive: Boolean) = v3Repo.getJurisdictions(includeInactive = includeInactive)
    override suspend fun createJurisdiction(request: CreateJurisdictionRequest) = v3Repo.createJurisdiction(request)
    override suspend fun updateJurisdiction(id: Int, request: UpdateJurisdictionRequest) = v3Repo.updateJurisdiction(id, request)
    override suspend fun getHotspotAlerts(status: String?) = v3Repo.getHotspotAlerts(status)
    override suspend fun acknowledgeHotspotAlert(alertId: Int) = v3Repo.acknowledgeHotspotAlert(alertId)
    override suspend fun getPredictiveHotspots() = v3Repo.getPredictiveHotspots()
    override suspend fun getSlaOverview() = v3Repo.getSlaOverview()
    override suspend fun getSlaPolicies(includeInactive: Boolean) = v3Repo.getSlaPolicies(includeInactive = includeInactive)
    override suspend fun createSlaPolicy(request: CreateSlaPolicyRequest) = v3Repo.createSlaPolicy(request)
    override suspend fun updateSlaPolicy(id: Int, request: UpdateSlaPolicyRequest) = v3Repo.updateSlaPolicy(id, request)
    override suspend fun evaluateSla() = v3Repo.evaluateSla()
    override suspend fun getFraudFlags() = v3Repo.getFraudFlags(page = 1, limit = 40)
    override suspend fun reviewFraudFlag(flagId: Int, status: String, reviewNotes: String?) =
        v3Repo.reviewFraudFlag(flagId, status, reviewNotes)
    override suspend fun getContributionRules() = v3Repo.getContributionRules()
    override suspend fun updateContributionRule(actionCode: String, request: UpdateContributionRuleRequest) =
        v3Repo.updateContributionRule(actionCode, request)
    override suspend fun getGuidanceArticles(includeUnpublished: Boolean) =
        v3Repo.getGuidanceArticles(includeUnpublished = includeUnpublished)
    override suspend fun createGuidanceArticle(request: CreateGuidanceRequest) = v3Repo.createGuidanceArticle(request)
    override suspend fun updateGuidanceArticle(id: Int, request: UpdateGuidanceRequest) = v3Repo.updateGuidanceArticle(id, request)

    // V4 Governance delegations
    override suspend fun getVerificationQueue() = v4Repo.getVerificationQueue()
    override suspend fun getVerificationWeights() = v4Repo.getVerificationWeights()
    override suspend fun updateVerificationWeights(weights: VerificationScoreWeights) = v4Repo.updateVerificationWeights(weights)
    override suspend fun getAchievementRules() = v4Repo.getAchievementRules()
    override suspend fun adjustContribution(
        userId: Int?,
        pointsDelta: Int?,
        reason: String,
        reverseLedgerId: Int?
    ) = v4Repo.adjustContribution(userId, pointsDelta, reason, reverseLedgerId)
    override suspend fun getAdminDuplicates() = v4Repo.getAdminDuplicates()
    override suspend fun decideAdminDuplicate(matchId: Int, decision: String, reason: String?) =
        v4Repo.decideAdminDuplicate(matchId, decision, reason)
    override suspend fun getAdminFraudAssessments() = v4Repo.getAdminFraudAssessments()
    override suspend fun decideAdminFraud(issueId: Int, action: String, reason: String?) =
        v4Repo.decideAdminFraud(issueId, action, reason)

    // Citizen Management & Government Recognition delegations
    override suspend fun getUsersDirectory(
        role: String?,
        search: String?,
        locality: String?,
        trustStatus: String?,
        sortBy: String,
        page: Int,
        limit: Int
    ) = repo.getUsersDirectory(
        role = role,
        citizenOnly = role.equals("citizen", ignoreCase = true),
        search = search,
        locality = locality,
        trustStatus = trustStatus,
        sortBy = sortBy,
        page = page,
        limit = limit
    )

    override suspend fun updateCitizenManualTrustStatus(
        userId: Int,
        action: String,
        reason: String,
        privateAdminNotes: String?
    ) = repo.updateCitizenManualTrustStatus(userId, action, reason, privateAdminNotes)

    override suspend fun getRecognitionCategories() = repo.getRecognitionCategories(activeOnly = false)

    override suspend fun createRecognitionCategory(request: CreateRecognitionCategoryRequest) =
        repo.createRecognitionCategory(request)

    override suspend fun compareRecognitionCandidates(
        timeframe: String,
        locality: String?,
        categoryId: Int?
    ) = repo.compareRecognitionCandidates(timeframe = timeframe, locality = locality, categoryId = categoryId)

    override suspend fun getRecognitions(status: String?, categoryId: Int?) =
        repo.getRecognitions(status = status, categoryId = categoryId)

    override suspend fun nominateCitizen(request: NominateCitizenRequest) =
        repo.nominateCitizenForRecognition(request)

    override suspend fun decideRecognition(
        recognitionId: Int,
        status: String,
        reason: String?,
        privateAdminNotes: String?
    ) = repo.decideOrAwardRecognition(recognitionId, status, reason, privateAdminNotes)
}

class SuperAdminGovernanceViewModel(
    private val dataSource: GovernanceDataSource = RepositoryGovernanceDataSource()
) : ViewModel() {

    private val _uiState = MutableStateFlow(SuperAdminGovernanceUiState())
    val uiState: StateFlow<SuperAdminGovernanceUiState> = _uiState.asStateFlow()

    private var activeLoadJob: Job? = null
    private var loadSequence: Long = 0L

    fun selectSection(section: GovernanceSection) {
        _uiState.value = _uiState.value.copy(
            activeSection = section,
            auditVerification = if (section == GovernanceSection.AUDIT_LOGS) {
                _uiState.value.auditVerification
            } else {
                null
            }
        )
        loadActiveSection()
    }

    fun loadActiveSection() {
        activeLoadJob?.cancel()
        val seq = ++loadSequence
        val section = _uiState.value.activeSection
        _uiState.value = _uiState.value.copy(
            isLoading = true,
            errorMessage = null
        )

        activeLoadJob = viewModelScope.launch {
            when (section) {
                GovernanceSection.LEADERBOARD -> loadLeaderboardInternal(seq)
                GovernanceSection.CITIZENS -> loadCitizensDirectoryInternal(seq)
                GovernanceSection.RECOGNITION -> loadRecognitionSectionInternal(seq)
                GovernanceSection.DEPARTMENTS -> loadDepartmentsInternal(seq)
                GovernanceSection.DEPT_ADMINS -> loadDeptAdminsInternal(seq)
                GovernanceSection.MODERATION -> loadModerationInternal(seq)
                GovernanceSection.AUDIT_LOGS -> loadAuditLogsInternal(seq)
                GovernanceSection.WARDS_JURISDICTIONS -> loadWardsJurisdictionsInternal(seq)
                GovernanceSection.SLA_MANAGEMENT -> loadSlaManagementInternal(seq)
                GovernanceSection.FRAUD_REVIEW -> loadFraudReviewInternal(seq)
                GovernanceSection.RULES_GUIDANCE -> loadRulesGuidanceInternal(seq)
                GovernanceSection.VERIFICATION_TRUST -> loadVerificationTrustInternal(seq)
            }
        }
    }

    suspend fun ensureDepartmentsLoaded(): List<Department> {
        val current = _uiState.value.departments
        if (current.isNotEmpty()) return current
        return when (val res = dataSource.getDepartments(includeInactive = true)) {
            is ApiResult.Success -> {
                val unique = res.data.distinctBy { it.id }
                _uiState.value = _uiState.value.copy(departments = unique)
                unique
            }
            is ApiResult.Error -> emptyList()
        }
    }

    fun setLeaderboardDateRange(rangeTag: String) {
        if (_uiState.value.selectedDateRangeTag == rangeTag) return
        _uiState.value = _uiState.value.copy(selectedDateRangeTag = rangeTag)
        if (_uiState.value.activeSection == GovernanceSection.LEADERBOARD) {
            loadActiveSection()
        }
    }

    fun setAuditActionFilter(action: String?) {
        val clean = action?.trim()?.takeIf { it.isNotEmpty() && !it.equals("All", ignoreCase = true) }
        if (_uiState.value.selectedAuditAction == clean) return
        _uiState.value = _uiState.value.copy(selectedAuditAction = clean, auditCurrentPage = 1)
        if (_uiState.value.activeSection == GovernanceSection.AUDIT_LOGS) {
            loadActiveSection()
        }
    }

    fun loadMoreAuditLogs() {
        val current = _uiState.value
        if (current.isLoading || !current.auditHasMore || current.activeSection != GovernanceSection.AUDIT_LOGS) return
        val nextPage = current.auditCurrentPage + 1
        val seq = ++loadSequence
        _uiState.value = current.copy(isLoading = true)
        activeLoadJob = viewModelScope.launch {
            when (val res = dataSource.getAuditLogs(action = current.selectedAuditAction, page = nextPage, limit = 30)) {
                is ApiResult.Success -> {
                    if (seq != loadSequence) return@launch
                    val merged = (_uiState.value.auditLogs + res.data.items).distinctBy { it.id }
                    val pagination = res.data.pagination
                    val hasMore = pagination.hasNext || (res.data.items.size >= 30)
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        auditLogs = merged,
                        auditCurrentPage = nextPage,
                        auditHasMore = hasMore
                    )
                }
                is ApiResult.Error -> {
                    if (seq != loadSequence) return@launch
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        errorMessage = res.message
                    )
                }
            }
        }
    }

    private fun resolveDateWindow(tag: String): Pair<String?, String?> {
        val days = when (tag) {
            "7D" -> 7
            "30D" -> 30
            else -> return null to null
        }
        val nowMs = System.currentTimeMillis()
        val fromMs = nowMs - (days * 86_400_000L)
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }
        return sdf.format(java.util.Date(fromMs)) to sdf.format(java.util.Date(nowMs))
    }

    private suspend fun loadLeaderboardInternal(seq: Long) {
        val (dateFrom, dateTo) = resolveDateWindow(_uiState.value.selectedDateRangeTag)
        when (val res = dataSource.getLeaderboard(dateFrom = dateFrom, dateTo = dateTo)) {
            is ApiResult.Success -> {
                if (seq != loadSequence) return
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = null,
                    leaderboardSummary = res.data.summary,
                    leaderboardRows = res.data.effectiveRows
                )
            }
            is ApiResult.Error -> {
                if (seq != loadSequence) return
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = res.message
                )
            }
        }
    }

    private suspend fun loadDepartmentsInternal(seq: Long) {
        when (val res = dataSource.getDepartments(includeInactive = true)) {
            is ApiResult.Success -> {
                if (seq != loadSequence) return
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = null,
                    departments = res.data.distinctBy { it.id }
                )
            }
            is ApiResult.Error -> {
                if (seq != loadSequence) return
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = res.message
                )
            }
        }
    }

    private suspend fun loadDeptAdminsInternal(seq: Long) {
        if (_uiState.value.departments.isEmpty()) {
            val dRes = dataSource.getDepartments(includeInactive = true)
            if (seq != loadSequence) return
            if (dRes is ApiResult.Success) {
                _uiState.value = _uiState.value.copy(departments = dRes.data.distinctBy { it.id })
            }
        }
        when (val res = dataSource.getDepartmentAdmins()) {
            is ApiResult.Success -> {
                if (seq != loadSequence) return
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = null,
                    deptAdmins = res.data.distinctBy { it.id }
                )
            }
            is ApiResult.Error -> {
                if (seq != loadSequence) return
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = res.message
                )
            }
        }
    }

    private suspend fun loadModerationInternal(seq: Long) {
        when (val res = dataSource.getModerationReports()) {
            is ApiResult.Success -> {
                if (seq != loadSequence) return
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = null,
                    moderationReports = res.data.distinctBy { it.id }
                )
            }
            is ApiResult.Error -> {
                if (seq != loadSequence) return
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = res.message
                )
            }
        }
    }

    private suspend fun loadAuditLogsInternal(seq: Long) {
        val actionFilter = _uiState.value.selectedAuditAction
        when (val res = dataSource.getAuditLogs(action = actionFilter, page = 1, limit = 30)) {
            is ApiResult.Success -> {
                if (seq != loadSequence) return
                val pagination = res.data.pagination
                val hasMore = pagination.hasNext || (res.data.items.size >= 30)
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = null,
                    auditLogs = res.data.items.distinctBy { it.id },
                    auditCurrentPage = 1,
                    auditHasMore = hasMore
                )
            }
            is ApiResult.Error -> {
                if (seq != loadSequence) return
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = res.message
                )
            }
        }
    }

    suspend fun createDepartment(request: CreateDepartmentRequest): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) {
            return GovernanceMutationResult(success = false, ignoredDuplicate = true)
        }
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.createDepartment(request)) {
                is ApiResult.Success -> {
                    loadActiveSection()
                    GovernanceMutationResult(success = true, message = "Department created.")
                }
                is ApiResult.Error -> GovernanceMutationResult(success = false, message = res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    suspend fun updateDepartment(id: Int, request: UpdateDepartmentRequest): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) {
            return GovernanceMutationResult(success = false, ignoredDuplicate = true)
        }
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.updateDepartment(id, request)) {
                is ApiResult.Success -> {
                    loadActiveSection()
                    GovernanceMutationResult(success = true, message = "Department updated.")
                }
                is ApiResult.Error -> GovernanceMutationResult(success = false, message = res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    suspend fun createDepartmentAdmin(request: CreateDepartmentAdminRequest): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) {
            return GovernanceMutationResult(success = false, ignoredDuplicate = true)
        }
        if (request.departmentId <= 0) {
            return GovernanceMutationResult(
                success = false,
                message = "Please select a valid active department."
            )
        }
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.createDepartmentAdmin(request)) {
                is ApiResult.Success -> {
                    val created = res.data
                    val returnedDeptId = created.effectiveDepartmentId
                    if (returnedDeptId != null && returnedDeptId != request.departmentId) {
                        refreshDeptAdminsAuthoritative()
                        return GovernanceMutationResult(
                            success = false,
                            message = "Server returned department #$returnedDeptId instead of #${request.departmentId}."
                        )
                    }

                    // Immediately update deduplicated state by unique admin ID, then verify via authoritative refresh
                    _uiState.value = _uiState.value.copy(
                        deptAdmins = mergeAdminById(_uiState.value.deptAdmins, created)
                    )
                    val refreshed = refreshDeptAdminsAuthoritative()
                    if (refreshed is ApiResult.Success) {
                        val persisted = refreshed.data.firstOrNull { it.id == created.id }
                        if (persisted != null && persisted.effectiveDepartmentId != request.departmentId) {
                            return GovernanceMutationResult(
                                success = false,
                                message = "Department assignment was not saved on the server."
                            )
                        }
                    }
                    GovernanceMutationResult(success = true, message = "Department admin created.")
                }
                is ApiResult.Error -> GovernanceMutationResult(success = false, message = res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    suspend fun updateDepartmentAdmin(
        adminId: Int,
        name: String?,
        phone: String?,
        departmentId: Int?
    ): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) {
            return GovernanceMutationResult(success = false, ignoredDuplicate = true)
        }
        if (departmentId == null || departmentId <= 0) {
            return GovernanceMutationResult(
                success = false,
                message = "A department administrator must be assigned to an active department."
            )
        }
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            val request = UpdateDepartmentAdminRequest(
                name = name?.trim()?.takeIf { it.isNotEmpty() },
                phone = phone?.trim()?.takeIf { it.isNotEmpty() },
                departmentId = departmentId
            )
            return when (val res = dataSource.updateDepartmentAdmin(adminId, request)) {
                is ApiResult.Success -> {
                    val updated = res.data
                    val returnedDeptId = updated.effectiveDepartmentId
                    if (returnedDeptId != null && returnedDeptId != departmentId) {
                        refreshDeptAdminsAuthoritative()
                        return GovernanceMutationResult(
                            success = false,
                            message = "Server did not persist the selected department assignment."
                        )
                    }

                    // Immediately reflect updated admin in deduplicated state by ID
                    _uiState.value = _uiState.value.copy(
                        deptAdmins = mergeAdminById(_uiState.value.deptAdmins, updated)
                    )
                    // Perform one authoritative server refresh to confirm persistence
                    val refreshed = refreshDeptAdminsAuthoritative()
                    if (refreshed is ApiResult.Success) {
                        val persisted = refreshed.data.firstOrNull { it.id == adminId }
                        if (persisted != null && persisted.effectiveDepartmentId != departmentId) {
                            return GovernanceMutationResult(
                                success = false,
                                message = "Department assignment was not persisted on the server."
                            )
                        }
                    }
                    GovernanceMutationResult(success = true, message = "Department admin updated.")
                }
                is ApiResult.Error -> GovernanceMutationResult(success = false, message = res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    suspend fun toggleDepartmentAdminActive(
        admin: DepartmentAdminAccount,
        reason: String?
    ): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) {
            return GovernanceMutationResult(success = false, ignoredDuplicate = true)
        }
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            val res = if (admin.isActive) {
                dataSource.deactivateDepartmentAdmin(admin.id, reason)
            } else {
                dataSource.activateDepartmentAdmin(admin.id, reason)
            }
            return when (res) {
                is ApiResult.Success -> {
                    _uiState.value = _uiState.value.copy(
                        deptAdmins = mergeAdminById(_uiState.value.deptAdmins, res.data)
                    )
                    refreshDeptAdminsAuthoritative()
                    GovernanceMutationResult(success = true, message = "Account updated.")
                }
                is ApiResult.Error -> GovernanceMutationResult(success = false, message = res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    suspend fun reviewReport(reportId: Int, status: String): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) {
            return GovernanceMutationResult(success = false, ignoredDuplicate = true)
        }
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.reviewModerationReport(reportId, status, "Reviewed by Super Admin")) {
                is ApiResult.Success -> {
                    loadActiveSection()
                    GovernanceMutationResult(success = true, message = "Report marked $status.")
                }
                is ApiResult.Error -> GovernanceMutationResult(success = false, message = res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    suspend fun moderateComment(commentId: Int, moderationStatus: String): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) {
            return GovernanceMutationResult(success = false, ignoredDuplicate = true)
        }
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.moderateComment(commentId, moderationStatus, "Moderated by Super Admin")) {
                is ApiResult.Success -> {
                    loadActiveSection()
                    GovernanceMutationResult(success = true, message = "Comment status set to $moderationStatus.")
                }
                is ApiResult.Error -> GovernanceMutationResult(success = false, message = res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    suspend fun verifyAuditChain(): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) {
            return GovernanceMutationResult(success = false, ignoredDuplicate = true)
        }
        _uiState.value = _uiState.value.copy(isSubmitting = true, isLoading = true)
        try {
            return when (val res = dataSource.verifyAuditChain()) {
                is ApiResult.Success -> {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        auditVerification = res.data
                    )
                    GovernanceMutationResult(success = true)
                }
                is ApiResult.Error -> {
                    _uiState.value = _uiState.value.copy(isLoading = false)
                    GovernanceMutationResult(success = false, message = res.message)
                }
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    // =========================================================================
    // V3 Super Admin Governance Loaders & Mutations
    // =========================================================================

    private suspend fun loadWardsJurisdictionsInternal(seq: Long) {
        coroutineScope {
            val wardDef = async { dataSource.getWardsDashboard() }
            val jurDef = async { dataSource.getJurisdictions(includeInactive = true) }
            val alertsDef = async { dataSource.getHotspotAlerts(status = "active") }
            val predDef = async { dataSource.getPredictiveHotspots() }
            val wardRes = wardDef.await()
            val jurRes = jurDef.await()
            val alertsRes = alertsDef.await()
            val predRes = predDef.await()
            if (seq != loadSequence) return@coroutineScope

            val errorMsg = when {
                wardRes is ApiResult.Error && jurRes is ApiResult.Error -> wardRes.message
                else -> null
            }
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                errorMessage = errorMsg,
                wardDashboard = (wardRes as? ApiResult.Success)?.data,
                jurisdictions = (jurRes as? ApiResult.Success)?.data?.effectiveItems?.distinctBy { it.id }.orEmpty(),
                hotspotAlerts = (alertsRes as? ApiResult.Success)?.data.orEmpty(),
                predictiveHotspots = (predRes as? ApiResult.Success)?.data?.effectivePredictions.orEmpty()
            )
        }
    }

    suspend fun acknowledgeHotspotAlert(alertId: Int): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) return GovernanceMutationResult(false, ignoredDuplicate = true)
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.acknowledgeHotspotAlert(alertId)) {
                is ApiResult.Success -> {
                    loadActiveSection()
                    GovernanceMutationResult(true, "Hotspot alert acknowledged.")
                }
                is ApiResult.Error -> GovernanceMutationResult(false, res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    private suspend fun loadSlaManagementInternal(seq: Long) {
        coroutineScope {
            val overviewDef = async { dataSource.getSlaOverview() }
            val policiesDef = async { dataSource.getSlaPolicies(includeInactive = true) }
            val overviewRes = overviewDef.await()
            val policiesRes = policiesDef.await()
            if (seq != loadSequence) return@coroutineScope

            val errorMsg = when {
                overviewRes is ApiResult.Error && policiesRes is ApiResult.Error -> overviewRes.message
                else -> null
            }
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                errorMessage = errorMsg,
                slaOverview = (overviewRes as? ApiResult.Success)?.data,
                slaPolicies = (policiesRes as? ApiResult.Success)?.data?.distinctBy { it.id }.orEmpty()
            )
        }
    }

    private suspend fun loadFraudReviewInternal(seq: Long) {
        coroutineScope {
            val flagsDef = async { dataSource.getFraudFlags() }
            val assessDef = async { dataSource.getAdminFraudAssessments() }
            val dupDef = async { dataSource.getAdminDuplicates() }

            val flagsRes = flagsDef.await()
            val assessRes = assessDef.await()
            val dupRes = dupDef.await()
            if (seq != loadSequence) return@coroutineScope

            val errorMsg = when {
                flagsRes is ApiResult.Error && assessRes is ApiResult.Error && dupRes is ApiResult.Error -> flagsRes.message
                else -> null
            }
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                errorMessage = errorMsg,
                fraudFlags = (flagsRes as? ApiResult.Success)?.data?.distinctBy { it.id } ?: _uiState.value.fraudFlags,
                adminFraudAssessments = (assessRes as? ApiResult.Success)?.data ?: _uiState.value.adminFraudAssessments,
                adminDuplicateReviews = (dupRes as? ApiResult.Success)?.data ?: _uiState.value.adminDuplicateReviews
            )
        }
    }

    suspend fun decideAdminDuplicate(matchId: Int, decision: String, reason: String?): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) return GovernanceMutationResult(false, ignoredDuplicate = true)
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.decideAdminDuplicate(matchId, decision, reason)) {
                is ApiResult.Success -> {
                    loadActiveSection()
                    GovernanceMutationResult(true, "Duplicate match decision recorded.")
                }
                is ApiResult.Error -> GovernanceMutationResult(false, res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    suspend fun decideAdminFraud(issueId: Int, action: String, reason: String?): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) return GovernanceMutationResult(false, ignoredDuplicate = true)
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.decideAdminFraud(issueId, action, reason)) {
                is ApiResult.Success -> {
                    loadActiveSection()
                    GovernanceMutationResult(true, "Fraud verification updated (${res.data.verificationStatus}).")
                }
                is ApiResult.Error -> GovernanceMutationResult(false, res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    private suspend fun loadRulesGuidanceInternal(seq: Long) {
        coroutineScope {
            val rulesDef = async { dataSource.getContributionRules() }
            val guideDef = async { dataSource.getGuidanceArticles(includeUnpublished = true) }
            val rulesRes = rulesDef.await()
            val guideRes = guideDef.await()
            if (seq != loadSequence) return@coroutineScope

            val errorMsg = when {
                rulesRes is ApiResult.Error && guideRes is ApiResult.Error -> rulesRes.message
                else -> null
            }
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                errorMessage = errorMsg,
                contributionRules = (rulesRes as? ApiResult.Success)?.data.orEmpty(),
                guidanceArticles = (guideRes as? ApiResult.Success)?.data?.distinctBy { it.id }.orEmpty()
            )
        }
    }

    suspend fun createJurisdiction(request: CreateJurisdictionRequest): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) return GovernanceMutationResult(false, ignoredDuplicate = true)
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.createJurisdiction(request)) {
                is ApiResult.Success -> {
                    loadActiveSection()
                    GovernanceMutationResult(true, "Jurisdiction created.")
                }
                is ApiResult.Error -> GovernanceMutationResult(false, res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    suspend fun updateJurisdiction(id: Int, request: UpdateJurisdictionRequest): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) return GovernanceMutationResult(false, ignoredDuplicate = true)
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.updateJurisdiction(id, request)) {
                is ApiResult.Success -> {
                    loadActiveSection()
                    GovernanceMutationResult(true, "Jurisdiction updated.")
                }
                is ApiResult.Error -> GovernanceMutationResult(false, res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    suspend fun createSlaPolicy(request: CreateSlaPolicyRequest): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) return GovernanceMutationResult(false, ignoredDuplicate = true)
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.createSlaPolicy(request)) {
                is ApiResult.Success -> {
                    loadActiveSection()
                    GovernanceMutationResult(true, "SLA policy created.")
                }
                is ApiResult.Error -> GovernanceMutationResult(false, res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    suspend fun updateSlaPolicy(id: Int, request: UpdateSlaPolicyRequest): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) return GovernanceMutationResult(false, ignoredDuplicate = true)
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.updateSlaPolicy(id, request)) {
                is ApiResult.Success -> {
                    loadActiveSection()
                    GovernanceMutationResult(true, "SLA policy updated.")
                }
                is ApiResult.Error -> GovernanceMutationResult(false, res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    suspend fun evaluateSlaNow(): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) return GovernanceMutationResult(false, ignoredDuplicate = true)
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.evaluateSla()) {
                is ApiResult.Success -> {
                    _uiState.value = _uiState.value.copy(slaLastEvaluation = res.data)
                    loadActiveSection()
                    GovernanceMutationResult(
                        true,
                        res.data.message?.takeIf { it.isNotBlank() }
                            ?: "Evaluated ${res.data.evaluatedCount} issues (${res.data.breachedCount} breached, ${res.data.escalatedCount} escalated)."
                    )
                }
                is ApiResult.Error -> GovernanceMutationResult(false, res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    suspend fun reviewFraudFlag(flagId: Int, status: String, notes: String?): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) return GovernanceMutationResult(false, ignoredDuplicate = true)
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.reviewFraudFlag(flagId, status, notes)) {
                is ApiResult.Success -> {
                    loadActiveSection()
                    GovernanceMutationResult(true, "Fraud flag marked ${status.replace('_', ' ')}.")
                }
                is ApiResult.Error -> GovernanceMutationResult(false, res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    suspend fun updateContributionRule(actionCode: String, request: UpdateContributionRuleRequest): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) return GovernanceMutationResult(false, ignoredDuplicate = true)
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.updateContributionRule(actionCode, request)) {
                is ApiResult.Success -> {
                    loadActiveSection()
                    GovernanceMutationResult(true, "Contribution rule updated.")
                }
                is ApiResult.Error -> GovernanceMutationResult(false, res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    suspend fun createGuidanceArticle(request: CreateGuidanceRequest): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) return GovernanceMutationResult(false, ignoredDuplicate = true)
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.createGuidanceArticle(request)) {
                is ApiResult.Success -> {
                    loadActiveSection()
                    GovernanceMutationResult(true, "Guidance article published.")
                }
                is ApiResult.Error -> GovernanceMutationResult(false, res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    suspend fun updateGuidanceArticle(id: Int, request: UpdateGuidanceRequest): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) return GovernanceMutationResult(false, ignoredDuplicate = true)
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.updateGuidanceArticle(id, request)) {
                is ApiResult.Success -> {
                    loadActiveSection()
                    GovernanceMutationResult(true, "Guidance article updated.")
                }
                is ApiResult.Error -> GovernanceMutationResult(false, res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    private suspend fun loadVerificationTrustInternal(seq: Long) {
        coroutineScope {
            val queueDef = async { dataSource.getVerificationQueue() }
            val weightsDef = async { dataSource.getVerificationWeights() }
            val achDef = async { dataSource.getAchievementRules() }

            val queueRes = queueDef.await()
            val weightsRes = weightsDef.await()
            val achRes = achDef.await()
            if (seq != loadSequence) return@coroutineScope

            val errorMsg = when {
                queueRes is ApiResult.Error && weightsRes is ApiResult.Error -> queueRes.message
                else -> null
            }
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                errorMessage = errorMsg,
                verificationQueue = (queueRes as? ApiResult.Success)?.data ?: _uiState.value.verificationQueue,
                verificationWeights = (weightsRes as? ApiResult.Success)?.data ?: _uiState.value.verificationWeights,
                achievementRules = (achRes as? ApiResult.Success)?.data ?: _uiState.value.achievementRules
            )
        }
    }

    suspend fun updateVerificationWeights(weights: VerificationScoreWeights): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) return GovernanceMutationResult(false, ignoredDuplicate = true)
        val total = weights.imageRelevanceWeight +
            weights.locationPlausibilityWeight +
            weights.descriptionConsistencyWeight +
            weights.duplicateSimilarityWeight +
            weights.communityEvidenceWeight +
            weights.citizenHistoryWeight
        if (total != 100) {
            return GovernanceMutationResult(false, "Trust weights must sum to exactly 100% (currently $total%).")
        }
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.updateVerificationWeights(weights)) {
                is ApiResult.Success -> {
                    _uiState.value = _uiState.value.copy(verificationWeights = res.data)
                    loadActiveSection()
                    GovernanceMutationResult(true, "Trust scoring weights updated.")
                }
                is ApiResult.Error -> GovernanceMutationResult(false, res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    suspend fun adjustCitizenContribution(
        userId: Int?,
        pointsDelta: Int?,
        reason: String,
        reverseLedgerId: Int? = null
    ): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) return GovernanceMutationResult(false, ignoredDuplicate = true)
        if (reason.trim().length < 3) {
            return GovernanceMutationResult(false, "Audit reason must be at least 3 characters.")
        }
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.adjustContribution(userId, pointsDelta, reason.trim(), reverseLedgerId)) {
                is ApiResult.Success -> {
                    loadActiveSection()
                    GovernanceMutationResult(true, "Contribution adjustment recorded in ledger.")
                }
                is ApiResult.Error -> GovernanceMutationResult(false, res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    // --- Citizen Directory & Recognition Governance Actions ---

    fun updateDirectoryFilters(
        roleFilter: String? = _uiState.value.directoryRoleFilter,
        trustFilter: String? = _uiState.value.directoryTrustFilter,
        search: String = _uiState.value.directorySearch,
        locality: String = _uiState.value.directoryLocality,
        sortBy: String = _uiState.value.directorySortBy,
        page: Int = 1
    ) {
        _uiState.value = _uiState.value.copy(
            directoryRoleFilter = roleFilter,
            directoryTrustFilter = trustFilter,
            directorySearch = search,
            directoryLocality = locality,
            directorySortBy = sortBy,
            directoryPage = page.coerceAtLeast(1)
        )
        if (_uiState.value.activeSection == GovernanceSection.CITIZENS) {
            loadActiveSection()
        }
    }

    fun updateRecognitionFilters(
        statusFilter: String? = _uiState.value.recognitionStatusFilter,
        timeframeFilter: String = _uiState.value.recognitionTimeframeFilter,
        categoryId: Int? = _uiState.value.recognitionCategoryFilterId,
        locality: String = _uiState.value.recognitionLocalityFilter
    ) {
        _uiState.value = _uiState.value.copy(
            recognitionStatusFilter = statusFilter,
            recognitionTimeframeFilter = timeframeFilter,
            recognitionCategoryFilterId = categoryId,
            recognitionLocalityFilter = locality
        )
        if (_uiState.value.activeSection == GovernanceSection.RECOGNITION) {
            loadActiveSection()
        }
    }

    private suspend fun loadCitizensDirectoryInternal(seq: Long) {
        val st = _uiState.value
        val res = dataSource.getUsersDirectory(
            role = st.directoryRoleFilter,
            search = st.directorySearch,
            locality = st.directoryLocality,
            trustStatus = st.directoryTrustFilter,
            sortBy = st.directorySortBy,
            page = st.directoryPage,
            limit = 20
        )
        if (seq != loadSequence) return
        when (res) {
            is ApiResult.Success -> _uiState.value = _uiState.value.copy(
                isLoading = false,
                errorMessage = null,
                directoryUsers = res.data.users,
                directorySummary = res.data.summary,
                directoryPage = res.data.pagination.page,
                directoryTotalPages = res.data.pagination.totalPages,
                directoryTotal = res.data.pagination.total
            )
            is ApiResult.Error -> _uiState.value = _uiState.value.copy(
                isLoading = false,
                errorMessage = res.message
            )
        }
    }

    private suspend fun loadRecognitionSectionInternal(seq: Long) {
        val st = _uiState.value
        val (catsRes, compRes, recsRes) = coroutineScope {
            val c1 = async { dataSource.getRecognitionCategories() }
            val c2 = async {
                dataSource.compareRecognitionCandidates(
                    timeframe = st.recognitionTimeframeFilter,
                    locality = st.recognitionLocalityFilter,
                    categoryId = st.recognitionCategoryFilterId
                )
            }
            val c3 = async {
                dataSource.getRecognitions(
                    status = st.recognitionStatusFilter,
                    categoryId = st.recognitionCategoryFilterId
                )
            }
            Triple(c1.await(), c2.await(), c3.await())
        }
        if (seq != loadSequence) return
        val errorMsg = (catsRes as? ApiResult.Error)?.message
            ?: (compRes as? ApiResult.Error)?.message
            ?: (recsRes as? ApiResult.Error)?.message
        _uiState.value = _uiState.value.copy(
            isLoading = false,
            errorMessage = errorMsg,
            recognitionCategories = (catsRes as? ApiResult.Success)?.data ?: _uiState.value.recognitionCategories,
            recognitionCandidates = (compRes as? ApiResult.Success)?.data?.candidates ?: _uiState.value.recognitionCandidates,
            recognitions = (recsRes as? ApiResult.Success)?.data?.recognitions ?: _uiState.value.recognitions
        )
    }

    suspend fun createRecognitionCategory(request: CreateRecognitionCategoryRequest): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) return GovernanceMutationResult(false, ignoredDuplicate = true)
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.createRecognitionCategory(request)) {
                is ApiResult.Success -> {
                    loadActiveSection()
                    GovernanceMutationResult(true, "Recognition category \"${res.data.title}\" created.")
                }
                is ApiResult.Error -> GovernanceMutationResult(false, res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    suspend fun nominateCitizen(request: NominateCitizenRequest): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) return GovernanceMutationResult(false, ignoredDuplicate = true)
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.nominateCitizen(request)) {
                is ApiResult.Success -> {
                    loadActiveSection()
                    GovernanceMutationResult(true, "Nomination recorded (${res.data.awardTitle}).")
                }
                is ApiResult.Error -> GovernanceMutationResult(false, res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    suspend fun decideRecognition(
        recognitionId: Int,
        status: String,
        reason: String?,
        privateNotes: String? = null
    ): GovernanceMutationResult {
        if (_uiState.value.isSubmitting) return GovernanceMutationResult(false, ignoredDuplicate = true)
        _uiState.value = _uiState.value.copy(isSubmitting = true)
        try {
            return when (val res = dataSource.decideRecognition(recognitionId, status, reason, privateNotes)) {
                is ApiResult.Success -> {
                    loadActiveSection()
                    GovernanceMutationResult(true, "Recognition updated to ${res.data.recognitionStatus}.")
                }
                is ApiResult.Error -> GovernanceMutationResult(false, res.message)
            }
        } finally {
            _uiState.value = _uiState.value.copy(isSubmitting = false)
        }
    }

    private suspend fun refreshDeptAdminsAuthoritative(): ApiResult<List<DepartmentAdminAccount>> {
        activeLoadJob?.cancel()
        val seq = ++loadSequence
        if (_uiState.value.departments.isEmpty()) {
            val deptRes = dataSource.getDepartments(includeInactive = true)
            if (seq == loadSequence && deptRes is ApiResult.Success) {
                _uiState.value = _uiState.value.copy(departments = deptRes.data.distinctBy { it.id })
            }
        }
        val res = dataSource.getDepartmentAdmins()
        if (seq == loadSequence) {
            when (res) {
                is ApiResult.Success -> {
                    val unique = res.data.distinctBy { it.id }
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        errorMessage = null,
                        deptAdmins = unique
                    )
                    return ApiResult.Success(unique, res.message, res.meta)
                }
                is ApiResult.Error -> {
                    _uiState.value = _uiState.value.copy(isLoading = false)
                }
            }
        }
        return res
    }

    companion object {
        fun mergeAdminById(
            existing: List<DepartmentAdminAccount>,
            admin: DepartmentAdminAccount
        ): List<DepartmentAdminAccount> {
            val idx = existing.indexOfFirst { it.id == admin.id }
            val updatedList = if (idx >= 0) {
                existing.toMutableList().apply { this[idx] = admin }
            } else {
                listOf(admin) + existing
            }
            return updatedList.distinctBy { it.id }
        }
    }
}
