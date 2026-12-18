package com.example.models

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class CitizenSummary(
    @Json(name = "id") val id: Int? = null,
    @Json(name = "name") val name: String = "",
    @Json(name = "email") val email: String? = null,
    @Json(name = "phone") val phone: String? = null
)

@JsonClass(generateAdapter = true)
data class EscalationSummary(
    @Json(name = "escalation_reason") val escalationReason: String? = null,
    @Json(name = "escalation_level") val escalationLevel: Int? = null,
    @Json(name = "escalated_at") val escalatedAt: String? = null
)

@JsonClass(generateAdapter = true)
data class IssueAssignmentItem(
    @Json(name = "id") val id: Int? = null,
    @Json(name = "issue_id") val issueId: Int? = null,
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "department_name") val departmentName: String? = null,
    @Json(name = "assigned_to_user_id") val assignedToUserId: Int? = null,
    @Json(name = "assigned_admin_id") val assignedAdminId: Int? = null,
    @Json(name = "assigned_admin_name") val assignedAdminName: String? = null,
    @Json(name = "assigned_to_name") val assignedToName: String? = null,
    @Json(name = "assigned_by_name") val assignedByName: String? = null,
    @Json(name = "assignment_type") val assignmentType: String? = null,
    @Json(name = "reason") val reason: String? = null,
    @Json(name = "remarks") val remarks: String? = null,
    @Json(name = "is_active") val isActive: Boolean = false,
    @Json(name = "assigned_at") val assignedAt: String? = null,
    @Json(name = "created_at") val createdAt: String? = null
)

@JsonClass(generateAdapter = true)
data class ResolutionEvidenceItem(
    @Json(name = "id") val id: Int,
    @Json(name = "issue_id") val issueId: Int? = null,
    @Json(name = "image_path") val imagePath: String? = null,
    @Json(name = "image_available") val imageAvailable: Boolean? = null,
    @Json(name = "image_url") val imageUrl: String? = null,
    @Json(name = "notes") val notes: String? = null,
    @Json(name = "verification_status") val verificationStatus: String? = null,
    @Json(name = "uploaded_by_name") val uploadedByName: String? = null,
    @Json(name = "created_at") val createdAt: String? = null,
    @Json(name = "uploaded_at") val uploadedAt: String? = null
) {
    val effectiveCreatedAt: String?
        get() = createdAt?.takeIf { it.isNotBlank() } ?: uploadedAt?.takeIf { it.isNotBlank() }
}

@JsonClass(generateAdapter = true)
data class Issue(
    @Json(name = "id") val id: Int,
    @Json(name = "complaint_reference") val complaintReference: String,
    @Json(name = "user_id") val userId: Int = 0,
    @Json(name = "category_id") val categoryId: Int = 0,
    @Json(name = "category_name") val categoryName: String? = null,
    @Json(name = "title") val title: String,
    @Json(name = "description") val description: String = "",
    @Json(name = "image_path") val imagePath: String? = null,
    @Json(name = "image_available") val imageAvailable: Boolean? = null,
    @Json(name = "image_url") val imageUrl: String? = null,
    @Json(name = "public_image_url") val publicImageUrl: String? = null,
    @Json(name = "privacy_status") val privacyStatus: String? = null,
    @Json(name = "privacy_faces_detected") val privacyFacesDetected: Int? = null,
    @Json(name = "privacy_plates_detected") val privacyPlatesDetected: Int? = null,
    @Json(name = "latitude") val latitude: Double? = null,
    @Json(name = "longitude") val longitude: Double? = null,
    @Json(name = "address") val address: String = "",
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "status") val status: String = "Pending",
    @Json(name = "is_resolved") val isResolved: Boolean = false,
    @Json(name = "is_public") val isPublic: Boolean = true,
    @Json(name = "share_token") val shareToken: String? = null,
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "assigned_department") val assignedDepartment: String? = null,
    @Json(name = "department_name") val departmentName: String? = null,
    @Json(name = "assigned_admin_id") val assignedAdminId: Int? = null,
    @Json(name = "assigned_admin_name") val assignedAdminName: String? = null,
    @Json(name = "admin_remarks") val adminRemarks: String? = null,
    @Json(name = "rejection_reason") val rejectionReason: String? = null,
    @Json(name = "severity_level") val severityLevel: String? = null,
    @Json(name = "public_safety_impact") val publicSafetyImpact: Int? = null,
    @Json(name = "priority_score") val priorityScore: Double? = null,
    @Json(name = "priority_level") val priorityLevel: String? = null,
    @Json(name = "supporter_count") val supporterCount: Int = 0,
    @Json(name = "comment_count") val commentCount: Int = 0,
    @Json(name = "reopen_count") val reopenCount: Int = 0,
    @Json(name = "last_reopened_at") val lastReopenedAt: String? = null,
    @Json(name = "last_reopened_reason") val lastReopenedReason: String? = null,
    @Json(name = "before_image_url") val beforeImageUrl: String? = null,
    @Json(name = "after_image_urls") val afterImageUrls: List<String> = emptyList(),
    @Json(name = "user_has_supported") val userHasSupported: Boolean = false,
    @Json(name = "submitted_at") val submittedAt: String = "",
    @Json(name = "updated_at") val updatedAt: String? = null,
    @Json(name = "verified_at") val verifiedAt: String? = null,
    @Json(name = "assigned_at") val assignedAt: String? = null,
    @Json(name = "in_progress_at") val inProgressAt: String? = null,
    @Json(name = "resolved_at") val resolvedAt: String? = null,
    @Json(name = "closed_at") val closedAt: String? = null,
    @Json(name = "citizen") val citizen: CitizenSummary? = null,
    @Json(name = "distance_km") val distanceKm: Double? = null,
    @Json(name = "hours_elapsed") val hoursElapsed: Double? = null,
    @Json(name = "hours_overdue") val hoursOverdue: Double? = null,
    @Json(name = "escalation") val escalation: EscalationSummary? = null,
    @Json(name = "allowed_next_statuses") val allowedNextStatuses: List<String> = emptyList(),
    // V3 Fields: Multilingual, Jurisdiction, SLA, Offline & Voice
    @Json(name = "original_language") val originalLanguage: String? = null,
    @Json(name = "original_title") val originalTitle: String? = null,
    @Json(name = "original_description") val originalDescription: String? = null,
    @Json(name = "translated_language") val translatedLanguage: String? = null,
    @Json(name = "translated_title") val translatedTitle: String? = null,
    @Json(name = "translated_description") val translatedDescription: String? = null,
    @Json(name = "jurisdiction_id") val jurisdictionId: Int? = null,
    @Json(name = "jurisdiction_name") val jurisdictionName: String? = null,
    @Json(name = "jurisdiction_status") val jurisdictionStatus: String? = null,
    @Json(name = "sla_policy_id") val slaPolicyId: Int? = null,
    @Json(name = "sla_target_hours") val slaTargetHours: Int? = null,
    @Json(name = "first_response_due_at") val firstResponseDueAt: String? = null,
    @Json(name = "progress_due_at") val progressDueAt: String? = null,
    @Json(name = "resolution_due_at") val resolutionDueAt: String? = null,
    @Json(name = "sla_status") val slaStatus: String? = null,
    @Json(name = "client_sync_id") val clientSyncId: String? = null,
    @Json(name = "captured_offline_at") val capturedOfflineAt: String? = null,
    @Json(name = "voice_draft_id") val voiceDraftId: Int? = null,
    @Json(name = "idempotent_replay") val idempotentReplay: Boolean = false,
    // Intelligent Duplicate & Citizen-Safe Fraud Verification extras
    @Json(name = "affected_citizen_count") val affectedCitizenCount: Int? = null,
    @Json(name = "duplicate_check") val duplicateCheck: DuplicateCheckData? = null,
    @Json(name = "fraud_verification") val fraudVerification: CitizenFraudVerificationSummary? = null,
    @Json(name = "reporter_trust_status") val reporterTrustStatus: String? = null,
    @Json(name = "reporter_is_manually_trusted") val reporterIsManuallyTrusted: Boolean = false
) {
    val effectiveImageUrl: String?
        get() = imageUrl?.takeIf { it.isNotBlank() }
            ?: publicImageUrl?.takeIf { it.isNotBlank() }
            ?: beforeImageUrl?.takeIf { it.isNotBlank() }

    val effectiveDepartmentName: String?
        get() = departmentName?.takeIf { it.isNotBlank() } ?: assignedDepartment?.takeIf { it.isNotBlank() }
}

@JsonClass(generateAdapter = true)
data class StatusHistoryItem(
    @Json(name = "id") val id: Int,
    @Json(name = "issue_id") val issueId: Int = 0,
    @Json(name = "previous_status") val previousStatus: String? = null,
    @Json(name = "new_status") val newStatus: String,
    @Json(name = "updated_by") val updatedBy: Int? = null,
    @Json(name = "updated_by_name") val updatedByName: String? = null,
    @Json(name = "updated_by_role") val updatedByRole: String? = null,
    @Json(name = "remarks") val remarks: String? = null,
    @Json(name = "created_at") val createdAt: String = ""
)

@JsonClass(generateAdapter = true)
data class EscalationLog(
    @Json(name = "id") val id: Int,
    @Json(name = "issue_id") val issueId: Int = 0,
    @Json(name = "escalation_reason") val escalationReason: String = "",
    @Json(name = "escalation_level") val escalationLevel: Int = 1,
    @Json(name = "escalated_at") val escalatedAt: String = ""
)

@JsonClass(generateAdapter = true)
data class AdminIssueDetail(
    @Json(name = "id") val id: Int,
    @Json(name = "complaint_reference") val complaintReference: String,
    @Json(name = "user_id") val userId: Int = 0,
    @Json(name = "category_id") val categoryId: Int = 0,
    @Json(name = "category_name") val categoryName: String? = null,
    @Json(name = "title") val title: String,
    @Json(name = "description") val description: String = "",
    @Json(name = "image_path") val imagePath: String? = null,
    @Json(name = "image_available") val imageAvailable: Boolean? = null,
    @Json(name = "image_url") val imageUrl: String? = null,
    @Json(name = "privacy_status") val privacyStatus: String? = null,
    @Json(name = "privacy_faces_detected") val privacyFacesDetected: Int? = null,
    @Json(name = "privacy_plates_detected") val privacyPlatesDetected: Int? = null,
    @Json(name = "latitude") val latitude: Double? = null,
    @Json(name = "longitude") val longitude: Double? = null,
    @Json(name = "address") val address: String = "",
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "status") val status: String = "Pending",
    @Json(name = "is_resolved") val isResolved: Boolean = false,
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "assigned_department") val assignedDepartment: String? = null,
    @Json(name = "department_name") val departmentName: String? = null,
    @Json(name = "assigned_admin_id") val assignedAdminId: Int? = null,
    @Json(name = "assigned_admin_name") val assignedAdminName: String? = null,
    @Json(name = "admin_remarks") val adminRemarks: String? = null,
    @Json(name = "rejection_reason") val rejectionReason: String? = null,
    @Json(name = "severity_level") val severityLevel: String? = null,
    @Json(name = "public_safety_impact") val publicSafetyImpact: Int? = null,
    @Json(name = "priority_score") val priorityScore: Double? = null,
    @Json(name = "priority_level") val priorityLevel: String? = null,
    @Json(name = "supporter_count") val supporterCount: Int = 0,
    @Json(name = "comment_count") val commentCount: Int = 0,
    @Json(name = "reopen_count") val reopenCount: Int = 0,
    @Json(name = "last_reopened_at") val lastReopenedAt: String? = null,
    @Json(name = "last_reopened_reason") val lastReopenedReason: String? = null,
    @Json(name = "before_image_url") val beforeImageUrl: String? = null,
    @Json(name = "after_image_urls") val afterImageUrls: List<String> = emptyList(),
    @Json(name = "share_token") val shareToken: String? = null,
    @Json(name = "submitted_at") val submittedAt: String = "",
    @Json(name = "updated_at") val updatedAt: String? = null,
    @Json(name = "verified_at") val verifiedAt: String? = null,
    @Json(name = "assigned_at") val assignedAt: String? = null,
    @Json(name = "in_progress_at") val inProgressAt: String? = null,
    @Json(name = "resolved_at") val resolvedAt: String? = null,
    @Json(name = "closed_at") val closedAt: String? = null,
    @Json(name = "citizen") val citizen: CitizenSummary? = null,
    @Json(name = "hours_elapsed") val hoursElapsed: Double? = null,
    @Json(name = "hours_overdue") val hoursOverdue: Double? = null,
    @Json(name = "allowed_next_statuses") val allowedNextStatuses: List<String> = emptyList(),
    @Json(name = "status_history") val statusHistory: List<StatusHistoryItem> = emptyList(),
    @Json(name = "escalation_logs") val escalationLogs: List<EscalationLog> = emptyList(),
    @Json(name = "assignments") val assignments: List<IssueAssignmentItem> = emptyList(),
    @Json(name = "resolution_evidence") val resolutionEvidence: List<ResolutionEvidenceItem> = emptyList(),
    // V3 Fields
    @Json(name = "original_language") val originalLanguage: String? = null,
    @Json(name = "original_title") val originalTitle: String? = null,
    @Json(name = "original_description") val originalDescription: String? = null,
    @Json(name = "translated_language") val translatedLanguage: String? = null,
    @Json(name = "translated_title") val translatedTitle: String? = null,
    @Json(name = "translated_description") val translatedDescription: String? = null,
    @Json(name = "jurisdiction_id") val jurisdictionId: Int? = null,
    @Json(name = "jurisdiction_name") val jurisdictionName: String? = null,
    @Json(name = "jurisdiction_status") val jurisdictionStatus: String? = null,
    @Json(name = "sla_policy_id") val slaPolicyId: Int? = null,
    @Json(name = "sla_target_hours") val slaTargetHours: Int? = null,
    @Json(name = "first_response_due_at") val firstResponseDueAt: String? = null,
    @Json(name = "progress_due_at") val progressDueAt: String? = null,
    @Json(name = "resolution_due_at") val resolutionDueAt: String? = null,
    @Json(name = "sla_status") val slaStatus: String? = null
) {
    val effectiveDepartmentName: String?
        get() = departmentName?.takeIf { it.isNotBlank() } ?: assignedDepartment?.takeIf { it.isNotBlank() }

    val effectiveImageUrl: String?
        get() = imageUrl?.takeIf { it.isNotBlank() } ?: beforeImageUrl?.takeIf { it.isNotBlank() }
}

@JsonClass(generateAdapter = true)
data class UpdateStatusRequest(
    @Json(name = "status") val status: String,
    @Json(name = "remarks") val remarks: String? = null,
    @Json(name = "assigned_department") val assignedDepartment: String? = null,
    @Json(name = "department_id") val departmentId: Int? = null
)

@JsonClass(generateAdapter = true)
data class ReopenIssueRequest(
    @Json(name = "reopen") val reopen: Boolean = true,
    @Json(name = "remarks") val remarks: String? = null,
    @Json(name = "description") val description: String? = null
)

@JsonClass(generateAdapter = true)
data class DeletedIssueData(
    @Json(name = "id") val id: Int,
    @Json(name = "complaint_reference") val complaintReference: String
)

@JsonClass(generateAdapter = true)
data class CitizenIssuesSummaryData(
    @Json(name = "total_count") val totalCount: Int = 0,
    @Json(name = "pending_count") val pendingCount: Int = 0,
    @Json(name = "verified_count") val verifiedCount: Int = 0,
    @Json(name = "assigned_count") val assignedCount: Int = 0,
    @Json(name = "in_progress_count") val inProgressCount: Int = 0,
    @Json(name = "resolved_count") val resolvedCount: Int = 0,
    @Json(name = "closed_count") val closedCount: Int = 0,
    @Json(name = "rejected_count") val rejectedCount: Int = 0,
    @Json(name = "escalated_count") val escalatedCount: Int = 0,
    @Json(name = "unread_notifications") val unreadNotifications: Int = 0,
    @Json(name = "recent_issues") val recentIssues: List<Issue> = emptyList()
)
