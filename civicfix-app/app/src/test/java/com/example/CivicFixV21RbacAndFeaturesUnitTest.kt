package com.example

import com.example.models.AccountabilityData
import com.example.models.AdminIssueDetail
import com.example.models.AiAnalysisResult
import com.example.models.ApiResponse
import com.example.models.AuditChainVerificationData
import com.example.models.AuthData
import com.example.models.DepartmentAdminAccount
import com.example.models.DepartmentPerformanceRow
import com.example.models.DuplicateCheckData
import com.example.models.HeatmapData
import com.example.models.LocalityMemoryData
import com.example.models.MapPin
import com.example.models.RecurringClustersData
import com.example.models.User
import com.example.network.ApiClient
import com.example.network.ApiService
import com.example.utils.PriorityBadgeHelper
import com.example.utils.StatusBadgeHelper
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT

/**
 * Pure JVM integration contract tests verifying V2.1 3-level RBAC, all 8 workflow statuses,
 * 4 priority levels, Moshi JSON models, and Retrofit routes for V2 & V2.1 endpoints.
 */
class CivicFixV21RbacAndFeaturesUnitTest {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    @Test
    fun rbacThreeLevelRoles_andLegacyAdminQuarantine_behaveCorrectly() {
        val superAdminJson = """
            {
              "id": 1,
              "name": "Root Governance",
              "email": "fixture12@example.com",
              "role": "super_admin",
              "is_active": true,
              "capabilities": {
                "manage_departments": true,
                "verify_issues": true,
                "assign_issues": false
              }
            }
        """.trimIndent()
        val deptAdminJson = """
            {
              "id": 2,
              "name": "Roads Lead",
              "email": "fixture13@example.com",
              "role": "department_admin",
              "is_active": true,
              "department_id": 4,
              "department": { "id": 4, "name": "Roads & Bridges", "code": "ROADS", "is_active": true }
            }
        """.trimIndent()
        val legacyAdminJson = """
            {
              "id": 3,
              "name": "Legacy Admin",
              "email": "fixture14@example.com",
              "role": "admin",
              "is_active": true,
              "legacy_role_migration_required": true
            }
        """.trimIndent()

        val adapter = moshi.adapter(User::class.java)
        val superAdmin = adapter.fromJson(superAdminJson)!!
        val deptAdmin = adapter.fromJson(deptAdminJson)!!
        val legacyAdmin = adapter.fromJson(legacyAdminJson)!!
        val citizen = User(4, "Aarav", "fixture15@example.com", null, "citizen", true)

        assertTrue(superAdmin.isSuperAdmin)
        assertFalse(superAdmin.isDepartmentAdmin)
        assertFalse(superAdmin.isLegacyAdmin)
        assertTrue(superAdmin.isAdmin)
        assertTrue(superAdmin.hasCapability("manage_departments"))
        assertFalse(superAdmin.hasCapability("assign_issues"))
        assertEquals(listOf("manage_departments", "verify_issues"), superAdmin.enabledCapabilities)

        assertTrue(deptAdmin.isDepartmentAdmin)
        assertFalse(deptAdmin.isSuperAdmin)
        assertEquals(4, deptAdmin.departmentId)
        assertEquals("Roads & Bridges", deptAdmin.departmentName)
        assertTrue(deptAdmin.roleDisplayLabel.contains("Roads & Bridges"))

        assertTrue(legacyAdmin.isLegacyAdmin)
        assertFalse(legacyAdmin.isSuperAdmin)
        assertFalse(legacyAdmin.isDepartmentAdmin)
        assertTrue(legacyAdmin.legacyRoleMigrationRequired == true)

        assertTrue(citizen.isCitizen)
        assertFalse(citizen.isAdmin)
    }

    @Test
    fun loginResponse_parsesCapabilitiesAsObjectArrayOrNull() {
        val apiMoshi = ApiClient.createMoshi()
        val authResponseType = Types.newParameterizedType(ApiResponse::class.java, AuthData::class.java)
        val adapter = apiMoshi.adapter<ApiResponse<AuthData>>(authResponseType)

        val objectLoginJson = """
            {
              "success": true,
              "data": {
                "token": "jwt.token.obj",
                "user": {
                  "id": 10,
                  "name": "Officer",
                  "email": "fixture16@example.com",
                  "role": "department_admin",
                  "is_active": true,
                  "department_id": 2,
                  "capabilities": {
                    "can_view_department_issues": true,
                    "can_assign_department_issues": false,
                    "can_start_work": 1,
                    "can_resolve": "true",
                    "extra_meta": { "scope": "dept" }
                  }
                }
              }
            }
        """.trimIndent()
        val arrayLoginJson = """
            {
              "success": true,
              "data": {
                "token": "jwt.token.arr",
                "user": {
                  "id": 11,
                  "name": "Super",
                  "email": "fixture12@example.com",
                  "role": "super_admin",
                  "is_active": true,
                  "capabilities": ["manage_departments", "verify_issues"]
                }
              }
            }
        """.trimIndent()
        val nullLoginJson = """
            {
              "success": true,
              "data": {
                "token": "jwt.token.null",
                "user": {
                  "id": 12,
                  "name": "Citizen",
                  "email": "fixture11@example.com",
                  "role": "citizen",
                  "is_active": true,
                  "capabilities": null
                }
              }
            }
        """.trimIndent()

        val objUser = adapter.fromJson(objectLoginJson)!!.data!!.user
        assertTrue(objUser.hasCapability("can_view_department_issues"))
        assertFalse(objUser.hasCapability("can_assign_department_issues"))
        assertTrue(objUser.hasCapability("can_start_work"))
        assertTrue(objUser.hasCapability("can_resolve"))
        assertFalse(objUser.hasCapability("extra_meta"))

        val arrUser = adapter.fromJson(arrayLoginJson)!!.data!!.user
        assertTrue(arrUser.hasCapability("manage_departments"))
        assertTrue(arrUser.hasCapability("verify_issues"))
        assertEquals(listOf("manage_departments", "verify_issues"), arrUser.enabledCapabilities)

        val nullUser = adapter.fromJson(nullLoginJson)!!.data!!.user
        assertEquals(null, nullUser.capabilities)
        assertTrue(nullUser.enabledCapabilities.isEmpty())
    }

    @Test
    fun allEightStatuses_andFourPriorityTiers_resolveDistinctStyles() {
        val statuses = listOf(
            "Pending", "Verified", "Assigned", "In Progress",
            "Resolved", "Closed", "Rejected", "Escalated"
        )
        statuses.forEach { status ->
            val style = StatusBadgeHelper.styleFor(status)
            assertNotNull("Style missing for $status", style)
            assertTrue(style.foregroundColorRes != 0)
            assertTrue(style.backgroundColorRes != 0)
        }

        val priorities = listOf("Critical", "High", "Medium", "Low")
        priorities.forEach { level ->
            val style = PriorityBadgeHelper.styleFor(level)
            assertTrue(style.foregroundColorRes != 0)
            assertEquals("$level (85)", PriorityBadgeHelper.formatLabel(level, 85.4))
        }
    }

    @Test
    fun v2AiAndDuplicateModels_parseExactBackendPayloads() {
        val aiFallbackJson = """
            {
              "success": true,
              "message": "AI unavailable",
              "data": {
                "ai_available": false,
                "fallback_to_manual": true,
                "requires_citizen_confirmation": true,
                "explanation": "Gemini API key is not configured on the server."
              }
            }
        """.trimIndent()
        val aiEnvType = Types.newParameterizedType(ApiResponse::class.java, AiAnalysisResult::class.java)
        val aiFallback = moshi.adapter<ApiResponse<AiAnalysisResult>>(aiEnvType).fromJson(aiFallbackJson)!!.data!!
        assertFalse(aiFallback.aiAvailable)
        assertTrue(aiFallback.fallbackToManual)
        assertTrue(aiFallback.requiresCitizenConfirmation)

        val dupJson = """
            {
              "success": true,
              "message": "Duplicate check complete.",
              "data": {
                "has_potential_duplicates": true,
                "auto_merged": false,
                "thresholds": { "radius_meters": 150, "window_days": 14 },
                "suggestions": [
                  {
                    "id": 77,
                    "complaint_reference": "CF-2026-00077",
                    "title": "Water pipe leak near bus stand",
                    "status": "Assigned",
                    "distance_meters": 42.5,
                    "similarity_score": 0.89,
                    "supporter_count": 9
                  }
                ]
              }
            }
        """.trimIndent()
        val dupEnvType = Types.newParameterizedType(ApiResponse::class.java, DuplicateCheckData::class.java)
        val dup = moshi.adapter<ApiResponse<DuplicateCheckData>>(dupEnvType).fromJson(dupJson)!!.data!!
        assertTrue(dup.hasPotentialDuplicates)
        assertFalse(dup.autoMerged)
        assertEquals(1, dup.suggestions.size)
        assertEquals(77, dup.suggestions[0].effectiveId)
        assertEquals(9, dup.suggestions[0].supporterCount)
    }

    @Test
    fun v2MapMemoryAccountabilityAndGovernanceModels_parseExactBackendPayloads() {
        val pinJson = """
            {
              "complaint_id": 15,
              "complaint_reference": "CF-2026-00015",
              "title": "Broken streetlight",
              "latitude": 18.521,
              "longitude": 73.856,
              "category_id": 3,
              "category": "Streetlights",
              "status": "In Progress",
              "priority": "High",
              "priority_score": 78.0,
              "locality": "Shivajinagar",
              "supporter_count": 6
            }
        """.trimIndent()
        val pin = moshi.adapter(MapPin::class.java).fromJson(pinJson)!!
        assertEquals(15, pin.complaintId)
        assertEquals("Streetlights", pin.category)
        assertEquals("High", pin.priority)

        val heatmapJson = """
            {
              "summary": { "total_issues": 30, "active_issues": 12, "resolved_issues": 18 },
              "grid_precision": 2,
              "locality_distribution": [
                { "locality": "Kothrud", "count": 10, "active_count": 4, "resolved_count": 6 }
              ],
              "geographic_density": [
                { "center_lat": 18.51, "center_lng": 73.81, "count": 5, "intensity": 0.72 }
              ]
            }
        """.trimIndent()
        val heatmap = moshi.adapter(HeatmapData::class.java).fromJson(heatmapJson)!!
        assertEquals(1, heatmap.localityDistribution.size)
        assertEquals(10, heatmap.localityDistribution[0].effectiveCount)
        assertEquals(18.51, heatmap.geographicDensity[0].effectiveLat!!, 0.001)

        val clustersJson = """
            {
              "recurring_clusters": [
                { "locality": "Baner", "category_name": "Roads", "occurrence_count": 7, "reopen_total": 2 }
              ]
            }
        """.trimIndent()
        val clusters = moshi.adapter(RecurringClustersData::class.java).fromJson(clustersJson)!!
        assertEquals(1, clusters.effectiveClusters.size)
        assertEquals(7, clusters.effectiveClusters[0].effectiveCount)

        val memoryJson = """
            {
              "locality": "Baner",
              "months": 12,
              "trend_direction": "worsening",
              "summary": {
                "total_complaints": 24,
                "resolved_complaints": 14,
                "active_complaints": 8,
                "escalated_complaints": 2,
                "reopened_complaints": 1,
                "resolution_rate_percent": 58.3
              },
              "frequently_affected_categories": [
                { "category_name": "Roads", "count": 12 }
              ],
              "monthly_frequency": [
                { "month": "2026-11", "count": 6 }
              ],
              "previous_complaints": []
            }
        """.trimIndent()
        val memory = moshi.adapter(LocalityMemoryData::class.java).fromJson(memoryJson)!!
        assertEquals("worsening", memory.trendDirection)
        assertEquals(24, memory.summary?.totalComplaints)
        assertEquals("Roads", memory.frequentlyAffectedCategories[0].effectiveName)

        val accJson = """
            {
              "summary": { "total_complaints": 100, "resolved_complaints": 76, "resolution_rate_percent": 76.0 },
              "department_summaries": [
                { "department_name": "Water Supply", "feedback_count": 18, "avg_resolution_rating": 4.4 }
              ]
            }
        """.trimIndent()
        val acc = moshi.adapter(AccountabilityData::class.java).fromJson(accJson)!!
        assertEquals(76, acc.summary?.resolvedComplaints)
        assertEquals(1, acc.effectiveDepartments.size)
        assertEquals("Water Supply", acc.effectiveDepartments[0].effectiveName)

        val deptPerfJson = """
            {
              "department_id": 2,
              "department_name": "Water Supply",
              "total_assigned": 40,
              "resolved_count": 32,
              "resolution_rate_percent": 80.0,
              "sla_compliance_percent": 87.5,
              "avg_resolution_hours": 19.2,
              "avg_resolution_rating": 4.5
            }
        """.trimIndent()
        val perf = moshi.adapter(DepartmentPerformanceRow::class.java).fromJson(deptPerfJson)!!
        assertEquals(40, perf.effectiveTotal)
        assertEquals(80.0, perf.effectiveResolutionRate!!, 0.01)

        val chainJson = """
            {
              "valid": true,
              "checked_count": 412,
              "latest_sequence_no": 412,
              "latest_hash": "a1b2c3d4e5f6",
              "broken_entries": []
            }
        """.trimIndent()
        val chain = moshi.adapter(AuditChainVerificationData::class.java).fromJson(chainJson)!!
        assertTrue(chain.valid)
        assertEquals(412, chain.checkedCount)

        val deptAdminJson = """
            {
              "id": 9,
              "name": "Priya Nair",
              "email": "fixture17@example.com",
              "role": "department_admin",
              "is_active": true,
              "department_id": 2,
              "department_name": "Water Supply",
              "active_assignments_count": 5
            }
        """.trimIndent()
        val account = moshi.adapter(DepartmentAdminAccount::class.java).fromJson(deptAdminJson)!!
        assertEquals(5, account.effectiveWorkload)

        val detailJson = """
            {
              "id": 50,
              "complaint_reference": "CF-2026-00050",
              "title": "Main burst",
              "status": "Assigned",
              "assignments": [
                {
                  "id": 1,
                  "department_name": "Water Supply",
                  "assigned_admin_name": "Priya Nair",
                  "assignment_type": "initial",
                  "is_active": true
                }
              ],
              "resolution_evidence": [
                {
                  "id": 8,
                  "verification_status": "pending",
                  "notes": "Pipe clamped",
                  "uploaded_by_name": "Priya Nair"
                }
              ]
            }
        """.trimIndent()
        val detail = moshi.adapter(AdminIssueDetail::class.java).fromJson(detailJson)!!
        assertEquals(1, detail.assignments.size)
        assertEquals(1, detail.resolutionEvidence.size)
        assertEquals("pending", detail.resolutionEvidence[0].verificationStatus)
    }

    @Test
    fun v2AndV21RetrofitRoutes_matchBackendApiContract() {
        val m = ApiService::class.java.declaredMethods.associateBy { it.name }

        // V2 Citizen & Public features
        assertEquals("api/ai/status", m["getAiStatus"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/ai/analyze-image", m["analyzeIssueImage"]?.getAnnotation(POST::class.java)?.value)
        assertEquals("api/ai/analyses/{id}/confirm", m["confirmAiAnalysis"]?.getAnnotation(POST::class.java)?.value)
        assertEquals("api/issues/duplicates/check", m["checkDuplicateIssues"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/issues/{id}/support", m["supportIssue"]?.getAnnotation(POST::class.java)?.value)
        assertEquals("api/issues/{id}/support", m["unsupportIssue"]?.getAnnotation(DELETE::class.java)?.value)
        assertEquals("api/issues/{id}/resolution-evidence", m["getIssueEvidence"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/issues/{id}/confirm-resolution", m["confirmResolution"]?.getAnnotation(POST::class.java)?.value)
        assertEquals("api/issues/{id}/dispute-resolution", m["disputeResolution"]?.getAnnotation(POST::class.java)?.value)
        assertEquals("api/feed", m["getCivicFeed"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/feed/issues/{id}/comments", m["getFeedComments"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/feed/reports", m["createModerationReport"]?.getAnnotation(POST::class.java)?.value)
        assertEquals("api/map/issues", m["getMapIssues"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/map/heatmap", m["getMapHeatmap"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/localities", m["getLocalities"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/localities/recurring", m["getRecurringClusters"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/localities/{locality}/memory", m["getLocalityMemory"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/feedback", m["submitFeedback"]?.getAnnotation(POST::class.java)?.value)
        assertEquals("api/analytics/accountability", m["getPublicAccountability"]?.getAnnotation(GET::class.java)?.value)

        // V2.1 Department Admin routes
        assertEquals("api/department-admin/dashboard", m["getDepartmentAdminDashboard"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/department-admin/issues", m["getDepartmentAdminIssues"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/department-admin/issues/{id}", m["getDepartmentAdminIssueDetail"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/department-admin/issues/{id}/start", m["departmentAdminStartWork"]?.getAnnotation(PATCH::class.java)?.value)
        assertEquals("api/department-admin/issues/{id}/resolve", m["departmentAdminResolveIssue"]?.getAnnotation(POST::class.java)?.value)
        assertEquals("api/department-admin/issues/{id}/escalate", m["departmentAdminEscalateIssue"]?.getAnnotation(PATCH::class.java)?.value)
        assertEquals("api/department-admin/analytics", m["getDepartmentAdminAnalytics"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/department-admin/audit-logs", m["getDepartmentAdminAuditLogs"]?.getAnnotation(GET::class.java)?.value)

        // V2.1 Super Admin governance routes
        assertEquals("api/super-admin/dashboard", m["getSuperAdminDashboard"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/super-admin/issues/unassigned", m["getSuperAdminUnassignedIssues"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/super-admin/issues", m["getSuperAdminIssues"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/super-admin/issues/{id}", m["getSuperAdminIssueDetail"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/super-admin/issues/{id}/verify", m["verifyIssue"]?.getAnnotation(POST::class.java)?.value)
        assertEquals("api/super-admin/issues/{id}/assign", m["assignIssue"]?.getAnnotation(POST::class.java)?.value)
        assertEquals("api/super-admin/issues/{id}/reassign", m["reassignIssue"]?.getAnnotation(POST::class.java)?.value)
        assertEquals("api/super-admin/issues/{id}/reject", m["rejectIssue"]?.getAnnotation(POST::class.java)?.value)
        assertEquals("api/super-admin/escalations", m["getSuperAdminEscalations"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/super-admin/overdue", m["getSuperAdminOverdue"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/super-admin/department-admins", m["getSuperAdminDepartmentAdmins"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/super-admin/department-admins/{id}/activate", m["activateDepartmentAdmin"]?.getAnnotation(PATCH::class.java)?.value)
        assertEquals("api/super-admin/department-admins/{id}/deactivate", m["deactivateDepartmentAdmin"]?.getAnnotation(PATCH::class.java)?.value)
        assertEquals("api/super-admin/departments", m["getSuperAdminDepartments"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/super-admin/analytics/departments", m["getSuperAdminDepartmentAnalytics"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/super-admin/moderation/reports", m["getSuperAdminModerationReports"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/super-admin/audit-logs", m["getSuperAdminAuditLogs"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/super-admin/audit-logs/verify", m["verifySuperAdminAuditChain"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/admin/issues/{id}/priority-factors", m["updatePriorityFactors"]?.getAnnotation(PUT::class.java)?.value)
    }
}
