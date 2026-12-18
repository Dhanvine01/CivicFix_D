package com.example.models

import com.squareup.moshi.Json
import com.squareup.moshi.JsonAdapter
import com.squareup.moshi.JsonClass
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import java.lang.reflect.Type

// =========================================================================
// Feature 1: AI Issue Detection (/api/ai)
// =========================================================================

@JsonClass(generateAdapter = true)
data class AiStatusData(
    @Json(name = "configured") val configured: Boolean = false,
    @Json(name = "status") val status: String? = null,
    @Json(name = "config_status") val configStatus: String? = null,
    @Json(name = "reason_code") val reasonCode: String? = null,
    @Json(name = "confidence_threshold") val confidenceThreshold: Double? = null,
    @Json(name = "provider") val provider: String? = null,
    @Json(name = "model") val model: String? = null,
    @Json(name = "fallback_supported") val fallbackSupported: Boolean = true
)

@JsonClass(generateAdapter = true)
data class AiAnalysisResult(
    @Json(name = "analysis_id") val analysisId: Int? = null,
    @Json(name = "id") val id: Int? = null,
    @Json(name = "ai_available") val aiAvailable: Boolean = false,
    @Json(name = "fallback_to_manual") val fallbackToManual: Boolean = true,
    @Json(name = "requires_citizen_confirmation") val requiresCitizenConfirmation: Boolean = true,
    @Json(name = "reason_code") val reasonCode: String? = null,
    @Json(name = "confidence_threshold") val confidenceThreshold: Double? = null,
    @Json(name = "is_civic_issue") val isCivicIssue: Boolean? = null,
    @Json(name = "detected_issue_type") val detectedIssueType: String? = null,
    @Json(name = "suggested_category_id") val suggestedCategoryId: Int? = null,
    @Json(name = "suggested_category_name") val suggestedCategoryName: String? = null,
    @Json(name = "suggested_department") val suggestedDepartment: SuggestedDepartmentInfo? = null,
    @Json(name = "suggested_severity") val suggestedSeverity: String? = null,
    @Json(name = "confidence_score") val confidenceScore: Double? = null,
    @Json(name = "explanation") val explanation: String? = null,
    @Json(name = "validation_status") val validationStatus: String? = null,
    @Json(name = "user_warning") val userWarning: String? = null,
    @Json(name = "allow_accept_suggestion") val allowAcceptSuggestion: Boolean? = null,
    @Json(name = "allow_submission") val allowSubmission: Boolean? = null,
    @Json(name = "provider") val provider: String? = null,
    @Json(name = "fallback_used") val fallbackUsed: Boolean? = null,
    @Json(name = "citizen_action") val citizenAction: String? = null,
    @Json(name = "available_categories") val availableCategories: List<Category> = emptyList(),
    @Json(name = "created_at") val createdAt: String? = null
) {
    val effectiveAnalysisId: Int? get() = analysisId ?: id
    val effectiveConfidenceThreshold: Double get() = confidenceThreshold ?: 0.60
    val isConfidentNonCivic: Boolean
        get() {
            val status = validationStatus?.trim()?.uppercase()
            if (status == "NON_CIVIC") return true
            if (allowAcceptSuggestion == false || allowSubmission == false) return true
            if (status == "UNCERTAIN") return false
            val score = confidenceScore ?: 0.0
            return isCivicIssue == false && score >= effectiveConfidenceThreshold
        }
}

@JsonClass(generateAdapter = true)
data class AiConfirmRequest(
    @Json(name = "action") val action: String, // confirmed | corrected | dismissed
    @Json(name = "final_category_id") val finalCategoryId: Int? = null
)

// =========================================================================
// Feature 2: Duplicate Issue Detection & Support (/api/issues)
// =========================================================================

@JsonClass(generateAdapter = true)
data class DuplicateThresholds(
    @Json(name = "radius_meters") val radiusMeters: Double? = null,
    @Json(name = "window_days") val windowDays: Int? = null
)

@JsonClass(generateAdapter = true)
data class DuplicateSuggestion(
    @Json(name = "id") val id: Int,
    @Json(name = "issue_id") val issueId: Int? = null,
    @Json(name = "complaint_id") val complaintId: Int? = null,
    @Json(name = "complaint_reference") val complaintReference: String = "",
    @Json(name = "title") val title: String = "",
    @Json(name = "description") val description: String? = null,
    @Json(name = "status") val status: String = "Pending",
    @Json(name = "category_id") val categoryId: Int? = null,
    @Json(name = "category_name") val categoryName: String? = null,
    @Json(name = "address") val address: String? = null,
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "distance_meters") val distanceMeters: Double? = null,
    @Json(name = "similarity_score") val similarityScore: Double? = null,
    @Json(name = "match_confidence") val matchConfidence: Double? = null,
    @Json(name = "confidence_score") val confidenceScore: Double? = null,
    @Json(name = "confidence_band") val confidenceBand: String? = null,
    @Json(name = "detection_reasons") val detectionReasons: List<String> = emptyList(),
    @Json(name = "public_image_url") val publicImageUrl: String? = null,
    @Json(name = "supporter_count") val supporterCount: Int = 0,
    @Json(name = "affected_citizen_count") val affectedCitizenCount: Int? = null,
    @Json(name = "priority_level") val priorityLevel: String? = null,
    @Json(name = "priority_score") val priorityScore: Double? = null,
    @Json(name = "user_has_supported") val userHasSupported: Boolean = false,
    @Json(name = "submitted_at") val submittedAt: String? = null
) {
    val effectiveId: Int get() = if (id > 0) id else (complaintId ?: issueId ?: 0)
    val effectiveSimilarity: Double? get() = confidenceScore?.div(100.0) ?: matchConfidence ?: similarityScore
    val effectiveAffectedCitizens: Int get() = maxOf(affectedCitizenCount ?: 1, supporterCount + 1)
}

@JsonClass(generateAdapter = true)
data class DuplicateCheckData(
    @Json(name = "has_potential_duplicates") val hasPotentialDuplicates: Boolean = false,
    @Json(name = "auto_merged") val autoMerged: Boolean = false,
    @Json(name = "prompt_message") val promptMessage: String? = null,
    @Json(name = "thresholds") val thresholds: DuplicateThresholds? = null,
    @Json(name = "suggestions") val suggestions: List<DuplicateSuggestion> = emptyList()
)

@JsonClass(generateAdapter = true)
data class SupportToggleData(
    @Json(name = "issue_id") val issueId: Int,
    @Json(name = "supported") val supported: Boolean,
    @Json(name = "supporter_count") val supporterCount: Int = 0,
    @Json(name = "priority_score") val priorityScore: Double? = null,
    @Json(name = "priority_level") val priorityLevel: String? = null
)

// =========================================================================
// Feature 3: CivicFeed & Moderation (/api/feed, /api/admin/moderation)
// =========================================================================

@JsonClass(generateAdapter = true)
data class FeedComment(
    @Json(name = "id") val id: Int,
    @Json(name = "issue_id") val issueId: Int = 0,
    @Json(name = "user_id") val userId: Int = 0,
    @Json(name = "author_name") val authorName: String? = null,
    @Json(name = "user_name") val userName: String? = null,
    @Json(name = "author_role") val authorRole: String? = null,
    @Json(name = "content") val content: String = "",
    @Json(name = "moderation_status") val moderationStatus: String? = null,
    @Json(name = "created_at") val createdAt: String = ""
) {
    val effectiveAuthorName: String
        get() = authorName?.takeIf { it.isNotBlank() }
            ?: userName?.takeIf { it.isNotBlank() }
            ?: "Citizen"
}

@JsonClass(generateAdapter = true)
data class CreateCommentRequest(
    @Json(name = "content") val content: String
)

@JsonClass(generateAdapter = true)
data class DeletedCommentData(
    @Json(name = "id") val id: Int? = null,
    @Json(name = "comment_id") val commentId: Int? = null
)

@JsonClass(generateAdapter = true)
data class CreateModerationReportRequest(
    @Json(name = "target_type") val targetType: String, // "issue" | "comment"
    @Json(name = "issue_id") val issueId: Int? = null,
    @Json(name = "comment_id") val commentId: Int? = null,
    @Json(name = "reason") val reason: String,
    @Json(name = "details") val details: String? = null
)

@JsonClass(generateAdapter = true)
data class ModerationReportItem(
    @Json(name = "id") val id: Int,
    @Json(name = "target_type") val targetType: String = "",
    @Json(name = "issue_id") val issueId: Int? = null,
    @Json(name = "comment_id") val commentId: Int? = null,
    @Json(name = "complaint_reference") val complaintReference: String? = null,
    @Json(name = "issue_title") val issueTitle: String? = null,
    @Json(name = "comment_content") val commentContent: String? = null,
    @Json(name = "reporter_name") val reporterName: String? = null,
    @Json(name = "reason") val reason: String = "",
    @Json(name = "details") val details: String? = null,
    @Json(name = "status") val status: String = "pending",
    @Json(name = "review_notes") val reviewNotes: String? = null,
    @Json(name = "created_at") val createdAt: String = ""
)

@JsonClass(generateAdapter = true)
data class ModerateCommentRequest(
    @Json(name = "moderation_status") val moderationStatus: String, // visible | hidden | removed
    @Json(name = "reason") val reason: String? = null
)

@JsonClass(generateAdapter = true)
data class ReviewModerationReportRequest(
    @Json(name = "status") val status: String, // reviewed | resolved | dismissed
    @Json(name = "review_notes") val reviewNotes: String? = null
)

// =========================================================================
// Features 4 & 5: Interactive Civic Map & Heatmap (/api/map)
// =========================================================================

@JsonClass(generateAdapter = true)
data class MapPin(
    @Json(name = "complaint_id") val complaintId: Int,
    @Json(name = "complaint_reference") val complaintReference: String = "",
    @Json(name = "title") val title: String = "",
    @Json(name = "latitude") val latitude: Double,
    @Json(name = "longitude") val longitude: Double,
    @Json(name = "category_id") val categoryId: Int = 0,
    @Json(name = "category") val category: String = "",
    @Json(name = "status") val status: String = "Pending",
    @Json(name = "priority") val priority: String? = null,
    @Json(name = "priority_score") val priorityScore: Double? = null,
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "address") val address: String? = null,
    @Json(name = "supporter_count") val supporterCount: Int = 0,
    @Json(name = "created_at") val createdAt: String? = null,
    @Json(name = "public_image_url") val publicImageUrl: String? = null
)

@JsonClass(generateAdapter = true)
data class HeatmapSummary(
    @Json(name = "total_issues") val totalIssues: Int = 0,
    @Json(name = "total_complaints") val totalComplaints: Int? = null,
    @Json(name = "active_issues") val activeIssues: Int = 0,
    @Json(name = "unresolved_issues") val unresolvedIssues: Int? = null,
    @Json(name = "resolved_issues") val resolvedIssues: Int = 0,
    @Json(name = "escalated_issues") val escalatedIssues: Int = 0,
    @Json(name = "high_priority_issues") val highPriorityIssues: Int = 0,
    @Json(name = "grid_cells") val gridCells: Int = 0
) {
    val effectiveTotal: Int get() = totalComplaints ?: totalIssues
    val effectiveActive: Int get() = unresolvedIssues ?: activeIssues
}

@JsonClass(generateAdapter = true)
data class HeatmapCategoryDist(
    @Json(name = "category_id") val categoryId: Int? = null,
    @Json(name = "category_name") val categoryName: String? = null,
    @Json(name = "category") val category: String? = null,
    @Json(name = "count") val count: Int = 0,
    @Json(name = "issue_count") val issueCount: Int? = null,
    @Json(name = "percentage") val percentage: Double? = null
) {
    val effectiveName: String get() = categoryName ?: category ?: "Unknown"
    val effectiveCount: Int get() = issueCount ?: count
}

@JsonClass(generateAdapter = true)
data class HeatmapLocalityDist(
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "count") val count: Int = 0,
    @Json(name = "issue_count") val issueCount: Int? = null,
    @Json(name = "total_issues") val totalIssues: Int? = null,
    @Json(name = "active_count") val activeCount: Int = 0,
    @Json(name = "unresolved_issues") val unresolvedIssues: Int? = null,
    @Json(name = "resolved_count") val resolvedCount: Int = 0,
    @Json(name = "resolved_issues") val resolvedIssues: Int? = null,
    @Json(name = "center_latitude") val centerLatitude: Double? = null,
    @Json(name = "center_longitude") val centerLongitude: Double? = null
) {
    val effectiveLocality: String get() = locality?.takeIf { it.isNotBlank() } ?: "Unspecified"
    val effectiveCount: Int get() = totalIssues ?: issueCount ?: count
    val effectiveActiveCount: Int get() = unresolvedIssues ?: activeCount
    val effectiveResolvedCount: Int get() = resolvedIssues ?: resolvedCount
}

@JsonClass(generateAdapter = true)
data class HeatmapDensityCell(
    @Json(name = "latitude") val latitude: Double? = null,
    @Json(name = "longitude") val longitude: Double? = null,
    @Json(name = "lat_bucket") val latBucket: Double? = null,
    @Json(name = "lng_bucket") val lngBucket: Double? = null,
    @Json(name = "center_lat") val centerLat: Double? = null,
    @Json(name = "center_lng") val centerLng: Double? = null,
    @Json(name = "count") val count: Int = 0,
    @Json(name = "issue_count") val issueCount: Int? = null,
    @Json(name = "weight") val weight: Double? = null,
    @Json(name = "intensity") val intensity: Double? = null,
    @Json(name = "avg_priority_score") val avgPriorityScore: Double? = null,
    @Json(name = "dominant_category") val dominantCategory: String? = null
) {
    val effectiveLat: Double? get() = latitude ?: centerLat ?: latBucket
    val effectiveLng: Double? get() = longitude ?: centerLng ?: lngBucket
    val effectiveCount: Int get() = issueCount ?: count
}

@JsonClass(generateAdapter = true)
data class HeatmapData(
    @Json(name = "summary") val summary: HeatmapSummary? = null,
    @Json(name = "grid_precision") val gridPrecision: Int = 2,
    @Json(name = "category_distribution") val categoryDistribution: List<HeatmapCategoryDist> = emptyList(),
    @Json(name = "locality_distribution") val localityDistribution: List<HeatmapLocalityDist> = emptyList(),
    @Json(name = "geographic_density") val geographicDensity: List<HeatmapDensityCell> = emptyList()
)

// =========================================================================
// Feature 7: Departments & Performance Analytics (/api/departments, /api/analytics)
// =========================================================================

@JsonClass(generateAdapter = true)
data class Department(
    @Json(name = "id") val id: Int,
    @Json(name = "name") val name: String,
    @Json(name = "code") val code: String = "",
    @Json(name = "description") val description: String? = null,
    @Json(name = "jurisdiction") val jurisdiction: String? = null,
    @Json(name = "contact_email") val contactEmail: String? = null,
    @Json(name = "contact_phone") val contactPhone: String? = null,
    @Json(name = "sla_hours") val slaHours: Int = 72,
    @Json(name = "is_active") val isActive: Boolean = true,
    @Json(name = "active_admin_count") val activeAdminCount: Int? = null,
    @Json(name = "open_issues_count") val openIssuesCount: Int? = null,
    @Json(name = "created_at") val createdAt: String? = null
)

@JsonClass(generateAdapter = true)
data class CreateDepartmentRequest(
    @Json(name = "name") val name: String,
    @Json(name = "code") val code: String,
    @Json(name = "description") val description: String? = null,
    @Json(name = "jurisdiction") val jurisdiction: String? = null,
    @Json(name = "contact_email") val contactEmail: String? = null,
    @Json(name = "contact_phone") val contactPhone: String? = null,
    @Json(name = "sla_hours") val slaHours: Int? = null
)

@JsonClass(generateAdapter = true)
data class UpdateDepartmentRequest(
    @Json(name = "name") val name: String? = null,
    @Json(name = "code") val code: String? = null,
    @Json(name = "description") val description: String? = null,
    @Json(name = "jurisdiction") val jurisdiction: String? = null,
    @Json(name = "contact_email") val contactEmail: String? = null,
    @Json(name = "contact_phone") val contactPhone: String? = null,
    @Json(name = "sla_hours") val slaHours: Int? = null,
    @Json(name = "is_active") val isActive: Boolean? = null
)

@JsonClass(generateAdapter = true)
data class DepartmentPerformanceRow(
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "id") val id: Int? = null,
    @Json(name = "department_name") val departmentName: String? = null,
    @Json(name = "name") val name: String? = null,
    @Json(name = "code") val code: String? = null,
    @Json(name = "department_code") val departmentCode: String? = null,
    @Json(name = "department") val department: UserDepartmentInfo? = null,
    @Json(name = "rank") val rank: Int? = null,
    @Json(name = "jurisdiction") val jurisdiction: String? = null,
    @Json(name = "sla_hours") val slaHours: Int? = null,
    @Json(name = "total_assigned") val totalAssigned: Int? = null,
    @Json(name = "total_complaints") val totalComplaints: Int? = null,
    @Json(name = "total_issues") val totalIssues: Int? = null,
    @Json(name = "assigned_count") val assignedCount: Int? = null,
    @Json(name = "pending_count") val pendingCount: Int = 0,
    @Json(name = "in_progress_count") val inProgressCount: Int = 0,
    @Json(name = "resolved_count") val resolvedCount: Int = 0,
    @Json(name = "total_resolved") val totalResolved: Int? = null,
    @Json(name = "closed_count") val closedCount: Int = 0,
    @Json(name = "total_closed") val totalClosed: Int? = null,
    @Json(name = "escalated_count") val escalatedCount: Int = 0,
    @Json(name = "overdue_count") val overdueCount: Int = 0,
    @Json(name = "sla_breached_count") val slaBreachedCount: Int? = null,
    @Json(name = "reopened_count") val reopenedCount: Int = 0,
    @Json(name = "resolution_rate_percent") val resolutionRatePercent: Double? = null,
    @Json(name = "resolution_rate") val resolutionRate: Double? = null,
    @Json(name = "avg_resolution_hours") val avgResolutionHours: Double? = null,
    @Json(name = "average_resolution_hours") val averageResolutionHours: Double? = null,
    @Json(name = "avg_rating") val avgRating: Double? = null,
    @Json(name = "average_rating") val averageRating: Double? = null,
    @Json(name = "avg_resolution_rating") val avgResolutionRating: Double? = null,
    @Json(name = "avg_citizen_rating") val avgCitizenRating: Double? = null,
    @Json(name = "feedback_count") val feedbackCount: Int = 0,
    @Json(name = "sla_compliance_percent") val slaCompliancePercent: Double? = null,
    @Json(name = "accountability_score") val accountabilityScore: Double? = null
) {
    val effectiveId: Int get() = departmentId ?: id ?: department?.id ?: 0
    val effectiveName: String get() = departmentName ?: name ?: department?.name ?: "Department"
    val effectiveCode: String? get() = code ?: departmentCode ?: department?.code
    val effectiveTotal: Int get() = totalAssigned ?: totalComplaints ?: totalIssues ?: assignedCount ?: 0
    val effectiveResolved: Int get() = if (resolvedCount > 0) resolvedCount else (totalResolved ?: 0)
    val effectiveClosed: Int get() = if (closedCount > 0) closedCount else (totalClosed ?: 0)
    val effectiveOverdue: Int get() = if (overdueCount > 0) overdueCount else (slaBreachedCount ?: 0)
    val effectiveResolutionRate: Double? get() = resolutionRatePercent ?: resolutionRate
    val effectiveAvgHours: Double? get() = avgResolutionHours ?: averageResolutionHours
    val effectiveAvgRating: Double? get() = avgResolutionRating ?: avgRating ?: averageRating ?: avgCitizenRating
}

@JsonClass(generateAdapter = true)
data class DepartmentLeaderboardSummary(
    @Json(name = "total_departments") val totalDepartments: Int? = null,
    @Json(name = "total_complaints") val totalComplaints: Int? = null,
    @Json(name = "total_assigned") val totalAssigned: Int? = null,
    @Json(name = "resolved_count") val resolvedCount: Int? = null,
    @Json(name = "closed_count") val closedCount: Int? = null,
    @Json(name = "overdue_count") val overdueCount: Int? = null,
    @Json(name = "escalated_count") val escalatedCount: Int? = null,
    @Json(name = "avg_resolution_rate_percent") val avgResolutionRatePercent: Double? = null,
    @Json(name = "resolution_rate_percent") val resolutionRatePercent: Double? = null
)

@JsonClass(generateAdapter = true)
data class DepartmentAnalyticsLeaderboardData(
    @Json(name = "departments") val departments: List<DepartmentPerformanceRow>? = null,
    @Json(name = "leaderboard") val leaderboard: List<DepartmentPerformanceRow>? = null,
    @Json(name = "items") val items: List<DepartmentPerformanceRow>? = null,
    @Json(name = "department_analytics") val departmentAnalytics: List<DepartmentPerformanceRow>? = null,
    @Json(name = "analytics") val analytics: List<DepartmentPerformanceRow>? = null,
    @Json(name = "rows") val rows: List<DepartmentPerformanceRow>? = null,
    @Json(name = "summary") val summary: DepartmentLeaderboardSummary? = null,
    @Json(name = "generated_at") val generatedAt: String? = null
) {
    val effectiveRows: List<DepartmentPerformanceRow>
        get() = departments
            ?: leaderboard
            ?: items
            ?: departmentAnalytics
            ?: analytics
            ?: rows
            ?: emptyList()
}

/**
 * Supports both the backend's object wrapper response ({"departments": [...], ...} / {"leaderboard": [...]})
 * and direct array payloads for GET /api/super-admin/analytics/departments & /api/analytics/departments,
 * delegating object parsing strictly to the generated Moshi adapter.
 */
object DepartmentLeaderboardAdapterFactory : JsonAdapter.Factory {
    override fun create(
        type: Type,
        annotations: MutableSet<out Annotation>,
        moshi: Moshi
    ): JsonAdapter<*>? {
        if (annotations.isNotEmpty()) return null
        if (Types.getRawType(type) != DepartmentAnalyticsLeaderboardData::class.java) return null

        val objectDelegate: JsonAdapter<DepartmentAnalyticsLeaderboardData> =
            moshi.nextAdapter(this, type, annotations)
        val listType = Types.newParameterizedType(List::class.java, DepartmentPerformanceRow::class.java)
        val listAdapter: JsonAdapter<List<DepartmentPerformanceRow>> = moshi.adapter(listType)

        return object : JsonAdapter<DepartmentAnalyticsLeaderboardData>() {
            override fun fromJson(reader: JsonReader): DepartmentAnalyticsLeaderboardData? {
                return when (reader.peek()) {
                    JsonReader.Token.NULL -> {
                        reader.nextNull<Unit>()
                        null
                    }
                    JsonReader.Token.BEGIN_ARRAY -> {
                        val rows = listAdapter.fromJson(reader).orEmpty()
                        DepartmentAnalyticsLeaderboardData(departments = rows)
                    }
                    else -> objectDelegate.fromJson(reader)
                }
            }

            override fun toJson(writer: JsonWriter, value: DepartmentAnalyticsLeaderboardData?) {
                objectDelegate.toJson(writer, value)
            }
        }
    }
}

// =========================================================================
// Feature 8: Resolution Confirmation / Dispute (/api/issues/:id/confirm|dispute)
// =========================================================================

@JsonClass(generateAdapter = true)
data class ConfirmResolutionRequest(
    @Json(name = "notes") val notes: String? = null
)

@JsonClass(generateAdapter = true)
data class DisputeResolutionRequest(
    @Json(name = "reason") val reason: String
)

// =========================================================================
// Feature 9: CivicMemory (/api/localities)
// =========================================================================

@JsonClass(generateAdapter = true)
data class LocalityItem(
    @Json(name = "locality") val locality: String = "",
    @Json(name = "total_complaints") val totalComplaints: Int = 0,
    @Json(name = "total_issues") val totalIssues: Int? = null,
    @Json(name = "resolved_complaints") val resolvedComplaints: Int = 0,
    @Json(name = "active_complaints") val activeComplaints: Int = 0,
    @Json(name = "escalated_complaints") val escalatedComplaints: Int = 0,
    @Json(name = "latest_issue_at") val latestIssueAt: String? = null
) {
    val effectiveTotal: Int get() = totalIssues ?: totalComplaints
}

@JsonClass(generateAdapter = true)
data class RecurringCluster(
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "category_id") val categoryId: Int? = null,
    @Json(name = "category_name") val categoryName: String? = null,
    @Json(name = "occurrence_count") val occurrenceCount: Int? = null,
    @Json(name = "issue_count") val issueCount: Int? = null,
    @Json(name = "count") val count: Int = 0,
    @Json(name = "center_latitude") val centerLatitude: Double? = null,
    @Json(name = "center_longitude") val centerLongitude: Double? = null,
    @Json(name = "first_reported_at") val firstReportedAt: String? = null,
    @Json(name = "last_reported_at") val lastReportedAt: String? = null,
    @Json(name = "reopen_total") val reopenTotal: Int = 0
) {
    val effectiveCount: Int get() = occurrenceCount ?: issueCount ?: count
}

@JsonClass(generateAdapter = true)
data class RecurringClustersData(
    @Json(name = "clusters") val clusters: List<RecurringCluster> = emptyList(),
    @Json(name = "recurring_clusters") val recurringClusters: List<RecurringCluster>? = null
) {
    val effectiveClusters: List<RecurringCluster> get() = recurringClusters ?: clusters
}

@JsonClass(generateAdapter = true)
data class LocalityMemorySummary(
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "total_complaints") val totalComplaints: Int = 0,
    @Json(name = "resolved_complaints") val resolvedComplaints: Int = 0,
    @Json(name = "active_complaints") val activeComplaints: Int = 0,
    @Json(name = "escalated_complaints") val escalatedComplaints: Int = 0,
    @Json(name = "reopened_complaints") val reopenedComplaints: Int = 0,
    @Json(name = "resolution_rate_percent") val resolutionRatePercent: Double? = null,
    @Json(name = "avg_resolution_hours") val avgResolutionHours: Double? = null,
    @Json(name = "trend_direction") val trendDirection: String? = null
)

@JsonClass(generateAdapter = true)
data class LocalityMonthlyFrequency(
    @Json(name = "month") val month: String = "",
    @Json(name = "count") val count: Int = 0,
    @Json(name = "total_complaints") val totalComplaints: Int? = null,
    @Json(name = "resolved_count") val resolvedCount: Int = 0
) {
    val effectiveCount: Int get() = totalComplaints ?: count
}

@JsonClass(generateAdapter = true)
data class LocalityMemoryData(
    @Json(name = "locality") val locality: String = "",
    @Json(name = "months") val months: Int = 12,
    @Json(name = "summary") val summary: LocalityMemorySummary? = null,
    @Json(name = "trend_direction") val trendDirection: String? = null,
    @Json(name = "frequently_affected_categories") val frequentlyAffectedCategories: List<HeatmapCategoryDist> = emptyList(),
    @Json(name = "monthly_frequency") val monthlyFrequency: List<LocalityMonthlyFrequency> = emptyList(),
    @Json(name = "recurring_clusters") val recurringClusters: List<RecurringCluster> = emptyList(),
    @Json(name = "previous_complaints") val previousComplaints: List<Issue> = emptyList()
)

// =========================================================================
// Feature 10: Citizen Feedback & Public Accountability (/api/feedback, /api/analytics/accountability)
// =========================================================================

@JsonClass(generateAdapter = true)
data class CreateFeedbackRequest(
    @Json(name = "issue_id") val issueId: Int,
    @Json(name = "resolution_rating") val resolutionRating: Int,
    @Json(name = "service_rating") val serviceRating: Int? = null,
    @Json(name = "speed_rating") val speedRating: Int? = null,
    @Json(name = "quality_rating") val qualityRating: Int? = null,
    @Json(name = "communication_rating") val communicationRating: Int? = null,
    @Json(name = "feedback_comment") val feedbackComment: String? = null,
    @Json(name = "is_public_comment") val isPublicComment: Boolean = true
)

@JsonClass(generateAdapter = true)
data class FeedbackItem(
    @Json(name = "id") val id: Int,
    @Json(name = "issue_id") val issueId: Int = 0,
    @Json(name = "complaint_reference") val complaintReference: String? = null,
    @Json(name = "issue_title") val issueTitle: String? = null,
    @Json(name = "citizen_name") val citizenName: String? = null,
    @Json(name = "resolution_rating") val resolutionRating: Int = 0,
    @Json(name = "service_rating") val serviceRating: Int? = null,
    @Json(name = "feedback_comment") val feedbackComment: String? = null,
    @Json(name = "is_public_comment") val isPublicComment: Boolean = true,
    @Json(name = "created_at") val createdAt: String = ""
)

@JsonClass(generateAdapter = true)
data class IssueFeedbackData(
    @Json(name = "issue_id") val issueId: Int? = null,
    @Json(name = "total_feedback") val totalFeedback: Int = 0,
    @Json(name = "avg_resolution_rating") val avgResolutionRating: Double? = null,
    @Json(name = "avg_service_rating") val avgServiceRating: Double? = null,
    @Json(name = "feedback") val feedback: List<FeedbackItem> = emptyList(),
    @Json(name = "comments") val comments: List<FeedbackItem>? = null
) {
    val effectiveEntries: List<FeedbackItem> get() = if (feedback.isNotEmpty()) feedback else comments.orEmpty()
}

@JsonClass(generateAdapter = true)
data class DepartmentRatingSummary(
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "department_name") val departmentName: String? = null,
    @Json(name = "name") val name: String? = null,
    @Json(name = "feedback_count") val feedbackCount: Int = 0,
    @Json(name = "total_ratings") val totalRatings: Int? = null,
    @Json(name = "avg_resolution_rating") val avgResolutionRating: Double? = null,
    @Json(name = "avg_service_rating") val avgServiceRating: Double? = null,
    @Json(name = "resolution_rate_percent") val resolutionRatePercent: Double? = null
) {
    val effectiveName: String get() = departmentName ?: name ?: "Department"
    val effectiveCount: Int get() = totalRatings ?: feedbackCount
}

@JsonClass(generateAdapter = true)
data class AccountabilitySummary(
    @Json(name = "total_complaints") val totalComplaints: Int = 0,
    @Json(name = "resolved_complaints") val resolvedComplaints: Int = 0,
    @Json(name = "closed_complaints") val closedComplaints: Int = 0,
    @Json(name = "reopened_complaints") val reopenedComplaints: Int = 0,
    @Json(name = "escalated_complaints") val escalatedComplaints: Int = 0,
    @Json(name = "resolution_rate_percent") val resolutionRatePercent: Double? = null,
    @Json(name = "avg_resolution_hours") val avgResolutionHours: Double? = null,
    @Json(name = "avg_resolution_rating") val avgResolutionRating: Double? = null
)

@JsonClass(generateAdapter = true)
data class AccountabilityData(
    @Json(name = "summary") val summary: AccountabilitySummary? = null,
    @Json(name = "total_complaints") val totalComplaints: Int? = null,
    @Json(name = "resolved_complaints") val resolvedComplaints: Int? = null,
    @Json(name = "reopened_complaints") val reopenedComplaints: Int? = null,
    @Json(name = "resolution_rate_percent") val resolutionRatePercent: Double? = null,
    @Json(name = "avg_resolution_hours") val avgResolutionHours: Double? = null,
    @Json(name = "departments") val departments: List<DepartmentRatingSummary> = emptyList(),
    @Json(name = "department_summaries") val departmentSummaries: List<DepartmentRatingSummary>? = null
) {
    val effectiveDepartments: List<DepartmentRatingSummary>
        get() = departmentSummaries ?: departments
}

// =========================================================================
// V2.1 Three-Level RBAC Governance, Department Admins & Audit Logs
// =========================================================================

@JsonClass(generateAdapter = true)
data class DepartmentAdminAccount(
    @Json(name = "id") val id: Int,
    @Json(name = "name") val name: String,
    @Json(name = "email") val email: String,
    @Json(name = "phone") val phone: String? = null,
    @Json(name = "role") val role: String = "department_admin",
    @Json(name = "is_active") val isActive: Boolean = true,
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "assigned_department_id") val assignedDepartmentId: Int? = null,
    @Json(name = "department_name") val departmentName: String? = null,
    @Json(name = "assigned_department") val assignedDepartment: String? = null,
    @Json(name = "department_code") val departmentCode: String? = null,
    @Json(name = "department") val department: UserDepartmentInfo? = null,
    @Json(name = "active_workload") val activeWorkload: Int? = null,
    @Json(name = "active_assignments_count") val activeAssignmentsCount: Int? = null,
    @Json(name = "created_at") val createdAt: String? = null
) {
    val effectiveWorkload: Int get() = activeWorkload ?: activeAssignmentsCount ?: 0

    val effectiveDepartmentId: Int?
        get() = (departmentId ?: department?.id ?: assignedDepartmentId)?.takeIf { it > 0 }

    fun resolveDepartmentName(departments: List<Department> = emptyList()): String? {
        departmentName?.takeIf { it.isNotBlank() }?.let { return it }
        department?.name?.takeIf { it.isNotBlank() }?.let { return it }
        assignedDepartment?.takeIf { it.isNotBlank() }?.let { return it }
        val deptId = effectiveDepartmentId ?: return null
        departments.firstOrNull { it.id == deptId }?.name?.takeIf { it.isNotBlank() }?.let { return it }
        return "Department #$deptId"
    }

    fun resolveDepartmentCode(departments: List<Department> = emptyList()): String? {
        departmentCode?.takeIf { it.isNotBlank() }?.let { return it }
        department?.code?.takeIf { it.isNotBlank() }?.let { return it }
        val deptId = effectiveDepartmentId ?: return null
        return departments.firstOrNull { it.id == deptId }?.code?.takeIf { it.isNotBlank() }
    }
}

@JsonClass(generateAdapter = true)
data class CreateDepartmentAdminRequest(
    @Json(name = "name") val name: String,
    @Json(name = "email") val email: String,
    @Json(name = "password") val password: String,
    @Json(name = "phone") val phone: String? = null,
    @Json(name = "department_id") val departmentId: Int
)

@JsonClass(generateAdapter = true)
data class UpdateDepartmentAdminRequest(
    @Json(name = "name") val name: String? = null,
    @Json(name = "phone") val phone: String? = null,
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "password") val password: String? = null
)

@JsonClass(generateAdapter = true)
data class AccountLifecycleRequest(
    @Json(name = "reason") val reason: String? = null
)

@JsonClass(generateAdapter = true)
data class VerifyIssueRequest(
    @Json(name = "remarks") val remarks: String? = null
)

@JsonClass(generateAdapter = true)
data class AssignIssueRequest(
    @Json(name = "department_id") val departmentId: Int,
    @Json(name = "assigned_admin_id") val assignedAdminId: Int? = null,
    @Json(name = "use_workload_balancer") val useWorkloadBalancer: Boolean? = null,
    @Json(name = "remarks") val remarks: String? = null
)

@JsonClass(generateAdapter = true)
data class ReassignIssueRequest(
    @Json(name = "department_id") val departmentId: Int,
    @Json(name = "assigned_admin_id") val assignedAdminId: Int,
    @Json(name = "reason") val reason: String,
    @Json(name = "remarks") val remarks: String? = null
)

@JsonClass(generateAdapter = true)
data class RejectIssueRequest(
    @Json(name = "reason") val reason: String
)

@JsonClass(generateAdapter = true)
data class StartWorkRequest(
    @Json(name = "remarks") val remarks: String? = null
)

@JsonClass(generateAdapter = true)
data class EscalateIssueRequest(
    @Json(name = "reason") val reason: String
)

@JsonClass(generateAdapter = true)
data class PriorityFactorsRequest(
    @Json(name = "severity_level") val severityLevel: String? = null,
    @Json(name = "public_safety_impact") val publicSafetyImpact: Int? = null,
    @Json(name = "remarks") val remarks: String? = null
)

@JsonClass(generateAdapter = true)
data class AuditLogItem(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "sequence_no") val sequenceNo: Long? = null,
    @Json(name = "action") val action: String = "",
    @Json(name = "actor_user_id") val actorUserId: Int? = null,
    @Json(name = "actor_name") val actorName: String? = null,
    @Json(name = "actor_role") val actorRole: String? = null,
    @Json(name = "target_type") val targetType: String? = null,
    @Json(name = "target_id") val targetId: Int? = null,
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "department_name") val departmentName: String? = null,
    @Json(name = "summary") val summary: String? = null,
    @Json(name = "entry_hash") val entryHash: String? = null,
    @Json(name = "created_at") val createdAt: String = ""
)

@JsonClass(generateAdapter = true)
data class BrokenAuditEntry(
    @Json(name = "sequence_no") val sequenceNo: Long? = null,
    @Json(name = "id") val id: Int? = null,
    @Json(name = "reason") val reason: String? = null
)

@JsonClass(generateAdapter = true)
data class AuditChainVerificationData(
    @Json(name = "valid") val valid: Boolean = false,
    @Json(name = "checked_count") val checkedCount: Int = 0,
    @Json(name = "genesis_hash") val genesisHash: String? = null,
    @Json(name = "latest_sequence_no") val latestSequenceNo: Long? = null,
    @Json(name = "latest_hash") val latestHash: String? = null,
    @Json(name = "broken_entries") val brokenEntries: List<BrokenAuditEntry> = emptyList(),
    @Json(name = "threat_model_note") val threatModelNote: String? = null
)
