package com.example

import com.example.models.CitizenFullProfileData
import com.example.models.CitizenSelfTrustResponse
import com.example.models.CreateRecognitionCategoryRequest
import com.example.models.DirectorySummary
import com.example.models.DirectoryUserItem
import com.example.models.EnhancedLeaderboardData
import com.example.models.FlexibleBooleanMapAdapterFactory
import com.example.models.Issue
import com.example.models.NominateCitizenRequest
import com.example.models.RecognitionCandidateItem
import com.example.models.RecognitionCandidatesCompareData
import com.example.models.RecognitionCategoriesData
import com.example.models.RecognitionCategoryItem
import com.example.models.RecognitionsListData
import com.example.models.SuperAdminUsersDirectoryData
import com.example.models.User
import com.example.network.ApiService
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SuperAdminCitizenGovernanceUnitTest {

    private val moshi: Moshi = Moshi.Builder()
        .add(FlexibleBooleanMapAdapterFactory)
        .add(KotlinJsonAdapterFactory())
        .build()

    @Test
    fun `moshi parses User and Issue manual trust badge fields safely`() {
        val userJson = """
            {
              "id": 42,
              "name": "Aarav Shetty",
              "email": "fixture25@example.com",
              "role": "citizen",
              "locality": "Kodialbail Ward",
              "manual_trust_status": "trusted",
              "is_manually_trusted": true,
              "manual_trust_reason": "Consistent verified reports",
              "is_active": true
            }
        """.trimIndent()
        val user = moshi.adapter(User::class.java).fromJson(userJson)
        assertNotNull(user)
        assertTrue(user!!.isManuallyTrusted)
        assertEquals("trusted", user.manualTrustStatus)
        assertEquals("Kodialbail Ward", user.locality)

        val issueJson = """
            {
              "id": 101,
              "complaint_reference": "CFX-2026-001",
              "title": "Storm drain blocked",
              "status": "Verified",
              "reporter_trust_status": "trusted",
              "reporter_is_manually_trusted": true
            }
        """.trimIndent()
        val issue = moshi.adapter(Issue::class.java).fromJson(issueJson)
        assertNotNull(issue)
        assertTrue(issue!!.reporterIsManuallyTrusted)
        assertEquals("trusted", issue.reporterTrustStatus)
    }

    @Test
    fun `moshi parses directory, full profile, recognition categories, candidates and leaderboard`() {
        val dirJson = """
            {
              "users": [
                {
                  "id": 7,
                  "name": "Meera Nair",
                  "email": "fixture26@example.com",
                  "role": "citizen",
                  "locality": "Bejai",
                  "manual_trust_status": "trusted",
                  "is_manually_trusted": true,
                  "complaints_submitted_count": 5,
                  "verified_complaints_count": 4,
                  "resolved_complaints_count": 3,
                  "community_verifications_count": 6,
                  "civic_points": 95,
                  "recognitions_count": 1,
                  "system_trust_score_avg": 89.5,
                  "verified_impact_score": 198
                }
              ],
              "summary": { "total_citizens": 12, "manually_trusted_users": 2 },
              "pagination": { "page": 1, "limit": 20, "total": 1, "total_pages": 1 }
            }
        """.trimIndent()
        val dir = moshi.adapter(SuperAdminUsersDirectoryData::class.java).fromJson(dirJson)
        assertNotNull(dir)
        assertEquals(1, dir!!.users.size)
        assertTrue(dir.users[0].isManuallyTrusted)
        assertEquals(12, dir.summary.totalCitizens)
        assertEquals(198, dir.users[0].verifiedImpactScore)

        val lbJson = """
            {
              "timeframe": "yearly",
              "locality": "Bejai",
              "leaders": [
                {
                  "rank": 1,
                  "display_name": "M***",
                  "locality": "Bejai",
                  "total_points": 95,
                  "verified_contributions": 4,
                  "resolved_complaints": 3,
                  "community_verifications": 6,
                  "trust_status": "trusted",
                  "is_manually_trusted": true,
                  "recognition_count": 1
                }
              ]
            }
        """.trimIndent()
        val lb = moshi.adapter(EnhancedLeaderboardData::class.java).fromJson(lbJson)
        assertNotNull(lb)
        assertEquals("yearly", lb!!.timeframe)
        assertTrue(lb.leaders[0].isManuallyTrusted)
        assertEquals(1, lb.leaders[0].recognitionCount)

        val profileJson = """
            {
              "user": { "id": 7, "name": "Meera Nair", "email": "fixture26@example.com", "role": "citizen" },
              "manual_trust": { "manual_trust_status": "trusted", "is_manually_trusted": true },
              "metrics": { "complaints_submitted": 5, "verified_complaints": 4, "resolved_complaints": 3, "awards_count": 1 },
              "system_trust_assessment": { "avg_complaint_trust_score": 89.5, "open_fraud_flags": 0 },
              "eligibility": { "eligibility_score": 92.0, "is_eligible_overall": true }
            }
        """.trimIndent()
        val profile = moshi.adapter(CitizenFullProfileData::class.java).fromJson(profileJson)
        assertNotNull(profile)
        assertTrue(profile!!.eligibility.isEligibleOverall)
        assertEquals(89.5, profile.systemTrustAssessment.avgComplaintTrustScore, 0.01)

        val selfTrustJson = """
            {
              "user_id": 7,
              "manual_trust_status": "trusted",
              "is_manually_trusted": true,
              "recognitions": [
                {
                  "id": 9,
                  "citizen_id": 7,
                  "category_id": 1,
                  "award_title": "Best Civic Contributor",
                  "issuing_authority": "CivicFix Municipal Recognition Board",
                  "is_official_government_award": false,
                  "award_year": 2026,
                  "reason": "Verified reporting",
                  "recognition_status": "Awarded",
                  "certificate_number": "CFX-REC-2026-00009"
                }
              ]
            }
        """.trimIndent()
        val selfTrust = moshi.adapter(CitizenSelfTrustResponse::class.java).fromJson(selfTrustJson)
        assertNotNull(selfTrust)
        assertFalse(selfTrust!!.recognitions[0].isOfficialGovernmentAward)
        assertEquals("CFX-REC-2026-00009", selfTrust.recognitions[0].certificateNumber)
    }

    @Test
    fun `api service exposes required super admin citizen and recognition endpoints`() {
        val methods = ApiService::class.java.methods.map { it.name }.toSet()
        val expected = listOf(
            "getSuperAdminUsersDirectory",
            "getSuperAdminCitizenProfile",
            "updateCitizenManualTrustStatus",
            "getRecognitionCategories",
            "createRecognitionCategory",
            "compareRecognitionCandidates",
            "getSuperAdminRecognitions",
            "nominateCitizenForRecognition",
            "decideOrAwardRecognition",
            "downloadSuperAdminCertificatePdf",
            "getMyTrustStatusAndRecognitions",
            "submitCitizenTrustAppeal",
            "getMyRecognitions",
            "downloadMyRecognitionCertificatePdf"
        )
        expected.forEach { name ->
            assertTrue("Missing ApiService endpoint: $name", methods.contains(name))
        }
    }
}
