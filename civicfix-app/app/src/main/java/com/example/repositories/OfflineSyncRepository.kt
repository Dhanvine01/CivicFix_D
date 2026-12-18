package com.example.repositories

import com.example.models.Issue
import com.example.models.OfflineComplaintDraft
import com.example.models.OfflineDraftStatus
import com.example.network.ApiResult
import com.example.utils.OfflineDraftStore
import com.example.utils.ValidationUtils
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.Locale

import com.example.network.ApiClient
import com.example.network.safeApiCall
import com.example.utils.SessionManager

data class OfflineSyncItemResult(
    val clientRequestId: String,
    val success: Boolean,
    val submittedIssue: Issue? = null,
    val errorMessage: String? = null,
    val skippedAlreadySubmitted: Boolean = false,
    val idempotentReplay: Boolean = false
)

data class OfflineSyncBatchResult(
    val attempted: Int,
    val succeeded: Int,
    val failed: Int,
    val skipped: Int,
    val results: List<OfflineSyncItemResult>
)

interface OfflineIssueSubmitter {
    suspend fun submitDraft(draft: OfflineComplaintDraft): ApiResult<Issue>
}

class RealOfflineIssueSubmitter(
    private val sessionManager: SessionManager = ApiClient.getSessionManager()
) : OfflineIssueSubmitter {
    override suspend fun submitDraft(draft: OfflineComplaintDraft): ApiResult<Issue> {
        val plainText = "text/plain".toMediaType()
        val photoFile = draft.localPhotoPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        val imagePart = photoFile?.let { file ->
            MultipartBody.Part.createFormData(
                name = "image",
                filename = file.name,
                body = file.asRequestBody("image/jpeg".toMediaType())
            )
        }
        val syncResult = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().syncOfflineIssue(
                clientSyncId = draft.clientRequestId.toRequestBody(plainText),
                capturedOfflineAt = draft.createdAtIso.takeIf { it.isNotBlank() }?.toRequestBody(plainText),
                categoryId = draft.categoryId.toString().toRequestBody(plainText),
                title = draft.title.trim().toRequestBody(plainText),
                description = draft.description.trim().toRequestBody(plainText),
                latitude = String.format(Locale.US, "%.6f", draft.latitude).toRequestBody(plainText),
                longitude = String.format(Locale.US, "%.6f", draft.longitude).toRequestBody(plainText),
                address = draft.address.trim().toRequestBody(plainText),
                image = imagePart,
                locality = draft.locality?.trim()?.takeIf { it.isNotEmpty() }?.toRequestBody(plainText),
                isPublic = draft.isPublic.toString().toRequestBody(plainText),
                aiAnalysisId = draft.aiAnalysisId?.toString()?.toRequestBody(plainText),
                originalLanguage = draft.originalLanguage?.trim()?.takeIf { it.isNotEmpty() }?.toRequestBody(plainText),
                jurisdictionId = draft.jurisdictionId?.toString()?.toRequestBody(plainText),
                voiceDraftId = draft.voiceDraftId?.toString()?.toRequestBody(plainText)
            )
        }
        return when (syncResult) {
            is ApiResult.Success -> {
                val resolved = syncResult.data.resolveIssue()
                if (resolved != null) {
                    ApiResult.Success(
                        data = resolved,
                        message = syncResult.message,
                        meta = syncResult.meta
                    )
                } else {
                    ApiResult.Error(
                        message = "Offline sync succeeded without a complaint record.",
                        httpStatus = 500
                    )
                }
            }
            is ApiResult.Error -> syncResult
        }
    }
}

/**
 * Feature 13: Single-flight Offline Complaint Sync Manager.
 * Guarantees:
 * - Never marks a draft SUBMITTED unless the backend confirms HTTP 2xx success.
 * - Never double-submits an already-SUBMITTED or currently-SYNCING draft (protected by Mutex).
 * - Preserves failed drafts with real server/network error messages for retry.
 */
class OfflineSyncRepository(
    private val draftStore: OfflineDraftStore,
    private val submitter: OfflineIssueSubmitter = RealOfflineIssueSubmitter()
) {
    private val syncMutex = Mutex()

    suspend fun syncSingleDraft(clientRequestId: String): OfflineSyncItemResult = syncMutex.withLock {
        syncSingleLocked(clientRequestId)
    }

    suspend fun syncAllPending(): OfflineSyncBatchResult = syncMutex.withLock {
        draftStore.recoverInterruptedSyncs()
        val syncable = draftStore.getAllDrafts().filter { it.isSyncable }
        val results = mutableListOf<OfflineSyncItemResult>()
        var succeeded = 0
        var failed = 0
        var skipped = 0

        for (draft in syncable) {
            val res = syncSingleLocked(draft.clientRequestId)
            results += res
            when {
                res.skippedAlreadySubmitted -> skipped++
                res.success -> succeeded++
                else -> failed++
            }
        }
        OfflineSyncBatchResult(
            attempted = syncable.size,
            succeeded = succeeded,
            failed = failed,
            skipped = skipped,
            results = results
        )
    }

    private suspend fun syncSingleLocked(clientRequestId: String): OfflineSyncItemResult {
        val draft = draftStore.getById(clientRequestId)
            ?: return OfflineSyncItemResult(
                clientRequestId = clientRequestId,
                success = false,
                errorMessage = "Draft not found."
            )

        if (draft.parsedStatus == OfflineDraftStatus.SUBMITTED) {
            return OfflineSyncItemResult(
                clientRequestId = clientRequestId,
                success = true,
                skippedAlreadySubmitted = true
            )
        }

        if (draft.parsedStatus == OfflineDraftStatus.SYNCING) {
            return OfflineSyncItemResult(
                clientRequestId = clientRequestId,
                success = false,
                errorMessage = "Draft is already syncing."
            )
        }

        // Re-validate locally before network call to avoid bad payloads
        val validationError = validateDraftForSubmission(draft)
        if (validationError != null) {
            draftStore.updateStatus(
                clientRequestId = clientRequestId,
                status = OfflineDraftStatus.FAILED,
                lastError = validationError,
                markAttempted = true
            )
            return OfflineSyncItemResult(
                clientRequestId = clientRequestId,
                success = false,
                errorMessage = validationError
            )
        }

        draftStore.updateStatus(
            clientRequestId = clientRequestId,
            status = OfflineDraftStatus.SYNCING,
            lastError = null,
            markAttempted = true
        )

        return when (val result = submitter.submitDraft(draft)) {
            is ApiResult.Success -> {
                draftStore.updateStatus(
                    clientRequestId = clientRequestId,
                    status = OfflineDraftStatus.SUBMITTED,
                    lastError = null,
                    submittedIssueId = result.data.id,
                    submittedReference = result.data.complaintReference,
                    markAttempted = true
                )
                OfflineSyncItemResult(
                    clientRequestId = clientRequestId,
                    success = true,
                    submittedIssue = result.data,
                    idempotentReplay = result.data.idempotentReplay
                )
            }
            is ApiResult.Error -> {
                draftStore.updateStatus(
                    clientRequestId = clientRequestId,
                    status = OfflineDraftStatus.FAILED,
                    lastError = result.message,
                    markAttempted = true
                )
                OfflineSyncItemResult(
                    clientRequestId = clientRequestId,
                    success = false,
                    errorMessage = result.message
                )
            }
        }
    }

    companion object {
        fun validateDraftForSubmission(draft: OfflineComplaintDraft): String? {
            if (draft.categoryId <= 0) return "Category is missing. Open the draft to select a category."
            if (!ValidationUtils.isValidIssueTitle(draft.title)) return "Title must be between 5 and 200 characters."
            if (!ValidationUtils.isValidIssueDescription(draft.description)) return "Description must be between 10 and 5000 characters."
            if (!ValidationUtils.isValidCoordinates(draft.latitude, draft.longitude)) return "Valid GPS coordinates are required."
            if (!ValidationUtils.isValidAddress(draft.address)) return "Address must be between 3 and 500 characters."
            return null
        }
    }
}
