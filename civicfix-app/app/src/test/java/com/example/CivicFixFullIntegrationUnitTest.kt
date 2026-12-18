package com.example

import com.example.models.AdminDashboardData
import com.example.models.AdminIssueDetail
import com.example.models.ApiResponse
import com.example.models.Issue
import com.example.models.NotificationItem
import com.example.models.ReopenIssueRequest
import com.example.models.StatusHistoryItem
import com.example.models.UpdateProfileRequest
import com.example.models.UpdateStatusRequest
import com.example.models.User
import com.example.network.ApiService
import com.example.utils.StatusBadgeHelper
import com.example.utils.ValidationUtils
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PUT

/**
 * Pure JVM contract & serialization test suite verifying Phases 6–9 backend integration
 * directly against the verified Node.js + Express + PostgreSQL API schemas.
 */
class CivicFixFullIntegrationUnitTest {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    @Test
    fun phase6_paginatedMyIssuesAndHistory_parseExactBackendContract() {
        val issuesJson = """
            {
              "success": true,
              "message": "Issues retrieved.",
              "data": [
                {
                  "id": 21,
                  "complaint_reference": "CF-2026-00021",
                  "user_id": 5,
                  "category_id": 2,
                  "category_name": "Waste Management",
                  "title": "Overflowing municipal bin",
                  "description": "Bin near sector 9 bus stop has not been cleared in 4 days.",
                  "image_url": "/api/issues/21/image",
                  "latitude": 18.531,
                  "longitude": 73.844,
                  "address": "Sector 9 Bus Stop",
                  "status": "Pending",
                  "is_resolved": false,
                  "submitted_at": "2026-11-25T09:10:00.000Z"
                }
              ],
              "meta": {
                "pagination": {
                  "page": 1,
                  "limit": 15,
                  "total": 22,
                  "total_pages": 2,
                  "has_next": true,
                  "has_prev": false
                }
              }
            }
        """.trimIndent()

        val listType = Types.newParameterizedType(List::class.java, Issue::class.java)
        val envType = Types.newParameterizedType(ApiResponse::class.java, listType)
        val parsed = moshi.adapter<ApiResponse<List<Issue>>>(envType).fromJson(issuesJson)

        assertNotNull(parsed)
        assertTrue(parsed!!.success)
        assertEquals(1, parsed.data?.size)
        assertEquals("CF-2026-00021", parsed.data!![0].complaintReference)
        assertEquals(22, parsed.meta?.pagination?.total)
        assertTrue(parsed.meta?.pagination?.hasNext == true)

        val historyJson = """
            {
              "success": true,
              "message": "Status history retrieved.",
              "data": [
                {
                  "id": 101,
                  "issue_id": 21,
                  "previous_status": null,
                  "new_status": "Pending",
                  "updated_by": 5,
                  "updated_by_name": "Aarav Sharma",
                  "updated_by_role": "citizen",
                  "remarks": "Complaint submitted",
                  "created_at": "2026-11-25T09:10:00.000Z"
                },
                {
                  "id": 102,
                  "issue_id": 21,
                  "previous_status": "Pending",
                  "new_status": "In Progress",
                  "updated_by": 1,
                  "updated_by_name": "Municipal Admin",
                  "updated_by_role": "admin",
                  "remarks": "Sanitation team dispatched.",
                  "created_at": "2026-11-26T11:30:00.000Z"
                }
              ]
            }
        """.trimIndent()

        val histListType = Types.newParameterizedType(List::class.java, StatusHistoryItem::class.java)
        val histEnvType = Types.newParameterizedType(ApiResponse::class.java, histListType)
        val histParsed = moshi.adapter<ApiResponse<List<StatusHistoryItem>>>(histEnvType).fromJson(historyJson)

        assertNotNull(histParsed)
        val historyItems = histParsed!!.data!!
        assertEquals(2, historyItems.size)
        assertNull(historyItems[0].previousStatus)
        assertEquals("Pending", historyItems[1].previousStatus)
        assertEquals("In Progress", historyItems[1].newStatus)
        assertEquals("admin", historyItems[1].updatedByRole)
    }

    @Test
    fun phase7_notificationsAndProfilePayloads_matchBackendContract() {
        val notifJson = """
            {
              "success": true,
              "message": "Notifications retrieved.",
              "data": [
                {
                  "id": 501,
                  "user_id": 5,
                  "issue_id": 21,
                  "title": "Status Updated to In Progress",
                  "message": "Your complaint CF-2026-00021 is now being worked on.",
                  "is_read": false,
                  "created_at": "2026-11-26T11:30:05.000Z",
                  "complaint_reference": "CF-2026-00021",
                  "issue_status": "In Progress"
                }
              ],
              "meta": {
                "pagination": {
                  "page": 1,
                  "limit": 20,
                  "total": 1,
                  "total_pages": 1,
                  "has_next": false,
                  "has_prev": false
                },
                "unread_count": 1
              }
            }
        """.trimIndent()

        val notifListType = Types.newParameterizedType(List::class.java, NotificationItem::class.java)
        val notifEnvType = Types.newParameterizedType(ApiResponse::class.java, notifListType)
        val parsedNotif = moshi.adapter<ApiResponse<List<NotificationItem>>>(notifEnvType).fromJson(notifJson)

        assertNotNull(parsedNotif)
        val notifs = parsedNotif!!.data!!
        assertEquals(1, parsedNotif.meta?.unreadCount)
        assertEquals(21, notifs[0].issueId)
        assertFalse(notifs[0].isRead)
        assertEquals("CF-2026-00021", notifs[0].complaintReference)

        val profileReqJson = moshi.adapter(UpdateProfileRequest::class.java).toJson(
            UpdateProfileRequest(
                name = "Aarav Sharma",
                phone = "+910000000000",
                currentPassword = null,
                newPassword = null
            )
        )
        assertTrue(profileReqJson.contains("\"name\":\"Aarav Sharma\""))
        assertTrue(profileReqJson.contains("\"phone\":\"+910000000000\""))

        val reopenJson = moshi.adapter(ReopenIssueRequest::class.java).toJson(
            ReopenIssueRequest(reopen = true, remarks = "Pothole reopened after rain")
        )
        assertTrue(reopenJson.contains("\"reopen\":true"))
        assertTrue(reopenJson.contains("\"remarks\":\"Pothole reopened after rain\""))
    }

    @Test
    fun phase8_adminDashboardContract_parsesAllSummaryCategoriesAndOverdueIssues() {
        val dashboardJson = """
            {
              "success": true,
              "message": "Admin dashboard loaded.",
              "data": {
                "summary": {
                  "total_complaints": 48,
                  "pending_complaints": 12,
                  "in_progress_complaints": 10,
                  "resolved_complaints": 18,
                  "rejected_complaints": 3,
                  "escalated_complaints": 5,
                  "overdue_complaints": 4
                },
                "escalation_threshold_hours": 72,
                "complaints_by_category": [
                  {
                    "category_id": 1,
                    "category_name": "Roads and Potholes",
                    "total_count": 20,
                    "pending_count": 6,
                    "in_progress_count": 4,
                    "resolved_count": 8,
                    "escalated_count": 2
                  }
                ],
                "recently_submitted": [],
                "recently_resolved": [],
                "overdue_complaints": [
                  {
                    "id": 9,
                    "complaint_reference": "CF-2026-00009",
                    "user_id": 4,
                    "category_id": 1,
                    "category_name": "Roads and Potholes",
                    "title": "Collapsed drainage cover",
                    "description": "Open manhole on busy lane.",
                    "address": "Lane 3, Market Area",
                    "status": "Pending",
                    "submitted_at": "2026-11-20T08:00:00.000Z",
                    "hours_elapsed": 96.5,
                    "hours_overdue": 24.5,
                    "citizen": {
                      "id": 4,
                      "name": "Priya Patel",
                      "email": "fixture9@example.com",
                      "phone": "9988776655"
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        val envType = Types.newParameterizedType(ApiResponse::class.java, AdminDashboardData::class.java)
        val parsed = moshi.adapter<ApiResponse<AdminDashboardData>>(envType).fromJson(dashboardJson)

        assertNotNull(parsed)
        val dash = parsed!!.data!!
        assertEquals(48, dash.summary.totalComplaints)
        assertEquals(4, dash.summary.overdueComplaints)
        assertEquals(72, dash.escalationThresholdHours)
        assertEquals(1, dash.complaintsByCategory.size)
        assertEquals(20, dash.complaintsByCategory[0].totalCount)
        assertEquals(1, dash.overdueComplaints.size)
        assertEquals(24.5, dash.overdueComplaints[0].hoursOverdue!!, 0.01)
        assertEquals("Priya Patel", dash.overdueComplaints[0].citizen?.name)
    }

    @Test
    fun phase9_adminIssueDetailAndStatusUpdateContract_matchBackendWorkflow() {
        val detailJson = """
            {
              "success": true,
              "message": "Issue details retrieved.",
              "data": {
                "id": 9,
                "complaint_reference": "CF-2026-00009",
                "user_id": 4,
                "category_id": 1,
                "category_name": "Roads and Potholes",
                "title": "Collapsed drainage cover",
                "description": "Open manhole on busy lane.",
                "image_url": "/api/issues/9/image",
                "latitude": 18.51,
                "longitude": 73.85,
                "address": "Lane 3, Market Area",
                "status": "Escalated",
                "is_resolved": false,
                "assigned_department": "Public Works",
                "admin_remarks": "Urgent dispatch ordered",
                "submitted_at": "2026-11-20T08:00:00.000Z",
                "citizen": {
                  "id": 4,
                  "name": "Priya Patel",
                  "email": "fixture9@example.com",
                  "phone": "9988776655"
                },
                "allowed_next_statuses": ["In Progress", "Resolved", "Rejected"],
                "status_history": [
                  {
                    "id": 1,
                    "issue_id": 9,
                    "previous_status": "Pending",
                    "new_status": "Escalated",
                    "updated_by_name": "System",
                    "updated_by_role": "system",
                    "remarks": "SLA exceeded",
                    "created_at": "2026-11-23T08:00:00.000Z"
                  }
                ],
                "escalation_logs": [
                  {
                    "id": 3,
                    "issue_id": 9,
                    "escalation_reason": "Unresolved beyond 72 hours",
                    "escalation_level": 1,
                    "escalated_at": "2026-11-23T08:00:00.000Z"
                  }
                ]
              }
            }
        """.trimIndent()

        val envType = Types.newParameterizedType(ApiResponse::class.java, AdminIssueDetail::class.java)
        val parsed = moshi.adapter<ApiResponse<AdminIssueDetail>>(envType).fromJson(detailJson)

        assertNotNull(parsed)
        val detail = parsed!!.data!!
        assertEquals(listOf("In Progress", "Resolved", "Rejected"), detail.allowedNextStatuses)
        assertEquals(1, detail.escalationLogs.size)
        assertEquals(1, detail.escalationLogs[0].escalationLevel)
        assertEquals("Public Works", detail.assignedDepartment)
        assertEquals("Priya Patel", detail.citizen?.name)

        val statusReqJson = moshi.adapter(UpdateStatusRequest::class.java).toJson(
            UpdateStatusRequest(
                status = "In Progress",
                remarks = "Repair crew on site",
                assignedDepartment = "Public Works"
            )
        )
        assertTrue(statusReqJson.contains("\"status\":\"In Progress\""))
        assertTrue(statusReqJson.contains("\"assigned_department\":\"Public Works\""))
        assertTrue(statusReqJson.contains("\"remarks\":\"Repair crew on site\""))
    }

    @Test
    fun roleHelpersAndEndpointAnnotations_verifyAllPhases6To9Contracts() {
        val adminUser = User(1, "Admin", "fixture10@example.com", null, "admin", true)
        val citizenUser = User(2, "Citizen", "fixture11@example.com", null, "citizen", true)
        assertTrue(adminUser.isAdmin)
        assertFalse(adminUser.isCitizen)
        assertTrue(citizenUser.isCitizen)
        assertFalse(citizenUser.isAdmin)

        // Verify all 5 official status badges map cleanly
        listOf("Pending", "In Progress", "Resolved", "Rejected", "Escalated").forEach { status ->
            assertNotNull(StatusBadgeHelper.styleFor(status))
        }

        // Verify key Retrofit annotations match exact backend routes
        val methods = ApiService::class.java.declaredMethods.associateBy { it.name }
        assertEquals("api/issues/my", methods["getMyIssues"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/issues/{id}", methods["getIssueById"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/issues/{id}/history", methods["getIssueHistory"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/issues/{id}", methods["deleteIssue"]?.getAnnotation(DELETE::class.java)?.value)
        assertEquals("api/notifications", methods["getNotifications"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/notifications/read-all", methods["markAllNotificationsRead"]?.getAnnotation(PUT::class.java)?.value)
        assertEquals("api/auth/profile", methods["updateProfile"]?.getAnnotation(PUT::class.java)?.value)
        assertEquals("api/admin/dashboard", methods["getAdminDashboard"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/admin/issues", methods["getAdminIssues"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/admin/issues/overdue", methods["getOverdueIssues"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/admin/issues/escalated", methods["getEscalatedIssues"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/admin/issues/{id}", methods["getAdminIssueDetail"]?.getAnnotation(GET::class.java)?.value)
        assertEquals("api/admin/issues/{id}/status", methods["updateAdminIssueStatus"]?.getAnnotation(PUT::class.java)?.value)

        // Profile validation checks
        assertTrue(ValidationUtils.isValidName("Aarav Sharma"))
        assertFalse(ValidationUtils.isValidName("A"))
        assertTrue(ValidationUtils.isValidPassword("StrongPass123"))
        assertFalse(ValidationUtils.isValidPassword("short"))
    }
}
