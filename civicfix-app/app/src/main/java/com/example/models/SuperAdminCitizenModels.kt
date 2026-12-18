package com.example.models

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class DirectoryUserItem(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "name") val name: String = "",
    @Json(name = "email") val email: String = "",
    @Json(name = "phone") val phone: String? = null,
    @Json(name = "profile_photo_path") val profilePhotoPath: String? = null,
    @Json(name = "role") val role: String = "citizen",
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "department_name") val departmentName: String? = null,
    @Json(name = "department_code") val departmentCode: String? = null,
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "is_active") val isActive: Boolean = true,
    @Json(name = "is_demo") val isDemo: Boolean = false,
    @Json(name = "created_at") val createdAt: String? = null,
    @Json(name = "manual_trust_status") val manualTrustStatus: String = "unverified",
    @Json(name = "is_manually_trusted") val isManuallyTrusted: Boolean = false,
    @Json(name = "manual_trust_reason") val manualTrustReason: String? = null,
    @Json(name = "manual_trust_updated_at") val manualTrustUpdatedAt: String? = null,
    @Json(name = "complaints_submitted_count") val complaintsSubmittedCount: Int = 0,
    @Json(name = "verified_complaints_count") val verifiedComplaintsCount: Int = 0,
    @Json(name = "resolved_complaints_count") val resolvedComplaintsCount: Int = 0,
    @Json(name = "rejected_or_flagged_count") val rejectedOrFlaggedCount: Int = 0,
    @Json(name = "community_verifications_count") val communityVerificationsCount: Int = 0,
    @Json(name = "civic_points") val civicPoints: Int = 0,
    @Json(name = "achievements_count") val achievementsCount: Int = 0,
    @Json(name = "recognitions_count") val recognitionsCount: Int = 0,
    @Json(name = "system_trust_score_avg") val systemTrustScoreAvg: Double = 0.0,
    @Json(name = "open_fraud_flags_count") val openFraudFlagsCount: Int = 0,
    @Json(name = "leaderboard_rank") val leaderboardRank: Int? = null,
    @Json(name = "verified_impact_score") val verifiedImpactScore: Int = 0
)

@JsonClass(generateAdapter = true)
data class DirectorySummary(
    @Json(name = "total_citizens") val totalCitizens: Int = 0,
    @Json(name = "total_department_admins") val totalDepartmentAdmins: Int = 0,
    @Json(name = "total_super_admins") val totalSuperAdmins: Int = 0,
    @Json(name = "manually_trusted_users") val manuallyTrustedUsers: Int = 0,
    @Json(name = "under_review_users") val underReviewUsers: Int = 0
)

@JsonClass(generateAdapter = true)
data class DirectoryPagination(
    @Json(name = "page") val page: Int = 1,
    @Json(name = "limit") val limit: Int = 20,
    @Json(name = "total") val total: Int = 0,
    @Json(name = "total_pages") val totalPages: Int = 1
)

@JsonClass(generateAdapter = true)
data class SuperAdminUsersDirectoryData(
    @Json(name = "users") val users: List<DirectoryUserItem> = emptyList(),
    @Json(name = "summary") val summary: DirectorySummary = DirectorySummary(),
    @Json(name = "pagination") val pagination: DirectoryPagination = DirectoryPagination()
)

@JsonClass(generateAdapter = true)
data class CitizenProfileUserHeader(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "name") val name: String = "",
    @Json(name = "email") val email: String = "",
    @Json(name = "phone") val phone: String? = null,
    @Json(name = "profile_photo_path") val profilePhotoPath: String? = null,
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "role") val role: String = "citizen",
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "department_name") val departmentName: String? = null,
    @Json(name = "is_active") val isActive: Boolean = true,
    @Json(name = "created_at") val createdAt: String? = null
)

@JsonClass(generateAdapter = true)
data class ManualTrustInfo(
    @Json(name = "manual_trust_status") val manualTrustStatus: String = "unverified",
    @Json(name = "is_manually_trusted") val isManuallyTrusted: Boolean = false,
    @Json(name = "manual_trust_reason") val manualTrustReason: String? = null,
    @Json(name = "manual_trust_updated_by_name") val manualTrustUpdatedByName: String? = null,
    @Json(name = "manual_trust_updated_at") val manualTrustUpdatedAt: String? = null,
    @Json(name = "note") val note: String? = null
)

@JsonClass(generateAdapter = true)
data class CitizenLeaderboardRanks(
    @Json(name = "all_time") val allTime: Int? = null,
    @Json(name = "monthly") val monthly: Int? = null,
    @Json(name = "yearly") val yearly: Int? = null
)

@JsonClass(generateAdapter = true)
data class CitizenProfileMetrics(
    @Json(name = "complaints_submitted") val complaintsSubmitted: Int = 0,
    @Json(name = "verified_complaints") val verifiedComplaints: Int = 0,
    @Json(name = "resolved_complaints") val resolvedComplaints: Int = 0,
    @Json(name = "rejected_complaints") val rejectedComplaints: Int = 0,
    @Json(name = "community_verifications") val communityVerifications: Int = 0,
    @Json(name = "civic_points") val civicPoints: Int = 0,
    @Json(name = "monthly_points") val monthlyPoints: Int = 0,
    @Json(name = "yearly_points") val yearlyPoints: Int = 0,
    @Json(name = "achievements_count") val achievementsCount: Int = 0,
    @Json(name = "awards_count") val awardsCount: Int = 0,
    @Json(name = "leaderboard_ranks") val leaderboardRanks: CitizenLeaderboardRanks = CitizenLeaderboardRanks()
)

@JsonClass(generateAdapter = true)
data class SystemTrustAssessmentSummary(
    @Json(name = "automated_only_notice") val automatedOnlyNotice: String? = null,
    @Json(name = "assessed_complaints_count") val assessedComplaintsCount: Int = 0,
    @Json(name = "avg_complaint_trust_score") val avgComplaintTrustScore: Double = 0.0,
    @Json(name = "total_fraud_flags") val totalFraudFlags: Int = 0,
    @Json(name = "open_fraud_flags") val openFraudFlags: Int = 0,
    @Json(name = "high_risk_flags") val highRiskFlags: Int = 0
)

@JsonClass(generateAdapter = true)
data class CitizenTrustHistoryEntry(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "action") val action: String = "",
    @Json(name = "previous_status") val previousStatus: String = "",
    @Json(name = "new_status") val newStatus: String = "",
    @Json(name = "reason") val reason: String = "",
    @Json(name = "private_admin_notes") val privateAdminNotes: String? = null,
    @Json(name = "actor_name") val actorName: String? = null,
    @Json(name = "actor_role") val actorRole: String? = null,
    @Json(name = "created_at") val createdAt: String? = null
)

@JsonClass(generateAdapter = true)
data class RecognitionCategoryItem(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "code") val code: String = "",
    @Json(name = "title") val title: String = "",
    @Json(name = "description") val description: String = "",
    @Json(name = "issuing_authority_default") val issuingAuthorityDefault: String = "CivicFix Municipal Recognition Board",
    @Json(name = "is_government_authorized") val isGovernmentAuthorized: Boolean = false,
    @Json(name = "is_active") val isActive: Boolean = true,
    @Json(name = "min_verified_complaints") val minVerifiedComplaints: Int = 1,
    @Json(name = "min_resolved_complaints") val minResolvedComplaints: Int = 0,
    @Json(name = "awarded_count") val awardedCount: Int = 0
)

@JsonClass(generateAdapter = true)
data class RecognitionCategoriesData(
    @Json(name = "categories") val categories: List<RecognitionCategoryItem> = emptyList()
)

@JsonClass(generateAdapter = true)
data class CitizenEligibilityCategoryRef(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "code") val code: String = "",
    @Json(name = "title") val title: String = ""
)

@JsonClass(generateAdapter = true)
data class CitizenEligibilitySummary(
    @Json(name = "eligibility_score") val eligibilityScore: Double = 0.0,
    @Json(name = "is_eligible_overall") val isEligibleOverall: Boolean = false,
    @Json(name = "blocking_reasons") val blockingReasons: List<String> = emptyList(),
    @Json(name = "eligible_categories") val eligibleCategories: List<CitizenEligibilityCategoryRef> = emptyList()
)

@JsonClass(generateAdapter = true)
data class CitizenRecognitionItem(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "citizen_id") val citizenId: Int = 0,
    @Json(name = "citizen_name") val citizenName: String? = null,
    @Json(name = "citizen_email") val citizenEmail: String? = null,
    @Json(name = "manual_trust_status") val manualTrustStatus: String? = null,
    @Json(name = "category_id") val categoryId: Int = 0,
    @Json(name = "category_code") val categoryCode: String? = null,
    @Json(name = "category_title") val categoryTitle: String? = null,
    @Json(name = "award_title") val awardTitle: String = "",
    @Json(name = "issuing_authority") val issuingAuthority: String = "",
    @Json(name = "is_official_government_award") val isOfficialGovernmentAward: Boolean = false,
    @Json(name = "award_year") val awardYear: Int = 2026,
    @Json(name = "award_date") val awardDate: String? = null,
    @Json(name = "reason") val reason: String = "",
    @Json(name = "recognition_status") val recognitionStatus: String = "Nominated",
    @Json(name = "certificate_number") val certificateNumber: String? = null,
    @Json(name = "eligibility_score") val eligibilityScore: Double? = null,
    @Json(name = "nominated_by_name") val nominatedByName: String? = null,
    @Json(name = "approved_by_name") val approvedByName: String? = null,
    @Json(name = "awarded_by_name") val awardedByName: String? = null,
    @Json(name = "created_at") val createdAt: String? = null
)

@JsonClass(generateAdapter = true)
data class CitizenProfileComplaintItem(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "complaint_reference") val complaintReference: String? = null,
    @Json(name = "title") val title: String = "",
    @Json(name = "description") val description: String = "",
    @Json(name = "status") val status: String = "",
    @Json(name = "severity_level") val severityLevel: String? = null,
    @Json(name = "priority_level") val priorityLevel: String? = null,
    @Json(name = "category_name") val categoryName: String? = null,
    @Json(name = "assigned_department_name") val assignedDepartmentName: String? = null,
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "address") val address: String? = null,
    @Json(name = "admin_remarks") val adminRemarks: String? = null,
    @Json(name = "submitted_at") val submittedAt: String? = null,
    @Json(name = "resolved_at") val resolvedAt: String? = null
)

@JsonClass(generateAdapter = true)
data class CitizenTimelineEntry(
    @Json(name = "event_type") val eventType: String = "",
    @Json(name = "title") val title: String = "",
    @Json(name = "description") val description: String = "",
    @Json(name = "timestamp") val timestamp: String? = null,
    @Json(name = "actor_name") val actorName: String? = null
)

@JsonClass(generateAdapter = true)
data class CitizenLocalityStat(
    @Json(name = "locality") val locality: String = "",
    @Json(name = "total") val total: Int = 0,
    @Json(name = "verified") val verified: Int = 0,
    @Json(name = "resolved") val resolved: Int = 0
)

@JsonClass(generateAdapter = true)
data class CitizenFullProfileData(
    @Json(name = "user") val user: CitizenProfileUserHeader = CitizenProfileUserHeader(),
    @Json(name = "manual_trust") val manualTrust: ManualTrustInfo = ManualTrustInfo(),
    @Json(name = "metrics") val metrics: CitizenProfileMetrics = CitizenProfileMetrics(),
    @Json(name = "locality_stats") val localityStats: List<CitizenLocalityStat> = emptyList(),
    @Json(name = "system_trust_assessment") val systemTrustAssessment: SystemTrustAssessmentSummary = SystemTrustAssessmentSummary(),
    @Json(name = "trust_history") val trustHistory: List<CitizenTrustHistoryEntry> = emptyList(),
    @Json(name = "recognitions") val recognitions: List<CitizenRecognitionItem> = emptyList(),
    @Json(name = "eligibility") val eligibility: CitizenEligibilitySummary = CitizenEligibilitySummary(),
    @Json(name = "complaints") val complaints: List<CitizenProfileComplaintItem> = emptyList(),
    @Json(name = "timeline") val timeline: List<CitizenTimelineEntry> = emptyList()
)

@JsonClass(generateAdapter = true)
data class ManualTrustActionRequest(
    @Json(name = "action") val action: String,
    @Json(name = "reason") val reason: String,
    @Json(name = "private_admin_notes") val privateAdminNotes: String? = null
)

@JsonClass(generateAdapter = true)
data class ManualTrustActionResult(
    @Json(name = "user_id") val userId: Int = 0,
    @Json(name = "previous_status") val previousStatus: String = "",
    @Json(name = "manual_trust_status") val manualTrustStatus: String = "",
    @Json(name = "is_manually_trusted") val isManuallyTrusted: Boolean = false,
    @Json(name = "reason") val reason: String = ""
)

@JsonClass(generateAdapter = true)
data class RecognitionCandidateItem(
    @Json(name = "rank") val rank: Int = 0,
    @Json(name = "citizen_id") val citizenId: Int = 0,
    @Json(name = "name") val name: String = "",
    @Json(name = "email") val email: String = "",
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "manual_trust_status") val manualTrustStatus: String = "unverified",
    @Json(name = "is_manually_trusted") val isManuallyTrusted: Boolean = false,
    @Json(name = "submitted_complaints") val submittedComplaints: Int = 0,
    @Json(name = "verified_complaints") val verifiedComplaints: Int = 0,
    @Json(name = "resolved_complaints") val resolvedComplaints: Int = 0,
    @Json(name = "community_verifications") val communityVerifications: Int = 0,
    @Json(name = "civic_points") val civicPoints: Int = 0,
    @Json(name = "open_fraud_flags") val openFraudFlags: Int = 0,
    @Json(name = "eligibility_score") val eligibilityScore: Double = 0.0,
    @Json(name = "is_eligible") val isEligible: Boolean = false,
    @Json(name = "already_recognized_status_this_year") val alreadyRecognizedStatusThisYear: String? = null,
    @Json(name = "blocking_reasons") val blockingReasons: List<String> = emptyList()
)

@JsonClass(generateAdapter = true)
data class RecognitionCandidatesCompareData(
    @Json(name = "timeframe") val timeframe: String = "all",
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "award_year") val awardYear: Int = 2026,
    @Json(name = "candidates") val candidates: List<RecognitionCandidateItem> = emptyList()
)

@JsonClass(generateAdapter = true)
data class RecognitionsListData(
    @Json(name = "recognitions") val recognitions: List<CitizenRecognitionItem> = emptyList(),
    @Json(name = "pagination") val pagination: DirectoryPagination = DirectoryPagination()
)

@JsonClass(generateAdapter = true)
data class CreateRecognitionCategoryRequest(
    @Json(name = "title") val title: String,
    @Json(name = "description") val description: String,
    @Json(name = "issuing_authority_default") val issuingAuthorityDefault: String = "CivicFix Municipal Recognition Board",
    @Json(name = "is_government_authorized") val isGovernmentAuthorized: Boolean = false,
    @Json(name = "min_verified_complaints") val minVerifiedComplaints: Int = 1,
    @Json(name = "min_resolved_complaints") val minResolvedComplaints: Int = 0
)

@JsonClass(generateAdapter = true)
data class NominateCitizenRequest(
    @Json(name = "citizen_id") val citizenId: Int,
    @Json(name = "category_id") val categoryId: Int,
    @Json(name = "award_title") val awardTitle: String? = null,
    @Json(name = "issuing_authority") val issuingAuthority: String? = null,
    @Json(name = "reason") val reason: String,
    @Json(name = "private_admin_notes") val privateAdminNotes: String? = null
)

@JsonClass(generateAdapter = true)
data class RecognitionDecisionRequest(
    @Json(name = "status") val status: String,
    @Json(name = "reason") val reason: String? = null,
    @Json(name = "private_admin_notes") val privateAdminNotes: String? = null
)

@JsonClass(generateAdapter = true)
data class CitizenSelfTrustResponse(
    @Json(name = "user_id") val userId: Int = 0,
    @Json(name = "manual_trust_status") val manualTrustStatus: String = "unverified",
    @Json(name = "is_manually_trusted") val isManuallyTrusted: Boolean = false,
    @Json(name = "manual_trust_reason") val manualTrustReason: String? = null,
    @Json(name = "manual_trust_updated_at") val manualTrustUpdatedAt: String? = null,
    @Json(name = "trust_history") val trustHistory: List<CitizenTrustHistoryEntry> = emptyList(),
    @Json(name = "recognitions") val recognitions: List<CitizenRecognitionItem> = emptyList()
)

@JsonClass(generateAdapter = true)
data class CitizenTrustAppealRequest(
    @Json(name = "reason") val reason: String
)

@JsonClass(generateAdapter = true)
data class CitizenRecognitionListData(
    @Json(name = "recognitions") val recognitions: List<CitizenRecognitionItem> = emptyList()
)
