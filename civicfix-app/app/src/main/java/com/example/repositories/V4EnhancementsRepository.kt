package com.example.repositories

import com.example.models.AchievementItem
import com.example.models.AchievementRulesListData
import com.example.models.AchievementsMeData
import com.example.models.AdminDuplicateDecisionRequest
import com.example.models.AdminDuplicateReviewItem
import com.example.models.AdminDuplicateReviewsListData
import com.example.models.AdminFraudAssessmentItem
import com.example.models.AdminFraudAssessmentsListData
import com.example.models.AdminFraudDecisionRequest
import com.example.models.AiIssueSummaryData
import com.example.models.CitizenDuplicateDecisionRequest
import com.example.models.CitizenDuplicateDecisionResult
import com.example.models.CitizenFraudVerificationSummary
import com.example.models.CommunityImpactData
import com.example.models.ComplaintLinksSummaryData
import com.example.models.ContributionAdjustRequest
import com.example.models.ContributionLedgerItem
import com.example.models.CreateInspectionRequest
import com.example.models.CreateVerificationRequestBody
import com.example.models.CreatedComplaintLink
import com.example.models.DashboardInsightsData
import com.example.models.DescriptionActionData
import com.example.models.DescriptionActionRequest
import com.example.models.EnhancedLeaderboardData
import com.example.models.FieldInspectionItem
import com.example.models.ImproveDescriptionRequest
import com.example.models.ImproveDescriptionResponse
import com.example.models.InspectionsListData
import com.example.models.IssueMilestoneItem
import com.example.models.IssueMilestonesData
import com.example.models.LinkComplaintsRequest
import com.example.models.LocalityIntelligenceData
import com.example.models.PredictiveMaintenanceData
import com.example.models.RecordMilestoneRequest
import com.example.models.ResolveVerificationRequestBody
import com.example.models.TrustAssessmentData
import com.example.models.VerificationDecisionRequest
import com.example.models.VerificationDecisionResult
import com.example.models.VerificationQueueItem
import com.example.models.VerificationRequestItem
import com.example.models.VerificationRequestsListData
import com.example.models.VerificationScoreWeights
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.safeApiCall
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

class V4EnhancementsRepository {

    private val sessionManager get() = ApiClient.getSessionManager()

    suspend fun improveDescription(
        description: String,
        title: String? = null,
        categoryName: String? = null,
        locationText: String? = null,
        issueId: Int? = null
    ): ApiResult<ImproveDescriptionResponse> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().improveDescription(
                ImproveDescriptionRequest(
                    description = description,
                    title = title,
                    categoryName = categoryName,
                    locationText = locationText,
                    issueId = issueId
                )
            )
        }

    suspend fun recordDescriptionAction(
        improvementId: Int,
        action: String,
        issueId: Int? = null
    ): ApiResult<DescriptionActionData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().recordDescriptionAction(
                id = improvementId,
                request = DescriptionActionRequest(action = action, issueId = issueId)
            )
        }

    suspend fun getIssueAiSummary(issueId: Int, force: Boolean = false): ApiResult<AiIssueSummaryData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getIssueAiSummary(issueId = issueId, force = force)
        }

    suspend fun regenerateIssueAiSummary(issueId: Int): ApiResult<AiIssueSummaryData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().regenerateIssueAiSummary(issueId = issueId)
        }

    suspend fun getDashboardInsights(
        departmentId: Int? = null,
        locality: String? = null,
        periodDays: Int = 30
    ): ApiResult<DashboardInsightsData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getDashboardInsights(
                departmentId = departmentId,
                locality = locality,
                periodDays = periodDays
            )
        }

    suspend fun getComplaintLinks(issueId: Int): ApiResult<ComplaintLinksSummaryData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getComplaintLinks(issueId)
        }

    suspend fun linkComplaints(
        masterIssueId: Int,
        linkedIssueId: Int,
        reason: String? = null
    ): ApiResult<CreatedComplaintLink> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().linkComplaints(
                LinkComplaintsRequest(
                    masterIssueId = masterIssueId,
                    linkedIssueId = linkedIssueId,
                    reason = reason
                )
            )
        }

    suspend fun unlinkComplaint(linkId: Int, reason: String? = null): ApiResult<CreatedComplaintLink> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().unlinkComplaint(linkId, reason)
        }

    suspend fun getIssueMilestones(issueId: Int): ApiResult<IssueMilestonesData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getIssueMilestones(issueId)
        }

    suspend fun recordIssueMilestone(
        issueId: Int,
        milestoneCode: String,
        notes: String? = null
    ): ApiResult<IssueMilestoneItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().recordIssueMilestone(
                issueId = issueId,
                request = RecordMilestoneRequest(milestoneCode = milestoneCode, notes = notes)
            )
        }

    suspend fun getIssueInspections(issueId: Int): ApiResult<List<FieldInspectionItem>> {
        return when (val res = safeApiCall(sessionManager.getBaseUrl()) { ApiClient.getService().getIssueInspections(issueId) }) {
            is ApiResult.Success -> ApiResult.Success(res.data.inspections, res.message, res.meta)
            is ApiResult.Error -> res
        }
    }

    suspend fun saveInspection(
        issueId: Int,
        outcome: String,
        recommendation: String? = null,
        notes: String? = null
    ): ApiResult<FieldInspectionItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().createIssueInspection(
                issueId = issueId,
                request = CreateInspectionRequest(
                    outcome = outcome,
                    recommendation = recommendation,
                    notes = notes
                )
            )
        }

    suspend fun getVerificationRequests(issueId: Int): ApiResult<List<VerificationRequestItem>> {
        return when (val res = safeApiCall(sessionManager.getBaseUrl()) { ApiClient.getService().getVerificationRequests(issueId) }) {
            is ApiResult.Success -> ApiResult.Success(res.data.requests, res.message, res.meta)
            is ApiResult.Error -> res
        }
    }

    suspend fun submitVerificationRequestOrAppeal(
        issueId: Int,
        message: String,
        requestType: String? = null
    ): ApiResult<VerificationRequestItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().submitVerificationRequestOrAppeal(
                issueId = issueId,
                request = CreateVerificationRequestBody(requestType = requestType, message = message)
            )
        }

    suspend fun resolveVerificationRequest(
        requestId: Int,
        status: String,
        notes: String? = null
    ): ApiResult<VerificationRequestItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().resolveVerificationRequest(
                requestId = requestId,
                request = ResolveVerificationRequestBody(status = status, resolvedNotes = notes)
            )
        }

    suspend fun getVerificationWeights(): ApiResult<VerificationScoreWeights> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getVerificationWeights()
        }

    suspend fun updateVerificationWeights(weights: VerificationScoreWeights): ApiResult<VerificationScoreWeights> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().updateVerificationWeights(weights)
        }

    suspend fun getVerificationQueue(status: String? = null): ApiResult<List<VerificationQueueItem>> {
        return when (val res = safeApiCall(sessionManager.getBaseUrl()) { ApiClient.getService().getVerificationQueue(status = status) }) {
            is ApiResult.Success -> ApiResult.Success(res.data.items, res.message, res.meta)
            is ApiResult.Error -> res
        }
    }

    suspend fun getTrustAssessment(issueId: Int): ApiResult<TrustAssessmentData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getTrustAssessment(issueId)
        }

    suspend fun evaluateTrustAssessment(issueId: Int): ApiResult<TrustAssessmentData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().evaluateTrustAssessment(issueId)
        }

    suspend fun decideVerification(
        issueId: Int,
        decision: String,
        reason: String? = null
    ): ApiResult<VerificationDecisionResult> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().decideVerification(
                issueId = issueId,
                request = VerificationDecisionRequest(decision = decision, reason = reason)
            )
        }

    suspend fun getMyAchievements(): ApiResult<AchievementsMeData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getMyAchievements()
        }

    suspend fun getEnhancedLeaderboard(
        timeframe: String = "all",
        locality: String? = null,
        categoryId: Int? = null
    ): ApiResult<EnhancedLeaderboardData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getEnhancedLeaderboard(
                timeframe = timeframe,
                locality = locality?.trim()?.takeIf { it.isNotEmpty() },
                categoryId = categoryId
            )
        }

    suspend fun getMyTrustStatusAndRecognitions(): ApiResult<com.example.models.CitizenSelfTrustResponse> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getMyTrustStatusAndRecognitions()
        }

    suspend fun submitTrustAppeal(reason: String): ApiResult<Map<String, Any?>> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().submitCitizenTrustAppeal(
                com.example.models.CitizenTrustAppealRequest(reason = reason.trim())
            )
        }

    suspend fun getMyRecognitions(): ApiResult<List<com.example.models.CitizenRecognitionItem>> {
        return when (val res = safeApiCall(sessionManager.getBaseUrl()) { ApiClient.getService().getMyRecognitions() }) {
            is ApiResult.Success -> ApiResult.Success(res.data.recognitions, res.message, res.meta)
            is ApiResult.Error -> res
        }
    }

    suspend fun downloadMyCertificatePdf(recognitionId: Int, cacheDir: java.io.File): ApiResult<java.io.File> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val resp = ApiClient.getService().downloadMyRecognitionCertificatePdf(recognitionId)
                if (!resp.isSuccessful || resp.body() == null) {
                    return@withContext ApiResult.Error("Certificate not available yet (HTTP ${resp.code()}).")
                }
                val certDir = java.io.File(cacheDir, "certificates").apply { mkdirs() }
                val outFile = java.io.File(certDir, "civicfix_award_$recognitionId.pdf")
                resp.body()!!.byteStream().use { input ->
                    outFile.outputStream().use { output -> input.copyTo(output) }
                }
                ApiResult.Success(outFile)
            } catch (e: Exception) {
                ApiResult.Error(e.message ?: "Failed to download certificate PDF.")
            }
        }

    suspend fun adjustContribution(
        userId: Int?,
        pointsDelta: Int?,
        reason: String,
        reverseLedgerId: Int? = null
    ): ApiResult<ContributionLedgerItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().adjustContribution(
                ContributionAdjustRequest(
                    userId = userId,
                    pointsDelta = pointsDelta,
                    reason = reason,
                    reverseLedgerId = reverseLedgerId
                )
            )
        }

    suspend fun getAchievementRules(): ApiResult<List<AchievementItem>> {
        return when (val res = safeApiCall(sessionManager.getBaseUrl()) { ApiClient.getService().getAchievementRules() }) {
            is ApiResult.Success -> ApiResult.Success(res.data.rules, res.message, res.meta)
            is ApiResult.Error -> res
        }
    }

    suspend fun getCommunityImpactDashboard(locality: String? = null): ApiResult<CommunityImpactData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getCommunityImpactDashboard(locality = locality)
        }

    suspend fun getLocalityIntelligence(locality: String? = null): ApiResult<LocalityIntelligenceData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getLocalityIntelligence(locality = locality)
        }

    suspend fun getPredictiveMaintenance(locality: String? = null): ApiResult<PredictiveMaintenanceData> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getPredictiveMaintenance(locality = locality)
        }

    suspend fun submitCitizenDuplicateDecision(
        issueId: Int,
        decision: String,
        candidateIssueId: Int? = null
    ): ApiResult<CitizenDuplicateDecisionResult> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().submitCitizenDuplicateDecision(
                issueId = issueId,
                request = CitizenDuplicateDecisionRequest(decision = decision, candidateIssueId = candidateIssueId)
            )
        }

    suspend fun getAdminDuplicates(status: String? = null): ApiResult<List<AdminDuplicateReviewItem>> {
        return when (val res = safeApiCall(sessionManager.getBaseUrl()) { ApiClient.getService().getAdminDuplicates(status = status) }) {
            is ApiResult.Success -> ApiResult.Success(res.data.items, res.message, res.meta)
            is ApiResult.Error -> res
        }
    }

    suspend fun decideAdminDuplicate(
        matchId: Int,
        decision: String,
        reason: String? = null
    ): ApiResult<Map<String, Any?>> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().decideAdminDuplicate(
                matchId = matchId,
                request = AdminDuplicateDecisionRequest(decision = decision, reason = reason)
            )
        }

    suspend fun getCitizenFraudVerification(issueId: Int): ApiResult<CitizenFraudVerificationSummary> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getCitizenFraudVerification(issueId)
        }

    suspend fun submitEvidenceClarification(
        issueId: Int,
        description: String? = null,
        address: String? = null
    ): ApiResult<CitizenFraudVerificationSummary> {
        val plain = "text/plain".toMediaType()
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().submitEvidenceClarification(
                issueId = issueId,
                description = description?.trim()?.takeIf { it.isNotEmpty() }?.toRequestBody(plain),
                address = address?.trim()?.takeIf { it.isNotEmpty() }?.toRequestBody(plain)
            )
        }
    }

    suspend fun getAdminFraudAssessments(riskClassification: String? = null): ApiResult<List<AdminFraudAssessmentItem>> {
        return when (val res = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getAdminFraudAssessments(riskClassification = riskClassification)
        }) {
            is ApiResult.Success -> ApiResult.Success(res.data.items, res.message, res.meta)
            is ApiResult.Error -> res
        }
    }

    suspend fun getAdminFraudAssessmentDetail(issueId: Int): ApiResult<AdminFraudAssessmentItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getAdminFraudAssessmentDetail(issueId)
        }

    suspend fun decideAdminFraud(
        issueId: Int,
        action: String,
        reason: String? = null
    ): ApiResult<AdminFraudAssessmentItem> =
        safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().decideAdminFraud(
                issueId = issueId,
                request = AdminFraudDecisionRequest(action = action, reason = reason)
            )
        }
}
