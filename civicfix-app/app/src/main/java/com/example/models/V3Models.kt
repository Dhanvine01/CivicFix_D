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
// Shared Advisory Department Info (Categories & AI Analysis)
// =========================================================================

@JsonClass(generateAdapter = true)
data class SuggestedDepartmentInfo(
    @Json(name = "id") val id: Int? = null,
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "name") val name: String? = null,
    @Json(name = "department_name") val departmentName: String? = null,
    @Json(name = "code") val code: String? = null,
    @Json(name = "department_code") val departmentCode: String? = null,
    @Json(name = "auto_assigned") val autoAssigned: Boolean = false,
    @Json(name = "requires_super_admin_approval") val requiresSuperAdminApproval: Boolean = true,
    @Json(name = "reason") val reason: String? = null
) {
    val effectiveId: Int? get() = departmentId ?: id
    val effectiveName: String? get() = departmentName?.takeIf { it.isNotBlank() } ?: name?.takeIf { it.isNotBlank() }
    val effectiveCode: String? get() = departmentCode?.takeIf { it.isNotBlank() } ?: code?.takeIf { it.isNotBlank() }
}

// =========================================================================
// Feature 11: Multilingual Support & Translation Preview (/api/languages, /api/translate)
// =========================================================================

@JsonClass(generateAdapter = true)
data class SupportedLanguageItem(
    @Json(name = "code") val code: String = "en",
    @Json(name = "name") val name: String = "English",
    @Json(name = "native_name") val nativeName: String? = null,
    @Json(name = "is_default") val isDefault: Boolean = false
)

@JsonClass(generateAdapter = true)
data class LanguagesConfigData(
    @Json(name = "default_language") val defaultLanguage: String = "en",
    @Json(name = "supported_languages") val supportedLanguages: List<SupportedLanguageItem> = emptyList(),
    @Json(name = "languages") val languages: List<SupportedLanguageItem>? = null
) {
    val effectiveLanguages: List<SupportedLanguageItem>
        get() = if (supportedLanguages.isNotEmpty()) supportedLanguages else languages.orEmpty()
}

@JsonClass(generateAdapter = true)
data class TranslatePreviewRequest(
    @Json(name = "text") val text: String? = null,
    @Json(name = "title") val title: String? = null,
    @Json(name = "description") val description: String? = null,
    @Json(name = "source_language") val sourceLanguage: String = "kn",
    @Json(name = "target_language") val targetLanguage: String = "en"
)

@JsonClass(generateAdapter = true)
data class TranslatePreviewData(
    @Json(name = "source_language") val sourceLanguage: String? = null,
    @Json(name = "original_language") val originalLanguage: String? = null,
    @Json(name = "target_language") val targetLanguage: String? = null,
    @Json(name = "original_text") val originalText: String? = null,
    @Json(name = "translated_text") val translatedText: String? = null,
    @Json(name = "original_title") val originalTitle: String? = null,
    @Json(name = "translated_title") val translatedTitle: String? = null,
    @Json(name = "original_description") val originalDescription: String? = null,
    @Json(name = "translated_description") val translatedDescription: String? = null,
    @Json(name = "translation_status") val translationStatus: String? = null,
    @Json(name = "provider") val provider: String? = null,
    @Json(name = "fallback_used") val fallbackUsed: Boolean = false,
    @Json(name = "message") val message: String? = null
)

// =========================================================================
// Feature 12: Voice Drafts (/api/voice/drafts)
// =========================================================================

@JsonClass(generateAdapter = true)
data class CreateVoiceDraftRequest(
    @Json(name = "language") val language: String = "en",
    @Json(name = "transcript_text") val transcriptText: String,
    @Json(name = "raw_transcript") val rawTranscript: String? = null,
    @Json(name = "title") val title: String? = null,
    @Json(name = "description") val description: String? = null,
    @Json(name = "confidence") val confidence: Double? = null
)

@JsonClass(generateAdapter = true)
data class UpdateVoiceDraftRequest(
    @Json(name = "transcript_text") val transcriptText: String? = null,
    @Json(name = "title") val title: String? = null,
    @Json(name = "description") val description: String? = null,
    @Json(name = "reviewed") val reviewed: Boolean? = null,
    @Json(name = "status") val status: String? = null
)

@JsonClass(generateAdapter = true)
data class VoiceDraftItem(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "user_id") val userId: Int? = null,
    @Json(name = "language") val language: String = "en",
    @Json(name = "raw_transcript") val rawTranscript: String? = null,
    @Json(name = "transcript_text") val transcriptText: String? = null,
    @Json(name = "title") val title: String? = null,
    @Json(name = "description") val description: String? = null,
    @Json(name = "reviewed") val reviewed: Boolean = false,
    @Json(name = "status") val status: String? = null,
    @Json(name = "created_at") val createdAt: String? = null,
    @Json(name = "updated_at") val updatedAt: String? = null
)

// =========================================================================
// Feature 13: Server Offline Drafts & Idempotent Sync (/api/offline/*)
// =========================================================================

@JsonClass(generateAdapter = true)
data class CreateOfflineDraftRequest(
    @Json(name = "client_sync_id") val clientSyncId: String,
    @Json(name = "captured_offline_at") val capturedOfflineAt: String? = null,
    @Json(name = "category_id") val categoryId: Int? = null,
    @Json(name = "title") val title: String,
    @Json(name = "description") val description: String,
    @Json(name = "latitude") val latitude: Double? = null,
    @Json(name = "longitude") val longitude: Double? = null,
    @Json(name = "address") val address: String? = null,
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "is_public") val isPublic: Boolean = true,
    @Json(name = "original_language") val originalLanguage: String? = null,
    @Json(name = "jurisdiction_id") val jurisdictionId: Int? = null,
    @Json(name = "voice_draft_id") val voiceDraftId: Int? = null,
    @Json(name = "ai_analysis_id") val aiAnalysisId: Int? = null
)

@JsonClass(generateAdapter = true)
data class OfflineServerDraftItem(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "client_sync_id") val clientSyncId: String = "",
    @Json(name = "status") val status: String? = null,
    @Json(name = "issue_id") val issueId: Int? = null,
    @Json(name = "captured_offline_at") val capturedOfflineAt: String? = null,
    @Json(name = "title") val title: String? = null,
    @Json(name = "description") val description: String? = null,
    @Json(name = "address") val address: String? = null,
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "category_id") val categoryId: Int? = null,
    @Json(name = "created_at") val createdAt: String? = null,
    @Json(name = "updated_at") val updatedAt: String? = null
)

@JsonClass(generateAdapter = true)
data class DeletedOfflineDraftData(
    @Json(name = "client_sync_id") val clientSyncId: String? = null,
    @Json(name = "deleted") val deleted: Boolean = true
)

/**
 * Handles both shapes returned by POST /api/offline/sync:
 * - { "issue": { ... }, "idempotent_replay": true, "client_sync_id": "..." }
 * - { "id": 42, "complaint_reference": "CF-...", "title": "...", "idempotent_replay": true }
 */
@JsonClass(generateAdapter = true)
data class OfflineSyncResponseData(
    @Json(name = "issue") val issue: Issue? = null,
    @Json(name = "id") val id: Int? = null,
    @Json(name = "complaint_reference") val complaintReference: String? = null,
    @Json(name = "title") val title: String? = null,
    @Json(name = "description") val description: String? = null,
    @Json(name = "status") val status: String? = null,
    @Json(name = "category_id") val categoryId: Int? = null,
    @Json(name = "address") val address: String? = null,
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "idempotent_replay") val idempotentReplay: Boolean = false,
    @Json(name = "client_sync_id") val clientSyncId: String? = null,
    @Json(name = "synced_at") val syncedAt: String? = null
) {
    fun resolveIssue(): Issue? {
        if (issue != null) return issue.copy(idempotentReplay = issue.idempotentReplay || idempotentReplay)
        val issueId = id?.takeIf { it > 0 } ?: return null
        return Issue(
            id = issueId,
            complaintReference = complaintReference ?: "CF-$issueId",
            categoryId = categoryId ?: 0,
            title = title.orEmpty(),
            description = description.orEmpty(),
            address = address.orEmpty(),
            locality = locality,
            status = status ?: "Pending",
            clientSyncId = clientSyncId,
            idempotentReplay = idempotentReplay
        )
    }
}

// =========================================================================
// Features 14 & 19: Smart Jurisdiction Detection & Ward Governance Dashboard
// =========================================================================

@JsonClass(generateAdapter = true)
data class BoundaryGeoJson(
    @Json(name = "type") val type: String = "Polygon",
    @Json(name = "coordinates") val coordinates: List<Any>? = null
)

@JsonClass(generateAdapter = true)
data class JurisdictionItem(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "name") val name: String = "",
    @Json(name = "name_kn") val nameKn: String? = null,
    @Json(name = "code") val code: String? = null,
    @Json(name = "jurisdiction_type") val jurisdictionType: String? = null,
    @Json(name = "parent_id") val parentId: Int? = null,
    @Json(name = "parent_name") val parentName: String? = null,
    @Json(name = "parent_jurisdiction_name") val parentJurisdictionName: String? = null,
    @Json(name = "city") val city: String? = null,
    @Json(name = "zone") val zone: String? = null,
    @Json(name = "ward_number") val wardNumber: String? = null,
    @Json(name = "bbox_min_lat") val bboxMinLat: Double? = null,
    @Json(name = "bbox_max_lat") val bboxMaxLat: Double? = null,
    @Json(name = "bbox_min_lng") val bboxMinLng: Double? = null,
    @Json(name = "bbox_max_lng") val bboxMaxLng: Double? = null,
    @Json(name = "min_lat") val minLat: Double? = null,
    @Json(name = "max_lat") val maxLat: Double? = null,
    @Json(name = "min_lng") val minLng: Double? = null,
    @Json(name = "max_lng") val maxLng: Double? = null,
    @Json(name = "boundary_geojson") val boundaryGeojson: BoundaryGeoJson? = null,
    @Json(name = "center_lat") val centerLat: Double? = null,
    @Json(name = "center_lng") val centerLng: Double? = null,
    @Json(name = "is_verified") val isVerified: Boolean = false,
    @Json(name = "is_active") val isActive: Boolean = true,
    @Json(name = "overlap_detected") val overlapDetected: Boolean = false,
    @Json(name = "created_at") val createdAt: String? = null
) {
    val effectiveMinLat: Double? get() = bboxMinLat ?: minLat
    val effectiveMaxLat: Double? get() = bboxMaxLat ?: maxLat
    val effectiveMinLng: Double? get() = bboxMinLng ?: minLng
    val effectiveMaxLng: Double? get() = bboxMaxLng ?: maxLng

    val effectiveCenterLat: Double?
        get() = centerLat ?: if (effectiveMinLat != null && effectiveMaxLat != null) {
            (effectiveMinLat!! + effectiveMaxLat!!) / 2.0
        } else null

    val effectiveCenterLng: Double?
        get() = centerLng ?: if (effectiveMinLng != null && effectiveMaxLng != null) {
            (effectiveMinLng!! + effectiveMaxLng!!) / 2.0
        } else null

    val displayLabel: String
        get() = buildString {
            append(name)
            wardNumber?.takeIf { it.isNotBlank() }?.let { append(" (Ward $it)") }
                ?: code?.takeIf { it.isNotBlank() }?.let { append(" ($it)") }
            (zone ?: parentJurisdictionName)?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
        }
}

@JsonClass(generateAdapter = true)
data class JurisdictionsListData(
    @Json(name = "jurisdictions") val jurisdictions: List<JurisdictionItem>? = null,
    @Json(name = "items") val items: List<JurisdictionItem>? = null,
    @Json(name = "ward_boundaries_configured") val wardBoundariesConfigured: Boolean? = null,
    @Json(name = "message") val message: String? = null
) {
    val effectiveItems: List<JurisdictionItem>
        get() = jurisdictions ?: items ?: emptyList()

    val hasConfiguredBoundaries: Boolean
        get() = wardBoundariesConfigured ?: effectiveItems.isNotEmpty()
}

@JsonClass(generateAdapter = true)
data class JurisdictionDetectData(
    @Json(name = "detected") val detected: Boolean = false,
    @Json(name = "status") val status: String? = null,
    @Json(name = "unconfigured_ward_data") val unconfiguredWardData: Boolean = false,
    @Json(name = "ward_boundaries_configured") val wardBoundariesConfigured: Boolean? = null,
    @Json(name = "jurisdiction") val jurisdiction: JurisdictionItem? = null,
    @Json(name = "match_method") val matchMethod: String? = null,
    @Json(name = "confidence") val confidence: Double? = null,
    @Json(name = "message") val message: String? = null,
    @Json(name = "available_jurisdictions") val availableJurisdictions: List<JurisdictionItem> = emptyList()
)

@JsonClass(generateAdapter = true)
data class CreateJurisdictionRequest(
    @Json(name = "name") val name: String,
    @Json(name = "code") val code: String,
    @Json(name = "jurisdiction_type") val jurisdictionType: String = "ward",
    @Json(name = "city") val city: String? = null,
    @Json(name = "zone") val zone: String? = null,
    @Json(name = "parent_jurisdiction_name") val parentJurisdictionName: String? = zone,
    @Json(name = "ward_number") val wardNumber: String? = null,
    @Json(name = "min_lat") val minLat: Double? = null,
    @Json(name = "max_lat") val maxLat: Double? = null,
    @Json(name = "min_lng") val minLng: Double? = null,
    @Json(name = "max_lng") val maxLng: Double? = null,
    @Json(name = "bbox_min_lat") val bboxMinLat: Double? = minLat,
    @Json(name = "bbox_max_lat") val bboxMaxLat: Double? = maxLat,
    @Json(name = "bbox_min_lng") val bboxMinLng: Double? = minLng,
    @Json(name = "bbox_max_lng") val bboxMaxLng: Double? = maxLng,
    @Json(name = "boundary_geojson") val boundaryGeojson: BoundaryGeoJson? = null,
    @Json(name = "is_verified") val isVerified: Boolean = false,
    @Json(name = "is_active") val isActive: Boolean = true
)

@JsonClass(generateAdapter = true)
data class UpdateJurisdictionRequest(
    @Json(name = "name") val name: String? = null,
    @Json(name = "zone") val zone: String? = null,
    @Json(name = "ward_number") val wardNumber: String? = null,
    @Json(name = "min_lat") val minLat: Double? = null,
    @Json(name = "max_lat") val maxLat: Double? = null,
    @Json(name = "min_lng") val minLng: Double? = null,
    @Json(name = "max_lng") val maxLng: Double? = null,
    @Json(name = "bbox_min_lat") val bboxMinLat: Double? = minLat,
    @Json(name = "bbox_max_lat") val bboxMaxLat: Double? = maxLat,
    @Json(name = "bbox_min_lng") val bboxMinLng: Double? = minLng,
    @Json(name = "bbox_max_lng") val bboxMaxLng: Double? = maxLng,
    @Json(name = "boundary_geojson") val boundaryGeojson: BoundaryGeoJson? = null,
    @Json(name = "is_verified") val isVerified: Boolean? = null,
    @Json(name = "is_active") val isActive: Boolean? = null
)

@JsonClass(generateAdapter = true)
data class UpdateIssueJurisdictionRequest(
    @Json(name = "jurisdiction_id") val jurisdictionId: Int,
    @Json(name = "remarks") val remarks: String? = null
)

@JsonClass(generateAdapter = true)
data class WardDashboardItem(
    @Json(name = "jurisdiction_id") val jurisdictionId: Int? = null,
    @Json(name = "id") val id: Int? = null,
    @Json(name = "ward_name") val wardName: String? = null,
    @Json(name = "jurisdiction_name") val jurisdictionName: String? = null,
    @Json(name = "name") val name: String? = null,
    @Json(name = "code") val code: String? = null,
    @Json(name = "ward_number") val wardNumber: String? = null,
    @Json(name = "zone") val zone: String? = null,
    @Json(name = "total_issues") val totalIssues: Int? = null,
    @Json(name = "total_complaints") val totalComplaints: Int? = null,
    @Json(name = "open_issues") val openIssues: Int? = null,
    @Json(name = "open_complaints") val openComplaints: Int? = null,
    @Json(name = "active_issues") val activeIssues: Int? = null,
    @Json(name = "resolved_issues") val resolvedIssues: Int = 0,
    @Json(name = "resolved_complaints") val resolvedComplaints: Int? = null,
    @Json(name = "closed_issues") val closedIssues: Int = 0,
    @Json(name = "overdue_issues") val overdueIssues: Int = 0,
    @Json(name = "overdue_complaints") val overdueComplaints: Int? = null,
    @Json(name = "escalated_issues") val escalatedIssues: Int = 0,
    @Json(name = "resolution_rate_percent") val resolutionRatePercent: Double? = null,
    @Json(name = "sla_compliance_percent") val slaCompliancePercent: Double? = null,
    @Json(name = "civic_health_score") val civicHealthScore: Double? = null,
    @Json(name = "avg_resolution_hours") val avgResolutionHours: Double? = null,
    @Json(name = "avg_priority_score") val avgPriorityScore: Double? = null
) {
    val effectiveId: Int get() = jurisdictionId ?: id ?: 0
    val effectiveName: String
        get() = wardName?.takeIf { it.isNotBlank() }
            ?: jurisdictionName?.takeIf { it.isNotBlank() }
            ?: name?.takeIf { it.isNotBlank() }
            ?: "Ward"
    val effectiveTotal: Int get() = totalIssues ?: totalComplaints ?: 0
    val effectiveOpen: Int get() = openIssues ?: openComplaints ?: activeIssues ?: 0
    val effectiveResolved: Int get() = if (resolvedIssues > 0) resolvedIssues else (resolvedComplaints ?: 0)
    val effectiveOverdue: Int get() = if (overdueIssues > 0) overdueIssues else (overdueComplaints ?: 0)
}

@JsonClass(generateAdapter = true)
data class WardDashboardSummary(
    @Json(name = "total_wards") val totalWards: Int? = null,
    @Json(name = "total_issues") val totalIssues: Int? = null,
    @Json(name = "unassigned_ward_issues") val unassignedWardIssues: Int? = null,
    @Json(name = "overall_resolution_rate_percent") val overallResolutionRatePercent: Double? = null
)

@JsonClass(generateAdapter = true)
data class WardDashboardData(
    @Json(name = "wards") val wards: List<WardDashboardItem>? = null,
    @Json(name = "jurisdictions") val jurisdictions: List<WardDashboardItem>? = null,
    @Json(name = "items") val items: List<WardDashboardItem>? = null,
    @Json(name = "ward_boundaries_configured") val wardBoundariesConfigured: Boolean? = null,
    @Json(name = "summary") val summary: WardDashboardSummary? = null,
    @Json(name = "message") val message: String? = null
) {
    val effectiveWards: List<WardDashboardItem>
        get() = wards ?: jurisdictions ?: items ?: emptyList()
}

// =========================================================================
// Feature 15: SLA Policies, Overview & Evaluation (/api/sla/*)
// =========================================================================

@JsonClass(generateAdapter = true)
data class SlaPolicyItem(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "name") val name: String? = null,
    @Json(name = "category_id") val categoryId: Int? = null,
    @Json(name = "category_name") val categoryName: String? = null,
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "department_name") val departmentName: String? = null,
    @Json(name = "priority_level") val priorityLevel: String? = null,
    @Json(name = "severity_level") val severityLevel: String? = null,
    @Json(name = "first_response_hours") val firstResponseHours: Int = 12,
    @Json(name = "progress_hours") val progressHours: Int = 24,
    @Json(name = "in_progress_hours") val inProgressHours: Int? = null,
    @Json(name = "resolution_hours") val resolutionHours: Int = 72,
    @Json(name = "escalation_hours") val escalationHours: Int? = null,
    @Json(name = "is_active") val isActive: Boolean = true,
    @Json(name = "created_at") val createdAt: String? = null
) {
    val effectivePriorityLevel: String? get() = priorityLevel ?: severityLevel
    val effectiveProgressHours: Int get() = inProgressHours ?: progressHours
}

@JsonClass(generateAdapter = true)
data class CreateSlaPolicyRequest(
    @Json(name = "name") val name: String,
    @Json(name = "category_id") val categoryId: Int? = null,
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "priority_level") val priorityLevel: String? = null,
    @Json(name = "severity_level") val severityLevel: String? = priorityLevel,
    @Json(name = "first_response_hours") val firstResponseHours: Int,
    @Json(name = "progress_hours") val progressHours: Int,
    @Json(name = "in_progress_hours") val inProgressHours: Int = progressHours,
    @Json(name = "resolution_hours") val resolutionHours: Int,
    @Json(name = "escalation_hours") val escalationHours: Int? = null,
    @Json(name = "is_active") val isActive: Boolean = true
)

@JsonClass(generateAdapter = true)
data class UpdateSlaPolicyRequest(
    @Json(name = "name") val name: String? = null,
    @Json(name = "first_response_hours") val firstResponseHours: Int? = null,
    @Json(name = "progress_hours") val progressHours: Int? = null,
    @Json(name = "resolution_hours") val resolutionHours: Int? = null,
    @Json(name = "escalation_hours") val escalationHours: Int? = null,
    @Json(name = "is_active") val isActive: Boolean? = null
)

@JsonClass(generateAdapter = true)
data class SlaEventItem(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "issue_id") val issueId: Int? = null,
    @Json(name = "complaint_reference") val complaintReference: String? = null,
    @Json(name = "event_type") val eventType: String = "",
    @Json(name = "status") val status: String? = null,
    @Json(name = "details") val details: String? = null,
    @Json(name = "created_at") val createdAt: String? = null
)

@JsonClass(generateAdapter = true)
data class SlaOverviewData(
    @Json(name = "total_monitored") val totalMonitored: Int = 0,
    @Json(name = "total_issues") val totalIssues: Int? = null,
    @Json(name = "on_track") val onTrack: Int = 0,
    @Json(name = "at_risk") val atRisk: Int = 0,
    @Json(name = "approaching") val approaching: Int? = null,
    @Json(name = "breached") val breached: Int = 0,
    @Json(name = "overdue") val overdue: Int? = null,
    @Json(name = "resolved_within_sla") val resolvedWithinSla: Int = 0,
    @Json(name = "sla_compliance_percent") val slaCompliancePercent: Double? = null,
    @Json(name = "escalations_triggered") val escalationsTriggered: Int = 0,
    @Json(name = "policies_count") val policiesCount: Int? = null,
    @Json(name = "recent_events") val recentEvents: List<SlaEventItem> = emptyList()
) {
    val effectiveTotal: Int get() = totalIssues ?: totalMonitored
    val effectiveAtRisk: Int get() = approaching ?: atRisk
    val effectiveBreached: Int get() = overdue ?: breached
}

@JsonClass(generateAdapter = true)
data class SlaEvaluateResult(
    @Json(name = "evaluated_count") val evaluatedCount: Int = 0,
    @Json(name = "breached_count") val breachedCount: Int = 0,
    @Json(name = "escalated_count") val escalatedCount: Int = 0,
    @Json(name = "at_risk_count") val atRiskCount: Int = 0,
    @Json(name = "evaluated_at") val evaluatedAt: String? = null,
    @Json(name = "message") val message: String? = null
)

// =========================================================================
// Feature 16: Workload Balancing Suggestions (/api/workload/suggest-assignee)
// =========================================================================

@JsonClass(generateAdapter = true)
data class WorkloadCandidate(
    @Json(name = "admin_id") val adminId: Int? = null,
    @Json(name = "user_id") val userId: Int? = null,
    @Json(name = "id") val id: Int? = null,
    @Json(name = "name") val name: String = "",
    @Json(name = "email") val email: String? = null,
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "department_name") val departmentName: String? = null,
    @Json(name = "active_issues") val activeIssues: Int? = null,
    @Json(name = "active_workload") val activeWorkload: Int? = null,
    @Json(name = "overdue_issues") val overdueIssues: Int = 0,
    @Json(name = "critical_issues") val criticalIssues: Int = 0,
    @Json(name = "high_priority_issues") val highPriorityIssues: Int = 0,
    @Json(name = "weighted_load") val weightedLoad: Double? = null,
    @Json(name = "workload_score") val workloadScore: Double? = null,
    @Json(name = "is_recommended") val isRecommended: Boolean = false,
    @Json(name = "reason") val reason: String? = null
) {
    val effectiveAdminId: Int get() = adminId ?: userId ?: id ?: 0
    val effectiveActiveCount: Int get() = activeIssues ?: activeWorkload ?: 0
    val effectiveWeightedScore: Double get() = weightedLoad ?: workloadScore ?: effectiveActiveCount.toDouble()
}

@JsonClass(generateAdapter = true)
data class WorkloadSuggestionData(
    @Json(name = "advisory_only") val advisoryOnly: Boolean = true,
    @Json(name = "auto_assigned") val autoAssigned: Boolean = false,
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "department_name") val departmentName: String? = null,
    @Json(name = "recommended_assignee") val recommendedAssignee: WorkloadCandidate? = null,
    @Json(name = "candidates") val candidates: List<WorkloadCandidate> = emptyList(),
    @Json(name = "explanation") val explanation: String? = null
)

// =========================================================================
// Feature 17: Predictive Civic Hotspots (/api/predictions/hotspots)
// =========================================================================

@JsonClass(generateAdapter = true)
data class PredictiveCoordinates(
    @Json(name = "latitude") val latitude: Double? = null,
    @Json(name = "longitude") val longitude: Double? = null
)

@JsonClass(generateAdapter = true)
data class PredictiveHistoricalEvidence(
    @Json(name = "total_historical_complaints") val totalHistoricalComplaints: Int? = null,
    @Json(name = "last_30_days_complaints") val last30DaysComplaints: Int? = null,
    @Json(name = "previous_30_days_complaints") val previous30DaysComplaints: Int? = null,
    @Json(name = "reopened_complaints") val reopenedComplaints: Int? = null
)

@JsonClass(generateAdapter = true)
data class PredictiveHotspotItem(
    @Json(name = "grid_id") val gridId: String? = null,
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "ward_name") val wardName: String? = null,
    @Json(name = "jurisdiction_id") val jurisdictionId: Int? = null,
    @Json(name = "jurisdiction_name") val jurisdictionName: String? = null,
    @Json(name = "category_id") val categoryId: Int? = null,
    @Json(name = "category_name") val categoryName: String? = null,
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "department_name") val departmentName: String? = null,
    @Json(name = "latitude") val latitude: Double? = null,
    @Json(name = "longitude") val longitude: Double? = null,
    @Json(name = "center_lat") val centerLat: Double? = null,
    @Json(name = "center_lng") val centerLng: Double? = null,
    @Json(name = "center_coordinates") val centerCoordinates: PredictiveCoordinates? = null,
    @Json(name = "risk_score") val riskScore: Double = 0.0,
    @Json(name = "risk_level") val riskLevel: String = "Medium",
    @Json(name = "predicted_issue_count") val predictedIssueCount: Int? = null,
    @Json(name = "historical_count") val historicalCount: Int? = null,
    @Json(name = "recent_count") val recentCount: Int? = null,
    @Json(name = "historical_evidence") val historicalEvidence: PredictiveHistoricalEvidence? = null,
    @Json(name = "growth_rate") val growthRate: Double? = null,
    @Json(name = "is_prediction") val isPrediction: Boolean = true,
    @Json(name = "record_type") val recordType: String = "prediction",
    @Json(name = "explanation") val explanation: String? = null,
    @Json(name = "explanation_factors") val explanationFactors: List<String> = emptyList(),
    @Json(name = "recommended_action") val recommendedAction: String? = null,
    @Json(name = "recommended_preventive_action") val recommendedPreventiveAction: String? = null
) {
    val effectiveAreaName: String
        get() = locality?.takeIf { it.isNotBlank() }
            ?: wardName?.takeIf { it.isNotBlank() }
            ?: jurisdictionName?.takeIf { it.isNotBlank() }
            ?: "Grid Area"
    val effectiveLat: Double? get() = latitude ?: centerLat ?: centerCoordinates?.latitude
    val effectiveLng: Double? get() = longitude ?: centerLng ?: centerCoordinates?.longitude
    val effectiveHistoricalCount: Int?
        get() = historicalCount ?: historicalEvidence?.totalHistoricalComplaints
    val effectiveRecentCount: Int?
        get() = recentCount ?: historicalEvidence?.last30DaysComplaints
    val effectiveExplanation: String?
        get() = explanation?.takeIf { it.isNotBlank() }
            ?: explanationFactors.joinToString("\n").takeIf { it.isNotBlank() }
    val effectiveRecommendedAction: String?
        get() = recommendedAction?.takeIf { it.isNotBlank() }
            ?: recommendedPreventiveAction?.takeIf { it.isNotBlank() }
}

@JsonClass(generateAdapter = true)
data class HotspotAlertItem(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "jurisdiction_id") val jurisdictionId: Int? = null,
    @Json(name = "jurisdiction_name") val jurisdictionName: String? = null,
    @Json(name = "category_id") val categoryId: Int? = null,
    @Json(name = "category_name") val categoryName: String? = null,
    @Json(name = "locality") val locality: String = "",
    @Json(name = "center_latitude") val centerLatitude: Double? = null,
    @Json(name = "center_longitude") val centerLongitude: Double? = null,
    @Json(name = "risk_score") val riskScore: Double = 0.0,
    @Json(name = "severity") val severity: String = "High",
    @Json(name = "complaint_count") val complaintCount: Int = 0,
    @Json(name = "alert_status") val alertStatus: String = "active",
    @Json(name = "message") val message: String = "",
    @Json(name = "created_at") val createdAt: String? = null
)

@JsonClass(generateAdapter = true)
data class PredictiveHotspotsData(
    @Json(name = "sufficient_data") val sufficientData: Boolean = false,
    @Json(name = "is_prediction") val isPrediction: Boolean = true,
    @Json(name = "record_type") val recordType: String = "prediction",
    @Json(name = "lookback_days") val lookbackDays: Int? = null,
    @Json(name = "min_cluster_size") val minClusterSize: Int? = null,
    @Json(name = "predictions") val predictions: List<PredictiveHotspotItem>? = null,
    @Json(name = "hotspots") val hotspots: List<PredictiveHotspotItem>? = null,
    @Json(name = "items") val items: List<PredictiveHotspotItem>? = null,
    @Json(name = "message") val message: String? = null,
    @Json(name = "disclaimer") val disclaimer: String? = null
) {
    val effectivePredictions: List<PredictiveHotspotItem>
        get() = predictions ?: hotspots ?: items ?: emptyList()
}

// =========================================================================
// Feature 18: Subscriptions (/api/subscriptions)
// =========================================================================

@JsonClass(generateAdapter = true)
data class SubscriptionItem(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "user_id") val userId: Int? = null,
    @Json(name = "subscription_type") val subscriptionType: String? = null,
    @Json(name = "target_type") val targetType: String? = null,
    @Json(name = "issue_id") val issueId: Int? = null,
    @Json(name = "complaint_reference") val complaintReference: String? = null,
    @Json(name = "issue_title") val issueTitle: String? = null,
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "department_name") val departmentName: String? = null,
    @Json(name = "jurisdiction_id") val jurisdictionId: Int? = null,
    @Json(name = "jurisdiction_name") val jurisdictionName: String? = null,
    @Json(name = "category_id") val categoryId: Int? = null,
    @Json(name = "category_name") val categoryName: String? = null,
    @Json(name = "is_active") val isActive: Boolean = true,
    @Json(name = "created_at") val createdAt: String? = null
) {
    val effectiveType: String
        get() = (subscriptionType ?: targetType ?: when {
            issueId != null -> "issue"
            !locality.isNullOrBlank() -> "locality"
            departmentId != null -> "department"
            jurisdictionId != null -> "jurisdiction"
            categoryId != null -> "category"
            else -> "subscription"
        }).lowercase()

    val effectiveLabel: String
        get() = when {
            issueId != null -> listOfNotNull(complaintReference, issueTitle).joinToString(" • ").ifBlank { "Issue #$issueId" }
            !locality.isNullOrBlank() -> "Locality: $locality"
            !departmentName.isNullOrBlank() -> "Department: $departmentName"
            departmentId != null -> "Department #$departmentId"
            !jurisdictionName.isNullOrBlank() -> "Ward/Zone: $jurisdictionName"
            jurisdictionId != null -> "Ward #$jurisdictionId"
            !categoryName.isNullOrBlank() -> "Category: $categoryName"
            else -> "Subscription #$id"
        }
}

@JsonClass(generateAdapter = true)
data class CreateSubscriptionRequest(
    @Json(name = "subscription_type") val subscriptionType: String, // issue | locality | department | jurisdiction | category
    @Json(name = "issue_id") val issueId: Int? = null,
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "jurisdiction_id") val jurisdictionId: Int? = null,
    @Json(name = "category_id") val categoryId: Int? = null
)

@JsonClass(generateAdapter = true)
data class DeletedSubscriptionData(
    @Json(name = "id") val id: Int? = null,
    @Json(name = "deleted") val deleted: Boolean = true
)

// =========================================================================
// Feature 20: Public Transparency Portal (/api/transparency/*)
// =========================================================================

@JsonClass(generateAdapter = true)
data class TransparencyBreakdownItem(
    @Json(name = "id") val id: Int? = null,
    @Json(name = "category_id") val categoryId: Int? = null,
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "name") val name: String? = null,
    @Json(name = "category_name") val categoryName: String? = null,
    @Json(name = "department_name") val departmentName: String? = null,
    @Json(name = "label") val label: String? = null,
    @Json(name = "status") val status: String? = null,
    @Json(name = "code") val code: String? = null,
    @Json(name = "department_code") val departmentCode: String? = null,
    @Json(name = "total") val total: Int? = null,
    @Json(name = "total_public_issues") val totalPublicIssues: Int? = null,
    @Json(name = "public_assigned_count") val publicAssignedCount: Int? = null,
    @Json(name = "count") val count: Int? = null,
    @Json(name = "resolved") val resolved: Int? = null,
    @Json(name = "resolved_public_issues") val resolvedPublicIssues: Int? = null,
    @Json(name = "public_resolved_count") val publicResolvedCount: Int? = null,
    @Json(name = "active") val active: Int? = null,
    @Json(name = "overdue") val overdue: Int? = null,
    @Json(name = "active_overdue_count") val activeOverdueCount: Int? = null,
    @Json(name = "resolution_rate_percent") val resolutionRatePercent: Double? = null,
    @Json(name = "avg_resolution_hours") val avgResolutionHours: Double? = null,
    @Json(name = "avg_citizen_rating") val avgCitizenRating: Double? = null
) {
    val effectiveLabel: String
        get() = departmentName ?: categoryName ?: name ?: label ?: status ?: "Item"
    val effectiveTotal: Int
        get() = total ?: totalPublicIssues ?: publicAssignedCount ?: count ?: 0
    val effectiveResolved: Int
        get() = resolved ?: resolvedPublicIssues ?: publicResolvedCount ?: 0
}

@JsonClass(generateAdapter = true)
data class TransparencySummaryData(
    @Json(name = "total_public_issues") val totalPublicIssues: Int? = null,
    @Json(name = "total_complaints") val totalComplaints: Int? = null,
    @Json(name = "resolved_issues") val resolvedIssues: Int? = null,
    @Json(name = "closed_issues") val closedIssues: Int? = null,
    @Json(name = "active_issues") val activeIssues: Int? = null,
    @Json(name = "unresolved_issues") val unresolvedIssues: Int? = null,
    @Json(name = "escalated_issues") val escalatedIssues: Int? = null,
    @Json(name = "resolution_rate_percent") val resolutionRatePercent: Double? = null,
    @Json(name = "resolution_rate") val resolutionRate: Double? = null,
    @Json(name = "sla_compliance_percent") val slaCompliancePercent: Double? = null,
    @Json(name = "avg_resolution_hours") val avgResolutionHours: Double? = null,
    @Json(name = "avg_citizen_rating") val avgCitizenRating: Double? = null,
    @Json(name = "average_rating") val averageRating: Double? = null,
    @Json(name = "reopen_rate_percent") val reopenRatePercent: Double? = null,
    @Json(name = "civic_health_score") val civicHealthScore: Double? = null,
    @Json(name = "privacy_notice") val privacyNotice: String? = null,
    @Json(name = "privacy_policy") val privacyPolicy: String? = null,
    @Json(name = "pii_excluded") val piiExcluded: Boolean = true,
    @Json(name = "by_category") val byCategory: List<TransparencyBreakdownItem> = emptyList(),
    @Json(name = "categories") val categories: List<TransparencyBreakdownItem> = emptyList(),
    @Json(name = "by_department") val byDepartment: List<TransparencyBreakdownItem> = emptyList(),
    @Json(name = "departments") val departments: List<TransparencyBreakdownItem> = emptyList(),
    @Json(name = "by_status") val byStatus: List<TransparencyBreakdownItem> = emptyList(),
    @Json(name = "by_ward") val byWard: List<TransparencyBreakdownItem> = emptyList()
) {
    val effectiveTotal: Int get() = totalPublicIssues ?: totalComplaints ?: 0
    val effectiveResolutionRate: Double? get() = resolutionRatePercent ?: resolutionRate
    val effectiveAvgRating: Double? get() = avgCitizenRating ?: averageRating
    val effectivePrivacyNotice: String? get() = privacyNotice ?: privacyPolicy
    val effectiveCategories: List<TransparencyBreakdownItem>
        get() = byCategory.ifEmpty { categories }
    val effectiveDepartments: List<TransparencyBreakdownItem>
        get() = byDepartment.ifEmpty { departments }
}

// =========================================================================
// Feature 21: Bilingual Grievance Guidance (/api/guidance)
// =========================================================================

@JsonClass(generateAdapter = true)
data class GuidanceArticle(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "slug") val slug: String? = null,
    @Json(name = "category_id") val categoryId: Int? = null,
    @Json(name = "category_name") val categoryName: String? = null,
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "department_name") val departmentName: String? = null,
    @Json(name = "language") val language: String? = null,
    @Json(name = "title") val title: String? = null,
    @Json(name = "title_en") val titleEn: String? = null,
    @Json(name = "title_kn") val titleKn: String? = null,
    @Json(name = "summary") val summary: String? = null,
    @Json(name = "summary_en") val summaryEn: String? = null,
    @Json(name = "summary_kn") val summaryKn: String? = null,
    @Json(name = "body") val body: String? = null,
    @Json(name = "body_en") val bodyEn: String? = null,
    @Json(name = "body_kn") val bodyKn: String? = null,
    @Json(name = "steps") val steps: List<String> = emptyList(),
    @Json(name = "evidence_checklist") val evidenceChecklist: List<String> = emptyList(),
    @Json(name = "sla_expectation") val slaExpectation: String? = null,
    @Json(name = "escalation_path") val escalationPath: String? = null,
    @Json(name = "official_channels") val officialChannels: String? = null,
    @Json(name = "is_published") val isPublished: Boolean = true,
    @Json(name = "display_order") val displayOrder: Int = 0,
    @Json(name = "updated_at") val updatedAt: String? = null
) {
    fun effectiveTitle(lang: String): String = when {
        lang == "kn" && !titleKn.isNullOrBlank() -> titleKn
        !title.isNullOrBlank() -> title
        !titleEn.isNullOrBlank() -> titleEn
        !titleKn.isNullOrBlank() -> titleKn
        else -> "Civic Guidance"
    }

    fun effectiveBody(lang: String): String = when {
        lang == "kn" && !bodyKn.isNullOrBlank() -> bodyKn
        !body.isNullOrBlank() -> body
        !bodyEn.isNullOrBlank() -> bodyEn
        lang == "kn" && !summaryKn.isNullOrBlank() -> summaryKn
        !summary.isNullOrBlank() -> summary
        !summaryEn.isNullOrBlank() -> summaryEn
        else -> ""
    }
}

@JsonClass(generateAdapter = true)
data class CreateGuidanceRequest(
    @Json(name = "slug") val slug: String,
    @Json(name = "category_id") val categoryId: Int? = null,
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "title_en") val titleEn: String,
    @Json(name = "title_kn") val titleKn: String? = null,
    @Json(name = "summary_en") val summaryEn: String? = null,
    @Json(name = "summary_kn") val summaryKn: String? = null,
    @Json(name = "body_en") val bodyEn: String,
    @Json(name = "body_kn") val bodyKn: String? = null,
    @Json(name = "sla_expectation") val slaExpectation: String? = null,
    @Json(name = "escalation_path") val escalationPath: String? = null,
    @Json(name = "is_published") val isPublished: Boolean = true
)

@JsonClass(generateAdapter = true)
data class UpdateGuidanceRequest(
    @Json(name = "title_en") val titleEn: String? = null,
    @Json(name = "title_kn") val titleKn: String? = null,
    @Json(name = "body_en") val bodyEn: String? = null,
    @Json(name = "body_kn") val bodyKn: String? = null,
    @Json(name = "sla_expectation") val slaExpectation: String? = null,
    @Json(name = "escalation_path") val escalationPath: String? = null,
    @Json(name = "is_published") val isPublished: Boolean? = null
)

// =========================================================================
// Feature 22: Backend Unified Evidence Timeline (GET /api/issues/:id/timeline)
// =========================================================================

@JsonClass(generateAdapter = true)
data class BackendTimelineEvent(
    @Json(name = "id") val id: String? = null,
    @Json(name = "event_id") val eventId: String? = null,
    @Json(name = "event_type") val eventType: String? = null,
    @Json(name = "type") val type: String? = null,
    @Json(name = "title") val title: String? = null,
    @Json(name = "label") val label: String? = null,
    @Json(name = "subtitle") val subtitle: String? = null,
    @Json(name = "description") val description: String? = null,
    @Json(name = "details") val details: String? = null,
    @Json(name = "notes") val notes: String? = null,
    @Json(name = "actor_name") val actorName: String? = null,
    @Json(name = "actor_role") val actorRole: String? = null,
    @Json(name = "previous_status") val previousStatus: String? = null,
    @Json(name = "new_status") val newStatus: String? = null,
    @Json(name = "image_url") val imageUrl: String? = null,
    @Json(name = "evidence_id") val evidenceId: Int? = null,
    @Json(name = "created_at") val createdAt: String? = null,
    @Json(name = "timestamp") val timestamp: String? = null
) {
    val effectiveType: String get() = (eventType ?: type ?: "status_change").lowercase()
    val effectiveTimestamp: String get() = createdAt ?: timestamp ?: ""
    val effectiveTitle: String
        get() = title?.takeIf { it.isNotBlank() }
            ?: label?.takeIf { it.isNotBlank() }
            ?: if (!previousStatus.isNullOrBlank() && !newStatus.isNullOrBlank()) {
                "$previousStatus → $newStatus"
            } else {
                newStatus?.takeIf { it.isNotBlank() } ?: effectiveType.replace('_', ' ').replaceFirstChar { it.uppercase() }
            }
}

@JsonClass(generateAdapter = true)
data class IssueTimelineData(
    @Json(name = "issue_id") val issueId: Int? = null,
    @Json(name = "complaint_reference") val complaintReference: String? = null,
    @Json(name = "events") val events: List<BackendTimelineEvent>? = null,
    @Json(name = "timeline") val timeline: List<BackendTimelineEvent>? = null,
    @Json(name = "items") val items: List<BackendTimelineEvent>? = null
) {
    val effectiveEvents: List<BackendTimelineEvent>
        get() = events ?: timeline ?: items ?: emptyList()
}

// =========================================================================
// Feature 24: Automated Fraud / Spam Flags & Citizen Appeals (/api/fraud/*)
// =========================================================================

@JsonClass(generateAdapter = true)
data class FraudFlagItem(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "target_type") val targetType: String? = null,
    @Json(name = "issue_id") val issueId: Int? = null,
    @Json(name = "complaint_reference") val complaintReference: String? = null,
    @Json(name = "issue_title") val issueTitle: String? = null,
    @Json(name = "user_id") val userId: Int? = null,
    @Json(name = "flagged_user_id") val flaggedUserId: Int? = null,
    @Json(name = "citizen_name") val citizenName: String? = null,
    @Json(name = "flagged_user_name") val flaggedUserName: String? = null,
    @Json(name = "flag_type") val flagType: String? = null,
    @Json(name = "reason") val reason: String? = null,
    @Json(name = "reasons") val reasons: List<String> = emptyList(),
    @Json(name = "rule_triggers") val ruleTriggers: List<String> = emptyList(),
    @Json(name = "risk_score") val riskScore: Double? = null,
    @Json(name = "fraud_score") val fraudScore: Double? = null,
    @Json(name = "risk_level") val riskLevel: String? = null,
    @Json(name = "severity") val severity: String? = null,
    @Json(name = "status") val status: String = "flagged",
    @Json(name = "auto_flagged") val autoFlagged: Boolean = true,
    @Json(name = "appeal_reason") val appealReason: String? = null,
    @Json(name = "appealed_at") val appealedAt: String? = null,
    @Json(name = "appeal_status") val appealStatus: String? = null,
    @Json(name = "review_notes") val reviewNotes: String? = null,
    @Json(name = "reviewed_by_name") val reviewedByName: String? = null,
    @Json(name = "reviewed_at") val reviewedAt: String? = null,
    @Json(name = "created_at") val createdAt: String? = null
) {
    val effectiveRiskScore: Double get() = riskScore ?: fraudScore ?: 0.0
    val effectiveRiskLevel: String? get() = riskLevel?.takeIf { it.isNotBlank() } ?: severity?.takeIf { it.isNotBlank() }
    val effectiveUserName: String? get() = citizenName?.takeIf { it.isNotBlank() } ?: flaggedUserName
    val effectiveSummaryReason: String
        get() = reason?.takeIf { it.isNotBlank() }
            ?: reasons.joinToString("; ").takeIf { it.isNotBlank() }
            ?: ruleTriggers.joinToString("; ").takeIf { it.isNotBlank() }
            ?: flagType?.replace('_', ' ')
            ?: "Automated quality check"
    val canAppeal: Boolean
        get() = appealReason.isNullOrBlank() &&
            !status.equals("false_positive", ignoreCase = true) &&
            !status.equals("confirmed_fraud", ignoreCase = true)
}

@JsonClass(generateAdapter = true)
data class FraudAppealRequest(
    @Json(name = "reason") val reason: String,
    @Json(name = "appeal_reason") val appealReason: String = reason
)

@JsonClass(generateAdapter = true)
data class FraudReviewRequest(
    @Json(name = "status") val status: String, // under_review | confirmed_fraud | false_positive
    @Json(name = "review_notes") val reviewNotes: String? = null
)

// =========================================================================
// Feature 25: Community Contribution Points, Tiers & Leaderboard (/api/contributions/*)
// =========================================================================

@JsonClass(generateAdapter = true)
data class ContributionRuleItem(
    @Json(name = "id") val id: Int? = null,
    @Json(name = "action_code") val actionCode: String = "",
    @Json(name = "display_name") val displayName: String? = null,
    @Json(name = "name") val name: String? = null,
    @Json(name = "title") val title: String? = null,
    @Json(name = "label") val label: String? = null,
    @Json(name = "description") val description: String? = null,
    @Json(name = "points") val points: Int = 0,
    @Json(name = "points_amount") val pointsAmount: Int? = null,
    @Json(name = "daily_cap") val dailyCap: Int? = null,
    @Json(name = "max_per_day") val maxPerDay: Int? = null,
    @Json(name = "is_active") val isActive: Boolean = true,
    @Json(name = "updated_at") val updatedAt: String? = null
) {
    val effectiveTitle: String
        get() = displayName?.takeIf { it.isNotBlank() }
            ?: title?.takeIf { it.isNotBlank() }
            ?: name?.takeIf { it.isNotBlank() }
            ?: label?.takeIf { it.isNotBlank() }
            ?: actionCode.replace('_', ' ').replaceFirstChar { it.uppercase() }
    val effectivePoints: Int get() = pointsAmount ?: points
    val effectiveDailyCap: Int? get() = maxPerDay ?: dailyCap
}

@JsonClass(generateAdapter = true)
data class UpdateContributionRuleRequest(
    @Json(name = "points") val points: Int? = null,
    @Json(name = "points_amount") val pointsAmount: Int? = points,
    @Json(name = "daily_cap") val dailyCap: Int? = null,
    @Json(name = "max_per_day") val maxPerDay: Int? = dailyCap,
    @Json(name = "is_active") val isActive: Boolean? = null,
    @Json(name = "description") val description: String? = null
)

@JsonClass(generateAdapter = true)
data class ContributionLedgerItem(
    @Json(name = "id") val id: Int = 0,
    @Json(name = "action_code") val actionCode: String = "",
    @Json(name = "action_name") val actionName: String? = null,
    @Json(name = "points") val points: Int = 0,
    @Json(name = "points_delta") val pointsDelta: Int? = null,
    @Json(name = "issue_id") val issueId: Int? = null,
    @Json(name = "complaint_reference") val complaintReference: String? = null,
    @Json(name = "description") val description: String? = null,
    @Json(name = "reason") val reason: String? = null,
    @Json(name = "created_at") val createdAt: String? = null
) {
    val effectivePoints: Int get() = pointsDelta ?: points
    val effectiveDescription: String? get() = description?.takeIf { it.isNotBlank() } ?: reason
}

@JsonClass(generateAdapter = true)
data class ContributionMeData(
    @Json(name = "total_points") val totalPoints: Int? = null,
    @Json(name = "active_points") val activePoints: Int? = null,
    @Json(name = "points") val points: Int? = null,
    @Json(name = "tier") val tier: String? = null,
    @Json(name = "tier_name") val tierName: String? = null,
    @Json(name = "contribution_tier") val contributionTier: String? = null,
    @Json(name = "badge") val badge: String? = null,
    @Json(name = "rank") val rank: Int? = null,
    @Json(name = "grants_admin_privileges") val grantsAdminPrivileges: Boolean = false,
    @Json(name = "disclaimer") val disclaimer: String? = null,
    @Json(name = "governance_notice") val governanceNotice: String? = null,
    @Json(name = "next_tier") val nextTier: String? = null,
    @Json(name = "points_to_next_tier") val pointsToNextTier: Int? = null,
    @Json(name = "recent_activity") val recentActivity: List<ContributionLedgerItem>? = null,
    @Json(name = "recent_ledger") val recentLedger: List<ContributionLedgerItem>? = null,
    @Json(name = "ledger") val ledger: List<ContributionLedgerItem>? = null,
    @Json(name = "history") val history: List<ContributionLedgerItem>? = null
) {
    val effectivePoints: Int get() = activePoints ?: totalPoints ?: points ?: 0
    val effectiveTier: String
        get() = contributionTier?.takeIf { it.isNotBlank() }
            ?: tierName?.takeIf { it.isNotBlank() }
            ?: tier?.takeIf { it.isNotBlank() }
            ?: badge?.takeIf { it.isNotBlank() }
            ?: "Civic Starter"
    val effectiveLedger: List<ContributionLedgerItem>
        get() = recentLedger ?: ledger ?: recentActivity ?: history ?: emptyList()
}

@JsonClass(generateAdapter = true)
data class ContributionLeaderboardEntry(
    @Json(name = "rank") val rank: Int? = null,
    @Json(name = "user_id") val userId: Int? = null,
    @Json(name = "display_name") val displayName: String? = null,
    @Json(name = "citizen_name") val citizenName: String? = null,
    @Json(name = "masked_name") val maskedName: String? = null,
    @Json(name = "name") val name: String? = null,
    @Json(name = "total_points") val totalPoints: Int? = null,
    @Json(name = "points") val points: Int? = null,
    @Json(name = "tier") val tier: String? = null,
    @Json(name = "badge") val badge: String? = null,
    @Json(name = "issues_reported") val issuesReported: Int? = null,
    @Json(name = "verified_issues_count") val verifiedIssuesCount: Int? = null,
    @Json(name = "verifications_count") val verificationsCount: Int? = null,
    @Json(name = "confirmed_resolutions_count") val confirmedResolutionsCount: Int? = null
) {
    val effectiveName: String
        get() = displayName?.takeIf { it.isNotBlank() }
            ?: citizenName?.takeIf { it.isNotBlank() }
            ?: maskedName?.takeIf { it.isNotBlank() }
            ?: name?.takeIf { it.isNotBlank() }
            ?: "Citizen"
    val effectivePoints: Int get() = totalPoints ?: points ?: 0
    val effectiveTier: String get() = tier ?: badge ?: "Contributor"
}

@JsonClass(generateAdapter = true)
data class ContributionLeaderboardData(
    @Json(name = "leaderboard") val leaderboard: List<ContributionLeaderboardEntry>? = null,
    @Json(name = "leaders") val leaders: List<ContributionLeaderboardEntry>? = null,
    @Json(name = "entries") val entries: List<ContributionLeaderboardEntry>? = null,
    @Json(name = "items") val items: List<ContributionLeaderboardEntry>? = null,
    @Json(name = "grants_admin_privileges") val grantsAdminPrivileges: Boolean = false,
    @Json(name = "disclaimer") val disclaimer: String? = null,
    @Json(name = "governance_notice") val governanceNotice: String? = null,
    @Json(name = "updated_at") val updatedAt: String? = null
) {
    val effectiveEntries: List<ContributionLeaderboardEntry>
        get() = leaderboard ?: leaders ?: entries ?: items ?: emptyList()
}

// =========================================================================
// Resilient Moshi Adapter Factories (accept both wrapped objects & direct JSON arrays)
// =========================================================================

object JurisdictionsListAdapterFactory : JsonAdapter.Factory {
    override fun create(type: Type, annotations: MutableSet<out Annotation>, moshi: Moshi): JsonAdapter<*>? {
        if (annotations.isNotEmpty() || Types.getRawType(type) != JurisdictionsListData::class.java) return null
        val objectDelegate: JsonAdapter<JurisdictionsListData> = moshi.nextAdapter(this, type, annotations)
        val listAdapter: JsonAdapter<List<JurisdictionItem>> = moshi.adapter(
            Types.newParameterizedType(List::class.java, JurisdictionItem::class.java)
        )
        return object : JsonAdapter<JurisdictionsListData>() {
            override fun fromJson(reader: JsonReader): JurisdictionsListData? = when (reader.peek()) {
                JsonReader.Token.NULL -> { reader.nextNull<Unit>(); null }
                JsonReader.Token.BEGIN_ARRAY -> {
                    val items = listAdapter.fromJson(reader).orEmpty()
                    JurisdictionsListData(jurisdictions = items, wardBoundariesConfigured = items.isNotEmpty())
                }
                else -> objectDelegate.fromJson(reader)
            }
            override fun toJson(writer: JsonWriter, value: JurisdictionsListData?) = objectDelegate.toJson(writer, value)
        }
    }
}

object WardDashboardAdapterFactory : JsonAdapter.Factory {
    override fun create(type: Type, annotations: MutableSet<out Annotation>, moshi: Moshi): JsonAdapter<*>? {
        if (annotations.isNotEmpty() || Types.getRawType(type) != WardDashboardData::class.java) return null
        val objectDelegate: JsonAdapter<WardDashboardData> = moshi.nextAdapter(this, type, annotations)
        val listAdapter: JsonAdapter<List<WardDashboardItem>> = moshi.adapter(
            Types.newParameterizedType(List::class.java, WardDashboardItem::class.java)
        )
        return object : JsonAdapter<WardDashboardData>() {
            override fun fromJson(reader: JsonReader): WardDashboardData? = when (reader.peek()) {
                JsonReader.Token.NULL -> { reader.nextNull<Unit>(); null }
                JsonReader.Token.BEGIN_ARRAY -> {
                    val items = listAdapter.fromJson(reader).orEmpty()
                    WardDashboardData(wards = items, wardBoundariesConfigured = items.isNotEmpty())
                }
                else -> objectDelegate.fromJson(reader)
            }
            override fun toJson(writer: JsonWriter, value: WardDashboardData?) = objectDelegate.toJson(writer, value)
        }
    }
}

object PredictiveHotspotsAdapterFactory : JsonAdapter.Factory {
    override fun create(type: Type, annotations: MutableSet<out Annotation>, moshi: Moshi): JsonAdapter<*>? {
        if (annotations.isNotEmpty() || Types.getRawType(type) != PredictiveHotspotsData::class.java) return null
        val objectDelegate: JsonAdapter<PredictiveHotspotsData> = moshi.nextAdapter(this, type, annotations)
        val listAdapter: JsonAdapter<List<PredictiveHotspotItem>> = moshi.adapter(
            Types.newParameterizedType(List::class.java, PredictiveHotspotItem::class.java)
        )
        return object : JsonAdapter<PredictiveHotspotsData>() {
            override fun fromJson(reader: JsonReader): PredictiveHotspotsData? = when (reader.peek()) {
                JsonReader.Token.NULL -> { reader.nextNull<Unit>(); null }
                JsonReader.Token.BEGIN_ARRAY -> {
                    val items = listAdapter.fromJson(reader).orEmpty()
                    PredictiveHotspotsData(sufficientData = items.isNotEmpty(), predictions = items)
                }
                else -> objectDelegate.fromJson(reader)
            }
            override fun toJson(writer: JsonWriter, value: PredictiveHotspotsData?) = objectDelegate.toJson(writer, value)
        }
    }
}

object IssueTimelineAdapterFactory : JsonAdapter.Factory {
    override fun create(type: Type, annotations: MutableSet<out Annotation>, moshi: Moshi): JsonAdapter<*>? {
        if (annotations.isNotEmpty() || Types.getRawType(type) != IssueTimelineData::class.java) return null
        val objectDelegate: JsonAdapter<IssueTimelineData> = moshi.nextAdapter(this, type, annotations)
        val listAdapter: JsonAdapter<List<BackendTimelineEvent>> = moshi.adapter(
            Types.newParameterizedType(List::class.java, BackendTimelineEvent::class.java)
        )
        return object : JsonAdapter<IssueTimelineData>() {
            override fun fromJson(reader: JsonReader): IssueTimelineData? = when (reader.peek()) {
                JsonReader.Token.NULL -> { reader.nextNull<Unit>(); null }
                JsonReader.Token.BEGIN_ARRAY -> IssueTimelineData(events = listAdapter.fromJson(reader).orEmpty())
                else -> objectDelegate.fromJson(reader)
            }
            override fun toJson(writer: JsonWriter, value: IssueTimelineData?) = objectDelegate.toJson(writer, value)
        }
    }
}

object ContributionLeaderboardAdapterFactory : JsonAdapter.Factory {
    override fun create(type: Type, annotations: MutableSet<out Annotation>, moshi: Moshi): JsonAdapter<*>? {
        if (annotations.isNotEmpty() || Types.getRawType(type) != ContributionLeaderboardData::class.java) return null
        val objectDelegate: JsonAdapter<ContributionLeaderboardData> = moshi.nextAdapter(this, type, annotations)
        val listAdapter: JsonAdapter<List<ContributionLeaderboardEntry>> = moshi.adapter(
            Types.newParameterizedType(List::class.java, ContributionLeaderboardEntry::class.java)
        )
        return object : JsonAdapter<ContributionLeaderboardData>() {
            override fun fromJson(reader: JsonReader): ContributionLeaderboardData? = when (reader.peek()) {
                JsonReader.Token.NULL -> { reader.nextNull<Unit>(); null }
                JsonReader.Token.BEGIN_ARRAY -> ContributionLeaderboardData(leaderboard = listAdapter.fromJson(reader).orEmpty())
                else -> objectDelegate.fromJson(reader)
            }
            override fun toJson(writer: JsonWriter, value: ContributionLeaderboardData?) = objectDelegate.toJson(writer, value)
        }
    }
}

/**
 * Unwraps wrapped list objects returned by backend V3/evidence endpoints:
 * - { "guidance": [...] } -> List<GuidanceArticle>
 * - { "policies": [...] } -> List<SlaPolicyItem>
 * - { "subscriptions": [...] } -> List<SubscriptionItem>
 * - { "flags": [...] } -> List<FraudFlagItem>
 * - { "rules": [...] } -> List<ContributionRuleItem>
 * - { "drafts": [...] } -> List<VoiceDraftItem> / List<OfflineServerDraftItem>
 * - { "evidence": [...] } -> List<ResolutionEvidenceItem>
 * - { "alerts": [...] } -> List<HotspotAlertItem>
 * While still transparently parsing direct JSON arrays [...].
 */
object WrappedListOrArrayAdapterFactory : JsonAdapter.Factory {
    private val supportedKeysByElementClass: Map<Class<*>, String> = mapOf(
        GuidanceArticle::class.java to "guidance",
        SlaPolicyItem::class.java to "policies",
        SubscriptionItem::class.java to "subscriptions",
        FraudFlagItem::class.java to "flags",
        ContributionRuleItem::class.java to "rules",
        VoiceDraftItem::class.java to "drafts",
        OfflineServerDraftItem::class.java to "drafts",
        ResolutionEvidenceItem::class.java to "evidence",
        HotspotAlertItem::class.java to "alerts"
    )

    override fun create(type: Type, annotations: MutableSet<out Annotation>, moshi: Moshi): JsonAdapter<*>? {
        if (annotations.isNotEmpty() || Types.getRawType(type) != List::class.java) return null
        val elementType = Types.collectionElementType(type, List::class.java)
        val rawElement = Types.getRawType(elementType)
        val expectedKey = supportedKeysByElementClass[rawElement] ?: return null
        val listDelegate: JsonAdapter<List<Any?>> = moshi.nextAdapter(this, type, annotations)

        return object : JsonAdapter<List<Any?>>() {
            override fun fromJson(reader: JsonReader): List<Any?>? {
                return when (reader.peek()) {
                    JsonReader.Token.NULL -> {
                        reader.nextNull<Unit>()
                        null
                    }
                    JsonReader.Token.BEGIN_ARRAY -> listDelegate.fromJson(reader)
                    JsonReader.Token.BEGIN_OBJECT -> {
                        var extracted: List<Any?>? = null
                        reader.beginObject()
                        while (reader.hasNext()) {
                            val key = reader.nextName()
                            if (key == expectedKey || key == "items" || key == "data") {
                                if (reader.peek() == JsonReader.Token.BEGIN_ARRAY) {
                                    extracted = listDelegate.fromJson(reader)
                                } else {
                                    reader.skipValue()
                                }
                            } else {
                                reader.skipValue()
                            }
                        }
                        reader.endObject()
                        extracted ?: emptyList()
                    }
                    else -> {
                        reader.skipValue()
                        emptyList()
                    }
                }
            }

            override fun toJson(writer: JsonWriter, value: List<Any?>?) {
                listDelegate.toJson(writer, value)
            }
        }
    }
}

/**
 * Tolerant adapter for List<String> fields (such as FraudFlagItem.rule_triggers or
 * GuidanceArticle.steps) that may receive either JSON strings or JSON objects
 * (e.g., { "rule": "...", "weight": 45, "detail": "..." }).
 */
object FlexibleStringListAdapterFactory : JsonAdapter.Factory {
    override fun create(type: Type, annotations: MutableSet<out Annotation>, moshi: Moshi): JsonAdapter<*>? {
        if (annotations.isNotEmpty()) return null
        val raw = Types.getRawType(type)
        if (raw != List::class.java && raw != MutableList::class.java) return null
        val elementType = Types.collectionElementType(type, List::class.java)
        if (Types.getRawType(elementType) != String::class.java) return null

        val listDelegate: JsonAdapter<List<String>> = moshi.nextAdapter(this, type, annotations)
        return object : JsonAdapter<List<String>>() {
            override fun fromJson(reader: JsonReader): List<String>? {
                return when (reader.peek()) {
                    JsonReader.Token.NULL -> {
                        reader.nextNull<Unit>()
                        null
                    }
                    JsonReader.Token.BEGIN_ARRAY -> {
                        val result = mutableListOf<String>()
                        reader.beginArray()
                        while (reader.hasNext()) {
                            readElementAsString(reader)?.takeIf { it.isNotBlank() }?.let { result.add(it) }
                        }
                        reader.endArray()
                        result
                    }
                    JsonReader.Token.BEGIN_OBJECT -> {
                        readObjectSummary(reader)?.takeIf { it.isNotBlank() }?.let { listOf(it) } ?: emptyList()
                    }
                    JsonReader.Token.STRING -> listOf(reader.nextString())
                    else -> {
                        reader.skipValue()
                        emptyList()
                    }
                }
            }

            override fun toJson(writer: JsonWriter, value: List<String>?) {
                listDelegate.toJson(writer, value)
            }

            private fun readElementAsString(reader: JsonReader): String? {
                return when (reader.peek()) {
                    JsonReader.Token.NULL -> {
                        reader.nextNull<Unit>()
                        null
                    }
                    JsonReader.Token.STRING -> reader.nextString()
                    JsonReader.Token.NUMBER -> reader.nextString()
                    JsonReader.Token.BOOLEAN -> reader.nextBoolean().toString()
                    JsonReader.Token.BEGIN_OBJECT -> readObjectSummary(reader)
                    else -> {
                        reader.skipValue()
                        null
                    }
                }
            }

            private fun readObjectSummary(reader: JsonReader): String? {
                val rawMap = linkedMapOf<String, String>()
                reader.beginObject()
                while (reader.hasNext()) {
                    val key = reader.nextName()
                    val valStr = when (reader.peek()) {
                        JsonReader.Token.STRING -> reader.nextString()
                        JsonReader.Token.NUMBER -> reader.nextString()
                        JsonReader.Token.BOOLEAN -> reader.nextBoolean().toString()
                        JsonReader.Token.NULL -> {
                            reader.nextNull<Unit>()
                            null
                        }
                        else -> {
                            reader.skipValue()
                            null
                        }
                    }
                    if (!valStr.isNullOrBlank()) {
                        rawMap[key] = valStr
                    }
                }
                reader.endObject()
                if (rawMap.isEmpty()) return null

                val rule = rawMap["rule"]
                val detail = rawMap["detail"] ?: rawMap["description"] ?: rawMap["description_en"]
                if (rule != null || detail != null) {
                    val weight = rawMap["weight"]?.let { " ($it pts)" }.orEmpty()
                    return listOfNotNull(rule?.let { "$it$weight" }, detail).joinToString(": ")
                }

                val stage = rawMap["stage"] ?: rawMap["step"] ?: rawMap["title"] ?: rawMap["name"]
                if (stage != null) {
                    val desc = rawMap["description_en"] ?: rawMap["description"] ?: rawMap["details"]
                    return listOfNotNull(stage, desc).joinToString(": ")
                }

                return rawMap.values.joinToString(" • ")
            }
        }
    }
}
