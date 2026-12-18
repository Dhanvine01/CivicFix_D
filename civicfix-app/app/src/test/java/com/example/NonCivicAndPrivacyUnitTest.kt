package com.example

import com.example.models.AdminIssueDetail
import com.example.models.AiAnalysisResult
import com.example.models.Issue
import com.example.viewmodels.AiAnalysisUiState
import com.example.viewmodels.ReportIssueViewModel
import com.squareup.moshi.Moshi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests for Non-Civic Image Validation and Privacy Protection models/state.
 */
class NonCivicAndPrivacyUnitTest {

    private val moshi: Moshi = Moshi.Builder().build()

    @Test
    fun nonCivicAiResponse_parsesAndMapsToNonCivicBlockedState() {
        val json = """
            {
              "analysis_id": 101,
              "ai_available": true,
              "fallback_to_manual": false,
              "is_civic_issue": false,
              "validation_status": "NON_CIVIC",
              "detected_issue_type": "Water Bottle",
              "suggested_category_id": null,
              "suggested_category_name": null,
              "confidence_score": 1.0,
              "confidence_threshold": 0.60,
              "allow_accept_suggestion": false,
              "allow_submission": false,
              "user_warning": "This photograph does not appear to show a civic issue. Please upload relevant evidence.",
              "explanation": "The image shows personal water bottles on an indoor table."
            }
        """.trimIndent()

        val adapter = moshi.adapter(AiAnalysisResult::class.java)
        val parsed = adapter.fromJson(json)!!

        assertEquals("NON_CIVIC", parsed.validationStatus)
        assertFalse(parsed.isCivicIssue ?: true)
        assertFalse(parsed.allowAcceptSuggestion ?: true)
        assertFalse(parsed.allowSubmission ?: true)
        assertTrue(parsed.isConfidentNonCivic)

        val uiState = ReportIssueViewModel.evaluateAiAnalysisOutcome(parsed)
        assertTrue(uiState is AiAnalysisUiState.NonCivic)
        val nonCivic = uiState as AiAnalysisUiState.NonCivic
        assertEquals(
            "This photograph does not appear to show a civic issue. Please upload relevant evidence.",
            nonCivic.warningMessage
        )
    }

    @Test
    fun uncertainAiResponse_doesNotAutoRejectAsNonCivic() {
        val json = """
            {
              "analysis_id": 102,
              "ai_available": true,
              "fallback_to_manual": false,
              "is_civic_issue": false,
              "validation_status": "UNCERTAIN",
              "detected_issue_type": "Other",
              "suggested_category_id": 7,
              "suggested_category_name": "Other",
              "confidence_score": 0.42,
              "confidence_threshold": 0.60,
              "allow_accept_suggestion": true,
              "allow_submission": true,
              "explanation": "Blurry roadside hazard that may be civic infrastructure."
            }
        """.trimIndent()

        val adapter = moshi.adapter(AiAnalysisResult::class.java)
        val parsed = adapter.fromJson(json)!!

        assertFalse(parsed.isConfidentNonCivic)
        val uiState = ReportIssueViewModel.evaluateAiAnalysisOutcome(parsed)
        assertTrue(uiState is AiAnalysisUiState.Suggestion)
    }

    @Test
    fun unusualCivicIssueUnderOtherCategory_allowsSuggestionAndSubmission() {
        val json = """
            {
              "analysis_id": 103,
              "ai_available": true,
              "fallback_to_manual": false,
              "is_civic_issue": true,
              "validation_status": "CIVIC",
              "detected_issue_type": "Roadside Litter",
              "suggested_category_id": 7,
              "suggested_category_name": "Other",
              "confidence_score": 0.91,
              "allow_accept_suggestion": true,
              "allow_submission": true,
              "explanation": "Plastic bottles dumped beside public road."
            }
        """.trimIndent()

        val adapter = moshi.adapter(AiAnalysisResult::class.java)
        val parsed = adapter.fromJson(json)!!

        assertFalse(parsed.isConfidentNonCivic)
        val uiState = ReportIssueViewModel.evaluateAiAnalysisOutcome(parsed)
        assertTrue(uiState is AiAnalysisUiState.Suggestion)
    }

    @Test
    fun privacyMetadataFields_parseCleanlyInIssueAndAdminDetail() {
        val issueJson = """
            {
              "id": 50,
              "complaint_reference": "CF-2026-00050",
              "title": "Illegal parking and waste",
              "privacy_status": "completed_redacted",
              "privacy_faces_detected": 2,
              "privacy_plates_detected": 3
            }
        """.trimIndent()

        val issue = moshi.adapter(Issue::class.java).fromJson(issueJson)!!
        assertEquals("completed_redacted", issue.privacyStatus)
        assertEquals(2, issue.privacyFacesDetected)
        assertEquals(3, issue.privacyPlatesDetected)

        val admin = moshi.adapter(AdminIssueDetail::class.java).fromJson(issueJson)!!
        assertEquals("completed_redacted", admin.privacyStatus)
        assertEquals(2, admin.privacyFacesDetected)
        assertEquals(3, admin.privacyPlatesDetected)
    }
}
