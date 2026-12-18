package com.example

import com.example.models.AdminDuplicateReviewItem
import com.example.models.AdminFraudAssessmentItem
import com.example.models.AuditChainVerificationData
import com.example.models.CitizenDuplicateDecisionResult
import com.example.models.CitizenFraudVerificationSummary
import com.example.models.CreateDepartmentAdminRequest
import com.example.models.CreateDepartmentRequest
import com.example.models.Department
import com.example.models.DepartmentAdminAccount
import com.example.models.DepartmentAnalyticsLeaderboardData
import com.example.models.DuplicateCheckData
import com.example.models.FeedComment
import com.example.models.FraudFlagItem
import com.example.models.ModerationReportItem
import com.example.models.PaginationMeta
import com.example.models.UpdateDepartmentAdminRequest
import com.example.models.UpdateDepartmentRequest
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST

@OptIn(ExperimentalCoroutinesApi::class)
class DuplicateAndFraudUnitTest {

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
    fun moshi_parsesDuplicateAndFraudVerificationDtos() {
        val dupJson = """
            {
              "has_potential_duplicates": true,
              "auto_merged": false,
              "prompt_message": "Similar complaints have already been reported near this location. Is this the same problem?",
              "suggestions": [
                {
                  "id": 102,
                  "complaint_reference": "CFX-SJEC-DUP-01A",
                  "title": "Large pothole near the SJEC main entrance",
                  "description": "Dangerous for two-wheelers",
                  "category_name": "Roads and Potholes",
                  "distance_meters": 8.0,
                  "confidence_score": 88.5,
                  "confidence_band": "very_strong",
                  "affected_citizen_count": 3,
                  "detection_reasons": ["GPS within 8m", "Semantic text match 82%"]
                }
              ]
            }
        """.trimIndent()
        val dupData = moshi.adapter(DuplicateCheckData::class.java).fromJson(dupJson)
        assertNotNull(dupData)
        assertTrue(dupData!!.hasPotentialDuplicates)
        assertEquals(1, dupData.suggestions.size)
        assertEquals("very_strong", dupData.suggestions.first().confidenceBand)
        assertEquals(3, dupData.suggestions.first().effectiveAffectedCitizens)
        assertEquals(0.885, dupData.suggestions.first().effectiveSimilarity ?: 0.0, 0.001)

        val fraudJson = """
            {
              "id": 1,
              "issue_id": 112,
              "complaint_reference": "CFX-SJEC-FRD-03",
              "title": "Road surface crack near SJEC",
              "risk_score": 49.5,
              "risk_classification": "medium",
              "evidence_coverage_percent": 75.0,
              "exif_present": true,
              "exif_latitude": 12.9716,
              "exif_longitude": 77.5946,
              "verification_status": "pending_verification",
              "ai_verification_status": "quota_exceeded",
              "ai_verification_message": "AI image verification unavailable – quota exceeded",
              "assessment_completeness": "incomplete_ai_quota_exceeded",
              "is_assessment_complete": false,
              "needs_ai_re_evaluation": true,
              "factor_scores": {
                "ai_image_description_inconsistency": {
                  "weight": 25,
                  "score": null,
                  "status": "quota_exceeded",
                  "verification_status": "quota_exceeded",
                  "explanation": "AI image verification unavailable – quota exceeded",
                  "available": false
                },
                "gps_consistency": {
                  "weight": 20,
                  "score": 90.0,
                  "status": "location_mismatch",
                  "explanation": "EXIF GPS is ~297 km away",
                  "available": true
                }
              }
            }
        """.trimIndent()
        val fraudItem = moshi.adapter(AdminFraudAssessmentItem::class.java).fromJson(fraudJson)
        assertNotNull(fraudItem)
        assertEquals("medium", fraudItem?.riskClassification)
        assertEquals(49.5, fraudItem?.riskScore ?: 0.0, 0.01)
        assertEquals("location_mismatch", fraudItem?.factorScores?.get("gps_consistency")?.status)
        assertEquals("quota_exceeded", fraudItem?.aiVerificationStatus)
        assertEquals("AI image verification unavailable – quota exceeded", fraudItem?.aiVerificationMessage)
        assertEquals("incomplete_ai_quota_exceeded", fraudItem?.assessmentCompleteness)
        assertEquals(false, fraudItem?.isAssessmentComplete)
        assertEquals(true, fraudItem?.needsAiReEvaluation)

        val citSummaryJson = """
            {
              "issue_id": 112,
              "complaint_reference": "CFX-SJEC-FRD-03",
              "verification_status": "additional_evidence_requested",
              "requires_additional_verification": true,
              "guidance_message": "Your reported location could not be independently verified."
            }
        """.trimIndent()
        val citSummary = moshi.adapter(CitizenFraudVerificationSummary::class.java).fromJson(citSummaryJson)
        assertTrue(citSummary?.requiresAdditionalVerification == true)

        val dupDecisionJson = """
            {
              "issue_id": 103,
              "decision": "yes_same_issue",
              "already_confirmed": false,
              "link_id": 4,
              "master_issue_id": 102,
              "master_complaint_reference": "CFX-SJEC-DUP-01A",
              "affected_citizen_count": 3,
              "preserved_independently": true
            }
        """.trimIndent()
        val dupDec = moshi.adapter(CitizenDuplicateDecisionResult::class.java).fromJson(dupDecisionJson)
        assertEquals(3, dupDec?.affectedCitizenCount)
        assertTrue(dupDec?.preservedIndependently == true)
    }

    @Test
    fun retrofitEndpoints_andSuperAdminFraudDuplicateReviewState() = runTest(testDispatcher) {
        val methods = ApiService::class.java.declaredMethods.associateBy { it.name }
        assertEquals("api/issues/{id}/duplicate-decision", methods["submitCitizenDuplicateDecision"]?.getAnnotation(POST::class.java)?.value)
        assertEquals("api/admin/duplicates", methods["getAdminDuplicates"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/admin/duplicates/{matchId}/decide", methods["decideAdminDuplicate"]?.getAnnotation(POST::class.java)?.value)
        assertEquals("api/issues/{id}/fraud-verification", methods["getCitizenFraudVerification"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/issues/{id}/evidence-clarification", methods["submitEvidenceClarification"]?.getAnnotation(PATCH::class.java)?.value)
        assertEquals("api/admin/fraud/assessments", methods["getAdminFraudAssessments"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/admin/fraud/assessments/{issueId}", methods["getAdminFraudAssessmentDetail"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/admin/fraud/assessments/{issueId}/decide", methods["decideAdminFraud"]?.getAnnotation(POST::class.java)?.value)

        var lastFraudAction: String? = null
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
            override suspend fun moderateComment(commentId: Int, moderationStatus: String, reason: String?): ApiResult<FeedComment> = ApiResult.Error("unused")
            override suspend fun getAuditLogs(page: Int, limit: Int) = ApiResult.Success(PaginatedAuditLogs(emptyList(), PaginationMeta()))
            override suspend fun verifyAuditChain() = ApiResult.Error("unused")
            override suspend fun getFraudFlags() = ApiResult.Success(emptyList<FraudFlagItem>())
            override suspend fun getAdminDuplicates() = ApiResult.Success(
                listOf(AdminDuplicateReviewItem(id = 12, confidenceScore = 82.0, confidenceBand = "strong"))
            )
            override suspend fun getAdminFraudAssessments() = ApiResult.Success(
                listOf(AdminFraudAssessmentItem(id = 7, issueId = 111, complaintReference = "CFX-SJEC-FRD-02", riskScore = 55.6, riskClassification = "medium"))
            )
            override suspend fun decideAdminFraud(issueId: Int, action: String, reason: String?): ApiResult<AdminFraudAssessmentItem> {
                lastFraudAction = action
                return ApiResult.Success(AdminFraudAssessmentItem(id = 7, issueId = issueId, verificationStatus = "ai_overridden", isAiOverridden = true))
            }
        }

        val vm = SuperAdminGovernanceViewModel(fakeSource)
        vm.selectSection(GovernanceSection.FRAUD_REVIEW)

        assertEquals(1, vm.uiState.value.adminDuplicateReviews.size)
        assertEquals(1, vm.uiState.value.adminFraudAssessments.size)
        assertEquals("CFX-SJEC-FRD-02", vm.uiState.value.adminFraudAssessments.first().complaintReference)

        val res = vm.decideAdminFraud(111, "override_ai_decision", "Verified manually by Super Admin")
        assertTrue(res.success)
        assertEquals("override_ai_decision", lastFraudAction)
    }
}
