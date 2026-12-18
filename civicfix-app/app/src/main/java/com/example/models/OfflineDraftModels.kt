package com.example.models

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

/**
 * Feature 13: Offline Complaint Draft & Sync Queue models.
 * Persisted locally in EncryptedSharedPreferences with a unique UUID clientRequestId
 * and explicit sync status so drafts survive restarts without losing user work.
 */
enum class OfflineDraftStatus {
    DRAFT,
    PENDING_SYNC,
    SYNCING,
    SUBMITTED,
    FAILED
}

@JsonClass(generateAdapter = true)
data class OfflineComplaintDraft(
    @Json(name = "client_request_id") val clientRequestId: String,
    @Json(name = "category_id") val categoryId: Int,
    @Json(name = "category_name") val categoryName: String = "",
    @Json(name = "title") val title: String,
    @Json(name = "description") val description: String,
    @Json(name = "latitude") val latitude: Double,
    @Json(name = "longitude") val longitude: Double,
    @Json(name = "address") val address: String,
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "is_public") val isPublic: Boolean = true,
    @Json(name = "local_photo_path") val localPhotoPath: String? = null,
    @Json(name = "ai_analysis_id") val aiAnalysisId: Int? = null,
    @Json(name = "status") val status: String = OfflineDraftStatus.PENDING_SYNC.name,
    @Json(name = "created_at_iso") val createdAtIso: String,
    @Json(name = "updated_at_iso") val updatedAtIso: String,
    @Json(name = "last_attempt_at_iso") val lastAttemptAtIso: String? = null,
    @Json(name = "last_error") val lastError: String? = null,
    @Json(name = "submitted_issue_id") val submittedIssueId: Int? = null,
    @Json(name = "submitted_reference") val submittedReference: String? = null,
    @Json(name = "original_language") val originalLanguage: String? = null,
    @Json(name = "jurisdiction_id") val jurisdictionId: Int? = null,
    @Json(name = "voice_draft_id") val voiceDraftId: Int? = null
) {
    val parsedStatus: OfflineDraftStatus
        get() = runCatching { OfflineDraftStatus.valueOf(status) }
            .getOrDefault(OfflineDraftStatus.PENDING_SYNC)

    val isSyncable: Boolean
        get() = parsedStatus == OfflineDraftStatus.DRAFT ||
            parsedStatus == OfflineDraftStatus.PENDING_SYNC ||
            parsedStatus == OfflineDraftStatus.FAILED
}

@JsonClass(generateAdapter = true)
data class OfflineDraftEnvelope(
    @Json(name = "drafts") val drafts: List<OfflineComplaintDraft> = emptyList()
)
