package com.example.models

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

// =========================================================================
// Section 4: AI Complaint Description Improvement
// =========================================================================

@JsonClass(generateAdapter = true)
data class ImproveDescriptionRequest(
    @Json(name = "description") val description: String,
    @Json(name = "title") val title: String? = null,
    @Json(name = "category_name") val categoryName: String? = null,
    @Json(name = "location_text") val locationText: String? = null,
    @Json(name = "issue_id") val issueId: Int? = null
)

@JsonClass(generateAdapter = true)
data class ImproveDescriptionResponse(
    @Json(name = "improvement_id") val improvementId: Int? = null,
    @Json(name = "ai_generated") val aiGenerated: Boolean = false,
    @Json(name = "ai_available") val aiAvailable: Boolean = false,
    @Json(name = "fallback_used") val fallbackUsed: Boolean = false,
    @Json(name = "fallback_reason") val fallbackReason: String? = null,
    @Json(name = "original_description") val originalDescription: String = "",
    @Json(name = "improved_description") val improvedDescription: String = "",
    @Json(name = "preserved_facts_note") val preservedFactsNote: String? = null
)

@JsonClass(generateAdapter = true)
data class DescriptionActionRequest(
    @Json(name = "action") val action: String, // accepted | edited | rejected
    @Json(name = "issue_id") val issueId: Int? = null
)

@JsonClass(generateAdapter = true)
data class DescriptionActionData(
    @Json(name = "id") val id: Int? = null,
    @Json(name = "action") val action: String = ""
)

// =========================================================================
// Section 5: Cached AI-Generated Complaint Summaries
// =========================================================================

@JsonClass(generateAdapter = true)
data class ReportedVsVerified(
    @Json(name = "reported_details") val reportedDetails: List<String> = emptyList(),
    @Json(name = "verified_facts") val verifiedFacts: List<String> = emptyList()
)

@JsonClass(generateAdapter = true)
data class AiIssueSummaryData(
    @Json(name = "issue_id") val issueId: Int = 0,
    @Json(name = "summary_text") val summaryText: String = "",
    @Json(name = "reported_problem") val reportedProblem: String? = null,
    @Json(name = "location_summary") val locationSummary: String? = null,
    @Json(name = "severity_indicators") val severityIndicators: List<String> = emptyList(),
    @Json(name = "previous_actions") val previousActions: List<String> = emptyList(),
    @Json(name = "unresolved_details") val unresolvedDetails: List<String> = emptyList(),
    @Json(name = "reported_vs_verified") val reportedVsVerified: ReportedVsVerified? = null,
    @Json(name = "generated_by_ai") val generatedByAi: Boolean = false,
    @Json(name = "ai_unavailable_fallback") val aiUnavailableFallback: Boolean = false,
    @Json(name = "cache_hit") val cacheHit: Boolean = false,
    @Json(name = "ai_label") val aiLabel: String? = null,
    @Json(name = "updated_at") val updatedAt: String? = null
)

// =========================================================================
// Section 6: SQL-First AI Dashboard Insights
// =========================================================================

@JsonClass(generateAdapter = true)
data class InsightsPeriodSummary(
    @Json(name = "total_in_period") val totalInPeriod: Int = 0,
    @Json(name = "resolved_in_period") val resolvedInPeriod: Int = 0,
    @Json(name = "overdue_or_escalated") val overdueOrEscalated: Int = 0,
    @Json(name = "avg_resolution_hours") val avgResolutionHours: Double? = null,
    @Json(name = "resolution_rate_percent") val resolutionRatePercent: Double? = null
)

@JsonClass(generateAdapter = true)
data class InsightsCategoryRow(
    @Json(name = "category_name") val categoryName: String = "",
    @Json(name = "count") val count: Int = 0,
    @Json(name = "resolved_count") val resolvedCount: Int = 0
)

@JsonClass(generateAdapter = true)
data class InsightsDepartmentRow(
    @Json(name = "department_name") val departmentName: String = "",
    @Json(name = "total_count") val totalCount: Int = 0,
    @Json(name = "resolved_count") val resolvedCount: Int = 0,
    @Json(name = "attention_count") val attentionCount: Int = 0
)

@JsonClass(generateAdapter = true)
data class InsightsObservedMetrics(
    @Json(name = "current_period") val currentPeriod: InsightsPeriodSummary? = null,
    @Json(name = "volume_change_count") val volumeChangeCount: Int = 0,
    @Json(name = "by_category") val byCategory: List<InsightsCategoryRow> = emptyList(),
    @Json(name = "by_department") val byDepartment: List<InsightsDepartmentRow> = emptyList()
)

@JsonClass(generateAdapter = true)
data class DashboardInsightsData(
    @Json(name = "sufficient_data") val sufficientData: Boolean = false,
    @Json(name = "scope") val scope: String? = null,
    @Json(name = "period_days") val periodDays: Int = 30,
    @Json(name = "observed_metrics") val observedMetrics: InsightsObservedMetrics? = null,
    @Json(name = "executive_narrative") val executiveNarrative: String = "",
    @Json(name = "ai_recommendations") val aiRecommendations: List<String> = emptyList(),
    @Json(name = "ai_used") val aiUsed: Boolean = false,
    @Json(name = "label") val label: String? = null
)

// =========================================================================
// Section 8 & 9: Duplicate Linking, Lifecycle Milestones, Inspections, Appeals
// =========================================================================

@JsonClass(generateAdapter = true)
data class ComplaintLinkItem(
    @Json(name = "link_id") val linkId: Int? = null,
    @Json(name = "id") val id: Int = 0,
    @Json(name = "complaint_reference") val complaintReference: String = "",
    @Json(name = "title") val title: String = "",
    @Json(name = "status") val status: String = "",
    @Json(name = "link_reason") val linkReason: String? = null,
    @Json(name = "linked_at") val linkedAt: String? = null
)

@JsonClass(generateAdapter = true)
data class ComplaintLinksSummaryData(
    @Json(name = "issue_id") val issueId: Int = 0,
    @Json(name = "complaint_reference") val complaintReference: String = "",
    @Json(name = "own_status") val ownStatus: String = "",
    @Json(name = "master_complaint") val masterComplaint: ComplaintLinkItem? = null,
    @Json(name = "master_progress_note") val masterProgressNote: String? = null,
    @Json(name = "linked_complaints") val linkedComplaints: List<ComplaintLinkItem> = emptyList(),
    @Json(name = "linked_count") val linkedCount: Int = 0
)

@JsonClass(generateAdapter = true)
data class LinkComplaintsRequest(
    @Json(name = "master_issue_id") val masterIssueId: Int,
    @Json(name = "linked_issue_id") val linkedIssueId: Int,
    @Json(name = "reason") val reason: String? = null
)

@JsonClass(generateAdapter = true)
data class CreatedComplaintLink(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "master_issue_id") val masterIssueId: Int = 0,
    @Json(name = "linked_issue_id") val linkedIssueId: Int = 0,
    @Json(name = "is_active") val isActive: Boolean = true
)

@JsonClass(generateAdapter = true)
data class IssueMilestoneItem(
    @Json(name = "id") val id: String = "",
    @Json(name = "milestone_code") val milestoneCode: String = "",
    @Json(name = "label") val label: String = "",
    @Json(name = "actor_name") val actorName: String? = null,
    @Json(name = "actor_role") val actorRole: String? = null,
    @Json(name = "notes") val notes: String? = null,
    @Json(name = "occurred_at") val occurredAt: String? = null
)

@JsonClass(generateAdapter = true)
data class IssueMilestonesData(
    @Json(name = "issue_id") val issueId: Int = 0,
    @Json(name = "complaint_reference") val complaintReference: String = "",
    @Json(name = "current_status") val currentStatus: String = "",
    @Json(name = "milestones") val milestones: List<IssueMilestoneItem> = emptyList()
)

@JsonClass(generateAdapter = true)
data class RecordMilestoneRequest(
    @Json(name = "milestone_code") val milestoneCode: String,
    @Json(name = "notes") val notes: String? = null
)

@JsonClass(generateAdapter = true)
data class FieldInspectionItem(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "issue_id") val issueId: Int = 0,
    @Json(name = "officer_name") val officerName: String? = null,
    @Json(name = "scheduled_for") val scheduledFor: String? = null,
    @Json(name = "inspected_at") val inspectedAt: String? = null,
    @Json(name = "notes") val notes: String? = null,
    @Json(name = "outcome") val outcome: String = "scheduled",
    @Json(name = "recommendation") val recommendation: String? = null
)

@JsonClass(generateAdapter = true)
data class InspectionsListData(
    @Json(name = "inspections") val inspections: List<FieldInspectionItem> = emptyList()
)

@JsonClass(generateAdapter = true)
data class CreateInspectionRequest(
    @Json(name = "outcome") val outcome: String,
    @Json(name = "recommendation") val recommendation: String? = null,
    @Json(name = "notes") val notes: String? = null
)

@JsonClass(generateAdapter = true)
data class VerificationRequestItem(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "issue_id") val issueId: Int = 0,
    @Json(name = "request_type") val requestType: String = "",
    @Json(name = "status") val status: String = "open",
    @Json(name = "message") val message: String = "",
    @Json(name = "citizen_response_text") val citizenResponseText: String? = null,
    @Json(name = "resolved_notes") val resolvedNotes: String? = null,
    @Json(name = "requested_by_name") val requestedByName: String? = null,
    @Json(name = "created_at") val createdAt: String? = null
)

@JsonClass(generateAdapter = true)
data class VerificationRequestsListData(
    @Json(name = "requests") val requests: List<VerificationRequestItem> = emptyList()
)

@JsonClass(generateAdapter = true)
data class CreateVerificationRequestBody(
    @Json(name = "request_type") val requestType: String? = null,
    @Json(name = "message") val message: String
)

@JsonClass(generateAdapter = true)
data class ResolveVerificationRequestBody(
    @Json(name = "status") val status: String, // approved | rejected | closed
    @Json(name = "resolved_notes") val resolvedNotes: String? = null
)

// =========================================================================
// Section 17-24, 28: Explainable Trust Score & Admin Verification Queue
// =========================================================================

@JsonClass(generateAdapter = true)
data class VerificationScoreWeights(
    @Json(name = "image_relevance_weight") val imageRelevanceWeight: Int = 25,
    @Json(name = "location_plausibility_weight") val locationPlausibilityWeight: Int = 20,
    @Json(name = "description_consistency_weight") val descriptionConsistencyWeight: Int = 15,
    @Json(name = "duplicate_similarity_weight") val duplicateSimilarityWeight: Int = 15,
    @Json(name = "community_evidence_weight") val communityEvidenceWeight: Int = 15,
    @Json(name = "citizen_history_weight") val citizenHistoryWeight: Int = 10
)

@JsonClass(generateAdapter = true)
data class TrustComponentScore(
    @Json(name = "weight") val weight: Int = 0,
    @Json(name = "available") val available: Boolean = false,
    @Json(name = "score_0_to_100") val score0To100: Double? = null,
    @Json(name = "explanation") val explanation: String? = null
)

@JsonClass(generateAdapter = true)
data class AiEvidenceAnalysisInfo(
    @Json(name = "image_relevance") val imageRelevance: String? = null,
    @Json(name = "description_consistency") val descriptionConsistency: String? = null,
    @Json(name = "evidence_quality") val evidenceQuality: String? = null,
    @Json(name = "identified_concerns") val identifiedConcerns: List<String> = emptyList(),
    @Json(name = "explanation") val explanation: String? = null,
    @Json(name = "confidence_level") val confidenceLevel: Double? = null,
    @Json(name = "recommendation") val recommendation: String? = null,
    @Json(name = "ai_used") val aiUsed: Boolean = false
)

@JsonClass(generateAdapter = true)
data class LocationVerificationInfo(
    @Json(name = "status") val status: String? = null,
    @Json(name = "coordinates_valid") val coordinatesValid: Boolean = false,
    @Json(name = "address_consistent") val addressConsistent: Boolean = false,
    @Json(name = "suspicious_repeated_coordinate_burst") val suspiciousBurst: Boolean = false,
    @Json(name = "detected_jurisdiction") val detectedJurisdiction: String? = null,
    @Json(name = "note") val note: String? = null
)

@JsonClass(generateAdapter = true)
data class TrustAssessmentData(
    @Json(name = "issue_id") val issueId: Int = 0,
    @Json(name = "trust_score") val trustScore: Double? = null,
    @Json(name = "evidence_coverage_percent") val evidenceCoveragePercent: Double = 0.0,
    @Json(name = "confidence_band") val confidenceBand: String = "needs_review",
    @Json(name = "component_scores") val componentScores: Map<String, TrustComponentScore> = emptyMap(),
    @Json(name = "ai_evidence_analysis") val aiEvidenceAnalysis: AiEvidenceAnalysisInfo? = null,
    @Json(name = "location_verification") val locationVerification: LocationVerificationInfo? = null,
    @Json(name = "verification_decision") val verificationDecision: String? = null,
    @Json(name = "decision_reason") val decisionReason: String? = null,
    @Json(name = "disclaimer") val disclaimer: String? = null
)

@JsonClass(generateAdapter = true)
data class VerificationQueueItem(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "complaint_reference") val complaintReference: String = "",
    @Json(name = "title") val title: String = "",
    @Json(name = "status") val status: String = "",
    @Json(name = "category_name") val categoryName: String? = null,
    @Json(name = "department_name") val departmentName: String? = null,
    @Json(name = "citizen_name") val citizenName: String? = null,
    @Json(name = "trust_score") val trustScore: Double? = null,
    @Json(name = "evidence_coverage_percent") val evidenceCoveragePercent: Double? = null,
    @Json(name = "confidence_band") val confidenceBand: String? = null,
    @Json(name = "verification_decision") val verificationDecision: String? = null,
    @Json(name = "priority_score") val priorityScore: Double? = null
)

@JsonClass(generateAdapter = true)
data class VerificationQueueListData(
    @Json(name = "items") val items: List<VerificationQueueItem> = emptyList()
)

@JsonClass(generateAdapter = true)
data class VerificationDecisionRequest(
    @Json(name = "decision") val decision: String, // verify | request_info | request_inspection | flag | reject | reopen
    @Json(name = "reason") val reason: String? = null
)

@JsonClass(generateAdapter = true)
data class VerificationDecisionResult(
    @Json(name = "issue_id") val issueId: Int = 0,
    @Json(name = "complaint_reference") val complaintReference: String = "",
    @Json(name = "previous_status") val previousStatus: String = "",
    @Json(name = "new_status") val newStatus: String = "",
    @Json(name = "verification_decision") val verificationDecision: String = ""
)

// =========================================================================
// Section 7, 10-15: Achievements, Enhanced Leaderboard, Impact & Locality Intelligence
// =========================================================================

@JsonClass(generateAdapter = true)
data class AchievementItem(
    @Json(name = "code") val code: String = "",
    @Json(name = "title") val title: String = "",
    @Json(name = "description") val description: String = "",
    @Json(name = "category") val category: String? = null,
    @Json(name = "threshold") val threshold: Int = 1,
    @Json(name = "earned") val earned: Boolean = false,
    @Json(name = "is_active") val isActive: Boolean = true,
    @Json(name = "unlocked_at") val unlockedAt: String? = null
)

@JsonClass(generateAdapter = true)
data class AchievementsMeData(
    @Json(name = "earned_count") val earnedCount: Int = 0,
    @Json(name = "total_count") val totalCount: Int = 0,
    @Json(name = "achievements") val achievements: List<AchievementItem> = emptyList()
)

@JsonClass(generateAdapter = true)
data class AchievementRulesListData(
    @Json(name = "rules") val rules: List<AchievementItem> = emptyList()
)

@JsonClass(generateAdapter = true)
data class EnhancedLeaderboardEntry(
    @Json(name = "rank") val rank: Int = 0,
    @Json(name = "display_name") val displayName: String = "",
    @Json(name = "total_points") val totalPoints: Int = 0,
    @Json(name = "actions_count") val actionsCount: Int = 0,
    @Json(name = "badges_count") val badgesCount: Int = 0,
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "verified_contributions") val verifiedContributions: Int = 0,
    @Json(name = "resolved_complaints") val resolvedComplaints: Int = 0,
    @Json(name = "community_verifications") val communityVerifications: Int = 0,
    @Json(name = "trust_status") val trustStatus: String = "unverified",
    @Json(name = "is_manually_trusted") val isManuallyTrusted: Boolean = false,
    @Json(name = "recognition_count") val recognitionCount: Int = 0
)

@JsonClass(generateAdapter = true)
data class EnhancedLeaderboardData(
    @Json(name = "timeframe") val timeframe: String = "all",
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "grants_admin_privileges") val grantsAdminPrivileges: Boolean = false,
    @Json(name = "privacy_note") val privacyNote: String? = null,
    @Json(name = "empty_state_message") val emptyStateMessage: String? = null,
    @Json(name = "leaders") val leaders: List<EnhancedLeaderboardEntry> = emptyList()
)

@JsonClass(generateAdapter = true)
data class PersonalImpactMetrics(
    @Json(name = "total_complaints_reported") val totalComplaintsReported: Int = 0,
    @Json(name = "verified_complaints") val verifiedComplaints: Int = 0,
    @Json(name = "resolved_complaints") val resolvedComplaints: Int = 0,
    @Json(name = "awaiting_action_complaints") val awaitingActionComplaints: Int = 0,
    @Json(name = "disputed_or_reopened_complaints") val disputedOrReopenedComplaints: Int = 0,
    @Json(name = "civic_points") val civicPoints: Int = 0,
    @Json(name = "earned_achievements_count") val earnedAchievementsCount: Int = 0,
    @Json(name = "achievements") val achievements: List<AchievementItem> = emptyList()
)

@JsonClass(generateAdapter = true)
data class ImpactRecentResolution(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "complaint_reference") val complaintReference: String = "",
    @Json(name = "title") val title: String = "",
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "category_name") val categoryName: String? = null,
    @Json(name = "before_image_url") val beforeImageUrl: String? = null,
    @Json(name = "after_image_url") val afterImageUrl: String? = null
)

@JsonClass(generateAdapter = true)
data class LocalityImpactMetrics(
    @Json(name = "locality_filter") val localityFilter: String? = null,
    @Json(name = "total_resolved_issues") val totalResolvedIssues: Int = 0,
    @Json(name = "roads_repaired") val roadsRepaired: Int = 0,
    @Json(name = "drainage_problems_addressed") val drainageAddressed: Int = 0,
    @Json(name = "waste_problems_addressed") val wasteAddressed: Int = 0,
    @Json(name = "water_supply_improvements") val waterImprovements: Int = 0,
    @Json(name = "streetlights_restored") val streetlightsRestored: Int = 0,
    @Json(name = "sanitation_improvements") val sanitationImprovements: Int = 0,
    @Json(name = "avg_resolution_hours") val avgResolutionHours: Double? = null,
    @Json(name = "recent_successful_resolutions") val recentResolutions: List<ImpactRecentResolution> = emptyList()
)

@JsonClass(generateAdapter = true)
data class CommunityImpactData(
    @Json(name = "attribution_note") val attributionNote: String? = null,
    @Json(name = "personal_impact") val personalImpact: PersonalImpactMetrics? = null,
    @Json(name = "locality_impact") val localityImpact: LocalityImpactMetrics? = null
)

@JsonClass(generateAdapter = true)
data class MaintenanceRecommendationItem(
    @Json(name = "is_estimate") val isEstimate: Boolean = true,
    @Json(name = "disclaimer") val disclaimer: String? = null,
    @Json(name = "risk_level") val riskLevel: String = "Medium",
    @Json(name = "affected_category") val affectedCategory: String = "",
    @Json(name = "affected_location") val affectedLocation: String = "",
    @Json(name = "prediction_confidence") val predictionConfidence: Double = 0.0,
    @Json(name = "recommended_inspection") val recommendedInspection: String = "",
    @Json(name = "data_period_days") val dataPeriodDays: Int = 180
)

@JsonClass(generateAdapter = true)
data class PredictiveMaintenanceData(
    @Json(name = "is_estimate") val isEstimate: Boolean = true,
    @Json(name = "sufficient_data") val sufficientData: Boolean = false,
    @Json(name = "observed_issues") val observedIssues: Int = 0,
    @Json(name = "data_period_days") val dataPeriodDays: Int = 180,
    @Json(name = "message") val message: String? = null,
    @Json(name = "disclaimer") val disclaimer: String? = null,
    @Json(name = "recommendations") val recommendations: List<MaintenanceRecommendationItem> = emptyList()
)

@JsonClass(generateAdapter = true)
data class LocalityTrendsData(
    @Json(name = "last_30d") val last30d: Int = 0,
    @Json(name = "prev_30d") val prev30d: Int = 0
)

@JsonClass(generateAdapter = true)
data class LocalityCategoryFreq(
    @Json(name = "category_id") val categoryId: Int = 0,
    @Json(name = "category_name") val categoryName: String = "",
    @Json(name = "count") val count: Int = 0
)

@JsonClass(generateAdapter = true)
data class LocalityAttentionArea(
    @Json(name = "locality") val locality: String = "",
    @Json(name = "open_high_priority") val openHighPriority: Int = 0
)

@JsonClass(generateAdapter = true)
data class LocalityHistoricalFacts(
    @Json(name = "frequently_affected_categories") val topCategories: List<LocalityCategoryFreq> = emptyList(),
    @Json(name = "trends") val trends: LocalityTrendsData? = null,
    @Json(name = "areas_requiring_attention") val attentionAreas: List<LocalityAttentionArea> = emptyList()
)

@JsonClass(generateAdapter = true)
data class LocalityIntelligenceData(
    @Json(name = "privacy_note") val privacyNote: String? = null,
    @Json(name = "historical_facts") val historicalFacts: LocalityHistoricalFacts? = null,
    @Json(name = "predictive_estimates") val predictiveEstimates: PredictiveMaintenanceData? = null
)

@JsonClass(generateAdapter = true)
data class ContributionAdjustRequest(
    @Json(name = "user_id") val userId: Int? = null,
    @Json(name = "points_delta") val pointsDelta: Int? = null,
    @Json(name = "reason") val reason: String,
    @Json(name = "reverse_ledger_id") val reverseLedgerId: Int? = null
)

// =========================================================================
// Multi-Factor Duplicate Decisions & Admin Fraud Verification Panel Models
// =========================================================================

@JsonClass(generateAdapter = true)
data class CitizenDuplicateDecisionRequest(
    @Json(name = "decision") val decision: String, // yes_same_issue | no_different_issue
    @Json(name = "candidate_issue_id") val candidateIssueId: Int? = null
)

@JsonClass(generateAdapter = true)
data class CitizenDuplicateDecisionResult(
    @Json(name = "issue_id") val issueId: Int = 0,
    @Json(name = "decision") val decision: String = "",
    @Json(name = "already_confirmed") val alreadyConfirmed: Boolean = false,
    @Json(name = "link_id") val linkId: Int? = null,
    @Json(name = "master_issue_id") val masterIssueId: Int? = null,
    @Json(name = "master_complaint_reference") val masterComplaintReference: String? = null,
    @Json(name = "affected_citizen_count") val affectedCitizenCount: Int? = null,
    @Json(name = "preserved_independently") val preservedIndependently: Boolean = true
)

@JsonClass(generateAdapter = true)
data class DuplicateComparisonIssueSummary(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "complaint_reference") val complaintReference: String = "",
    @Json(name = "title") val title: String = "",
    @Json(name = "description") val description: String = "",
    @Json(name = "status") val status: String = "",
    @Json(name = "category_name") val categoryName: String? = null,
    @Json(name = "address") val address: String? = null,
    @Json(name = "latitude") val latitude: Double? = null,
    @Json(name = "longitude") val longitude: Double? = null,
    @Json(name = "citizen_name") val citizenName: String? = null,
    @Json(name = "affected_citizen_count") val affectedCitizenCount: Int? = null,
    @Json(name = "image_url") val imageUrl: String? = null
)

@JsonClass(generateAdapter = true)
data class AdminDuplicateReviewItem(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "confidence_score") val confidenceScore: Double = 0.0,
    @Json(name = "confidence_band") val confidenceBand: String = "possible",
    @Json(name = "distance_meters") val distanceMeters: Int? = null,
    @Json(name = "location_score") val locationScore: Double? = null,
    @Json(name = "description_score") val descriptionScore: Double? = null,
    @Json(name = "category_score") val categoryScore: Double? = null,
    @Json(name = "image_score") val imageScore: Double? = null,
    @Json(name = "detection_reasons") val detectionReasons: List<String> = emptyList(),
    @Json(name = "citizen_decision") val citizenDecision: String = "pending",
    @Json(name = "admin_decision") val adminDecision: String = "pending",
    @Json(name = "admin_decision_reason") val adminDecisionReason: String? = null,
    @Json(name = "is_linked") val isLinked: Boolean = false,
    @Json(name = "active_link_id") val activeLinkId: Int? = null,
    @Json(name = "is_demo") val isDemo: Boolean = false,
    @Json(name = "source_issue") val sourceIssue: DuplicateComparisonIssueSummary? = null,
    @Json(name = "candidate_issue") val candidateIssue: DuplicateComparisonIssueSummary? = null
)

@JsonClass(generateAdapter = true)
data class AdminDuplicateReviewsListData(
    @Json(name = "items") val items: List<AdminDuplicateReviewItem> = emptyList()
)

@JsonClass(generateAdapter = true)
data class AdminDuplicateDecisionRequest(
    @Json(name = "decision") val decision: String, // confirm_duplicate | reject_suggestion
    @Json(name = "reason") val reason: String? = null
)

@JsonClass(generateAdapter = true)
data class CitizenFraudVerificationSummary(
    @Json(name = "issue_id") val issueId: Int = 0,
    @Json(name = "complaint_reference") val complaintReference: String = "",
    @Json(name = "verification_status") val verificationStatus: String = "pending_verification",
    @Json(name = "requires_additional_verification") val requiresAdditionalVerification: Boolean = false,
    @Json(name = "guidance_message") val guidanceMessage: String = ""
)

@JsonClass(generateAdapter = true)
data class FraudFactorDetail(
    @Json(name = "weight") val weight: Int = 0,
    @Json(name = "score") val score: Double? = null,
    @Json(name = "status") val status: String = "unknown",
    @Json(name = "verification_status") val verificationStatus: String? = null,
    @Json(name = "explanation") val explanation: String = "",
    @Json(name = "available") val available: Boolean = false
)

@JsonClass(generateAdapter = true)
data class FraudHistoryEntry(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "action_type") val actionType: String = "",
    @Json(name = "previous_status") val previousStatus: String? = null,
    @Json(name = "new_status") val newStatus: String? = null,
    @Json(name = "risk_score") val riskScore: Double? = null,
    @Json(name = "reason") val reason: String? = null,
    @Json(name = "actor_name") val actorName: String? = null,
    @Json(name = "actor_role") val actorRole: String? = null,
    @Json(name = "created_at") val createdAt: String? = null
)

@JsonClass(generateAdapter = true)
data class AdminFraudAssessmentItem(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "issue_id") val issueId: Int = 0,
    @Json(name = "complaint_reference") val complaintReference: String = "",
    @Json(name = "title") val title: String = "",
    @Json(name = "description") val description: String = "",
    @Json(name = "issue_status") val issueStatus: String = "",
    @Json(name = "category_name") val categoryName: String? = null,
    @Json(name = "department_name") val departmentName: String? = null,
    @Json(name = "citizen_name") val citizenName: String? = null,
    @Json(name = "address") val address: String? = null,
    @Json(name = "latitude") val latitude: Double? = null,
    @Json(name = "longitude") val longitude: Double? = null,
    @Json(name = "exif_latitude") val exifLatitude: Double? = null,
    @Json(name = "exif_longitude") val exifLongitude: Double? = null,
    @Json(name = "exif_present") val exifPresent: Boolean = false,
    @Json(name = "image_url") val imageUrl: String? = null,
    @Json(name = "risk_score") val riskScore: Double = 0.0,
    @Json(name = "risk_classification") val riskClassification: String = "low",
    @Json(name = "evidence_coverage_percent") val evidenceCoveragePercent: Double = 0.0,
    @Json(name = "factor_scores") val factorScores: Map<String, FraudFactorDetail> = emptyMap(),
    @Json(name = "verification_status") val verificationStatus: String = "pending_verification",
    @Json(name = "ai_verification_status") val aiVerificationStatus: String? = null,
    @Json(name = "ai_verification_message") val aiVerificationMessage: String? = null,
    @Json(name = "assessment_completeness") val assessmentCompleteness: String? = null,
    @Json(name = "is_assessment_complete") val isAssessmentComplete: Boolean? = null,
    @Json(name = "needs_ai_re_evaluation") val needsAiReEvaluation: Boolean = false,
    @Json(name = "admin_decision") val adminDecision: String? = null,
    @Json(name = "admin_decision_reason") val adminDecisionReason: String? = null,
    @Json(name = "is_ai_overridden") val isAiOverridden: Boolean = false,
    @Json(name = "is_demo") val isDemo: Boolean = false,
    @Json(name = "history") val history: List<FraudHistoryEntry> = emptyList()
)

@JsonClass(generateAdapter = true)
data class AdminFraudAssessmentsListData(
    @Json(name = "items") val items: List<AdminFraudAssessmentItem> = emptyList()
)

@JsonClass(generateAdapter = true)
data class AdminFraudDecisionRequest(
    @Json(name = "action") val action: String, // mark_genuine | request_additional_evidence | mark_fraudulent | review_again | override_ai_decision
    @Json(name = "reason") val reason: String? = null
)
