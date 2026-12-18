package com.example

import com.example.models.AchievementItem
import com.example.models.AchievementsMeData
import com.example.models.AiIssueSummaryData
import com.example.models.AuditChainVerificationData
import com.example.models.AuditLogItem
import com.example.models.CommunityImpactData
import com.example.models.ComplaintLinksSummaryData
import com.example.models.ContributionLedgerItem
import com.example.models.CreateDepartmentAdminRequest
import com.example.models.CreateDepartmentRequest
import com.example.models.DashboardInsightsData
import com.example.models.Department
import com.example.models.DepartmentAdminAccount
import com.example.models.DepartmentAnalyticsLeaderboardData
import com.example.models.EnhancedLeaderboardData
import com.example.models.ImproveDescriptionRequest
import com.example.models.ImproveDescriptionResponse
import com.example.models.IssueMilestonesData
import com.example.models.LocalityIntelligenceData
import com.example.models.ModerationReportItem
import com.example.models.PredictiveMaintenanceData
import com.example.models.TrustAssessmentData
import com.example.models.UpdateDepartmentAdminRequest
import com.example.models.UpdateDepartmentRequest
import com.example.models.VerificationQueueItem
import com.example.models.VerificationQueueListData
import com.example.models.VerificationScoreWeights
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.ApiService
import com.example.repositories.PaginatedAuditLogs
import com.example.viewmodels.GovernanceDataSource
import com.example.viewmodels.GovernanceSection
import com.example.viewmodels.SuperAdminGovernanceViewModel
import com.squareup.moshi.Moshi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST

@OptIn(ExperimentalCoroutinesApi::class)
class V4EnhancementsUnitTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val moshi: Moshi = ApiClient.createMoshi()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun moshi_parsesAllV4DtosAccurately() {
        val improveJson = """
            {
              "improvement_id": 12,
              "ai_generated": false,
              "ai_available": false,
              "fallback_used": true,
              "fallback_reason": "rate_limited",
              "original_description": "road broken near school",
              "improved_description": "Reported damaged road surface near school gate; exact repair timing unverified.",
              "preserved_facts_note": "No unverified facts added."
            }
        """.trimIndent()
        val improve = moshi.adapter(ImproveDescriptionResponse::class.java).fromJson(improveJson)
        assertNotNull(improve)
        assertEquals(12, improve?.improvementId)
        assertTrue(improve?.fallbackUsed == true)
        assertEquals("road broken near school", improve?.originalDescription)

        val summaryJson = """
            {
              "issue_id": 88,
              "summary_text": "Open pothole near MG Road junction.",
              "reported_problem": "Large pothole",
              "location_summary": "MG Road",
              "severity_indicators": ["High Priority"],
              "previous_actions": ["Assigned to Roads"],
              "unresolved_details": ["Resolution awaiting confirmation"],
              "reported_vs_verified": {
                "reported_details": ["Large pothole"],
                "verified_facts": ["Field photo verified"]
              },
              "generated_by_ai": true,
              "cache_hit": true,
              "ai_label": "AI-Assisted Case Brief"
            }
        """.trimIndent()
        val summary = moshi.adapter(AiIssueSummaryData::class.java).fromJson(summaryJson)
        assertEquals(88, summary?.issueId)
        assertTrue(summary?.cacheHit == true)
        assertEquals(1, summary?.reportedVsVerified?.verifiedFacts?.size)

        val trustJson = """
            {
              "issue_id": 88,
              "trust_score": 84.5,
              "evidence_coverage_percent": 100.0,
              "confidence_band": "high_confidence",
              "component_scores": {
                "image_relevance": {"weight": 25, "available": true, "score_0_to_100": 90.0, "explanation": "Matches category"}
              },
              "ai_evidence_analysis": {
                "image_relevance": "consistent",
                "confidence_level": 0.9,
                "identified_concerns": [],
                "ai_used": true
              },
              "location_verification": {
                "status": "consistent",
                "coordinates_valid": true,
                "address_consistent": true,
                "suspicious_repeated_coordinate_burst": false,
                "detected_jurisdiction": "Ward 12"
              },
              "verification_decision": "verified"
            }
        """.trimIndent()
        val trust = moshi.adapter(TrustAssessmentData::class.java).fromJson(trustJson)
        assertEquals(84.5, trust?.trustScore ?: 0.0, 0.01)
        assertEquals("high_confidence", trust?.confidenceBand)
        assertEquals(90.0, trust?.componentScores?.get("image_relevance")?.score0To100 ?: 0.0, 0.01)
        assertEquals("Ward 12", trust?.locationVerification?.detectedJurisdiction)

        val linksJson = """
            {
              "issue_id": 91,
              "complaint_reference": "CFX-2026-0091",
              "own_status": "Pending",
              "master_complaint": {
                "link_id": 7,
                "id": 88,
                "complaint_reference": "CFX-2026-0088",
                "title": "Main pipe burst",
                "status": "In Progress",
                "link_reason": "Duplicate same junction"
              },
              "master_progress_note": "Linked to master complaint CFX-2026-0088 (In Progress).",
              "linked_complaints": [],
              "linked_count": 0
            }
        """.trimIndent()
        val links = moshi.adapter(ComplaintLinksSummaryData::class.java).fromJson(linksJson)
        assertEquals(88, links?.masterComplaint?.id)
        assertEquals("In Progress", links?.masterComplaint?.status)

        val impactJson = """
            {
              "attribution_note": "Personal and locality metrics are reported separately.",
              "personal_impact": {
                "total_complaints_reported": 4,
                "verified_complaints": 3,
                "resolved_complaints": 2,
                "awaiting_action_complaints": 1,
                "disputed_or_reopened_complaints": 0,
                "civic_points": 45,
                "earned_achievements_count": 2,
                "achievements": []
              },
              "locality_impact": {
                "total_resolved_issues": 14,
                "roads_repaired": 3,
                "drainage_problems_addressed": 2,
                "waste_problems_addressed": 3,
                "water_supply_improvements": 2,
                "streetlights_restored": 2,
                "sanitation_improvements": 2,
                "avg_resolution_hours": 18.4,
                "recent_successful_resolutions": [
                  {
                    "id": 88,
                    "complaint_reference": "CFX-DEMO-0102",
                    "title": "Road Resurfaced",
                    "locality": "Central Ward",
                    "category_name": "Roads & Potholes",
                    "before_image_url": "/api/issues/88/image",
                    "after_image_url": "/api/issues/88/resolution-evidence/5/image"
                  }
                ]
              }
            }
        """.trimIndent()
        val impact = moshi.adapter(CommunityImpactData::class.java).fromJson(impactJson)
        assertEquals(4, impact?.personalImpact?.totalComplaintsReported)
        assertEquals(14, impact?.localityImpact?.totalResolvedIssues)
        assertEquals(1, impact?.localityImpact?.recentResolutions?.size)
        assertEquals("/api/issues/88/resolution-evidence/5/image", impact?.localityImpact?.recentResolutions?.first()?.afterImageUrl)
    }

    @Test
    fun retrofitV4Endpoints_contractAndDeserializationMatchBackend() = runTest(testDispatcher) {
        val methods = ApiService::class.java.declaredMethods.associateBy { it.name }
        assertTrue(methods["improveDescription"]?.getAnnotation(POST::class.java)?.value == "api/ai/improve-description")
        assertTrue(methods["recordDescriptionAction"]?.getAnnotation(PATCH::class.java)?.value == "api/ai/improve-description/{id}/action")
        assertTrue(methods["getIssueAiSummary"]?.getAnnotation(GET::class.java)?.value == "api/issues/{id}/ai-summary")
        assertTrue(methods["regenerateIssueAiSummary"]?.getAnnotation(POST::class.java)?.value == "api/issues/{id}/ai-summary/regenerate")
        assertTrue(methods["getDashboardInsights"]?.getAnnotation(GET::class.java)?.value == "api/analytics/ai-insights")
        assertTrue(methods["getComplaintLinks"]?.getAnnotation(GET::class.java)?.value == "api/issues/{id}/links")
        assertTrue(methods["linkComplaints"]?.getAnnotation(POST::class.java)?.value == "api/issues/links")
        assertTrue(methods["unlinkComplaint"]?.getAnnotation(DELETE::class.java)?.value == "api/issues/links/{linkId}")
        assertTrue(methods["getIssueMilestones"]?.getAnnotation(GET::class.java)?.value == "api/issues/{id}/milestones")
        assertTrue(methods["recordIssueMilestone"]?.getAnnotation(POST::class.java)?.value == "api/issues/{id}/milestones")
        assertTrue(methods["getIssueInspections"]?.getAnnotation(GET::class.java)?.value == "api/issues/{id}/inspections")
        assertTrue(methods["createIssueInspection"]?.getAnnotation(POST::class.java)?.value == "api/issues/{id}/inspections")
        assertTrue(methods["getVerificationRequests"]?.getAnnotation(GET::class.java)?.value == "api/issues/{id}/verification-requests")
        assertTrue(methods["submitVerificationRequestOrAppeal"]?.getAnnotation(POST::class.java)?.value == "api/issues/{id}/verification-requests")
        assertTrue(methods["resolveVerificationRequest"]?.getAnnotation(PATCH::class.java)?.value == "api/verification-requests/{requestId}/resolve")
        assertTrue(methods["getVerificationWeights"]?.getAnnotation(GET::class.java)?.value == "api/verification/weights")
        assertTrue(methods["updateVerificationWeights"]?.getAnnotation(PATCH::class.java)?.value == "api/verification/weights")
        assertTrue(methods["getVerificationQueue"]?.getAnnotation(GET::class.java)?.value == "api/verification/queue")
        assertTrue(methods["getTrustAssessment"]?.getAnnotation(GET::class.java)?.value == "api/issues/{id}/trust-assessment")
        assertTrue(methods["evaluateTrustAssessment"]?.getAnnotation(POST::class.java)?.value == "api/issues/{id}/trust-assessment/evaluate")
        assertTrue(methods["decideVerification"]?.getAnnotation(POST::class.java)?.value == "api/verification/issues/{id}/decide")
        assertTrue(methods["getMyAchievements"]?.getAnnotation(GET::class.java)?.value == "api/contributions/achievements/me")
        assertTrue(methods["getEnhancedLeaderboard"]?.getAnnotation(GET::class.java)?.value == "api/contributions/leaderboard/enhanced")
        assertTrue(methods["adjustContribution"]?.getAnnotation(POST::class.java)?.value == "api/contributions/adjust")
        assertTrue(methods["getAchievementRules"]?.getAnnotation(GET::class.java)?.value == "api/contributions/achievement-rules")
        assertTrue(methods["getCommunityImpactDashboard"]?.getAnnotation(GET::class.java)?.value == "api/impact/dashboard")
        assertTrue(methods["getLocalityIntelligence"]?.getAnnotation(GET::class.java)?.value == "api/localities/intelligence")
        assertTrue(methods["getPredictiveMaintenance"]?.getAnnotation(GET::class.java)?.value == "api/predictions/maintenance")

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val path = chain.request().url.encodedPath
                val body = when {
                    path.endsWith("api/analytics/ai-insights") -> """{"success":true,"data":{"sufficient_data":true,"scope":"global","period_days":30,"executive_narrative":"Resolution rate steady.","ai_recommendations":["Prioritize Ward 4"],"ai_used":false,"label":"SQL Trends"}}"""
                    path.endsWith("api/issues/88/milestones") -> """{"success":true,"data":{"issue_id":88,"complaint_reference":"CFX-88","current_status":"In Progress","milestones":[{"id":"m1","milestone_code":"submitted","label":"Submitted"},{"id":"m2","milestone_code":"inspection_scheduled","label":"Inspection Scheduled"}]}}"""
                    path.endsWith("api/verification/queue") -> """{"success":true,"data":{"items":[{"id":88,"complaint_reference":"CFX-88","title":"Pothole","status":"Pending","trust_score":72.0,"confidence_band":"moderate_confidence","priority_score":81.0}]}}"""
                    path.endsWith("api/contributions/achievements/me") -> """{"success":true,"data":{"earned_count":1,"total_count":7,"achievements":[{"code":"FIRST_VERIFIED_REPORT","title":"First Verified Report","description":"Get first verified complaint","threshold":1,"earned":true}]}}"""
                    path.endsWith("api/contributions/leaderboard/enhanced") -> """{"success":true,"data":{"timeframe":"weekly","grants_admin_privileges":false,"leaders":[{"rank":1,"display_name":"Citizen A***","total_points":95,"actions_count":4,"badges_count":2}]}}"""
                    path.endsWith("api/localities/intelligence") -> """{"success":true,"data":{"privacy_note":"Aggregated non-PII locality statistics only.","historical_facts":{"trends":{"last_30d":6,"prev_30d":4},"frequently_affected_categories":[{"category_id":1,"category_name":"Roads","count":4}],"areas_requiring_attention":[]}}}"""
                    path.endsWith("api/predictions/maintenance") -> """{"success":true,"data":{"is_estimate":true,"sufficient_data":true,"observed_issues":14,"data_period_days":180,"recommendations":[{"is_estimate":true,"risk_level":"High","affected_category":"Drainage","affected_location":"Ward 3","prediction_confidence":0.78,"recommended_inspection":"Inspect storm drains before monsoon","data_period_days":180}]}}"""
                    else -> """{"success":true,"data":{}}"""
                }
                OkHttpResponse(chain.request(), body)
            }
            .build()

        val service = Retrofit.Builder()
            .baseUrl("https://civicfix.local/")
            .client(client)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(ApiService::class.java)

        val insights = service.getDashboardInsights().body()?.data
        assertEquals("Resolution rate steady.", insights?.executiveNarrative)
        assertEquals(listOf("Prioritize Ward 4"), insights?.aiRecommendations)

        val milestones = service.getIssueMilestones(88).body()?.data
        assertEquals(2, milestones?.milestones?.size)
        assertEquals("inspection_scheduled", milestones?.milestones?.last()?.milestoneCode)

        val queue = service.getVerificationQueue().body()?.data as? VerificationQueueListData
        assertEquals(1, queue?.items?.size)
        assertEquals("moderate_confidence", queue?.items?.first()?.confidenceBand)

        val achievements = service.getMyAchievements().body()?.data
        assertEquals(1, achievements?.earnedCount)
        assertTrue(achievements?.achievements?.first()?.earned == true)

        val leaderboard = service.getEnhancedLeaderboard("weekly").body()?.data
        assertEquals("weekly", leaderboard?.timeframe)
        assertFalse(leaderboard?.grantsAdminPrivileges ?: true)
        assertEquals(95, leaderboard?.leaders?.first()?.totalPoints)

        val intel = service.getLocalityIntelligence("Ward 3").body()?.data as? LocalityIntelligenceData
        assertEquals(6, intel?.historicalFacts?.trends?.last30d)

        val maint = service.getPredictiveMaintenance("Ward 3").body()?.data as? PredictiveMaintenanceData
        assertTrue(maint?.isEstimate == true)
        assertEquals("High", maint?.recommendations?.first()?.riskLevel)
    }

    @Test
    fun superAdminGovernanceViewModel_loadsVerificationTrustAndEnforcesWeightSumAndAdjustmentAudit() = runTest(testDispatcher) {
        var weightsSaved: VerificationScoreWeights? = null
        var adjustedReason: String? = null

        val fakeSource = object : GovernanceDataSource {
            override suspend fun getLeaderboard(): ApiResult<DepartmentAnalyticsLeaderboardData> =
                ApiResult.Success(DepartmentAnalyticsLeaderboardData())
            override suspend fun getDepartments(includeInactive: Boolean): ApiResult<List<Department>> =
                ApiResult.Success(emptyList())
            override suspend fun createDepartment(request: CreateDepartmentRequest): ApiResult<Department> =
                ApiResult.Error("unused")
            override suspend fun updateDepartment(id: Int, request: UpdateDepartmentRequest): ApiResult<Department> =
                ApiResult.Error("unused")
            override suspend fun getDepartmentAdmins(): ApiResult<List<DepartmentAdminAccount>> =
                ApiResult.Success(emptyList())
            override suspend fun createDepartmentAdmin(request: CreateDepartmentAdminRequest): ApiResult<DepartmentAdminAccount> =
                ApiResult.Error("unused")
            override suspend fun updateDepartmentAdmin(id: Int, request: UpdateDepartmentAdminRequest): ApiResult<DepartmentAdminAccount> =
                ApiResult.Error("unused")
            override suspend fun activateDepartmentAdmin(id: Int, reason: String?): ApiResult<DepartmentAdminAccount> =
                ApiResult.Error("unused")
            override suspend fun deactivateDepartmentAdmin(id: Int, reason: String?): ApiResult<DepartmentAdminAccount> =
                ApiResult.Error("unused")
            override suspend fun getModerationReports(): ApiResult<List<ModerationReportItem>> =
                ApiResult.Success(emptyList())
            override suspend fun reviewModerationReport(reportId: Int, status: String, reviewNotes: String?): ApiResult<ModerationReportItem> =
                ApiResult.Error("unused")
            override suspend fun moderateComment(
                commentId: Int,
                moderationStatus: String,
                reason: String?
            ): ApiResult<com.example.models.FeedComment> = ApiResult.Error("unused")
            override suspend fun getAuditLogs(page: Int, limit: Int): ApiResult<PaginatedAuditLogs> =
                ApiResult.Success(PaginatedAuditLogs(emptyList(), com.example.models.PaginationMeta()))
            override suspend fun verifyAuditChain(): ApiResult<AuditChainVerificationData> =
                ApiResult.Error("unused")

            override suspend fun getVerificationQueue(): ApiResult<List<VerificationQueueItem>> =
                ApiResult.Success(listOf(VerificationQueueItem(id = 88, complaintReference = "CFX-DEMO-0102", title = "Deep pothole", status = "Pending", trustScore = 78.0)))

            override suspend fun getVerificationWeights(): ApiResult<VerificationScoreWeights> =
                ApiResult.Success(VerificationScoreWeights())

            override suspend fun updateVerificationWeights(weights: VerificationScoreWeights): ApiResult<VerificationScoreWeights> {
                weightsSaved = weights
                return ApiResult.Success(weights)
            }

            override suspend fun getAchievementRules(): ApiResult<List<AchievementItem>> =
                ApiResult.Success(listOf(AchievementItem(code = "FIRST_VERIFIED_REPORT", title = "First Verified Report")))

            override suspend fun adjustContribution(
                userId: Int?,
                pointsDelta: Int?,
                reason: String,
                reverseLedgerId: Int?
            ): ApiResult<ContributionLedgerItem> {
                adjustedReason = reason
                return ApiResult.Success(ContributionLedgerItem(id = 99, actionCode = "ADMIN_ADJUSTMENT", points = pointsDelta ?: 0, description = reason))
            }
        }

        val vm = SuperAdminGovernanceViewModel(fakeSource)
        vm.selectSection(GovernanceSection.VERIFICATION_TRUST)

        val state = vm.uiState.value
        assertEquals(GovernanceSection.VERIFICATION_TRUST, state.activeSection)
        assertEquals(1, state.verificationQueue.size)
        assertEquals("CFX-DEMO-0102", state.verificationQueue.first().complaintReference)
        assertEquals(25, state.verificationWeights?.imageRelevanceWeight)
        assertEquals(1, state.achievementRules.size)

        // Reject invalid weight sum != 100
        val badRes = vm.updateVerificationWeights(VerificationScoreWeights(imageRelevanceWeight = 10))
        assertFalse(badRes.success)
        assertTrue(badRes.message?.contains("100%") == true)

        // Accept valid weight sum == 100
        val validWeights = VerificationScoreWeights(
            imageRelevanceWeight = 30,
            locationPlausibilityWeight = 20,
            descriptionConsistencyWeight = 15,
            duplicateSimilarityWeight = 15,
            communityEvidenceWeight = 10,
            citizenHistoryWeight = 10
        )
        val goodRes = vm.updateVerificationWeights(validWeights)
        assertTrue(goodRes.success)
        assertEquals(30, weightsSaved?.imageRelevanceWeight)

        // Enforce audit reason on point adjustment
        val badAdj = vm.adjustCitizenContribution(userId = 5, pointsDelta = -10, reason = "no")
        assertFalse(badAdj.success)

        val goodAdj = vm.adjustCitizenContribution(userId = 5, pointsDelta = -10, reason = "Duplicate spam reversal")
        assertTrue(goodAdj.success)
        assertEquals("Duplicate spam reversal", adjustedReason)
    }

    private fun OkHttpResponse(request: okhttp3.Request, bodyJson: String): okhttp3.Response {
        val media = "application/json; charset=utf-8".toMediaType()
        return okhttp3.Response.Builder()
            .request(request)
            .protocol(okhttp3.Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(bodyJson.toResponseBody(media))
            .build()
    }
}
