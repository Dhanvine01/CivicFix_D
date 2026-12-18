package com.example

import com.example.models.AssignIssueRequest
import com.example.models.ReassignIssueRequest
import com.example.models.User
import com.example.network.ApiService
import com.example.network.SessionExpiryBus
import com.example.utils.SessionManager
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.http.Query

/**
 * Pure JVM verification tests added during the final production-readiness audit.
 * Covers SessionExpiryBus reason consumption, User RBAC/active flags, Nearby feed
 * GPS query contract, and Department Admin assignment DTO serialization.
 */
class AuditVerificationUnitTest {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    @Test
    fun sessionExpiryBus_storesAndConsumesRevocationReasonOnce() {
        SessionExpiryBus.consumeReason()
        SessionExpiryBus.notifyExpired("Your account has been deactivated by an administrator.")
        assertEquals(
            "Your account has been deactivated by an administrator.",
            SessionExpiryBus.consumeReason()
        )
        assertNull(SessionExpiryBus.consumeReason())

        SessionExpiryBus.notifyExpired(null)
        assertNull(SessionExpiryBus.consumeReason())
    }

    @Test
    fun userRbacFlags_distinguishAllThreeRolesLegacyQuarantineAndInactiveState() {
        val superAdmin = User(1, "Super", "fixture4@example.com", null, "super_admin", isActive = true)
        val deptAdmin = User(2, "Dept", "fixture5@example.com", null, "department_admin", isActive = true, departmentId = 4)
        val citizen = User(3, "Citizen", "fixture6@example.com", null, "citizen", isActive = true)
        val legacyAdmin = User(4, "Legacy", "fixture7@example.com", null, "admin", isActive = true)
        val inactiveDept = User(5, "Disabled", "fixture8@example.com", null, "department_admin", isActive = false, departmentId = 4)

        assertTrue(superAdmin.isSuperAdmin)
        assertFalse(superAdmin.isDepartmentAdmin)
        assertFalse(superAdmin.isCitizen)

        assertTrue(deptAdmin.isDepartmentAdmin)
        assertFalse(deptAdmin.isSuperAdmin)
        assertFalse(deptAdmin.isCitizen)

        assertTrue(citizen.isCitizen)
        assertFalse(citizen.isSuperAdmin)
        assertFalse(citizen.isDepartmentAdmin)

        assertTrue(legacyAdmin.isLegacyAdmin)
        assertFalse(legacyAdmin.isSuperAdmin)
        assertFalse(legacyAdmin.isDepartmentAdmin)

        assertFalse(inactiveDept.isActive)
    }

    @Test
    fun civicFeedRetrofitContract_exposesLatitudeLongitudeAndPaginationParams() {
        val getFeedMethod = ApiService::class.java.declaredMethods.first { it.name == "getCivicFeed" }
        val queryNames = getFeedMethod.parameterAnnotations.mapNotNull { anns ->
            anns.filterIsInstance<Query>().firstOrNull()?.value
        }
        assertTrue(queryNames.containsAll(listOf("tab", "latitude", "longitude", "search", "page", "limit")))

        val getMapHeatmapMethod = ApiService::class.java.declaredMethods.first { it.name == "getMapHeatmap" }
        val heatmapQueries = getMapHeatmapMethod.parameterAnnotations.mapNotNull { anns ->
            anns.filterIsInstance<Query>().firstOrNull()?.value
        }
        assertFalse(heatmapQueries.contains("priority_level"))
    }

    @Test
    fun departmentAssignAndReassignPayloads_serializeExactSnakeCaseKeys() {
        val assignJson = moshi.adapter(AssignIssueRequest::class.java).toJson(
            AssignIssueRequest(departmentId = 3, assignedAdminId = 12, remarks = "Dispatch crew")
        )
        assertTrue(assignJson.contains("\"department_id\":3"))
        assertTrue(assignJson.contains("\"assigned_admin_id\":12"))
        assertTrue(assignJson.contains("\"remarks\":\"Dispatch crew\""))

        val reassignJson = moshi.adapter(ReassignIssueRequest::class.java).toJson(
            ReassignIssueRequest(
                departmentId = 5,
                assignedAdminId = 18,
                reason = "Jurisdiction transfer",
                remarks = "Priority"
            )
        )
        assertTrue(reassignJson.contains("\"department_id\":5"))
        assertTrue(reassignJson.contains("\"assigned_admin_id\":18"))
        assertTrue(reassignJson.contains("\"reason\":\"Jurisdiction transfer\""))
    }

    @Test
    fun sessionManagerNormalizeBaseUrl_stripsApiSuffixAndAppendsTrailingSlash() {
        assertEquals("http://10.0.2.2:3000/", SessionManager.normalizeBaseUrl(""))
        assertEquals("http://192.0.2.10:3000/", SessionManager.normalizeBaseUrl("192.0.2.10:3000/api/"))
        assertEquals("https://api.civicfix.org/", SessionManager.normalizeBaseUrl("https://api.civicfix.org/api"))
    }
}
