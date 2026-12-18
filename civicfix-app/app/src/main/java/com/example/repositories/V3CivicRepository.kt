package com.example.repositories

import com.example.models.ContributionLeaderboardData
import com.example.models.ContributionMeData
import com.example.models.ContributionRuleItem
import com.example.models.CreateGuidanceRequest
import com.example.models.CreateJurisdictionRequest
import com.example.models.CreateOfflineDraftRequest
import com.example.models.CreateSlaPolicyRequest
import com.example.models.CreateSubscriptionRequest
import com.example.models.CreateVoiceDraftRequest
import com.example.models.DeletedOfflineDraftData
import com.example.models.DeletedSubscriptionData
import com.example.models.FraudAppealRequest
import com.example.models.FraudFlagItem
import com.example.models.FraudReviewRequest
import com.example.models.GuidanceArticle
import com.example.models.Issue
import com.example.models.JurisdictionDetectData
import com.example.models.JurisdictionItem
import com.example.models.JurisdictionsListData
import com.example.models.LanguagesConfigData
import com.example.models.OfflineServerDraftItem
import com.example.models.PaginationMeta
import com.example.models.PredictiveHotspotsData
import com.example.models.SlaEvaluateResult
import com.example.models.SlaOverviewData
import com.example.models.SlaPolicyItem
import com.example.models.SubscriptionItem
import com.example.models.TranslatePreviewData
import com.example.models.TranslatePreviewRequest
import com.example.models.TransparencySummaryData
import com.example.models.UpdateContributionRuleRequest
import com.example.models.UpdateGuidanceRequest
import com.example.models.UpdateIssueJurisdictionRequest
import com.example.models.UpdateJurisdictionRequest
import com.example.models.UpdateSlaPolicyRequest
import com.example.models.UpdateVoiceDraftRequest
import com.example.models.VoiceDraftItem
import com.example.models.WardDashboardData
import com.example.models.WorkloadSuggestionData
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.safeApiCall
import com.example.utils.SessionManager

/**
 * Unified repository for CivicFix V3 backend features (Features 11-25):
 * Languages & Translation Preview, Voice Drafts, Server Offline Drafts,
 * Jurisdictions & Wards Dashboard, SLA Policies & Evaluation, Workload Recommendations,
 * Predictive Hotspots, Subscriptions, Public Transparency Portal, Live Guidance CMS,
 * Fraud Flags & Appeals, and Community Contribution Points/Rules/Leaderboard.
 */
class V3CivicRepository(
    private val sessionManager: SessionManager = ApiClient.getSessionManager()
) {

    // --- Feature 11: Languages & Translation Preview ---

    suspend fun getLanguages(): ApiResult<LanguagesConfigData> =
        safeApiCall(sessionManager.getBaseUrl()) { ApiClient.getService().getLanguages() }

    suspend fun previewTranslation(
        title: String? = null,
        description: String? = null,
        text: String? = null,
        sourceLanguage: String = "kn",
        targetLanguage: String = "en"
    ): ApiResult<TranslatePreviewData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().previewTranslation(
                TranslatePreviewRequest(
                    text = text?.trim()?.takeIf { it.isNotEmpty() },
                    title = title?.trim()?.takeIf { it.isNotEmpty() },
                    description = description?.trim()?.takeIf { it.isNotEmpty() },
                    sourceLanguage = sourceLanguage,
                    targetLanguage = targetLanguage
                )
            )
        }

    // --- Feature 12: Voice Drafts ---

    suspend fun createVoiceDraft(
        language: String,
        transcriptText: String,
        rawTranscript: String? = null,
        title: String? = null,
        description: String? = null,
        confidence: Double? = null
    ): ApiResult<VoiceDraftItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().createVoiceDraft(
                CreateVoiceDraftRequest(
                    language = language,
                    transcriptText = transcriptText.trim(),
                    rawTranscript = rawTranscript?.trim()?.takeIf { it.isNotEmpty() },
                    title = title?.trim()?.takeIf { it.isNotEmpty() },
                    description = description?.trim()?.takeIf { it.isNotEmpty() },
                    confidence = confidence
                )
            )
        }

    suspend fun getVoiceDrafts(page: Int = 1, limit: Int = 20): ApiResult<List<VoiceDraftItem>> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getVoiceDrafts(page = page, limit = limit)
        }

    suspend fun updateVoiceDraft(
        id: Int,
        transcriptText: String? = null,
        title: String? = null,
        description: String? = null,
        reviewed: Boolean? = null,
        status: String? = null
    ): ApiResult<VoiceDraftItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().updateVoiceDraft(
                id = id,
                request = UpdateVoiceDraftRequest(
                    transcriptText = transcriptText?.trim()?.takeIf { it.isNotEmpty() },
                    title = title?.trim()?.takeIf { it.isNotEmpty() },
                    description = description?.trim()?.takeIf { it.isNotEmpty() },
                    reviewed = reviewed,
                    status = status
                )
            )
        }

    // --- Feature 13: Server Offline Drafts ---

    suspend fun createOfflineServerDraft(request: CreateOfflineDraftRequest): ApiResult<OfflineServerDraftItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().createOfflineServerDraft(request)
        }

    suspend fun getOfflineServerDrafts(): ApiResult<List<OfflineServerDraftItem>> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getOfflineServerDrafts()
        }

    suspend fun deleteOfflineServerDraft(clientSyncId: String): ApiResult<DeletedOfflineDraftData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().deleteOfflineServerDraft(clientSyncId)
        }

    // --- Features 14 & 19: Smart Jurisdictions & Ward Dashboard ---

    suspend fun getJurisdictions(
        includeInactive: Boolean? = null,
        city: String? = null,
        type: String? = null
    ): ApiResult<JurisdictionsListData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getJurisdictions(
                includeInactive = includeInactive,
                city = city?.trim()?.takeIf { it.isNotEmpty() },
                type = type?.trim()?.takeIf { it.isNotEmpty() }
            )
        }

    suspend fun detectJurisdiction(latitude: Double, longitude: Double): ApiResult<JurisdictionDetectData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().detectJurisdiction(latitude = latitude, longitude = longitude)
        }

    suspend fun createJurisdiction(request: CreateJurisdictionRequest): ApiResult<JurisdictionItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().createJurisdiction(request)
        }

    suspend fun updateJurisdiction(id: Int, request: UpdateJurisdictionRequest): ApiResult<JurisdictionItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().updateJurisdiction(id, request)
        }

    suspend fun updateIssueJurisdiction(
        issueId: Int,
        jurisdictionId: Int,
        remarks: String? = null
    ): ApiResult<Issue> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().updateIssueJurisdiction(
                id = issueId,
                request = UpdateIssueJurisdictionRequest(
                    jurisdictionId = jurisdictionId,
                    remarks = remarks?.trim()?.takeIf { it.isNotEmpty() }
                )
            )
        }

    suspend fun getWardsDashboard(
        departmentId: Int? = null,
        dateFrom: String? = null,
        dateTo: String? = null
    ): ApiResult<WardDashboardData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getWardsDashboard(
                departmentId = departmentId,
                dateFrom = dateFrom?.trim()?.takeIf { it.isNotEmpty() },
                dateTo = dateTo?.trim()?.takeIf { it.isNotEmpty() }
            )
        }

    // --- Feature 15: SLA Management ---

    suspend fun getSlaPolicies(includeInactive: Boolean? = true): ApiResult<List<SlaPolicyItem>> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getSlaPolicies(includeInactive = includeInactive)
        }

    suspend fun createSlaPolicy(request: CreateSlaPolicyRequest): ApiResult<SlaPolicyItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().createSlaPolicy(request)
        }

    suspend fun updateSlaPolicy(id: Int, request: UpdateSlaPolicyRequest): ApiResult<SlaPolicyItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().updateSlaPolicy(id, request)
        }

    suspend fun getSlaOverview(departmentId: Int? = null): ApiResult<SlaOverviewData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getSlaOverview(departmentId = departmentId)
        }

    suspend fun evaluateSla(): ApiResult<SlaEvaluateResult> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().evaluateSla()
        }

    // --- Feature 16: Workload Balancing Recommendation ---

    suspend fun suggestWorkloadAssignee(
        departmentId: Int,
        issueId: Int? = null
    ): ApiResult<WorkloadSuggestionData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().suggestWorkloadAssignee(
                departmentId = departmentId,
                issueId = issueId
            )
        }

    // --- Feature 17: Predictive Civic Hotspots ---

    suspend fun getPredictiveHotspots(
        lookbackDays: Int? = 90,
        minClusterSize: Int? = 3,
        gridPrecision: Int? = 2,
        categoryId: Int? = null,
        departmentId: Int? = null
    ): ApiResult<PredictiveHotspotsData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getPredictiveHotspots(
                lookbackDays = lookbackDays,
                minClusterSize = minClusterSize,
                gridPrecision = gridPrecision,
                categoryId = categoryId,
                departmentId = departmentId
            )
        }

    suspend fun getHotspotAlerts(status: String? = "active"): ApiResult<List<com.example.models.HotspotAlertItem>> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getHotspotAlerts(status = status)
        }

    suspend fun acknowledgeHotspotAlert(alertId: Int, status: String = "acknowledged"): ApiResult<com.example.models.HotspotAlertItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().acknowledgeHotspotAlert(alertId, mapOf("status" to status))
        }

    // --- Feature 18: Subscriptions ---

    suspend fun getSubscriptions(subscriptionType: String? = null): ApiResult<List<SubscriptionItem>> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getSubscriptions(
                subscriptionType = subscriptionType?.trim()?.takeIf { it.isNotEmpty() }
            )
        }

    suspend fun createSubscription(request: CreateSubscriptionRequest): ApiResult<SubscriptionItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().createSubscription(request)
        }

    suspend fun deleteSubscription(subscriptionId: Int): ApiResult<DeletedSubscriptionData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().deleteSubscription(subscriptionId)
        }

    // --- Feature 20: Public Transparency Portal ---

    suspend fun getTransparencySummary(
        dateFrom: String? = null,
        dateTo: String? = null
    ): ApiResult<TransparencySummaryData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getTransparencySummary(
                dateFrom = dateFrom?.trim()?.takeIf { it.isNotEmpty() },
                dateTo = dateTo?.trim()?.takeIf { it.isNotEmpty() }
            )
        }

    suspend fun getTransparencyIssues(
        page: Int = 1,
        limit: Int = 20,
        status: String? = null,
        categoryId: Int? = null,
        departmentId: Int? = null,
        jurisdictionId: Int? = null,
        locality: String? = null
    ): ApiResult<PaginatedIssues> {
        val result = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getTransparencyIssues(
                page = page,
                limit = limit,
                status = status?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) },
                categoryId = categoryId,
                departmentId = departmentId,
                jurisdictionId = jurisdictionId,
                locality = locality?.trim()?.takeIf { it.isNotEmpty() }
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

    // --- Feature 21: Bilingual Grievance Guidance ---

    suspend fun getGuidanceArticles(
        lang: String? = null,
        categoryId: Int? = null,
        departmentId: Int? = null,
        includeUnpublished: Boolean? = null
    ): ApiResult<List<GuidanceArticle>> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getGuidanceArticles(
                lang = lang,
                categoryId = categoryId,
                departmentId = departmentId,
                includeUnpublished = includeUnpublished
            )
        }

    suspend fun createGuidanceArticle(request: CreateGuidanceRequest): ApiResult<GuidanceArticle> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().createGuidanceArticle(request)
        }

    suspend fun updateGuidanceArticle(id: Int, request: UpdateGuidanceRequest): ApiResult<GuidanceArticle> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().updateGuidanceArticle(id, request)
        }

    // --- Feature 24: Fraud Flags & Appeals ---

    suspend fun getFraudFlags(
        status: String? = null,
        page: Int = 1,
        limit: Int = 30
    ): ApiResult<List<FraudFlagItem>> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getFraudFlags(
                status = status?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) },
                page = page,
                limit = limit
            )
        }

    suspend fun getMyFraudFlags(page: Int = 1, limit: Int = 30): ApiResult<List<FraudFlagItem>> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getMyFraudFlags(page = page, limit = limit)
        }

    suspend fun appealFraudFlag(flagId: Int, reason: String): ApiResult<FraudFlagItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().appealFraudFlag(
                flagId = flagId,
                request = FraudAppealRequest(reason = reason.trim())
            )
        }

    suspend fun reviewFraudFlag(
        flagId: Int,
        status: String,
        reviewNotes: String? = null
    ): ApiResult<FraudFlagItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().reviewFraudFlag(
                flagId = flagId,
                request = FraudReviewRequest(
                    status = status,
                    reviewNotes = reviewNotes?.trim()?.takeIf { it.isNotEmpty() }
                )
            )
        }

    // --- Feature 25: Community Contribution Points & Leaderboard ---

    suspend fun getMyContributions(): ApiResult<ContributionMeData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getMyContributions()
        }

    suspend fun getContributionLeaderboard(limit: Int = 25): ApiResult<ContributionLeaderboardData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getContributionLeaderboard(limit = limit)
        }

    suspend fun getContributionRules(): ApiResult<List<ContributionRuleItem>> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getContributionRules()
        }

    suspend fun updateContributionRule(
        actionCode: String,
        request: UpdateContributionRuleRequest
    ): ApiResult<ContributionRuleItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().updateContributionRule(actionCode = actionCode, request = request)
        }
}
