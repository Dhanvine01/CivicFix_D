package com.example

import com.example.models.ApiResponse
import com.example.models.Category
import com.example.models.Issue
import com.example.network.ApiService
import com.example.utils.MapsAvailability
import com.example.utils.SessionManager
import com.example.utils.ValidationUtils
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part

/**
 * Pure JVM integration contract tests verifying Phase 5 parsing, validation, Retrofit multipart
 * field names, base URL normalization, and optional Google Maps fallback against the backend.
 */
class Phase5IntegrationUnitTest {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    @Test
    fun getCategoriesResponse_parsesExactBackendContract() {
        val backendJson = """
            {
              "success": true,
              "message": "Categories retrieved successfully.",
              "data": [
                {
                  "id": 1,
                  "category_name": "Roads and Potholes",
                  "description": "Damaged roads, potholes, cracked pavements",
                  "is_active": true,
                  "created_at": "2026-11-20T10:15:00.000Z"
                },
                {
                  "id": 2,
                  "category_name": "Waste Management",
                  "description": "Overflowing garbage bins",
                  "is_active": true,
                  "created_at": "2026-11-20T10:15:00.000Z"
                }
              ]
            }
        """.trimIndent()

        val listType = Types.newParameterizedType(List::class.java, Category::class.java)
        val envelopeType = Types.newParameterizedType(ApiResponse::class.java, listType)
        val adapter = moshi.adapter<ApiResponse<List<Category>>>(envelopeType)
        val parsed = adapter.fromJson(backendJson)

        assertNotNull(parsed)
        assertTrue(parsed!!.success)
        assertEquals(2, parsed.data?.size)
        assertEquals(1, parsed.data!![0].id)
        assertEquals("Roads and Potholes", parsed.data!![0].categoryName)
        assertTrue(parsed.data!![0].isActive)
    }

    @Test
    fun createIssueResponse_parsesExactBackendContractAndComplaintReference() {
        val backendJson = """
            {
              "success": true,
              "message": "Complaint submitted successfully.",
              "data": {
                "id": 14,
                "complaint_reference": "CF-2026-00014",
                "user_id": 3,
                "category_id": 1,
                "category_name": "Roads and Potholes",
                "title": "Deep pothole near Central Bus Stand",
                "description": "Large pothole causing two-wheeler accidents every evening.",
                "image_path": "uploads/issue-1732670000-uuid.jpg",
                "image_url": "/api/issues/14/image",
                "latitude": 18.5204303,
                "longitude": 73.8567437,
                "address": "FC Road, Shivajinagar, Pune",
                "status": "Pending",
                "is_resolved": false,
                "assigned_department": null,
                "admin_remarks": null,
                "submitted_at": "2026-11-27T01:20:00.000Z",
                "updated_at": "2026-11-27T01:20:00.000Z",
                "resolved_at": null
              }
            }
        """.trimIndent()

        val envelopeType = Types.newParameterizedType(ApiResponse::class.java, Issue::class.java)
        val adapter = moshi.adapter<ApiResponse<Issue>>(envelopeType)
        val parsed = adapter.fromJson(backendJson)

        assertNotNull(parsed)
        assertTrue(parsed!!.success)
        val issue = parsed.data
        assertNotNull(issue)
        assertEquals(14, issue!!.id)
        assertEquals("CF-2026-00014", issue.complaintReference)
        assertEquals("/api/issues/14/image", issue.imageUrl)
        assertEquals("Roads and Potholes", issue.categoryName)
        assertEquals("Pending", issue.status)
        assertFalse(issue.isResolved)
        assertEquals(18.5204303, issue.latitude!!, 0.000001)
        assertEquals(73.8567437, issue.longitude!!, 0.000001)
    }

    @Test
    fun createIssueRetrofitSignature_matchesExactBackendMultipartFields() {
        val method = ApiService::class.java.declaredMethods.firstOrNull { it.name == "createIssue" }
        assertNotNull("ApiService.createIssue must exist", method)
        assertNotNull("createIssue must be @Multipart", method!!.getAnnotation(Multipart::class.java))
        assertEquals("api/issues", method.getAnnotation(POST::class.java)?.value)

        val partNames = method.parameterAnnotations
            .mapNotNull { anns -> anns.filterIsInstance<Part>().firstOrNull()?.value }
            .filter { it.isNotEmpty() }

        assertEquals(
            listOf(
                "category_id",
                "title",
                "description",
                "latitude",
                "longitude",
                "address",
                "locality",
                "is_public",
                "is_anonymous",
                "ai_analysis_id",
                "original_language",
                "voice_draft_id",
                "jurisdiction_id",
                "client_sync_id",
                "captured_offline_at"
            ),
            partNames
        )
    }

    @Test
    fun validationRules_matchBackendAndRejectInvalidOrDefaultCoordinates() {
        assertFalse(ValidationUtils.isValidIssueTitle("Road"))
        assertTrue(ValidationUtils.isValidIssueTitle("Deep pothole"))
        assertFalse(ValidationUtils.isValidIssueDescription("Too short"))
        assertTrue(ValidationUtils.isValidIssueDescription("Streetlight has been non-functional for 5 days."))
        assertFalse(ValidationUtils.isValidAddress("AB"))
        assertTrue(ValidationUtils.isValidAddress("MG Road"))

        // Strict coordinate checks: never allow null, NaN, out-of-range, or (0.0, 0.0)
        assertFalse(ValidationUtils.isValidCoordinates(null, null))
        assertFalse(ValidationUtils.isValidCoordinates(0.0, 0.0))
        assertFalse(ValidationUtils.isValidCoordinates(Double.NaN, 73.85))
        assertFalse(ValidationUtils.isValidCoordinates(95.0, 73.85))
        assertFalse(ValidationUtils.isValidCoordinates(18.52, 181.0))
        assertTrue(ValidationUtils.isValidCoordinates(18.520430, 73.856744))
    }

    @Test
    fun baseUrlNormalization_andOsmMapConfig() {
        assertEquals(
            "http://192.0.2.20:3000/",
            SessionManager.normalizeBaseUrl("192.0.2.20:3000/api/")
        )
        assertFalse(MapsAvailability.isTileUrlConfigured(""))
        assertFalse(MapsAvailability.isTileUrlConfigured("ftp://tiles.example.org/{z}/{x}/{y}.png"))
        assertTrue(MapsAvailability.isTileUrlConfigured("https://tile.openstreetmap.org/{z}/{x}/{y}.png"))
        assertEquals(
            MapsAvailability.isTileUrlConfigured(BuildConfig.OSM_TILE_URL),
            MapsAvailability.isConfigured()
        )
        val styleJson = MapsAvailability.buildStyleJson()
        assertTrue(styleJson.contains("osm-raster-tiles"))
        assertTrue(styleJson.contains(BuildConfig.OSM_TILE_URL))
    }
}
