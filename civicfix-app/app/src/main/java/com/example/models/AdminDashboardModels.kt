package com.example.models

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class AdminSummaryStats(
    @Json(name = "total_complaints") val totalComplaints: Int = 0,
    @Json(name = "pending_complaints") val pendingComplaints: Int = 0,
    @Json(name = "verified_complaints") val verifiedComplaints: Int = 0,
    @Json(name = "assigned_complaints") val assignedComplaints: Int = 0,
    @Json(name = "in_progress_complaints") val inProgressComplaints: Int = 0,
    @Json(name = "resolved_complaints") val resolvedComplaints: Int = 0,
    @Json(name = "closed_complaints") val closedComplaints: Int = 0,
    @Json(name = "rejected_complaints") val rejectedComplaints: Int = 0,
    @Json(name = "escalated_complaints") val escalatedComplaints: Int = 0,
    @Json(name = "overdue_complaints") val overdueComplaints: Int = 0,
    @Json(name = "reopened_complaints") val reopenedComplaints: Int = 0,
    @Json(name = "unassigned_complaints") val unassignedComplaints: Int = 0
)

@JsonClass(generateAdapter = true)
data class PriorityBreakdown(
    @Json(name = "critical") val critical: Int = 0,
    @Json(name = "high") val high: Int = 0,
    @Json(name = "medium") val medium: Int = 0,
    @Json(name = "low") val low: Int = 0,
    @Json(name = "Critical") val criticalUpper: Int? = null,
    @Json(name = "High") val highUpper: Int? = null,
    @Json(name = "Medium") val mediumUpper: Int? = null,
    @Json(name = "Low") val lowUpper: Int? = null
) {
    val criticalCount: Int get() = criticalUpper ?: critical
    val highCount: Int get() = highUpper ?: high
    val mediumCount: Int get() = mediumUpper ?: medium
    val lowCount: Int get() = lowUpper ?: low
}

@JsonClass(generateAdapter = true)
data class CategoryStat(
    @Json(name = "category_id") val categoryId: Int,
    @Json(name = "category_name") val categoryName: String,
    @Json(name = "count") val count: Int = 0,
    @Json(name = "total_count") val totalCount: Int = 0,
    @Json(name = "pending_count") val pendingCount: Int = 0,
    @Json(name = "in_progress_count") val inProgressCount: Int = 0,
    @Json(name = "resolved_count") val resolvedCount: Int = 0,
    @Json(name = "escalated_count") val escalatedCount: Int = 0
) {
    val effectiveTotalCount: Int get() = if (totalCount > 0) totalCount else count
}

@JsonClass(generateAdapter = true)
data class DepartmentDashboardCount(
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "id") val id: Int? = null,
    @Json(name = "department_name") val departmentName: String? = null,
    @Json(name = "name") val name: String? = null,
    @Json(name = "total_complaints") val totalComplaints: Int = 0,
    @Json(name = "active_complaints") val activeComplaints: Int = 0,
    @Json(name = "resolved_complaints") val resolvedComplaints: Int = 0,
    @Json(name = "escalated_complaints") val escalatedComplaints: Int = 0,
    @Json(name = "overdue_complaints") val overdueComplaints: Int = 0
) {
    val effectiveName: String get() = departmentName?.takeIf { it.isNotBlank() } ?: name.orEmpty()
}

@JsonClass(generateAdapter = true)
data class AdminDashboardData(
    @Json(name = "summary") val summary: AdminSummaryStats = AdminSummaryStats(),
    @Json(name = "department") val department: UserDepartmentInfo? = null,
    @Json(name = "unassigned_count") val unassignedCount: Int? = null,
    @Json(name = "priority_breakdown") val priorityBreakdown: PriorityBreakdown? = null,
    @Json(name = "escalation_threshold_hours") val escalationThresholdHours: Int = 72,
    @Json(name = "complaints_by_category") val complaintsByCategory: List<CategoryStat> = emptyList(),
    @Json(name = "complaints_by_department") val complaintsByDepartment: List<DepartmentDashboardCount> = emptyList(),
    @Json(name = "recently_submitted") val recentlySubmitted: List<Issue> = emptyList(),
    @Json(name = "recently_resolved") val recentlyResolved: List<Issue> = emptyList(),
    @Json(name = "overdue_complaints") val overdueComplaints: List<Issue> = emptyList()
) {
    val effectiveUnassignedCount: Int
        get() = unassignedCount ?: summary.unassignedComplaints
}
