package com.example

import com.example.models.AiAnalysisResult
import com.example.models.AdminDashboardData
import com.example.models.BackendTimelineEvent
import com.example.models.CitizenIssuesSummaryData
import com.example.models.ContributionLeaderboardAdapterFactory
import com.example.models.ContributionLeaderboardData
import com.example.models.ContributionMeData
import com.example.models.ContributionRuleItem
import com.example.models.CreateDepartmentAdminRequest
import com.example.models.CreateDepartmentRequest
import com.example.models.Department
import com.example.models.DepartmentAdminAccount
import com.example.models.DepartmentAnalyticsLeaderboardData
import com.example.models.DuplicateSuggestion
import com.example.models.FeedComment
import com.example.models.FraudFlagItem
import com.example.models.GuidanceArticle
import com.example.models.HotspotAlertItem
import com.example.models.Issue
import com.example.models.WrappedListOrArrayAdapterFactory
import com.example.models.IssueTimelineAdapterFactory
import com.example.models.IssueTimelineData
import com.example.models.JurisdictionItem
import com.example.models.JurisdictionsListAdapterFactory
import com.example.models.JurisdictionsListData
import com.example.models.ModerationReportItem
import com.example.models.OfflineComplaintDraft
import com.example.models.OfflineDraftStatus
import com.example.models.OfflineSyncResponseData
import com.example.models.PredictiveHotspotsAdapterFactory
import com.example.models.PredictiveHotspotsData
import com.example.models.SlaEvaluateResult
import com.example.models.SlaOverviewData
import com.example.models.SlaPolicyItem
import com.example.models.SuggestedDepartmentInfo
import com.example.models.UpdateDepartmentAdminRequest
import com.example.models.UpdateDepartmentRequest
import com.example.models.WardDashboardAdapterFactory
import com.example.models.WardDashboardData
import com.example.models.WardDashboardItem
import com.example.network.ApiResult
import com.example.network.ApiService
import com.example.repositories.OfflineIssueSubmitter
import com.example.repositories.OfflineSyncRepository
import com.example.repositories.PaginatedAuditLogs
import com.example.utils.EvidenceTimelineBuilder
import com.example.utils.OfflineDraftPersistence
import com.example.utils.OfflineDraftStore
import com.example.utils.SlaHealth
import com.example.utils.SlaHelper
import com.example.utils.TimelineEventType
import com.example.viewmodels.GovernanceDataSource
import com.example.viewmodels.GovernanceSection
import com.example.viewmodels.SuperAdminGovernanceViewModel
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class V3BackendIntegrationUnitTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    private val moshi: Moshi = Moshi.Builder()
        .add(JurisdictionsListAdapterFactory)
        .add(WardDashboardAdapterFactory)
        .add(PredictiveHotspotsAdapterFactory)
        .add(IssueTimelineAdapterFactory)
        .add(ContributionLeaderboardAdapterFactory)
        .add(WrappedListOrArrayAdapterFactory)
        .addLast(KotlinJsonAdapterFactory())
        .build()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // =========================================================================
    // 1. Moshi V3 Adapter Factories (Wrapped Object & Direct Array Shapes)
    // =========================================================================

    @Test
    fun v3MoshiAdapters_parseBothWrappedObjectsAndDirectArrays() {
        val jurAdapter = moshi.adapter(JurisdictionsListData::class.java)
        val jurFromArray = jurAdapter.fromJson("""[{"id":1,"name":"Indiranagar","code":"WARD-80","ward_number":"80"}]""")
        assertNotNull(jurFromArray)
        assertEquals(1, jurFromArray!!.effectiveItems.size)
        assertTrue(jurFromArray.hasConfiguredBoundaries)

        val jurFromObj = jurAdapter.fromJson("""{"jurisdictions":[],"ward_boundaries_configured":false,"message":"Not configured"}""")
        assertNotNull(jurFromObj)
        assertFalse(jurFromObj!!.hasConfiguredBoundaries)
        assertEquals("Not configured", jurFromObj.message)

        val wardAdapter = moshi.adapter(WardDashboardData::class.java)
        val wardsArray = wardAdapter.fromJson("""[{"jurisdiction_id":5,"ward_name":"Koramangala","total_issues":14,"resolved_issues":10}]""")
        assertEquals(1, wardsArray!!.effectiveWards.size)
        assertEquals("Koramangala", wardsArray.effectiveWards.first().effectiveName)
        assertEquals(14, wardsArray.effectiveWards.first().effectiveTotal)

        val predAdapter = moshi.adapter(PredictiveHotspotsData::class.java)
        val predInsufficient = predAdapter.fromJson("""{"sufficient_data":false,"predictions":[],"message":"Need at least 3 historical reports"}""")
        assertFalse(predInsufficient!!.sufficientData)
        assertTrue(predInsufficient.isPrediction)
        assertTrue(predInsufficient.effectivePredictions.isEmpty())

        val predArray = predAdapter.fromJson("""[{"locality":"MG Road","risk_score":82.5,"risk_level":"High","is_prediction":true}]""")
        assertTrue(predArray!!.sufficientData)
        assertEquals("MG Road", predArray.effectivePredictions.first().effectiveAreaName)

        val timelineAdapter = moshi.adapter(IssueTimelineData::class.java)
        val timelineFromArray = timelineAdapter.fromJson("""[{"id":"e1","event_type":"created","title":"Submitted","created_at":"2026-11-28T10:00:00Z"}]""")
        assertEquals(1, timelineFromArray!!.effectiveEvents.size)

        val lbAdapter = moshi.adapter(ContributionLeaderboardData::class.java)
        val lbFromObj = lbAdapter.fromJson("""{"grants_admin_privileges":false,"leaderboard":[{"rank":1,"masked_name":"A*** S.","total_points":120,"tier":"Civic Champion"}]}""")
        assertFalse(lbFromObj!!.grantsAdminPrivileges)
        assertEquals("A*** S.", lbFromObj.effectiveEntries.first().effectiveName)
        assertEquals(120, lbFromObj.effectiveEntries.first().effectivePoints)
    }

    // =========================================================================
    // 2. AI 0.60 Threshold & Advisory-Only Suggested Department
    // =========================================================================

    @Test
    fun aiAnalysisResult_enforces060ThresholdAndAdvisoryDepartment() {
        val suggested = SuggestedDepartmentInfo(
            departmentId = 3,
            departmentName = "Water Supply & Drainage",
            autoAssigned = false,
            requiresSuperAdminApproval = true
        )
        val result = AiAnalysisResult(
            analysisId = 99,
            aiAvailable = true,
            fallbackToManual = false,
            suggestedCategoryId = 4,
            suggestedCategoryName = "Water Leak",
            confidenceScore = 0.62,
            confidenceThreshold = 0.60,
            suggestedDepartment = suggested
        )
        assertEquals(0.60, result.effectiveConfidenceThreshold, 0.0001)
        assertTrue((result.confidenceScore ?: 0.0) >= result.effectiveConfidenceThreshold)
        val dept = result.suggestedDepartment
        assertNotNull(dept)
        assertFalse(dept!!.autoAssigned)
        assertTrue(dept.requiresSuperAdminApproval)
        assertEquals("Water Supply & Drainage", dept.effectiveName)
    }

    // =========================================================================
    // 3. Offline Idempotent Sync Payload & Replay Handling
    // =========================================================================

    private class InMemoryPersistence : OfflineDraftPersistence {
        private var raw: String? = null
        override fun readJson(): String? = raw
        override fun writeJson(json: String) {
            raw = json
        }
    }

    @Test
    fun offlineSyncResponse_resolvesFlatAndNestedIssuesAndPropagatesIdempotentReplay() = runTest {
        val flat = OfflineSyncResponseData(
            id = 501,
            complaintReference = "CF-2026-0501",
            title = "Broken streetlight",
            description = "Dark intersection near park",
            status = "Pending",
            categoryId = 3,
            address = "12th Main",
            idempotentReplay = true,
            clientSyncId = "sync-uuid-501"
        )
        val resolvedFlat = flat.resolveIssue()
        assertNotNull(resolvedFlat)
        assertEquals(501, resolvedFlat!!.id)
        assertTrue(resolvedFlat.idempotentReplay)

        val tempDir = File(System.getProperty("java.io.tmpdir"), "civicfix_v3_sync_${System.nanoTime()}")
        tempDir.mkdirs()
        try {
            val store = OfflineDraftStore(InMemoryPersistence(), tempDir)
            val draft = store.createAndSaveDraft(
                categoryId = 3,
                categoryName = "Streetlights",
                title = "Broken streetlight",
                description = "Dark intersection near park",
                latitude = 12.97,
                longitude = 77.59,
                address = "12th Main",
                locality = "Indiranagar",
                isPublic = true,
                sourcePhotoFile = null,
                aiAnalysisId = null,
                originalLanguage = "kn",
                jurisdictionId = 80,
                voiceDraftId = 12,
                initialStatus = OfflineDraftStatus.PENDING_SYNC
            )
            assertEquals("kn", draft.originalLanguage)
            assertEquals(80, draft.jurisdictionId)
            assertEquals(12, draft.voiceDraftId)

            val replaySubmitter = object : OfflineIssueSubmitter {
                override suspend fun submitDraft(draft: OfflineComplaintDraft): ApiResult<Issue> {
                    return ApiResult.Success(resolvedFlat)
                }
            }
            val syncRepo = OfflineSyncRepository(store, replaySubmitter)
            val outcome = syncRepo.syncSingleDraft(draft.clientRequestId)
            assertTrue(outcome.success)
            assertTrue(outcome.idempotentReplay)
            assertEquals(501, outcome.submittedIssue?.id)
            assertEquals(OfflineDraftStatus.SUBMITTED, store.getById(draft.clientRequestId)?.parsedStatus)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // =========================================================================
    // 4. Backend SLA Evaluation & Unified Evidence Timeline Mapping
    // =========================================================================

    @Test
    fun slaHelper_honorsBackendPolicyDeadlinesAndStatuses() {
        val nowMs = EvidenceTimelineBuilder.parseEpochMs("2026-11-28T12:00:00Z")

        val met = SlaHelper.evaluate(
            status = "Resolved",
            submittedAtIso = "2026-11-27T12:00:00Z",
            slaTargetHours = 48,
            nowEpochMs = nowMs,
            slaStatusFromServer = "met"
        )
        assertEquals(SlaHealth.COMPLETED, met.health)
        assertTrue(met.label.contains("SLA Met"))

        val breached = SlaHelper.evaluate(
            status = "In Progress",
            submittedAtIso = "2026-11-25T12:00:00Z",
            slaTargetHours = 48,
            nowEpochMs = nowMs,
            slaStatusFromServer = "breached",
            resolutionDueAtIso = "2026-11-27T12:00:00Z"
        )
        assertEquals(SlaHealth.OVERDUE, breached.health)
        assertEquals(24.0, breached.overdueHours ?: 0.0, 0.1)

        val atRisk = SlaHelper.evaluate(
            status = "Assigned",
            submittedAtIso = "2026-11-27T12:00:00Z",
            slaTargetHours = 48,
            nowEpochMs = nowMs,
            slaStatusFromServer = "at_risk",
            resolutionDueAtIso = "2026-11-28T18:00:00Z"
        )
        assertEquals(SlaHealth.APPROACHING_DEADLINE, atRisk.health)
        assertEquals(6.0, atRisk.remainingHours ?: 0.0, 0.1)
    }

    @Test
    fun evidenceTimelineBuilder_mapsAndSortsBackendTimelineEvents() {
        val rawEvents = listOf(
            BackendTimelineEvent(
                id = "ev_3",
                eventType = "resolution_evidence",
                title = "After-repair photo",
                evidenceId = 44,
                actorName = "Officer Ravi",
                actorRole = "department_admin",
                createdAt = "2026-11-28T15:00:00Z"
            ),
            BackendTimelineEvent(
                id = "ev_1",
                eventType = "issue_created",
                title = "Complaint Filed",
                actorName = "Meera",
                actorRole = "citizen",
                createdAt = "2026-11-28T09:00:00Z"
            ),
            BackendTimelineEvent(
                id = "ev_2",
                eventType = "sla_escalated",
                title = "Escalated to Level 2",
                createdAt = "2026-11-28T12:00:00Z"
            )
        )

        val unified = EvidenceTimelineBuilder.fromBackendTimeline(
            issueId = 77,
            backendEvents = rawEvents,
            evidenceUrlProvider = { iId, eId -> "https://example.test/api/issues/$iId/evidence/$eId/image" }
        )

        assertEquals(3, unified.size)
        assertEquals(TimelineEventType.CREATED, unified[0].type)
        assertEquals(TimelineEventType.ESCALATION, unified[1].type)
        assertEquals(TimelineEventType.RESOLUTION_EVIDENCE, unified[2].type)
        assertEquals("https://example.test/api/issues/77/evidence/44/image", unified[2].evidenceImageUrl)
    }

    // =========================================================================
    // 5. Fraud Appeal Eligibility & Contribution Non-Admin Guarantee
    // =========================================================================

    @Test
    fun fraudFlagItem_canAppealAndContributionMeEnforcesNoAdminPrivileges() {
        val flagged = FraudFlagItem(id = 1, status = "flagged", riskScore = 75.0)
        val appealed = FraudFlagItem(id = 2, status = "flagged", appealReason = "Real photo taken on street")
        val cleared = FraudFlagItem(id = 3, status = "false_positive")
        val confirmed = FraudFlagItem(id = 4, status = "confirmed_fraud")

        assertTrue(flagged.canAppeal)
        assertFalse(appealed.canAppeal)
        assertFalse(cleared.canAppeal)
        assertFalse(confirmed.canAppeal)

        val contrib = ContributionMeData(totalPoints = 450, tier = "Civic Steward", grantsAdminPrivileges = false)
        assertFalse(contrib.grantsAdminPrivileges)
        assertEquals(450, contrib.effectivePoints)
        assertEquals("Civic Steward", contrib.effectiveTier)
    }

    // =========================================================================
    // 6. SuperAdminGovernanceViewModel V3 Sections & Mutations
    // =========================================================================

    @Test
    fun superAdminGovernanceViewModel_loadsAndMutatesV3Sections() = runTest {
        val fakeSource = object : GovernanceDataSource {
            override suspend fun getLeaderboard() = ApiResult.Success(DepartmentAnalyticsLeaderboardData())
            override suspend fun getDepartments(includeInactive: Boolean) = ApiResult.Success(emptyList<Department>())
            override suspend fun createDepartment(request: CreateDepartmentRequest) = ApiResult.Error("unused")
            override suspend fun updateDepartment(id: Int, request: UpdateDepartmentRequest) = ApiResult.Error("unused")
            override suspend fun getDepartmentAdmins() = ApiResult.Success(emptyList<DepartmentAdminAccount>())
            override suspend fun createDepartmentAdmin(request: CreateDepartmentAdminRequest) = ApiResult.Error("unused")
            override suspend fun updateDepartmentAdmin(id: Int, request: UpdateDepartmentAdminRequest) = ApiResult.Error("unused")
            override suspend fun activateDepartmentAdmin(id: Int, reason: String?) = ApiResult.Error("unused")
            override suspend fun deactivateDepartmentAdmin(id: Int, reason: String?) = ApiResult.Error("unused")
            override suspend fun getModerationReports() = ApiResult.Success(emptyList<ModerationReportItem>())
            override suspend fun reviewModerationReport(reportId: Int, status: String, reviewNotes: String?) = ApiResult.Error("unused")
            override suspend fun moderateComment(commentId: Int, moderationStatus: String, reason: String?) = ApiResult.Error("unused")
            override suspend fun getAuditLogs(page: Int, limit: Int) = ApiResult.Success(PaginatedAuditLogs(emptyList(), com.example.models.PaginationMeta()))
            override suspend fun verifyAuditChain() = ApiResult.Error("unused")

            override suspend fun getWardsDashboard() = ApiResult.Success(
                WardDashboardData(wards = listOf(WardDashboardItem(id = 10, name = "Indiranagar", totalIssues = 9)))
            )
            override suspend fun getJurisdictions(includeInactive: Boolean) = ApiResult.Success(
                JurisdictionsListData(jurisdictions = listOf(JurisdictionItem(id = 10, name = "Indiranagar", code = "WARD-80")))
            )
            override suspend fun getSlaOverview() = ApiResult.Success(SlaOverviewData(totalMonitored = 20, breached = 2))
            override suspend fun getSlaPolicies(includeInactive: Boolean) = ApiResult.Success(
                listOf(SlaPolicyItem(id = 1, name = "Critical Policy", resolutionHours = 24))
            )
            override suspend fun evaluateSla() = ApiResult.Success(
                SlaEvaluateResult(evaluatedCount = 20, breachedCount = 2, escalatedCount = 1)
            )
            override suspend fun getFraudFlags() = ApiResult.Success(
                listOf(FraudFlagItem(id = 7, status = "flagged", riskScore = 88.0))
            )
            override suspend fun reviewFraudFlag(flagId: Int, status: String, reviewNotes: String?) = ApiResult.Success(
                FraudFlagItem(id = flagId, status = status, reviewNotes = reviewNotes)
            )
            override suspend fun getContributionRules() = ApiResult.Success(
                listOf(ContributionRuleItem(actionCode = "issue_verified", points = 15))
            )
            override suspend fun getGuidanceArticles(includeUnpublished: Boolean) = ApiResult.Success(
                listOf(GuidanceArticle(id = 3, slug = "roads", titleEn = "Road Repairs", isPublished = true))
            )
        }

        val vm = SuperAdminGovernanceViewModel(fakeSource)

        vm.selectSection(GovernanceSection.WARDS_JURISDICTIONS)
        assertEquals(1, vm.uiState.value.jurisdictions.size)
        assertEquals("Indiranagar", vm.uiState.value.wardDashboard?.effectiveWards?.first()?.effectiveName)

        vm.selectSection(GovernanceSection.SLA_MANAGEMENT)
        assertEquals(20, vm.uiState.value.slaOverview?.effectiveTotal)
        assertEquals(1, vm.uiState.value.slaPolicies.size)
        val evalRes = vm.evaluateSlaNow()
        assertTrue(evalRes.success)
        assertEquals(1, vm.uiState.value.slaLastEvaluation?.escalatedCount)

        vm.selectSection(GovernanceSection.FRAUD_REVIEW)
        assertEquals(1, vm.uiState.value.fraudFlags.size)
        val reviewRes = vm.reviewFraudFlag(7, "false_positive", "Verified genuine report")
        assertTrue(reviewRes.success)

        vm.selectSection(GovernanceSection.RULES_GUIDANCE)
        assertEquals(1, vm.uiState.value.contributionRules.size)
        assertEquals(1, vm.uiState.value.guidanceArticles.size)
    }

    // =========================================================================
    // 7. Retrofit ApiService V3 Contract Reflection Audit
    // =========================================================================

    @Test
    fun apiService_declaresExactV3EndpointPathsAndHttpMethods() {
        val methods = ApiService::class.java.declaredMethods.associateBy { it.name }

        assertEquals("api/languages", methods["getLanguages"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/translate/preview", methods["previewTranslation"]?.getAnnotation(POST::class.java)?.value)
        assertEquals("api/voice/drafts", methods["createVoiceDraft"]?.getAnnotation(POST::class.java)?.value)
        assertEquals("api/offline/sync", methods["syncOfflineIssue"]?.getAnnotation(POST::class.java)?.value)
        assertEquals("api/jurisdictions/detect", methods["detectJurisdiction"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/issues/{id}/jurisdiction", methods["updateIssueJurisdiction"]?.getAnnotation(PATCH::class.java)?.value)
        assertEquals("api/wards/dashboard", methods["getWardsDashboard"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/sla/policies", methods["getSlaPolicies"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/sla/overview", methods["getSlaOverview"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/sla/evaluate", methods["evaluateSla"]?.getAnnotation(POST::class.java)?.value)
        assertEquals("api/workload/suggest-assignee", methods["suggestWorkloadAssignee"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/predictions/hotspots", methods["getPredictiveHotspots"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/subscriptions", methods["getSubscriptions"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/subscriptions", methods["createSubscription"]?.getAnnotation(POST::class.java)?.value)
        assertEquals("api/subscriptions/{id}", methods["deleteSubscription"]?.getAnnotation(DELETE::class.java)?.value)
        assertEquals("api/transparency/summary", methods["getTransparencySummary"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/transparency/issues", methods["getTransparencyIssues"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/guidance", methods["getGuidanceArticles"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/issues/{id}/timeline", methods["getIssueTimeline"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/fraud/flags", methods["getFraudFlags"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/fraud/my-flags", methods["getMyFraudFlags"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/fraud/flags/{id}/appeal", methods["appealFraudFlag"]?.getAnnotation(POST::class.java)?.value)
        assertEquals("api/fraud/flags/{id}/review", methods["reviewFraudFlag"]?.getAnnotation(PATCH::class.java)?.value)
        assertEquals("api/contributions/me", methods["getMyContributions"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/contributions/leaderboard", methods["getContributionLeaderboard"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/contributions/rules", methods["getContributionRules"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/contributions/rules/{actionCode}", methods["updateContributionRule"]?.getAnnotation(PATCH::class.java)?.value)
        assertEquals("api/issues/my/summary", methods["getMyIssuesSummary"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/predictions/alerts", methods["getHotspotAlerts"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/predictions/alerts/{id}/acknowledge", methods["acknowledgeHotspotAlert"]?.getAnnotation(PATCH::class.java)?.value)
    }

    @Test
    fun wrappedListOrArrayAdapterFactory_andCoreDtos_parseBackendContractsCleanly() {
        val guidanceType = com.squareup.moshi.Types.newParameterizedType(List::class.java, GuidanceArticle::class.java)
        val guidanceAdapter = moshi.adapter<List<GuidanceArticle>>(guidanceType)
        val wrappedGuidance = guidanceAdapter.fromJson("""{"guidance":[{"id":1,"slug":"water","title_en":"Water Leaks","is_published":true}]}""")
        val directGuidance = guidanceAdapter.fromJson("""[{"id":2,"slug":"roads","title_en":"Potholes","is_published":true}]""")
        assertEquals(1, wrappedGuidance?.size)
        assertEquals("Water Leaks", wrappedGuidance?.first()?.effectiveTitle("en"))
        assertEquals(1, directGuidance?.size)

        val alertType = com.squareup.moshi.Types.newParameterizedType(List::class.java, HotspotAlertItem::class.java)
        val alertAdapter = moshi.adapter<List<HotspotAlertItem>>(alertType)
        val wrappedAlerts = alertAdapter.fromJson("""{"alerts":[{"id":11,"locality":"Indiranagar","risk_score":84.5,"severity":"Critical","complaint_count":6,"alert_status":"active","message":"Spike detected"}]}""")
        assertEquals(1, wrappedAlerts?.size)
        assertEquals("Indiranagar", wrappedAlerts?.first()?.locality)

        val dup = moshi.adapter(DuplicateSuggestion::class.java).fromJson("""{"id":9,"complaint_id":9,"complaint_reference":"CF-9","title":"Broken pipe","match_confidence":0.89}""")
        assertEquals(9, dup?.effectiveId)
        assertEquals(0.89, dup?.effectiveSimilarity ?: 0.0, 0.001)

        val summary = moshi.adapter(CitizenIssuesSummaryData::class.java).fromJson("""{"total_count":14,"pending_count":3,"resolved_count":7,"unread_notifications":2}""")
        assertEquals(14, summary?.totalCount)
        assertEquals(2, summary?.unreadNotifications)

        val dashboard = moshi.adapter(AdminDashboardData::class.java).fromJson("""{"summary":{"total_complaints":40,"resolved_complaints":28,"resolution_rate":70.0},"unassigned_count":5,"priority_breakdown":{"critical":2,"high":8,"medium":20,"low":10}}""")
        assertEquals(5, dashboard?.effectiveUnassignedCount)
        assertEquals(2, dashboard?.priorityBreakdown?.critical)
    }

    @Test
    fun retrofitMoshiConverter_deserializesWrappedFraudFlagsRulesAndGuidance() = runTest(testDispatcher) {
        val fakeClient = okhttp3.OkHttpClient.Builder()
            .addInterceptor { chain ->
                val path = chain.request().url.encodedPath
                val bodyJson = when {
                    path.endsWith("api/fraud/flags") -> """
                        {"success":true,"message":"Fraud/spam flags retrieved successfully.","data":{"flags":[{"id":1,"target_type":"issue","issue_id":45,"risk_score":65,"risk_level":"High","rule_triggers":[{"rule":"SPAM_LINK","weight":45,"detail":"Suspicious URL"}],"status":"flagged"}]}}
                    """.trimIndent()
                    path.endsWith("api/contributions/rules") -> """
                        {"success":true,"message":"Community contribution rules retrieved.","data":{"rules":[{"id":1,"action_code":"ISSUE_VERIFIED_BY_ADMIN","display_name":"Verified Civic Report","description":"Awarded when verified","points_amount":15,"max_per_day":5,"is_active":true}]}}
                    """.trimIndent()
                    path.endsWith("api/guidance") -> """
                        {"success":true,"message":"Grievance guidance retrieved successfully.","data":{"guidance":[{"id":1,"slug":"civicfix-standard-complaint-lifecycle","language_requested":"en","title":"How CivicFix Works","summary":"Understand each stage","body":"Understand each stage","title_en":"How CivicFix Works","summary_en":"Understand each stage","body_en":"Understand each stage","steps":["1. Pending"],"evidence_checklist":["Photo"],"sla_expectation":null,"escalation_path":"1 - Auto","official_channels":"CivicFix In-App Tracker","is_published":true,"display_order":1}]}}
                    """.trimIndent()
                    else -> """{"success":false,"message":"Unknown"}"""
                }
                val jsonMedia = "application/json; charset=utf-8".toMediaType()
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(bodyJson.toResponseBody(jsonMedia))
                    .build()
            }
            .build()

        val service = retrofit2.Retrofit.Builder()
            .baseUrl("https://demo.trycloudflare.com/")
            .client(fakeClient)
            .addConverterFactory(retrofit2.converter.moshi.MoshiConverterFactory.create(com.example.network.ApiClient.createMoshi()))
            .build()
            .create(ApiService::class.java)

        val flagsResp = service.getFraudFlags()
        assertTrue(flagsResp.isSuccessful)
        val flags = flagsResp.body()?.data.orEmpty()
        assertEquals(1, flags.size)
        assertTrue(flags.first().effectiveSummaryReason.contains("SPAM_LINK"))

        val rulesResp = service.getContributionRules()
        assertTrue(rulesResp.isSuccessful)
        val rules = rulesResp.body()?.data.orEmpty()
        assertEquals(1, rules.size)
        assertEquals("Verified Civic Report", rules.first().effectiveTitle)
        assertEquals(15, rules.first().effectivePoints)
        assertEquals(5, rules.first().effectiveDailyCap)

        val guidanceResp = service.getGuidanceArticles(includeUnpublished = true)
        assertTrue(guidanceResp.isSuccessful)
        val articles = guidanceResp.body()?.data.orEmpty()
        assertEquals(1, articles.size)
        assertEquals("How CivicFix Works", articles.first().effectiveTitle("en"))
        assertEquals(listOf("1. Pending"), articles.first().steps)

        // Cloudflare Tunnel HTTPS URL normalization check
        val normalizedTunnel = com.example.utils.SessionManager.normalizeBaseUrl("https://civicfix-demo.trycloudflare.com")
        assertEquals("https://civicfix-demo.trycloudflare.com/", normalizedTunnel)
    }
}
