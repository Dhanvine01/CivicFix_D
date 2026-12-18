package com.example.viewmodels

import android.app.Application
import android.location.Address
import android.location.Geocoder
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.models.AiAnalysisResult
import com.example.models.Category
import com.example.models.DuplicateSuggestion
import com.example.models.Issue
import com.example.models.JurisdictionItem
import com.example.models.TranslatePreviewData
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.repositories.AiRepository
import com.example.repositories.IssueRepository
import com.example.repositories.V3CivicRepository
import com.example.utils.DuplicateCheckCoordinator
import com.example.utils.ImageCompressor
import com.example.utils.ValidationUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume

sealed class CategoriesUiState {
    data object Loading : CategoriesUiState()
    data class Success(val categories: List<Category>) : CategoriesUiState()
    data class Error(val message: String, val isNetworkError: Boolean = false) : CategoriesUiState()
}

sealed class PhotoAttachmentState {
    data object Empty : PhotoAttachmentState()
    data object Compressing : PhotoAttachmentState()
    data class Ready(
        val file: File,
        val sizeBytes: Long,
        val formattedSize: String
    ) : PhotoAttachmentState()
    data class Error(val message: String) : PhotoAttachmentState()
}

sealed class AiAnalysisUiState {
    data object Idle : AiAnalysisUiState()
    data object Analyzing : AiAnalysisUiState()
    data class Suggestion(
        val result: AiAnalysisResult,
        val accepted: Boolean = false,
        val dismissed: Boolean = false
    ) : AiAnalysisUiState()
    data class NonCivic(
        val result: AiAnalysisResult,
        val warningMessage: String
    ) : AiAnalysisUiState()
    data class Unavailable(val message: String) : AiAnalysisUiState()
    data class Error(val message: String) : AiAnalysisUiState()
}

sealed class DuplicateCheckUiState {
    data object Idle : DuplicateCheckUiState()
    data object Checking : DuplicateCheckUiState()
    data class Found(
        val candidates: List<DuplicateSuggestion>,
        val supportedIds: Set<Int> = emptySet(),
        val supportingId: Int? = null,
        val continuedAsNew: Boolean = false
    ) : DuplicateCheckUiState()
    data object None : DuplicateCheckUiState()
    data class Error(val message: String) : DuplicateCheckUiState()
}

sealed class LocationCaptureState {
    data object Idle : LocationCaptureState()
    data object Capturing : LocationCaptureState()
    data class Captured(
        val latitude: Double,
        val longitude: Double,
        val accuracyMeters: Int?,
        val detectedAddress: String?,
        val detectedLocality: String? = null,
        val isFromMap: Boolean = false
    ) : LocationCaptureState()
    data class PermissionDenied(val permanentlyDenied: Boolean) : LocationCaptureState()
    data object LocationDisabled : LocationCaptureState()
    data class Error(val message: String) : LocationCaptureState()
}

sealed class JurisdictionUiState {
    data object Idle : JurisdictionUiState()
    data object Detecting : JurisdictionUiState()
    data class Detected(
        val jurisdiction: JurisdictionItem,
        val available: List<JurisdictionItem>,
        val manuallySelected: Boolean = false
    ) : JurisdictionUiState()
    data class Unconfigured(val message: String?) : JurisdictionUiState()
    data class NotMatched(
        val available: List<JurisdictionItem>,
        val message: String?
    ) : JurisdictionUiState()
    data class Error(val message: String) : JurisdictionUiState()
}

sealed class TranslationPreviewUiState {
    data object Idle : TranslationPreviewUiState()
    data object Loading : TranslationPreviewUiState()
    data class Ready(val preview: TranslatePreviewData) : TranslationPreviewUiState()
    data class Error(val message: String) : TranslationPreviewUiState()
}

sealed class SubmitIssueUiState {
    data object Idle : SubmitIssueUiState()
    data object Submitting : SubmitIssueUiState()
    data class Success(val issue: Issue) : SubmitIssueUiState()
    data class Error(val message: String, val isNetworkError: Boolean = false) : SubmitIssueUiState()
}

/**
 * ViewModel for ReportIssueActivity.
 * Preserves Phase 1 camera/gallery compression and GPS capture, and adds V2:
 * - Feature 1: Server-side Gemini AI photo issue detection with manual fallback & confirmation.
 * - Feature 2: Geospatial + category duplicate check with "Support Existing" (never auto-merges).
 * - Optional locality & public visibility fields.
 */
class ReportIssueViewModel(application: Application) : AndroidViewModel(application) {

    private val issueRepository = IssueRepository()
    private val aiRepository = AiRepository()
    private val v3Repository = V3CivicRepository()

    private val _categoriesState = MutableStateFlow<CategoriesUiState>(CategoriesUiState.Loading)
    val categoriesState: StateFlow<CategoriesUiState> = _categoriesState.asStateFlow()

    private val _selectedCategoryId = MutableStateFlow<Int?>(null)
    val selectedCategoryId: StateFlow<Int?> = _selectedCategoryId.asStateFlow()

    private val _photoState = MutableStateFlow<PhotoAttachmentState>(PhotoAttachmentState.Empty)
    val photoState: StateFlow<PhotoAttachmentState> = _photoState.asStateFlow()

    private val _aiState = MutableStateFlow<AiAnalysisUiState>(AiAnalysisUiState.Idle)
    val aiState: StateFlow<AiAnalysisUiState> = _aiState.asStateFlow()

    private val _duplicateState = MutableStateFlow<DuplicateCheckUiState>(DuplicateCheckUiState.Idle)
    val duplicateState: StateFlow<DuplicateCheckUiState> = _duplicateState.asStateFlow()

    private val _locationState = MutableStateFlow<LocationCaptureState>(LocationCaptureState.Idle)
    val locationState: StateFlow<LocationCaptureState> = _locationState.asStateFlow()

    private val _jurisdictionState = MutableStateFlow<JurisdictionUiState>(JurisdictionUiState.Idle)
    val jurisdictionState: StateFlow<JurisdictionUiState> = _jurisdictionState.asStateFlow()

    private val _translationPreviewState = MutableStateFlow<TranslationPreviewUiState>(TranslationPreviewUiState.Idle)
    val translationPreviewState: StateFlow<TranslationPreviewUiState> = _translationPreviewState.asStateFlow()

    private val _submitState = MutableStateFlow<SubmitIssueUiState>(SubmitIssueUiState.Idle)
    val submitState: StateFlow<SubmitIssueUiState> = _submitState.asStateFlow()

    private var photoCompressionJob: Job? = null
    private var aiAnalysisJob: Job? = null
    private var jurisdictionJob: Job? = null
    private var submissionInFlight = false
    private var activeAiAnalysisId: Int? = null
    private var aiSuggestedCategoryId: Int? = null
    private var aiDecisionSent: Boolean = false
    private var selectedJurisdictionId: Int? = null
    private var cachedJurisdictions: List<JurisdictionItem> = emptyList()
    private var activeVoiceDraftId: Int? = null

    private val duplicateCheckCoordinator = DuplicateCheckCoordinator(
        scope = viewModelScope,
        fetcher = { query ->
            issueRepository.checkDuplicates(
                latitude = query.latitude,
                longitude = query.longitude,
                categoryId = query.categoryId,
                title = query.normalizedTitle,
                description = query.normalizedDescription,
                locality = query.normalizedLocality
            )
        },
        onStateChanged = { state ->
            _duplicateState.value = state
        }
    )

    var hasSubmittedAnyIssue: Boolean = false
        private set

    init {
        loadCategories()
    }

    fun loadCategories() {
        _categoriesState.value = CategoriesUiState.Loading
        viewModelScope.launch {
            when (val res = issueRepository.getCategories()) {
                is ApiResult.Success -> {
                    val active = res.data.filter { it.isActive }
                    if (active.isEmpty()) {
                        _categoriesState.value = CategoriesUiState.Error(
                            message = "No active civic categories were returned by the server. Ensure database seed data is loaded.",
                            isNetworkError = false
                        )
                    } else {
                        _categoriesState.value = CategoriesUiState.Success(active)
                    }
                }
                is ApiResult.Error -> {
                    _categoriesState.value = CategoriesUiState.Error(
                        message = res.message,
                        isNetworkError = res.isNetworkError
                    )
                }
            }
        }
    }

    fun selectCategory(categoryId: Int) {
        _selectedCategoryId.value = categoryId
        duplicateCheckCoordinator.onCategorySelected(categoryId)
    }

    fun getSelectedCategoryName(): String {
        val selectedId = _selectedCategoryId.value ?: return ""
        val cats = (_categoriesState.value as? CategoriesUiState.Success)?.categories.orEmpty()
        return cats.firstOrNull { it.id == selectedId }?.displayName.orEmpty()
    }

    fun getActiveAiAnalysisId(): Int? = activeAiAnalysisId
    fun getSelectedJurisdictionId(): Int? = selectedJurisdictionId
    fun getActiveVoiceDraftId(): Int? = activeVoiceDraftId
    fun setRestoredV3Metadata(jurisdictionId: Int?, voiceDraftId: Int?) {
        if (jurisdictionId != null && jurisdictionId > 0) {
            selectedJurisdictionId = jurisdictionId
        }
        if (voiceDraftId != null && voiceDraftId > 0) {
            activeVoiceDraftId = voiceDraftId
        }
    }

    fun onTitleChanged(rawTitle: String) {
        duplicateCheckCoordinator.onTitleChanged(rawTitle)
    }

    fun onDescriptionChanged(rawDescription: String) {
        duplicateCheckCoordinator.onDescriptionChanged(rawDescription)
    }

    fun onLocalityChanged(rawLocality: String) {
        duplicateCheckCoordinator.onLocalityChanged(rawLocality)
    }

    // -------------------------------------------------------------------------
    // Feature 11: Translation Preview & Feature 12: Voice Drafts
    // -------------------------------------------------------------------------

    fun requestTranslationPreview(title: String, description: String, sourceLanguage: String) {
        val cleanTitle = title.trim()
        val cleanDesc = description.trim()
        if (cleanTitle.isEmpty() && cleanDesc.isEmpty()) {
            _translationPreviewState.value = TranslationPreviewUiState.Error(
                "Enter a title or description first to preview translation."
            )
            return
        }
        _translationPreviewState.value = TranslationPreviewUiState.Loading
        val targetLang = if (sourceLanguage.lowercase(Locale.US) == "kn") "en" else "kn"
        viewModelScope.launch {
            when (
                val res = v3Repository.previewTranslation(
                    title = cleanTitle.takeIf { it.isNotEmpty() },
                    description = cleanDesc.takeIf { it.isNotEmpty() },
                    sourceLanguage = sourceLanguage,
                    targetLanguage = targetLang
                )
            ) {
                is ApiResult.Success -> _translationPreviewState.value = TranslationPreviewUiState.Ready(res.data)
                is ApiResult.Error -> _translationPreviewState.value = TranslationPreviewUiState.Error(res.message)
            }
        }
    }

    fun clearTranslationPreview() {
        _translationPreviewState.value = TranslationPreviewUiState.Idle
    }

    fun recordVoiceTranscriptBestEffort(language: String, spoken: String, currentTitle: String, currentDescription: String) {
        val cleanSpoken = spoken.trim()
        if (cleanSpoken.isEmpty()) return
        val langCode = if (language.startsWith("kn", ignoreCase = true)) "kn" else "en"
        viewModelScope.launch {
            val existingId = activeVoiceDraftId
            if (existingId != null && existingId > 0) {
                v3Repository.updateVoiceDraft(
                    id = existingId,
                    transcriptText = cleanSpoken,
                    title = currentTitle.takeIf { it.isNotBlank() },
                    description = currentDescription.takeIf { it.isNotBlank() },
                    reviewed = true
                )
            } else {
                when (
                    val created = v3Repository.createVoiceDraft(
                        language = langCode,
                        transcriptText = cleanSpoken,
                        rawTranscript = cleanSpoken,
                        title = currentTitle.takeIf { it.isNotBlank() },
                        description = currentDescription.takeIf { it.isNotBlank() }
                    )
                ) {
                    is ApiResult.Success -> {
                        if (created.data.id > 0) activeVoiceDraftId = created.data.id
                    }
                    is ApiResult.Error -> Unit // Non-blocking: local transcription still works offline
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Feature 14: Smart Jurisdiction Detection & Manual Selection
    // -------------------------------------------------------------------------

    fun detectJurisdictionForCoordinates(latitude: Double, longitude: Double) {
        jurisdictionJob?.cancel()
        _jurisdictionState.value = JurisdictionUiState.Detecting
        jurisdictionJob = viewModelScope.launch {
            if (cachedJurisdictions.isEmpty()) {
                val listRes = v3Repository.getJurisdictions(includeInactive = false)
                if (listRes is ApiResult.Success) {
                    cachedJurisdictions = listRes.data.effectiveItems.filter { it.isActive }
                }
            }
            when (val res = v3Repository.detectJurisdiction(latitude, longitude)) {
                is ApiResult.Success -> {
                    val data = res.data
                    val available = if (data.availableJurisdictions.isNotEmpty()) {
                        data.availableJurisdictions
                    } else {
                        cachedJurisdictions
                    }
                    if (available.isNotEmpty()) cachedJurisdictions = available

                    val matched = data.jurisdiction
                    when {
                        matched != null && matched.id > 0 -> {
                            selectedJurisdictionId = matched.id
                            _jurisdictionState.value = JurisdictionUiState.Detected(
                                jurisdiction = matched,
                                available = available,
                                manuallySelected = false
                            )
                        }
                        data.unconfiguredWardData || data.wardBoundariesConfigured == false ||
                            data.status.equals("unconfigured_ward_data", ignoreCase = true) ||
                            available.isEmpty() -> {
                            selectedJurisdictionId = null
                            _jurisdictionState.value = JurisdictionUiState.Unconfigured(data.message)
                        }
                        else -> {
                            selectedJurisdictionId = null
                            _jurisdictionState.value = JurisdictionUiState.NotMatched(
                                available = available,
                                message = data.message
                            )
                        }
                    }
                }
                is ApiResult.Error -> {
                    _jurisdictionState.value = JurisdictionUiState.Error(res.message)
                }
            }
        }
    }

    fun selectJurisdictionManually(item: JurisdictionItem?) {
        if (item == null) {
            selectedJurisdictionId = null
            _jurisdictionState.value = if (cachedJurisdictions.isEmpty()) {
                JurisdictionUiState.Unconfigured(null)
            } else {
                JurisdictionUiState.NotMatched(cachedJurisdictions, null)
            }
            return
        }
        selectedJurisdictionId = item.id
        _jurisdictionState.value = JurisdictionUiState.Detected(
            jurisdiction = item,
            available = cachedJurisdictions,
            manuallySelected = true
        )
    }

    fun getAvailableJurisdictions(): List<JurisdictionItem> = cachedJurisdictions

    // -------------------------------------------------------------------------
    // Phase 1 Preserved Image Compression
    // -------------------------------------------------------------------------

    fun processSelectedImage(uri: Uri) {
        photoCompressionJob?.cancel()
        cleanupCurrentCompressedFile()
        resetAiAnalysisState()
        _photoState.value = PhotoAttachmentState.Compressing
        photoCompressionJob = viewModelScope.launch {
            try {
                val compressed = ImageCompressor.compressToJpeg(getApplication(), uri)
                _photoState.value = PhotoAttachmentState.Ready(
                    file = compressed.file,
                    sizeBytes = compressed.sizeBytes,
                    formattedSize = ImageCompressor.formatFileSize(compressed.sizeBytes)
                )
                analyzePhotoWithAi()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _photoState.value = PhotoAttachmentState.Error(
                    e.message ?: "Unable to read or process the selected image. Please choose another photo."
                )
            }
        }
    }

    fun processCapturedPhotoFile(cameraFile: File?, fallbackUri: Uri?) {
        photoCompressionJob?.cancel()
        cleanupCurrentCompressedFile()
        resetAiAnalysisState()
        _photoState.value = PhotoAttachmentState.Compressing
        photoCompressionJob = viewModelScope.launch {
            try {
                val compressed = when {
                    cameraFile != null && cameraFile.exists() && cameraFile.length() > 0L -> {
                        ImageCompressor.compressFileToJpeg(
                            context = getApplication(),
                            sourceFile = cameraFile,
                            deleteSourceAfter = true
                        )
                    }
                    fallbackUri != null -> {
                        runCatching { cameraFile?.delete() }
                        ImageCompressor.compressToJpeg(getApplication(), fallbackUri)
                    }
                    else -> {
                        runCatching { cameraFile?.delete() }
                        throw IllegalStateException("Camera did not save a photo. Please try taking the photo again.")
                    }
                }
                _photoState.value = PhotoAttachmentState.Ready(
                    file = compressed.file,
                    sizeBytes = compressed.sizeBytes,
                    formattedSize = ImageCompressor.formatFileSize(compressed.sizeBytes)
                )
                analyzePhotoWithAi()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                runCatching { cameraFile?.delete() }
                _photoState.value = PhotoAttachmentState.Error(
                    e.message ?: "Unable to process captured photo. Please try again."
                )
            }
        }
    }

    fun getReadyPhotoPath(): String? {
        val current = _photoState.value as? PhotoAttachmentState.Ready ?: return null
        return current.file.takeIf { it.exists() && it.length() > 0L }?.absolutePath
    }

    fun restoreReadyPhotoFromPath(path: String?) {
        if (path.isNullOrBlank()) return
        if (_photoState.value !is PhotoAttachmentState.Empty) return
        val file = File(path)
        if (ImageCompressor.isValidJpegFile(file)) {
            val size = file.length()
            _photoState.value = PhotoAttachmentState.Ready(
                file = file,
                sizeBytes = size,
                formattedSize = ImageCompressor.formatFileSize(size)
            )
        }
    }

    /**
     * Copies a persisted offline-draft photo into cache before loading into PhotoAttachmentState
     * so deleting/cleaning cache never deletes the offline draft's stored image copy.
     */
    fun restorePhotoCopyFromDraft(draftPhotoPath: String?) {
        if (draftPhotoPath.isNullOrBlank()) return
        val source = File(draftPhotoPath)
        if (!source.exists() || source.length() <= 0L) return
        viewModelScope.launch {
            val workingCopy = withContext(Dispatchers.IO) {
                runCatching {
                    val dest = File(
                        getApplication<Application>().cacheDir,
                        "draft_edit_${System.currentTimeMillis()}.jpg"
                    )
                    source.copyTo(dest, overwrite = true)
                    dest
                }.getOrNull()
            }
            if (workingCopy != null && ImageCompressor.isValidJpegFile(workingCopy)) {
                val size = workingCopy.length()
                _photoState.value = PhotoAttachmentState.Ready(
                    file = workingCopy,
                    sizeBytes = size,
                    formattedSize = ImageCompressor.formatFileSize(size)
                )
                analyzePhotoWithAi()
            }
        }
    }

    fun removePhoto() {
        photoCompressionJob?.cancel()
        cleanupCurrentCompressedFile()
        resetAiAnalysisState()
        _photoState.value = PhotoAttachmentState.Empty
    }

    // -------------------------------------------------------------------------
    // Feature 1: Backend AI Photo Analysis
    // -------------------------------------------------------------------------

    fun analyzePhotoWithAi() {
        val ready = _photoState.value as? PhotoAttachmentState.Ready ?: return
        aiAnalysisJob?.cancel()
        _aiState.value = AiAnalysisUiState.Analyzing
        aiAnalysisJob = viewModelScope.launch {
            when (val res = aiRepository.analyzeImage(ready.file)) {
                is ApiResult.Success -> {
                    val data = res.data
                    val mapped = evaluateAiAnalysisOutcome(data)
                    when (mapped) {
                        is AiAnalysisUiState.Suggestion -> {
                            activeAiAnalysisId = data.effectiveAnalysisId
                            aiSuggestedCategoryId = data.suggestedCategoryId
                            aiDecisionSent = false
                        }
                        is AiAnalysisUiState.NonCivic -> {
                            activeAiAnalysisId = data.effectiveAnalysisId
                            aiSuggestedCategoryId = null
                            aiDecisionSent = false
                        }
                        else -> Unit
                    }
                    _aiState.value = mapped
                }
                is ApiResult.Error -> {
                    val code = res.code?.uppercase(Locale.US)
                    val friendly = when (code) {
                        "AI_NOT_CONFIGURED" -> "AI image analysis is not configured on the server. Select category manually."
                        "AI_INVALID_API_KEY" -> "AI service API key is invalid on the server. Select category manually."
                        "AI_QUOTA_EXCEEDED" -> "AI service quota exceeded temporarily. Select category manually."
                        "AI_MODEL_UNAVAILABLE" -> "AI model is currently unavailable. Select category manually."
                        else -> res.message
                    }
                    if (code != null && code.startsWith("AI_")) {
                        _aiState.value = AiAnalysisUiState.Unavailable(friendly)
                    } else {
                        _aiState.value = AiAnalysisUiState.Error(friendly)
                    }
                }
            }
        }
    }

    fun acceptAiSuggestion() {
        val current = _aiState.value as? AiAnalysisUiState.Suggestion ?: return
        val suggestedCatId = current.result.suggestedCategoryId
        if (suggestedCatId != null) {
            selectCategory(suggestedCatId)
        }
        _aiState.value = current.copy(accepted = true, dismissed = false)
        val analysisId = current.result.effectiveAnalysisId ?: return
        aiDecisionSent = true
        viewModelScope.launch {
            aiRepository.confirmAnalysis(
                analysisId = analysisId,
                action = "confirmed",
                finalCategoryId = suggestedCatId
            )
        }
    }

    fun dismissAiSuggestion() {
        val current = _aiState.value as? AiAnalysisUiState.Suggestion ?: return
        _aiState.value = current.copy(accepted = false, dismissed = true)
        val analysisId = current.result.effectiveAnalysisId ?: return
        aiDecisionSent = true
        viewModelScope.launch {
            aiRepository.confirmAnalysis(
                analysisId = analysisId,
                action = "dismissed",
                finalCategoryId = _selectedCategoryId.value
            )
        }
    }

    private fun resetAiAnalysisState() {
        aiAnalysisJob?.cancel()
        aiAnalysisJob = null
        activeAiAnalysisId = null
        aiSuggestedCategoryId = null
        aiDecisionSent = false
        _aiState.value = AiAnalysisUiState.Idle
    }

    // -------------------------------------------------------------------------
    // Feature 2: Duplicate Issue Detection (Never Auto-Merges)
    // -------------------------------------------------------------------------

    fun checkForDuplicates(title: String? = null) {
        duplicateCheckCoordinator.triggerImmediateCheck(titleOverride = title, force = true)
    }

    fun supportDuplicateCandidate(issueId: Int) {
        val current = _duplicateState.value as? DuplicateCheckUiState.Found ?: return
        if (current.supportingId != null || current.supportedIds.contains(issueId)) return
        duplicateCheckCoordinator.setSupportingCandidate(issueId)
        viewModelScope.launch {
            when (val res = issueRepository.supportIssue(issueId)) {
                is ApiResult.Success -> {
                    duplicateCheckCoordinator.markCandidateSupported(issueId, res.data.supporterCount)
                }
                is ApiResult.Error -> {
                    duplicateCheckCoordinator.setSupportingCandidate(null)
                }
            }
        }
    }

    fun continueAsNewReportDespiteDuplicates() {
        duplicateCheckCoordinator.markContinuedAsNew()
    }

    // -------------------------------------------------------------------------
    // GPS & Reverse Geocoding
    // -------------------------------------------------------------------------

    fun onLocationCapturing() {
        _locationState.value = LocationCaptureState.Capturing
    }

    fun onLocationPermissionDenied(permanentlyDenied: Boolean) {
        if (_locationState.value !is LocationCaptureState.Captured) {
            _locationState.value = LocationCaptureState.PermissionDenied(permanentlyDenied)
        }
    }

    fun onLocationServicesDisabled() {
        if (_locationState.value !is LocationCaptureState.Captured) {
            _locationState.value = LocationCaptureState.LocationDisabled
        }
    }

    fun onLocationCaptureError(message: String) {
        if (_locationState.value !is LocationCaptureState.Captured) {
            _locationState.value = LocationCaptureState.Error(message)
        }
    }

    fun onCoordinatesCaptured(
        latitude: Double,
        longitude: Double,
        accuracyMeters: Int? = null,
        isFromMap: Boolean = false
    ) {
        if (!ValidationUtils.isValidCoordinates(latitude, longitude)) {
            onLocationCaptureError("Received invalid GPS coordinates. Please retry GPS capture.")
            return
        }

        _locationState.value = LocationCaptureState.Captured(
            latitude = latitude,
            longitude = longitude,
            accuracyMeters = accuracyMeters,
            detectedAddress = null,
            detectedLocality = null,
            isFromMap = isFromMap
        )

        duplicateCheckCoordinator.onCoordinatesUpdated(latitude, longitude)
        detectJurisdictionForCoordinates(latitude, longitude)

        viewModelScope.launch {
            val geocoded = reverseGeocodeBestEffort(latitude, longitude)
            val current = _locationState.value
            if (current is LocationCaptureState.Captured &&
                current.latitude == latitude &&
                current.longitude == longitude &&
                geocoded != null
            ) {
                _locationState.value = current.copy(
                    detectedAddress = geocoded.first,
                    detectedLocality = geocoded.second
                )
                geocoded.second?.takeIf { it.isNotBlank() }?.let {
                    duplicateCheckCoordinator.onLocalityChanged(it)
                }
            }
        }
    }

    fun hasValidCoordinates(): Boolean {
        val current = _locationState.value
        return current is LocationCaptureState.Captured &&
            ValidationUtils.isValidCoordinates(current.latitude, current.longitude)
    }

    // -------------------------------------------------------------------------
    // Submission (V2 Multipart with optional locality, is_public, ai_analysis_id)
    // -------------------------------------------------------------------------

    fun submitIssue(
        title: String,
        description: String,
        address: String,
        locality: String? = null,
        isPublic: Boolean = true,
        isAnonymous: Boolean = false
    ) {
        if (submissionInFlight || _submitState.value is SubmitIssueUiState.Submitting ||
            _submitState.value is SubmitIssueUiState.Success
        ) {
            return
        }

        when (val currentAiState = _aiState.value) {
            is AiAnalysisUiState.NonCivic -> {
                _submitState.value = SubmitIssueUiState.Error(
                    message = currentAiState.warningMessage,
                    isNetworkError = false
                )
                return
            }
            is AiAnalysisUiState.Analyzing -> {
                _submitState.value = SubmitIssueUiState.Error(
                    message = "Please wait for AI photo verification to finish before submitting.",
                    isNetworkError = false
                )
                return
            }
            else -> Unit
        }

        val categoryId = _selectedCategoryId.value ?: return
        val location = _locationState.value as? LocationCaptureState.Captured ?: return
        if (!ValidationUtils.isValidCoordinates(location.latitude, location.longitude)) return

        val trimmedTitle = title.trim()
        val trimmedDescription = description.trim()
        val trimmedAddress = address.trim()
        val trimmedLocality = locality?.trim()?.takeIf { it.isNotEmpty() }?.take(120)

        if (!ValidationUtils.isValidIssueTitle(trimmedTitle) ||
            !ValidationUtils.isValidIssueDescription(trimmedDescription) ||
            !ValidationUtils.isValidAddress(trimmedAddress)
        ) {
            return
        }

        submissionInFlight = true
        _submitState.value = SubmitIssueUiState.Submitting

        viewModelScope.launch {
            try {
                // If AI analysis was run and user selected a different category without confirming/dismissing,
                // record a "corrected" feedback event before submitting.
                val aiId = activeAiAnalysisId
                if (aiId != null && !aiDecisionSent) {
                    val action = if (aiSuggestedCategoryId == categoryId) "confirmed" else "corrected"
                    aiRepository.confirmAnalysis(aiId, action, categoryId)
                    aiDecisionSent = true
                }

                val textPlain = "text/plain".toMediaType()
                val categoryPart = categoryId.toString().toRequestBody(textPlain)
                val titlePart = trimmedTitle.toRequestBody(textPlain)
                val descriptionPart = trimmedDescription.toRequestBody(textPlain)
                val latitudePart = String.format(Locale.US, "%.7f", location.latitude)
                    .toRequestBody(textPlain)
                val longitudePart = String.format(Locale.US, "%.7f", location.longitude)
                    .toRequestBody(textPlain)
                val addressPart = trimmedAddress.toRequestBody(textPlain)
                val localityPart = trimmedLocality?.toRequestBody(textPlain)
                val isPublicPart = isPublic.toString().toRequestBody(textPlain)
                val isAnonymousPart = isAnonymous.toString().toRequestBody(textPlain)
                val aiAnalysisPart = aiId?.toString()?.toRequestBody(textPlain)
                val langCode = ApiClient.getSessionManager().getAppLanguage().takeIf { it.isNotBlank() } ?: "en"
                val originalLanguagePart = langCode.toRequestBody(textPlain)
                val voiceDraftIdPart = activeVoiceDraftId?.takeIf { it > 0 }?.toString()?.toRequestBody(textPlain)
                val jurisdictionIdPart = selectedJurisdictionId?.takeIf { it > 0 }?.toString()?.toRequestBody(textPlain)

                val imagePart = when (val photo = _photoState.value) {
                    is PhotoAttachmentState.Ready -> {
                        val file = photo.file
                        if (file.exists() && file.length() in 1..5_000_000L) {
                            val reqBody = file.asRequestBody("image/jpeg".toMediaType())
                            MultipartBody.Part.createFormData("image", file.name, reqBody)
                        } else {
                            null
                        }
                    }
                    else -> null
                }

                when (
                    val result = issueRepository.createIssue(
                        categoryId = categoryPart,
                        title = titlePart,
                        description = descriptionPart,
                        latitude = latitudePart,
                        longitude = longitudePart,
                        address = addressPart,
                        image = imagePart,
                        locality = localityPart,
                        isPublic = isPublicPart,
                        isAnonymous = isAnonymousPart,
                        aiAnalysisId = aiAnalysisPart,
                        originalLanguage = originalLanguagePart,
                        voiceDraftId = voiceDraftIdPart,
                        jurisdictionId = jurisdictionIdPart
                    )
                ) {
                    is ApiResult.Success -> {
                        hasSubmittedAnyIssue = true
                        cleanupCurrentCompressedFile()
                        _submitState.value = SubmitIssueUiState.Success(result.data)
                    }
                    is ApiResult.Error -> {
                        _submitState.value = SubmitIssueUiState.Error(
                            message = result.message,
                            isNetworkError = result.isNetworkError
                        )
                    }
                }
            } finally {
                submissionInFlight = false
            }
        }
    }

    fun clearSubmitError() {
        if (_submitState.value is SubmitIssueUiState.Error) {
            _submitState.value = SubmitIssueUiState.Idle
        }
    }

    fun resetForAnotherReport() {
        photoCompressionJob?.cancel()
        jurisdictionJob?.cancel()
        duplicateCheckCoordinator.reset()
        cleanupCurrentCompressedFile()
        resetAiAnalysisState()
        submissionInFlight = false
        selectedJurisdictionId = null
        activeVoiceDraftId = null
        _selectedCategoryId.value = null
        _photoState.value = PhotoAttachmentState.Empty
        _locationState.value = LocationCaptureState.Idle
        _jurisdictionState.value = JurisdictionUiState.Idle
        _translationPreviewState.value = TranslationPreviewUiState.Idle
        _submitState.value = SubmitIssueUiState.Idle
    }

    /**
     * Returns Pair(fullAddress, localityName) best-effort from Android Geocoder.
     */
    private suspend fun reverseGeocodeBestEffort(lat: Double, lng: Double): Pair<String?, String?>? =
        withContext(Dispatchers.IO) {
            try {
                if (!Geocoder.isPresent()) return@withContext null
                val geocoder = Geocoder(getApplication(), Locale.getDefault())
                val addresses: List<Address> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    suspendCancellableCoroutine { cont ->
                        geocoder.getFromLocation(lat, lng, 1) { list ->
                            if (cont.isActive) cont.resume(list)
                        }
                    }
                } else {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocation(lat, lng, 1).orEmpty()
                }
                val first = addresses.firstOrNull() ?: return@withContext null
                val locality = first.subLocality?.trim()?.takeIf { it.isNotEmpty() }
                    ?: first.locality?.trim()?.takeIf { it.isNotEmpty() }
                val fullLine = first.getAddressLine(0)?.trim()
                val address = if (!fullLine.isNullOrBlank()) {
                    fullLine.take(450)
                } else {
                    listOfNotNull(
                        first.featureName,
                        first.thoroughfare,
                        first.subLocality,
                        first.locality,
                        first.adminArea,
                        first.postalCode
                    )
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                        .joinToString(", ")
                        .take(450)
                        .takeIf { it.length >= 3 }
                }
                Pair(address, locality)
            } catch (_: Exception) {
                null
            }
        }

    private fun cleanupCurrentCompressedFile() {
        val current = _photoState.value
        if (current is PhotoAttachmentState.Ready) {
            runCatching { current.file.delete() }
        }
    }

    override fun onCleared() {
        photoCompressionJob?.cancel()
        aiAnalysisJob?.cancel()
        duplicateCheckCoordinator.cancel()
        cleanupCurrentCompressedFile()
        super.onCleared()
    }

    companion object {
        const val DEFAULT_NON_CIVIC_WARNING =
            "This photograph does not appear to show a civic issue. Please upload relevant evidence."

        fun evaluateAiAnalysisOutcome(data: AiAnalysisResult): AiAnalysisUiState {
            val code = data.reasonCode?.uppercase(Locale.US)
            if (!data.aiAvailable || data.fallbackToManual ||
                code in setOf("AI_NOT_CONFIGURED", "AI_INVALID_API_KEY", "AI_QUOTA_EXCEEDED", "AI_MODEL_UNAVAILABLE")
            ) {
                val fallbackMsg = when (code) {
                    "AI_NOT_CONFIGURED" -> "AI image analysis is not configured on the server (GEMINI_API_KEY missing). Select category manually."
                    "AI_INVALID_API_KEY" -> "AI service API key is invalid on the server. Select category manually."
                    "AI_QUOTA_EXCEEDED" -> "AI service quota exceeded temporarily. Select category manually."
                    "AI_MODEL_UNAVAILABLE" -> "AI model is currently unavailable. Select category manually."
                    else -> data.explanation?.takeIf { it.isNotBlank() }
                        ?: "AI analysis is currently unavailable. Please select a category manually."
                }
                return AiAnalysisUiState.Unavailable(fallbackMsg)
            }

            if (data.isConfidentNonCivic) {
                val warning = data.userWarning?.takeIf { it.isNotBlank() }
                    ?: DEFAULT_NON_CIVIC_WARNING
                return AiAnalysisUiState.NonCivic(result = data, warningMessage = warning)
            }

            return AiAnalysisUiState.Suggestion(result = data)
        }
    }
}
