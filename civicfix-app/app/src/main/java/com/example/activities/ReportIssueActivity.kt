package com.example.activities

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.provider.Settings
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.location.LocationManagerCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import coil.load
import coil.request.CachePolicy
import com.example.R
import com.example.adapters.CategoryAdapter
import com.example.databinding.ActivityReportIssueBinding
import com.example.models.Issue
import com.example.models.OfflineDraftStatus
import com.example.network.ApiClient
import com.example.network.SessionExpiryBus
import com.example.repositories.OfflineSyncRepository
import com.example.utils.DateFormatter
import com.example.utils.EdgeToEdgeHelper
import com.example.utils.ImageCompressor
import com.example.utils.LocaleHelper
import com.example.utils.MapsAvailability
import com.example.utils.OfflineDraftStore
import com.example.utils.StatusBadgeHelper
import com.example.utils.ValidationUtils
import com.example.utils.VoiceInputHelper
import com.example.viewmodels.AiAnalysisUiState
import com.example.viewmodels.CategoriesUiState
import com.example.viewmodels.DuplicateCheckUiState
import com.example.viewmodels.JurisdictionUiState
import com.example.viewmodels.LocationCaptureState
import com.example.viewmodels.PhotoAttachmentState
import com.example.viewmodels.ReportIssueViewModel
import com.example.viewmodels.SubmitIssueUiState
import com.example.viewmodels.TranslationPreviewUiState
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Phase 5: Report a Civic Issue screen.
 * Supports dynamic category icon selection, camera + zero-permission Android Photo Picker with
 * <5 MB EXIF-safe JPEG compression, strict real GPS capture via FusedLocationProviderClient
 * (plus interactive MapLibre + OpenStreetMap location fine-tuning), editable reverse-geocoded
 * address, duplicate-submission prevention, and a dedicated success screen with complaint reference.
 */
class ReportIssueActivity : AppCompatActivity() {

    private lateinit var binding: ActivityReportIssueBinding
    private val viewModel: ReportIssueViewModel by viewModels()

    private lateinit var categoryAdapter: CategoryAdapter
    private lateinit var fusedLocationClient: FusedLocationProviderClient

    private var pendingCameraFile: File? = null
    private var pendingCameraUri: Uri? = null
    private var gpsCancellationTokenSource: CancellationTokenSource? = null
    private var activeLocationCallback: LocationCallback? = null
    private var gpsTimeoutJob: Job? = null

    private var userManuallyEditedAddress = false
    private var lastAutoFilledAddress: String? = null
    private var lastCreatedIssue: Issue? = null

    // Feature 12: Voice Input (English & Kannada)
    private enum class VoiceTargetField { TITLE, DESCRIPTION }
    private var voiceInputHelper: VoiceInputHelper? = null
    private var activeVoiceTarget: VoiceTargetField = VoiceTargetField.DESCRIPTION
    private var activeVoiceLocaleTag: String = LocaleHelper.VOICE_ENGLISH

    // Feature 13: Offline Draft Persistence
    private lateinit var offlineDraftStore: OfflineDraftStore
    private var editingDraftId: String? = null

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startVoiceCapture(activeVoiceTarget)
        } else {
            binding.tvVoiceNotice.isVisible = true
            binding.tvVoiceNotice.setTextColor(ContextCompat.getColor(this, R.color.civic_error))
            binding.tvVoiceNotice.setText(R.string.voice_permission_denied)
        }
    }

    private val speechFallbackLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()?.trim().orEmpty()
            if (spoken.isNotEmpty()) {
                val targetEdit = when (activeVoiceTarget) {
                    VoiceTargetField.TITLE -> binding.etIssueTitle
                    VoiceTargetField.DESCRIPTION -> binding.etIssueDescription
                }
                val merged = VoiceInputHelper.mergeTranscript(targetEdit.text?.toString(), spoken)
                targetEdit.setText(merged)
                targetEdit.setSelection(merged.length)
                viewModel.recordVoiceTranscriptBestEffort(
                    language = activeVoiceLocaleTag,
                    spoken = spoken,
                    currentTitle = binding.etIssueTitle.text?.toString().orEmpty(),
                    currentDescription = binding.etIssueDescription.text?.toString().orEmpty()
                )
                binding.tvVoiceNotice.isVisible = true
                binding.tvVoiceNotice.setTextColor(ContextCompat.getColor(this, R.color.civic_teal_dark))
                binding.tvVoiceNotice.setText(R.string.voice_transcribed_notice)
            }
        }
    }

    // Primary zero-permission Android Photo Picker (Play Policy compliant)
    private val photoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            binding.layoutCameraPermissionBanner.isVisible = false
            viewModel.processSelectedImage(uri)
        }
    }

    // Zero-permission Storage Access Framework (SAF) fallback when OEM ROMs lack Photo Picker
    private val openDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            binding.layoutCameraPermissionBanner.isVisible = false
            runCatching {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            viewModel.processSelectedImage(uri)
        }
    }

    // Camera capture via FileProvider with direct local file validation & cleanup
    private val takePictureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val file = pendingCameraFile
        val uri = pendingCameraUri
        pendingCameraFile = null
        pendingCameraUri = null

        if (success) {
            if ((file != null && file.exists() && file.length() > 0L) || uri != null) {
                viewModel.processCapturedPhotoFile(cameraFile = file, fallbackUri = uri)
            } else {
                runCatching { file?.delete() }
                binding.tvPhotoError.isVisible = true
                binding.tvPhotoError.setText(R.string.report_photo_empty_capture)
            }
        } else {
            runCatching { file?.delete() }
        }
    }

    // Runtime Camera permission
    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            binding.layoutCameraPermissionBanner.isVisible = false
            launchCameraCapture()
        } else {
            binding.layoutCameraPermissionBanner.isVisible = true
        }
    }

    // Runtime Location permission
    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val fineGranted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarseGranted = results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (fineGranted || coarseGranted) {
            startGpsCapture()
        } else {
            val canAskAgain = ActivityCompat.shouldShowRequestPermissionRationale(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) || ActivityCompat.shouldShowRequestPermissionRationale(
                this,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
            viewModel.onLocationPermissionDenied(permanentlyDenied = !canAskAgain)
        }
    }

    // Optional Google Maps picker (only launched when MapsAvailability.isConfigured() == true)
    private val mapPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val data = result.data ?: return@registerForActivityResult
            val lat = data.getDoubleExtra(MapLocationPickerActivity.EXTRA_LATITUDE, Double.NaN)
            val lng = data.getDoubleExtra(MapLocationPickerActivity.EXTRA_LONGITUDE, Double.NaN)
            if (ValidationUtils.isValidCoordinates(lat, lng)) {
                viewModel.onCoordinatesCaptured(
                    latitude = lat,
                    longitude = lng,
                    accuracyMeters = null,
                    isFromMap = true
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        binding = ActivityReportIssueBinding.inflate(layoutInflater)
        setContentView(binding.root)

        EdgeToEdgeHelper.applySystemBarsPadding(
            binding.headerReportIssue,
            applyTop = true,
            applyBottom = false
        )
        EdgeToEdgeHelper.applySystemBarsPadding(
            binding.layoutFormBody,
            applyTop = false,
            applyBottom = true,
            includeIme = true
        )
        EdgeToEdgeHelper.applySystemBarsPadding(
            binding.layoutSuccessContent,
            applyTop = true,
            applyBottom = true
        )

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        offlineDraftStore = OfflineDraftStore.forContext(this)
        activeVoiceLocaleTag = LocaleHelper.getVoiceLocaleForAppLanguage(
            ApiClient.getSessionManager().getAppLanguage()
        )
        setupVoiceInputHelper()

        // Restore pending camera file/URI and already-compressed photo if Activity was recreated
        savedInstanceState?.let { state ->
            state.getString(STATE_PENDING_CAMERA_PATH)?.let { pendingCameraFile = File(it) }
            state.getString(STATE_PENDING_CAMERA_URI)?.let { pendingCameraUri = Uri.parse(it) }
            viewModel.restoreReadyPhotoFromPath(state.getString(STATE_READY_PHOTO_PATH))
            editingDraftId = state.getString(STATE_EDITING_DRAFT_ID)
        }

        setupCategoryGrid()
        setupTextListeners()
        setupClickListeners()
        setupBackNavigation()
        observeViewModel()
        observeSessionExpiry()

        if (savedInstanceState == null) {
            intent.getStringExtra(EXTRA_DRAFT_ID)?.let { loadOfflineDraftIntoForm(it) }
        }

        // Proactively request GPS only if permission is already granted and location is idle
        if (hasLocationPermission() && viewModel.locationState.value is LocationCaptureState.Idle) {
            startGpsCapture()
        }
    }

    override fun onResume() {
        super.onResume()
        val currentLocationState = viewModel.locationState.value
        val shouldRetryGps = currentLocationState is LocationCaptureState.LocationDisabled ||
            currentLocationState is LocationCaptureState.PermissionDenied
        if (shouldRetryGps && hasLocationPermission() && isDeviceLocationEnabled()) {
            startGpsCapture()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingCameraFile?.absolutePath?.let { outState.putString(STATE_PENDING_CAMERA_PATH, it) }
        pendingCameraUri?.toString()?.let { outState.putString(STATE_PENDING_CAMERA_URI, it) }
        viewModel.getReadyPhotoPath()?.let { outState.putString(STATE_READY_PHOTO_PATH, it) }
        editingDraftId?.let { outState.putString(STATE_EDITING_DRAFT_ID, it) }
    }

    override fun onDestroy() {
        voiceInputHelper?.destroy()
        voiceInputHelper = null
        cancelPendingGpsRequests()
        super.onDestroy()
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (viewModel.submitState.value is SubmitIssueUiState.Submitting) {
                    return
                }
                if (lastCreatedIssue != null || viewModel.hasSubmittedAnyIssue) {
                    finishWithCreatedIssue(openDetails = false)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun setupCategoryGrid() {
        categoryAdapter = CategoryAdapter { category ->
            if (viewModel.submitState.value is SubmitIssueUiState.Submitting) return@CategoryAdapter
            viewModel.selectCategory(category.id)
            binding.tvCategoryError.isVisible = false
            viewModel.clearSubmitError()
        }
        binding.rvCategories.apply {
            layoutManager = GridLayoutManager(this@ReportIssueActivity, 2)
            adapter = categoryAdapter
            setHasFixedSize(false)
        }
    }

    private fun setupTextListeners() {
        binding.etIssueTitle.doAfterTextChanged { editable ->
            binding.tilIssueTitle.error = null
            viewModel.clearSubmitError()
            viewModel.onTitleChanged(editable?.toString().orEmpty())
        }
        binding.etIssueDescription.doAfterTextChanged { editable ->
            binding.tilIssueDescription.error = null
            viewModel.clearSubmitError()
            viewModel.onDescriptionChanged(editable?.toString().orEmpty())
        }
        binding.etAddress.doAfterTextChanged { editable ->
            binding.tilAddress.error = null
            viewModel.clearSubmitError()
            val text = editable?.toString().orEmpty()
            if (text.isNotBlank() && text != lastAutoFilledAddress) {
                userManuallyEditedAddress = true
            }
        }
        binding.etLocality.doAfterTextChanged { editable ->
            viewModel.onLocalityChanged(editable?.toString().orEmpty())
        }
    }

    private fun setupClickListeners() {
        binding.btnReportBack.setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        binding.btnRetryCategories.setOnClickListener {
            viewModel.loadCategories()
        }

        // Photo capture & zero-permission Photo Picker
        binding.btnTakePhoto.setOnClickListener { requestCameraAndCapture() }
        binding.btnChoosePhoto.setOnClickListener { launchPhotoPicker() }
        binding.btnReplacePhoto.setOnClickListener { showReplacePhotoOptions() }
        binding.btnRemovePhoto.setOnClickListener { viewModel.removePhoto() }
        binding.btnCameraPermissionSettings.setOnClickListener { openAppSettings() }

        // Feature 1: AI Photo Detection
        binding.btnAnalyzePhotoAi.setOnClickListener { viewModel.analyzePhotoWithAi() }
        binding.btnAcceptAiSuggestion.setOnClickListener { viewModel.acceptAiSuggestion() }
        binding.btnDismissAiSuggestion.setOnClickListener { viewModel.dismissAiSuggestion() }
        binding.btnCorrectAiCategory.setOnClickListener {
            viewModel.dismissAiSuggestion()
            binding.scrollReportForm.smoothScrollTo(0, 0)
        }
        binding.btnNonCivicChangePhoto.setOnClickListener { showReplacePhotoOptions() }
        binding.btnNonCivicRemovePhoto.setOnClickListener { viewModel.removePhoto() }

        // Feature 12: Voice Input (English & Kannada — editable, never auto-submitted)
        updateVoiceLangToggleLabel()
        binding.btnVoiceLangToggle.setOnClickListener {
            activeVoiceLocaleTag = if (activeVoiceLocaleTag == LocaleHelper.VOICE_KANNADA) {
                LocaleHelper.VOICE_ENGLISH
            } else {
                LocaleHelper.VOICE_KANNADA
            }
            updateVoiceLangToggleLabel()
        }
        binding.btnVoiceTitle.setOnClickListener { requestAudioAndStartVoice(VoiceTargetField.TITLE) }
        binding.btnVoiceDescription.setOnClickListener { requestAudioAndStartVoice(VoiceTargetField.DESCRIPTION) }
        binding.btnVoiceStop.setOnClickListener {
            voiceInputHelper?.stopListening()
            binding.layoutVoiceStatus.isVisible = false
        }

        // Feature 2: Duplicate Issue Detection
        binding.btnContinueNewReport.setOnClickListener {
            viewModel.continueAsNewReportDespiteDuplicates()
        }

        // Section 4: Optional AI Description Improvement
        binding.btnAiImproveDescription.setOnClickListener {
            requestAiDescriptionImprovement()
        }

        // Feature 11: Translation Preview
        binding.btnPreviewTranslation.setOnClickListener {
            val lang = ApiClient.getSessionManager().getAppLanguage().ifBlank { "en" }
            viewModel.requestTranslationPreview(
                title = binding.etIssueTitle.text?.toString().orEmpty(),
                description = binding.etIssueDescription.text?.toString().orEmpty(),
                sourceLanguage = lang
            )
        }

        // Feature 14: Manual Ward / Jurisdiction Override
        binding.btnChangeJurisdiction.setOnClickListener { showJurisdictionPickerDialog() }

        // GPS location capture
        binding.btnCaptureGps.setOnClickListener { requestLocationAndCapture() }
        binding.btnAdjustOnMap.setOnClickListener { openOptionalMapPicker() }

        // Submit, Offline Draft Save & server settings
        binding.btnSubmitComplaint.setOnClickListener { validateAndSubmit() }
        binding.btnSaveOfflineDraft.setOnClickListener { saveCurrentFormOffline() }
        binding.btnSubmitSaveOffline.setOnClickListener { saveCurrentFormOffline() }
        binding.btnSubmitServerSettings.isVisible = false

        // Success screen actions
        binding.btnSuccessViewDetails.setOnClickListener {
            finishWithCreatedIssue(openDetails = true)
        }
        binding.btnSuccessBackDashboard.setOnClickListener {
            finishWithCreatedIssue(openDetails = false)
        }
        binding.btnSuccessReportAnother.setOnClickListener {
            resetScreenForAnotherIssue()
        }
    }

    private fun setupVoiceInputHelper() {
        voiceInputHelper = VoiceInputHelper(
            context = this,
            onListeningStarted = {
                val langName = if (activeVoiceLocaleTag == LocaleHelper.VOICE_KANNADA) "ಕನ್ನಡ" else "English"
                binding.layoutVoiceStatus.isVisible = true
                binding.tvVoiceStatus.text = getString(R.string.voice_listening_status, langName)
                binding.tvVoiceNotice.isVisible = false
            },
            onPartialResult = { partial ->
                binding.tvVoiceStatus.text = partial
            },
            onFinalResult = { spoken ->
                binding.layoutVoiceStatus.isVisible = false
                val targetEdit = when (activeVoiceTarget) {
                    VoiceTargetField.TITLE -> binding.etIssueTitle
                    VoiceTargetField.DESCRIPTION -> binding.etIssueDescription
                }
                val merged = VoiceInputHelper.mergeTranscript(targetEdit.text?.toString(), spoken)
                targetEdit.setText(merged)
                targetEdit.setSelection(merged.length)
                viewModel.recordVoiceTranscriptBestEffort(
                    language = activeVoiceLocaleTag,
                    spoken = spoken,
                    currentTitle = binding.etIssueTitle.text?.toString().orEmpty(),
                    currentDescription = binding.etIssueDescription.text?.toString().orEmpty()
                )
                binding.tvVoiceNotice.isVisible = true
                binding.tvVoiceNotice.setTextColor(ContextCompat.getColor(this, R.color.civic_teal_dark))
                binding.tvVoiceNotice.setText(R.string.voice_transcribed_notice)
            },
            onError = { errMsg ->
                binding.layoutVoiceStatus.isVisible = false
                binding.tvVoiceNotice.isVisible = true
                binding.tvVoiceNotice.setTextColor(ContextCompat.getColor(this, R.color.civic_error))
                binding.tvVoiceNotice.text = errMsg
            }
        )
    }

    private fun updateVoiceLangToggleLabel() {
        binding.btnVoiceLangToggle.setText(
            if (activeVoiceLocaleTag == LocaleHelper.VOICE_KANNADA) R.string.voice_lang_kn else R.string.voice_lang_en
        )
    }

    private fun requestAudioAndStartVoice(target: VoiceTargetField) {
        activeVoiceTarget = target
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startVoiceCapture(target)
        } else {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startVoiceCapture(target: VoiceTargetField) {
        activeVoiceTarget = target
        binding.tvVoiceNotice.isVisible = false
        val helper = voiceInputHelper ?: return
        if (helper.isAvailable()) {
            helper.startListening(activeVoiceLocaleTag)
        } else if (helper.hasFallbackActivity()) {
            runCatching { speechFallbackLauncher.launch(helper.buildRecognizerIntent(activeVoiceLocaleTag)) }
                .onFailure {
                    binding.tvVoiceNotice.isVisible = true
                    binding.tvVoiceNotice.setTextColor(ContextCompat.getColor(this, R.color.civic_error))
                    binding.tvVoiceNotice.text = VoiceInputHelper.ERROR_SERVICE_UNAVAILABLE
                }
        } else {
            binding.tvVoiceNotice.isVisible = true
            binding.tvVoiceNotice.setTextColor(ContextCompat.getColor(this, R.color.civic_error))
            binding.tvVoiceNotice.text = VoiceInputHelper.ERROR_SERVICE_UNAVAILABLE
        }
    }

    private fun loadOfflineDraftIntoForm(draftId: String) {
        val draft = offlineDraftStore.getById(draftId) ?: return
        editingDraftId = draft.clientRequestId
        binding.etIssueTitle.setText(draft.title)
        binding.etIssueDescription.setText(draft.description)
        if (draft.address.isNotBlank()) {
            userManuallyEditedAddress = true
            binding.etAddress.setText(draft.address)
        }
        draft.locality?.let { binding.etLocality.setText(it) }
        binding.switchIsPublic.isChecked = draft.isPublic
        if (draft.categoryId > 0) {
            viewModel.selectCategory(draft.categoryId)
        }
        if (ValidationUtils.isValidCoordinates(draft.latitude, draft.longitude)) {
            viewModel.onCoordinatesCaptured(
                latitude = draft.latitude,
                longitude = draft.longitude,
                accuracyMeters = null,
                isFromMap = false
            )
        }
        viewModel.setRestoredV3Metadata(draft.jurisdictionId, draft.voiceDraftId)
        viewModel.restorePhotoCopyFromDraft(draft.localPhotoPath)
    }

    private fun saveCurrentFormOffline() {
        val title = binding.etIssueTitle.text?.toString().orEmpty().trim()
        val description = binding.etIssueDescription.text?.toString().orEmpty().trim()
        val address = binding.etAddress.text?.toString().orEmpty().trim()
        val locality = binding.etLocality.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        if (title.isEmpty() && description.isEmpty()) {
            binding.tilIssueTitle.error = getString(R.string.error_issue_title_invalid)
            return
        }
        val categoryId = viewModel.selectedCategoryId.value ?: 0
        val categoryName = viewModel.getSelectedCategoryName().ifBlank {
            if (categoryId > 0) "Category #$categoryId" else getString(R.string.category_uncategorized)
        }
        val loc = viewModel.locationState.value as? LocationCaptureState.Captured
        val lat = loc?.latitude ?: Double.NaN
        val lng = loc?.longitude ?: Double.NaN
        val photoFile = (viewModel.photoState.value as? PhotoAttachmentState.Ready)?.file

        val nowIso = OfflineDraftStore.nowIso()
        val candidateDraft = com.example.models.OfflineComplaintDraft(
            clientRequestId = editingDraftId ?: java.util.UUID.randomUUID().toString(),
            categoryId = categoryId,
            categoryName = categoryName,
            title = title,
            description = description,
            latitude = if (lat.isFinite()) lat else 0.0,
            longitude = if (lng.isFinite()) lng else 0.0,
            address = address,
            locality = locality,
            isPublic = binding.switchIsPublic.isChecked,
            createdAtIso = nowIso,
            updatedAtIso = nowIso
        )
        val isReadyForSync = OfflineSyncRepository.validateDraftForSubmission(candidateDraft) == null
        val saved = offlineDraftStore.createAndSaveDraft(
            categoryId = categoryId,
            categoryName = categoryName,
            title = title,
            description = description,
            latitude = if (lat.isFinite()) lat else 0.0,
            longitude = if (lng.isFinite()) lng else 0.0,
            address = address,
            locality = locality,
            isPublic = binding.switchIsPublic.isChecked,
            sourcePhotoFile = photoFile,
            aiAnalysisId = viewModel.getActiveAiAnalysisId(),
            initialStatus = if (isReadyForSync) OfflineDraftStatus.PENDING_SYNC else OfflineDraftStatus.DRAFT,
            clientRequestId = candidateDraft.clientRequestId,
            originalLanguage = ApiClient.getSessionManager().getAppLanguage().ifBlank { "en" },
            jurisdictionId = viewModel.getSelectedJurisdictionId(),
            voiceDraftId = viewModel.getActiveVoiceDraftId()
        )
        editingDraftId = saved.clientRequestId
        Snackbar.make(binding.root, R.string.offline_saved_confirmation, Snackbar.LENGTH_LONG)
            .setAction(R.string.offline_drafts_title) {
                startActivity(Intent(this, OfflineDraftsActivity::class.java))
            }
            .show()
    }

    private fun observeViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.categoriesState.collect { renderCategories(it) }
                }
                launch {
                    viewModel.selectedCategoryId.collect { id ->
                        categoryAdapter.setSelectedCategoryId(id)
                    }
                }
                launch {
                    viewModel.photoState.collect { renderPhotoState(it) }
                }
                launch {
                    viewModel.aiState.collect { renderAiState(it) }
                }
                launch {
                    viewModel.duplicateState.collect { renderDuplicateState(it) }
                }
                launch {
                    viewModel.locationState.collect { renderLocationState(it) }
                }
                launch {
                    viewModel.jurisdictionState.collect { renderJurisdictionState(it) }
                }
                launch {
                    viewModel.translationPreviewState.collect { renderTranslationPreviewState(it) }
                }
                launch {
                    viewModel.submitState.collect { renderSubmitState(it) }
                }
            }
        }
    }

    private fun observeSessionExpiry() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                SessionExpiryBus.sessionExpired.collect {
                    startActivity(
                        RoleRouter.createLoginIntent(
                            this@ReportIssueActivity,
                            sessionExpired = true,
                            revokedReason = SessionExpiryBus.consumeReason()
                        )
                    )
                    finish()
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Renderers
    // -------------------------------------------------------------------------

    private fun renderCategories(state: CategoriesUiState) {
        when (state) {
            is CategoriesUiState.Loading -> {
                binding.layoutCategoriesLoading.isVisible = true
                binding.cardCategoriesError.isVisible = false
                binding.rvCategories.isVisible = false
            }
            is CategoriesUiState.Error -> {
                binding.layoutCategoriesLoading.isVisible = false
                binding.cardCategoriesError.isVisible = true
                binding.rvCategories.isVisible = false
                binding.tvCategoriesError.text = state.message
            }
            is CategoriesUiState.Success -> {
                binding.layoutCategoriesLoading.isVisible = false
                binding.cardCategoriesError.isVisible = false
                binding.rvCategories.isVisible = true
                categoryAdapter.submitList(state.categories)
            }
        }
    }

    private fun renderPhotoState(state: PhotoAttachmentState) {
        when (state) {
            is PhotoAttachmentState.Empty -> {
                binding.layoutPhotoEmpty.isVisible = true
                binding.layoutPhotoCompressing.isVisible = false
                binding.layoutPhotoPreview.isVisible = false
                binding.tvPhotoError.isVisible = false
            }
            is PhotoAttachmentState.Compressing -> {
                binding.layoutPhotoEmpty.isVisible = false
                binding.layoutPhotoCompressing.isVisible = true
                binding.layoutPhotoPreview.isVisible = false
                binding.tvPhotoError.isVisible = false
            }
            is PhotoAttachmentState.Ready -> {
                binding.layoutPhotoEmpty.isVisible = false
                binding.layoutPhotoCompressing.isVisible = false
                binding.layoutPhotoPreview.isVisible = true
                binding.tvPhotoError.isVisible = false
                binding.ivSelectedPhoto.load(state.file) {
                    crossfade(true)
                    memoryCachePolicy(CachePolicy.DISABLED)
                    diskCachePolicy(CachePolicy.DISABLED)
                }
                binding.tvPhotoMeta.text = getString(
                    R.string.report_photo_ready_format,
                    state.formattedSize
                )
            }
            is PhotoAttachmentState.Error -> {
                binding.layoutPhotoEmpty.isVisible = true
                binding.layoutPhotoCompressing.isVisible = false
                binding.layoutPhotoPreview.isVisible = false
                binding.tvPhotoError.isVisible = true
                binding.tvPhotoError.text = state.message
            }
        }
    }

    private fun applyAiCardAppearance(isNonCivic: Boolean) {
        val bgColorRes = if (isNonCivic) R.color.civic_error_bg else R.color.civic_surface_variant
        val strokeColorRes = if (isNonCivic) R.color.civic_error else R.color.civic_outline_subtle
        val accentColorRes = if (isNonCivic) R.color.civic_error else R.color.civic_navy
        binding.cardAiDetection.setCardBackgroundColor(ContextCompat.getColor(this, bgColorRes))
        binding.cardAiDetection.strokeColor = ContextCompat.getColor(this, strokeColorRes)
        binding.ivAiCardIcon.setColorFilter(ContextCompat.getColor(this, accentColorRes))
        binding.tvAiCardHeaderTitle.setTextColor(ContextCompat.getColor(this, accentColorRes))
        binding.tvAiCardHeaderTitle.setText(
            if (isNonCivic) R.string.report_ai_non_civic_title else R.string.report_ai_title
        )
    }

    private fun syncSubmitButtonAvailability() {
        val isNonCivic = viewModel.aiState.value is AiAnalysisUiState.NonCivic
        val isSubmitting = viewModel.submitState.value is SubmitIssueUiState.Submitting
        binding.btnSubmitComplaint.isEnabled = !isNonCivic && !isSubmitting
        binding.tvSubmitBlockedHint.isVisible = isNonCivic
    }

    private fun renderAiState(state: AiAnalysisUiState) {
        when (state) {
            is AiAnalysisUiState.Idle -> {
                applyAiCardAppearance(isNonCivic = false)
                binding.progressAiAnalyzing.isVisible = false
                binding.btnAnalyzePhotoAi.isVisible = true
                binding.btnAnalyzePhotoAi.isEnabled = true
                binding.layoutAiDecisionButtons.isVisible = false
                binding.layoutNonCivicActions.isVisible = false
                binding.tvAiLowConfidenceWarning.isVisible = false
                binding.tvAiStatusSummary.setText(R.string.report_ai_subtitle)
            }
            is AiAnalysisUiState.Analyzing -> {
                applyAiCardAppearance(isNonCivic = false)
                binding.progressAiAnalyzing.isVisible = true
                binding.btnAnalyzePhotoAi.isVisible = true
                binding.btnAnalyzePhotoAi.isEnabled = false
                binding.layoutAiDecisionButtons.isVisible = false
                binding.layoutNonCivicActions.isVisible = false
                binding.tvAiLowConfidenceWarning.isVisible = false
                binding.tvAiStatusSummary.setText(R.string.report_ai_analyzing)
            }
            is AiAnalysisUiState.Suggestion -> {
                applyAiCardAppearance(isNonCivic = false)
                binding.progressAiAnalyzing.isVisible = false
                binding.btnAnalyzePhotoAi.isVisible = false
                binding.layoutNonCivicActions.isVisible = false
                val r = state.result
                val rawConf = r.confidenceScore
                val pct = ((rawConf ?: 0.0) * 100.0).roundToInt()
                val threshold = r.effectiveConfidenceThreshold
                val isLowConfidence = (rawConf != null && rawConf > 0.0 && rawConf < threshold) ||
                    r.reasonCode.equals("AI_LOW_CONFIDENCE", ignoreCase = true)
                binding.tvAiLowConfidenceWarning.isVisible = isLowConfidence && !state.accepted && !state.dismissed
                if (isLowConfidence) {
                    binding.tvAiLowConfidenceWarning.text = if (pct > 0) {
                        getString(R.string.report_ai_low_confidence_warning, pct)
                    } else {
                        getString(R.string.v3_ai_code_low_confidence)
                    }
                }
                val summary = buildString {
                    append("Detected: ${r.detectedIssueType ?: r.suggestedCategoryName ?: "Civic Issue"}")
                    if (!r.suggestedCategoryName.isNullOrBlank()) {
                        append("\nSuggested Category: ${r.suggestedCategoryName}")
                    }
                    r.suggestedDepartment?.effectiveName?.let { deptName ->
                        append("\n${getString(R.string.v3_ai_suggested_dept_format, deptName)}")
                    }
                    if (!r.suggestedSeverity.isNullOrBlank()) {
                        append("\nSeverity: ${r.suggestedSeverity.replaceFirstChar { it.uppercase() }}")
                    }
                    if (pct > 0) append(" ($pct% confidence • threshold ${(threshold * 100).roundToInt()}%)")
                    if (!r.explanation.isNullOrBlank()) {
                        append("\n${r.explanation}")
                    }
                    if (state.accepted) {
                        append("\n✓ ${getString(R.string.report_ai_accepted)}")
                    } else if (state.dismissed) {
                        append("\nSuggestion dismissed — choose a category manually.")
                    }
                }
                binding.tvAiStatusSummary.text = summary
                binding.layoutAiDecisionButtons.isVisible = !state.accepted && !state.dismissed
            }
            is AiAnalysisUiState.NonCivic -> {
                applyAiCardAppearance(isNonCivic = true)
                binding.progressAiAnalyzing.isVisible = false
                binding.btnAnalyzePhotoAi.isVisible = false
                binding.layoutAiDecisionButtons.isVisible = false
                binding.layoutNonCivicActions.isVisible = true
                binding.tvAiLowConfidenceWarning.isVisible = false
                val r = state.result
                val pct = ((r.confidenceScore ?: 0.0) * 100.0).roundToInt()
                val summary = buildString {
                    append(state.warningMessage)
                    if (!r.detectedIssueType.isNullOrBlank()) {
                        append("\nDetected: ${r.detectedIssueType}")
                        if (pct > 0) append(" ($pct% confidence)")
                    }
                    if (!r.explanation.isNullOrBlank()) {
                        append("\n${r.explanation}")
                    }
                }
                binding.tvAiStatusSummary.text = summary
            }
            is AiAnalysisUiState.Unavailable -> {
                applyAiCardAppearance(isNonCivic = false)
                binding.progressAiAnalyzing.isVisible = false
                binding.btnAnalyzePhotoAi.isVisible = false
                binding.layoutAiDecisionButtons.isVisible = false
                binding.layoutNonCivicActions.isVisible = false
                binding.tvAiLowConfidenceWarning.isVisible = false
                binding.tvAiStatusSummary.text = state.message
            }
            is AiAnalysisUiState.Error -> {
                applyAiCardAppearance(isNonCivic = false)
                binding.progressAiAnalyzing.isVisible = false
                binding.btnAnalyzePhotoAi.isVisible = true
                binding.btnAnalyzePhotoAi.isEnabled = true
                binding.layoutAiDecisionButtons.isVisible = false
                binding.layoutNonCivicActions.isVisible = false
                binding.tvAiLowConfidenceWarning.isVisible = false
                binding.tvAiStatusSummary.text = state.message
            }
        }
        syncSubmitButtonAvailability()
    }

    private fun renderDuplicateState(state: DuplicateCheckUiState) {
        when (state) {
            is DuplicateCheckUiState.Idle,
            is DuplicateCheckUiState.None,
            is DuplicateCheckUiState.Error -> {
                binding.cardDuplicateDetection.isVisible = false
            }
            is DuplicateCheckUiState.Checking -> {
                binding.cardDuplicateDetection.isVisible = true
                binding.tvDuplicateTitle.setText(R.string.report_dup_checking)
                binding.tvDuplicateSubtitle.isVisible = false
                binding.layoutDuplicateCandidates.removeAllViews()
                binding.btnContinueNewReport.isVisible = false
            }
            is DuplicateCheckUiState.Found -> {
                if (state.continuedAsNew) {
                    binding.cardDuplicateDetection.isVisible = false
                    return
                }
                binding.cardDuplicateDetection.isVisible = true
                binding.tvDuplicateTitle.text = "${getString(R.string.report_dup_title)} (${state.candidates.size})"
                binding.tvDuplicateSubtitle.isVisible = true
                binding.tvDuplicateSubtitle.text = "Similar complaints have already been reported near this location. Is this the same problem?"
                binding.btnContinueNewReport.isVisible = true
                binding.btnContinueNewReport.text = "NO, DIFFERENT ISSUE"
                binding.layoutDuplicateCandidates.removeAllViews()

                state.candidates.take(3).forEach { cand ->
                    val row = android.widget.LinearLayout(this).apply {
                        orientation = android.widget.LinearLayout.VERTICAL
                        setPadding(0, 10, 0, 12)
                    }
                    val titleTv = android.widget.TextView(this).apply {
                        text = "${cand.complaintReference} • ${cand.title}"
                        setTextColor(ContextCompat.getColor(this@ReportIssueActivity, R.color.text_primary))
                        textSize = 13f
                        setTypeface(null, android.graphics.Typeface.BOLD)
                    }
                    val meta = buildString {
                        cand.categoryName?.takeIf { it.isNotBlank() }?.let { append("$it • ") }
                        append(cand.status)
                        cand.effectiveSimilarity?.let { sim ->
                            val simPct = if (sim <= 1.0) (sim * 100.0).roundToInt() else sim.roundToInt()
                            if (simPct > 0) {
                                val bandLabel = cand.confidenceBand?.replace('_', ' ')?.uppercase(Locale.US)?.let { " ($it)" }.orEmpty()
                                append(" • ${getString(R.string.report_dup_similarity_format, simPct.coerceIn(1, 100))}$bandLabel")
                            }
                        }
                        cand.distanceMeters?.let { append(" • ${it.roundToInt()}m away") }
                        append(" • ${cand.effectiveAffectedCitizens} citizens affected")
                        cand.description?.takeIf { it.isNotBlank() }?.let {
                            append("\n\"${it.take(120)}${if (it.length > 120) "…" else ""}\"")
                        }
                        if (cand.detectionReasons.isNotEmpty()) {
                            append("\nMatch signals: ${cand.detectionReasons.joinToString(" • ")}")
                        }
                    }
                    val metaTv = android.widget.TextView(this).apply {
                        text = meta
                        setTextColor(ContextCompat.getColor(this@ReportIssueActivity, R.color.text_secondary))
                        textSize = 12f
                    }
                    row.addView(titleTv)
                    row.addView(metaTv)

                    cand.publicImageUrl?.let { rawUrl ->
                        val resolved = ApiClient.getSessionManager().resolveAbsoluteUrl(rawUrl)
                        if (!resolved.isNullOrBlank()) {
                            val thumb = android.widget.ImageView(this).apply {
                                val d = resources.displayMetrics.density
                                layoutParams = android.widget.LinearLayout.LayoutParams(
                                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                                    (120 * d).toInt()
                                ).apply { topMargin = (6 * d).toInt() }
                                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                                contentDescription = cand.title
                            }
                            thumb.load(resolved, ApiClient.getAuthenticatedImageLoader())
                            row.addView(thumb)
                        }
                    }

                    val candId = cand.effectiveId.takeIf { it > 0 } ?: cand.id
                    val isSupported = cand.userHasSupported || state.supportedIds.contains(candId) || state.supportedIds.contains(cand.id)
                    val btnRow = android.widget.LinearLayout(this).apply {
                        orientation = android.widget.LinearLayout.HORIZONTAL
                        setPadding(0, 6, 0, 0)
                    }
                    val supportBtn = com.google.android.material.button.MaterialButton(
                        this,
                        null,
                        com.google.android.material.R.attr.materialButtonOutlinedStyle
                    ).apply {
                        text = if (isSupported) getString(R.string.report_dup_btn_supported) else "YES, SAME ISSUE (FOLLOW)"
                        isEnabled = !isSupported && state.supportingId == null
                        textSize = 11.5f
                        setOnClickListener { viewModel.supportDuplicateCandidate(candId) }
                    }
                    val viewBtn = com.google.android.material.button.MaterialButton(
                        this,
                        null,
                        com.google.android.material.R.attr.borderlessButtonStyle
                    ).apply {
                        text = getString(R.string.map_view_issue)
                        textSize = 11.5f
                        setOnClickListener {
                            startActivity(FeedIssueDetailActivity.createIntent(this@ReportIssueActivity, candId))
                        }
                    }
                    btnRow.addView(supportBtn)
                    btnRow.addView(viewBtn)
                    row.addView(btnRow)
                    binding.layoutDuplicateCandidates.addView(row)
                }
            }
        }
    }

    private fun renderLocationState(state: LocationCaptureState) {
        when (state) {
            is LocationCaptureState.Idle -> {
                styleGpsCard(
                    bgRes = R.color.civic_surface_variant,
                    strokeRes = R.color.civic_outline,
                    iconRes = R.drawable.ic_my_location,
                    iconTintRes = R.color.civic_navy,
                    showProgress = false
                )
                binding.tvGpsStatusTitle.setText(R.string.report_gps_idle_title)
                binding.tvGpsStatusSubtitle.setText(R.string.report_gps_idle_subtitle)
                binding.tvGpsAccuracyBadge.isVisible = false
                binding.layoutGpsSecondaryActions.isVisible = true
                binding.btnGpsSecondaryAction.isVisible = false
                binding.btnAdjustOnMap.isVisible = true
                binding.btnCaptureGps.isEnabled = true
                binding.btnCaptureGps.setText(R.string.report_btn_capture_gps)
            }

            is LocationCaptureState.Capturing -> {
                styleGpsCard(
                    bgRes = R.color.civic_navy_container,
                    strokeRes = R.color.civic_navy_light,
                    iconRes = R.drawable.ic_my_location,
                    iconTintRes = R.color.civic_navy,
                    showProgress = true
                )
                binding.tvGpsStatusTitle.setText(R.string.report_gps_capturing)
                binding.tvGpsStatusSubtitle.setText(R.string.report_gps_idle_subtitle)
                binding.tvGpsAccuracyBadge.isVisible = false
                binding.layoutGpsSecondaryActions.isVisible = false
                binding.btnCaptureGps.isEnabled = false
                binding.tvGpsError.isVisible = false
            }

            is LocationCaptureState.Captured -> {
                styleGpsCard(
                    bgRes = R.color.civic_success_bg,
                    strokeRes = R.color.civic_success,
                    iconRes = R.drawable.ic_check_circle,
                    iconTintRes = R.color.civic_success,
                    showProgress = false
                )
                binding.tvGpsStatusTitle.setText(R.string.report_gps_locked_title)
                binding.tvGpsStatusSubtitle.text = getString(
                    R.string.report_gps_coords_format,
                    state.latitude,
                    state.longitude
                )
                binding.tvGpsAccuracyBadge.isVisible = true
                binding.tvGpsAccuracyBadge.text = when {
                    state.isFromMap -> getString(R.string.report_gps_map_source)
                    state.accuracyMeters != null -> getString(
                        R.string.report_gps_accuracy_format,
                        state.accuracyMeters
                    )
                    else -> getString(R.string.report_gps_locked_title)
                }

                binding.layoutGpsSecondaryActions.isVisible = true
                binding.btnGpsSecondaryAction.isVisible = true
                binding.btnGpsSecondaryAction.setText(R.string.report_btn_preview_maps)
                binding.btnGpsSecondaryAction.setOnClickListener {
                    openExternalMapsPreview(state.latitude, state.longitude)
                }
                binding.btnAdjustOnMap.isVisible = true

                binding.btnCaptureGps.isEnabled = true
                binding.btnCaptureGps.setText(R.string.report_btn_refresh_gps)
                binding.tvGpsError.isVisible = false

                // Pre-fill editable address & locality if reverse geocoding succeeded
                val detected = state.detectedAddress
                if (!detected.isNullOrBlank()) {
                    binding.tvAddressDetectedNote.isVisible = true
                    if (!userManuallyEditedAddress || binding.etAddress.text.isNullOrBlank()) {
                        lastAutoFilledAddress = detected
                        binding.etAddress.setText(detected)
                        binding.etAddress.setSelection(detected.length)
                    }
                }
                val detectedLoc = state.detectedLocality
                if (!detectedLoc.isNullOrBlank() && binding.etLocality.text.isNullOrBlank()) {
                    binding.etLocality.setText(detectedLoc)
                }
            }

            is LocationCaptureState.PermissionDenied -> {
                styleGpsCard(
                    bgRes = R.color.civic_warning_bg,
                    strokeRes = R.color.civic_warning,
                    iconRes = R.drawable.ic_warning_amber,
                    iconTintRes = R.color.status_pending_fg,
                    showProgress = false
                )
                binding.tvGpsStatusTitle.setText(R.string.report_gps_permission_title)
                binding.tvGpsStatusSubtitle.setText(
                    if (state.permanentlyDenied) {
                        R.string.report_gps_permission_permanent
                    } else {
                        R.string.report_gps_permission_rationale
                    }
                )
                binding.tvGpsAccuracyBadge.isVisible = false
                binding.layoutGpsSecondaryActions.isVisible = true
                binding.btnGpsSecondaryAction.isVisible = true
                binding.btnAdjustOnMap.isVisible = true
                if (state.permanentlyDenied) {
                    binding.btnGpsSecondaryAction.setText(R.string.report_btn_open_settings)
                    binding.btnGpsSecondaryAction.setOnClickListener { openAppSettings() }
                } else {
                    binding.btnGpsSecondaryAction.setText(R.string.report_btn_grant_permission)
                    binding.btnGpsSecondaryAction.setOnClickListener { requestLocationAndCapture() }
                }
                binding.btnCaptureGps.isEnabled = true
                binding.btnCaptureGps.setText(R.string.report_btn_capture_gps)
            }

            is LocationCaptureState.LocationDisabled -> {
                styleGpsCard(
                    bgRes = R.color.civic_warning_bg,
                    strokeRes = R.color.civic_warning,
                    iconRes = R.drawable.ic_warning_amber,
                    iconTintRes = R.color.status_pending_fg,
                    showProgress = false
                )
                binding.tvGpsStatusTitle.setText(R.string.report_gps_disabled_title)
                binding.tvGpsStatusSubtitle.setText(R.string.report_gps_disabled_message)
                binding.tvGpsAccuracyBadge.isVisible = false
                binding.layoutGpsSecondaryActions.isVisible = true
                binding.btnGpsSecondaryAction.isVisible = true
                binding.btnAdjustOnMap.isVisible = true
                binding.btnGpsSecondaryAction.setText(R.string.report_btn_enable_location)
                binding.btnGpsSecondaryAction.setOnClickListener {
                    runCatching {
                        startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                    }
                }
                binding.btnCaptureGps.isEnabled = true
                binding.btnCaptureGps.setText(R.string.action_retry)
            }

            is LocationCaptureState.Error -> {
                styleGpsCard(
                    bgRes = R.color.civic_error_bg,
                    strokeRes = R.color.status_escalated_border,
                    iconRes = R.drawable.ic_error_outline,
                    iconTintRes = R.color.civic_error,
                    showProgress = false
                )
                binding.tvGpsStatusTitle.setText(R.string.report_gps_error_title)
                binding.tvGpsStatusSubtitle.text = state.message
                binding.tvGpsAccuracyBadge.isVisible = false
                binding.layoutGpsSecondaryActions.isVisible = false
                binding.btnCaptureGps.isEnabled = true
                binding.btnCaptureGps.setText(R.string.action_retry)
            }
        }
    }

    private fun styleGpsCard(
        bgRes: Int,
        strokeRes: Int,
        iconRes: Int,
        iconTintRes: Int,
        showProgress: Boolean
    ) {
        binding.cardGpsStatus.setCardBackgroundColor(ContextCompat.getColor(this, bgRes))
        binding.cardGpsStatus.strokeColor = ContextCompat.getColor(this, strokeRes)
        binding.ivGpsStatusIcon.isVisible = !showProgress
        binding.progressGpsCapturing.isVisible = showProgress
        binding.ivGpsStatusIcon.setImageResource(iconRes)
        binding.ivGpsStatusIcon.setColorFilter(ContextCompat.getColor(this, iconTintRes))
    }

    private fun renderSubmitState(state: SubmitIssueUiState) {
        when (state) {
            is SubmitIssueUiState.Idle -> {
                setFormInputsEnabled(true)
                binding.btnSubmitComplaint.setText(R.string.report_submit_button)
                binding.progressSubmitComplaint.isVisible = false
                binding.cardSubmitError.isVisible = false
                syncSubmitButtonAvailability()
            }
            is SubmitIssueUiState.Submitting -> {
                setFormInputsEnabled(false)
                binding.btnSubmitComplaint.isEnabled = false
                binding.btnSubmitComplaint.setText(R.string.report_submitting)
                binding.progressSubmitComplaint.isVisible = true
                binding.cardSubmitError.isVisible = false
            }
            is SubmitIssueUiState.Error -> {
                setFormInputsEnabled(true)
                binding.btnSubmitComplaint.setText(R.string.report_submit_button)
                binding.progressSubmitComplaint.isVisible = false
                binding.cardSubmitError.isVisible = true
                binding.tvSubmitErrorMessage.text = state.message
                binding.btnSubmitServerSettings.isVisible = false
                binding.btnSubmitSaveOffline.isVisible = state.isNetworkError
                syncSubmitButtonAvailability()
            }
            is SubmitIssueUiState.Success -> {
                lastCreatedIssue = state.issue
                editingDraftId?.let { draftId ->
                    offlineDraftStore.updateStatus(
                        clientRequestId = draftId,
                        status = OfflineDraftStatus.SUBMITTED,
                        lastError = null,
                        submittedIssueId = state.issue.id,
                        submittedReference = state.issue.complaintReference,
                        markAttempted = true
                    )
                    editingDraftId = null
                }
                showSuccessScreen(state.issue)
            }
        }
    }

    private fun setFormInputsEnabled(enabled: Boolean) {
        binding.etIssueTitle.isEnabled = enabled
        binding.etIssueDescription.isEnabled = enabled
        binding.etAddress.isEnabled = enabled
        binding.etLocality.isEnabled = enabled
        binding.switchIsPublic.isEnabled = enabled
        binding.btnTakePhoto.isEnabled = enabled
        binding.btnChoosePhoto.isEnabled = enabled
        binding.btnReplacePhoto.isEnabled = enabled
        binding.btnRemovePhoto.isEnabled = enabled
        binding.btnAnalyzePhotoAi.isEnabled = enabled
        binding.btnVoiceTitle.isEnabled = enabled
        binding.btnVoiceDescription.isEnabled = enabled
        binding.btnVoiceLangToggle.isEnabled = enabled
        binding.btnSaveOfflineDraft.isEnabled = enabled
        binding.btnAdjustOnMap.isEnabled = enabled
        binding.btnGpsSecondaryAction.isEnabled = enabled
        binding.btnCaptureGps.isEnabled = enabled && viewModel.locationState.value !is LocationCaptureState.Capturing
    }

    private fun showSuccessScreen(issue: Issue) {
        binding.layoutReportFormContainer.isVisible = false
        binding.layoutReportSuccess.isVisible = true

        binding.tvSuccessReference.text = issue.complaintReference
        StatusBadgeHelper.applyToBadge(this, binding.tvSuccessStatus, issue.status)
        binding.tvSuccessTitle.text = issue.title
        binding.tvSuccessCategory.text = issue.categoryName?.takeIf { it.isNotBlank() }
            ?: getString(R.string.category_uncategorized)
        binding.tvSuccessAddress.text = issue.address
        val submittedFormatted = DateFormatter.formatDateTime(issue.submittedAt)
        val safeGuidance = issue.fraudVerification?.guidanceMessage?.takeIf { it.isNotBlank() }
        binding.tvSuccessDate.text = if (safeGuidance != null) {
            "$submittedFormatted\n\n$safeGuidance"
        } else {
            submittedFormatted
        }

        val postSubmitDup = issue.duplicateCheck?.suggestions?.firstOrNull()
        if (issue.duplicateCheck?.hasPotentialDuplicates == true && postSubmitDup != null) {
            showPostSubmitDuplicatePrompt(issue, postSubmitDup)
        }
    }

    private fun showPostSubmitDuplicatePrompt(
        newIssue: Issue,
        candidate: com.example.models.DuplicateSuggestion
    ) {
        val candId = candidate.effectiveId.takeIf { it > 0 } ?: candidate.id
        if (candId <= 0 || candId == newIssue.id) return
        val distText = candidate.distanceMeters?.let { "${it.roundToInt()}m away" } ?: "nearby"
        val pct = candidate.effectiveSimilarity?.let {
            if (it <= 1.0) (it * 100.0).roundToInt() else it.roundToInt()
        } ?: 0
        val msg = buildString {
            append("Similar complaints have already been reported near this location. Is this the same problem?\n\n")
            append("${candidate.complaintReference} • ${candidate.title}\n")
            append("Category: ${candidate.categoryName ?: "Same/Compatible"} • Status: ${candidate.status}\n")
            append("Distance: $distText • Confidence: $pct% • ${candidate.effectiveAffectedCitizens} citizens affected")
        }
        val repo = com.example.repositories.V4EnhancementsRepository()
        MaterialAlertDialogBuilder(this)
            .setTitle("Potential Duplicate Complaint Found")
            .setMessage(msg)
            .setNegativeButton("NO, DIFFERENT ISSUE") { _, _ ->
                lifecycleScope.launch {
                    repo.submitCitizenDuplicateDecision(newIssue.id, "no_different_issue", candId)
                }
            }
            .setPositiveButton("YES, SAME ISSUE") { _, _ ->
                lifecycleScope.launch {
                    when (val res = repo.submitCitizenDuplicateDecision(newIssue.id, "yes_same_issue", candId)) {
                        is com.example.network.ApiResult.Success -> {
                            com.google.android.material.snackbar.Snackbar.make(
                                binding.root,
                                "Linked to ${res.data.masterComplaintReference ?: candidate.complaintReference} (${res.data.affectedCitizenCount ?: candidate.effectiveAffectedCitizens} affected citizens).",
                                com.google.android.material.snackbar.Snackbar.LENGTH_LONG
                            ).show()
                        }
                        is com.example.network.ApiResult.Error -> {
                            com.google.android.material.snackbar.Snackbar.make(binding.root, res.message, com.google.android.material.snackbar.Snackbar.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .show()
    }

    // -------------------------------------------------------------------------
    // Camera & Zero-Permission Android Photo Picker
    // -------------------------------------------------------------------------

    private fun requestCameraAndCapture() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            launchCameraCapture()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun launchCameraCapture() {
        var createdFile: File? = null
        try {
            val file = ImageCompressor.createTempCameraFile(this)
            createdFile = file
            val uri = FileProvider.getUriForFile(
                this,
                "${applicationContext.packageName}.fileprovider",
                file
            )
            pendingCameraFile = file
            pendingCameraUri = uri
            takePictureLauncher.launch(uri)
        } catch (_: Exception) {
            pendingCameraFile = null
            pendingCameraUri = null
            runCatching { createdFile?.delete() }
            binding.tvPhotoError.isVisible = true
            binding.tvPhotoError.setText(R.string.report_camera_unavailable)
        }
    }

    private fun launchPhotoPicker() {
        binding.tvPhotoError.isVisible = false
        val photoPickerAvailable = runCatching {
            ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(this)
        }.getOrDefault(false)

        if (photoPickerAvailable) {
            try {
                photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
                return
            } catch (_: Exception) {
                // Fall through to zero-permission SAF OpenDocument picker
            }
        }

        try {
            openDocumentLauncher.launch(arrayOf("image/*"))
        } catch (_: Exception) {
            binding.tvPhotoError.isVisible = true
            binding.tvPhotoError.setText(R.string.report_photo_gallery_unavailable)
        }
    }

    private fun showReplacePhotoOptions() {
        val options = arrayOf(
            getString(R.string.report_btn_retake_photo),
            getString(R.string.report_btn_gallery)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.report_btn_replace_photo)
            .setItems(options) { _, which ->
                if (which == 0) requestCameraAndCapture() else launchPhotoPicker()
            }
            .show()
    }

    // -------------------------------------------------------------------------
    // GPS Capture via FusedLocationProviderClient (Zero Fabricated Coordinates)
    // -------------------------------------------------------------------------

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun isDeviceLocationEnabled(): Boolean {
        val manager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        return LocationManagerCompat.isLocationEnabled(manager)
    }

    private fun requestLocationAndCapture() {
        if (hasLocationPermission()) {
            startGpsCapture()
        } else {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun startGpsCapture() {
        if (!hasLocationPermission()) {
            requestLocationAndCapture()
            return
        }
        if (!isDeviceLocationEnabled()) {
            viewModel.onLocationServicesDisabled()
            return
        }

        cancelPendingGpsRequests()
        viewModel.onLocationCapturing()

        val cts = CancellationTokenSource()
        gpsCancellationTokenSource = cts

        fusedLocationClient
            .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
            .addOnSuccessListener(this) { location ->
                if (isUsableLocation(location)) {
                    deliverLockedLocation(location!!)
                } else {
                    requestSingleFreshUpdate()
                }
            }
            .addOnFailureListener(this) {
                requestSingleFreshUpdate()
            }
    }

    @SuppressLint("MissingPermission")
    private fun requestSingleFreshUpdate() {
        if (!hasLocationPermission()) {
            viewModel.onLocationPermissionDenied(permanentlyDenied = false)
            return
        }

        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1500L)
            .setMinUpdateIntervalMillis(800L)
            .setMaxUpdates(1)
            .setDurationMillis(10_000L)
            .build()

        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation
                cancelPendingGpsRequests()
                if (isUsableLocation(loc)) {
                    deliverLockedLocation(loc!!)
                } else {
                    fallbackToValidLastKnownOrError()
                }
            }
        }

        activeLocationCallback = callback
        try {
            fusedLocationClient.requestLocationUpdates(request, callback, Looper.getMainLooper())
        } catch (_: Exception) {
            cancelPendingGpsRequests()
            fallbackToValidLastKnownOrError()
            return
        }

        gpsTimeoutJob = lifecycleScope.launch {
            delay(11_000L)
            cancelPendingGpsRequests()
            fallbackToValidLastKnownOrError()
        }
    }

    @SuppressLint("MissingPermission")
    private fun fallbackToValidLastKnownOrError() {
        if (!hasLocationPermission()) {
            viewModel.onLocationPermissionDenied(permanentlyDenied = false)
            return
        }
        fusedLocationClient.lastLocation
            .addOnSuccessListener(this) { lastLoc ->
                if (isUsableLocation(lastLoc)) {
                    deliverLockedLocation(lastLoc!!)
                } else {
                    viewModel.onLocationCaptureError(getString(R.string.report_gps_error_no_fix))
                }
            }
            .addOnFailureListener(this) {
                viewModel.onLocationCaptureError(getString(R.string.report_gps_error_no_fix))
            }
    }

    private fun isUsableLocation(location: Location?): Boolean {
        if (location == null) return false
        return ValidationUtils.isValidCoordinates(location.latitude, location.longitude)
    }

    private fun deliverLockedLocation(location: Location) {
        val accuracy = if (location.hasAccuracy() && location.accuracy > 0f) {
            location.accuracy.roundToInt()
        } else {
            null
        }
        viewModel.onCoordinatesCaptured(
            latitude = location.latitude,
            longitude = location.longitude,
            accuracyMeters = accuracy,
            isFromMap = false
        )
    }

    private fun cancelPendingGpsRequests() {
        gpsTimeoutJob?.cancel()
        gpsTimeoutJob = null
        gpsCancellationTokenSource?.cancel()
        gpsCancellationTokenSource = null
        activeLocationCallback?.let { cb ->
            runCatching { fusedLocationClient.removeLocationUpdates(cb) }
        }
        activeLocationCallback = null
    }

    private fun openOptionalMapPicker() {
        val current = viewModel.locationState.value as? LocationCaptureState.Captured
        val intent = Intent(this, MapLocationPickerActivity::class.java).apply {
            if (current != null && ValidationUtils.isValidCoordinates(current.latitude, current.longitude)) {
                putExtra(MapLocationPickerActivity.EXTRA_LATITUDE, current.latitude)
                putExtra(MapLocationPickerActivity.EXTRA_LONGITUDE, current.longitude)
            }
        }
        mapPickerLauncher.launch(intent)
    }

    private fun openExternalMapsPreview(lat: Double, lng: Double) {
        val geoUri = Uri.parse(
            String.format(Locale.US, "geo:%.6f,%.6f?q=%.6f,%.6f(CivicFix%%20Issue)", lat, lng, lat, lng)
        )
        val mapIntent = Intent(Intent.ACTION_VIEW, geoUri)
        if (mapIntent.resolveActivity(packageManager) != null) {
            startActivity(mapIntent)
        } else {
            val webUri = MapsAvailability.buildOpenStreetMapWebUri(lat, lng)
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, webUri)) }
        }
    }

    private fun openAppSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null)
        )
        runCatching { startActivity(intent) }
    }

    // -------------------------------------------------------------------------
    // Form Validation & Duplicate-Safe Submission
    // -------------------------------------------------------------------------

    private fun validateAndSubmit() {
        // Prevent double-tap or submission while photo is still compressing/analyzing or blocked
        if (viewModel.submitState.value is SubmitIssueUiState.Submitting) return
        if (viewModel.photoState.value is PhotoAttachmentState.Compressing) return
        if (viewModel.aiState.value is AiAnalysisUiState.Analyzing) {
            binding.scrollReportForm.smoothScrollTo(0, (binding.cardAiDetection.top - 32).coerceAtLeast(0))
            return
        }
        if (viewModel.aiState.value is AiAnalysisUiState.NonCivic) {
            binding.scrollReportForm.smoothScrollTo(0, (binding.cardAiDetection.top - 32).coerceAtLeast(0))
            return
        }

        var firstInvalidView: android.view.View? = null

        val categoryId = viewModel.selectedCategoryId.value
        if (categoryId == null) {
            binding.tvCategoryError.isVisible = true
            firstInvalidView = binding.tvCategoryError
        } else {
            binding.tvCategoryError.isVisible = false
        }

        val title = binding.etIssueTitle.text?.toString().orEmpty()
        if (!ValidationUtils.isValidIssueTitle(title)) {
            binding.tilIssueTitle.error = getString(R.string.error_issue_title_invalid)
            if (firstInvalidView == null) firstInvalidView = binding.tilIssueTitle
        } else {
            binding.tilIssueTitle.error = null
        }

        val description = binding.etIssueDescription.text?.toString().orEmpty()
        if (!ValidationUtils.isValidIssueDescription(description)) {
            binding.tilIssueDescription.error = getString(R.string.error_issue_description_invalid)
            if (firstInvalidView == null) firstInvalidView = binding.tilIssueDescription
        } else {
            binding.tilIssueDescription.error = null
        }

        if (!viewModel.hasValidCoordinates()) {
            binding.tvGpsError.isVisible = true
            if (firstInvalidView == null) firstInvalidView = binding.cardGpsStatus
        } else {
            binding.tvGpsError.isVisible = false
        }

        val address = binding.etAddress.text?.toString().orEmpty()
        if (!ValidationUtils.isValidAddress(address)) {
            binding.tilAddress.error = getString(R.string.error_address_invalid)
            if (firstInvalidView == null) firstInvalidView = binding.tilAddress
        } else {
            binding.tilAddress.error = null
        }

        if (firstInvalidView != null) {
            binding.scrollReportForm.smoothScrollTo(0, (firstInvalidView.top - 32).coerceAtLeast(0))
            return
        }

        viewModel.submitIssue(
            title = title,
            description = description,
            address = address,
            locality = binding.etLocality.text?.toString(),
            isPublic = binding.switchIsPublic.isChecked,
            isAnonymous = binding.switchIsAnonymous.isChecked
        )
    }

    private fun finishWithCreatedIssue(openDetails: Boolean) {
        val created = lastCreatedIssue
        val resultIntent = Intent().apply {
            if (created != null) {
                putExtra(EXTRA_CREATED_ISSUE_ID, created.id)
                putExtra(EXTRA_CREATED_ISSUE_REF, created.complaintReference)
                putExtra(EXTRA_OPEN_CREATED_DETAILS, openDetails)
            }
        }
        setResult(RESULT_OK, resultIntent)
        finish()
    }

    private fun renderJurisdictionState(state: JurisdictionUiState) {
        when (state) {
            is JurisdictionUiState.Idle -> {
                binding.layoutJurisdictionCard.isVisible = false
            }
            is JurisdictionUiState.Detecting -> {
                binding.layoutJurisdictionCard.isVisible = true
                binding.tvJurisdictionStatus.setText(R.string.v3_jurisdiction_detecting)
                binding.btnChangeJurisdiction.isVisible = false
            }
            is JurisdictionUiState.Detected -> {
                binding.layoutJurisdictionCard.isVisible = true
                val suffix = if (state.manuallySelected) " (Manually selected)" else ""
                binding.tvJurisdictionStatus.text = getString(
                    R.string.v3_jurisdiction_detected_format,
                    state.jurisdiction.displayLabel + suffix
                )
                binding.btnChangeJurisdiction.isVisible = state.available.isNotEmpty()
            }
            is JurisdictionUiState.Unconfigured -> {
                binding.layoutJurisdictionCard.isVisible = true
                binding.tvJurisdictionStatus.text = state.message?.takeIf { it.isNotBlank() }
                    ?: getString(R.string.v3_jurisdiction_unconfigured)
                binding.btnChangeJurisdiction.isVisible = false
            }
            is JurisdictionUiState.NotMatched -> {
                binding.layoutJurisdictionCard.isVisible = true
                binding.tvJurisdictionStatus.text = state.message?.takeIf { it.isNotBlank() }
                    ?: getString(R.string.v3_jurisdiction_not_matched)
                binding.btnChangeJurisdiction.isVisible = state.available.isNotEmpty()
            }
            is JurisdictionUiState.Error -> {
                binding.layoutJurisdictionCard.isVisible = true
                binding.tvJurisdictionStatus.text = state.message
                binding.btnChangeJurisdiction.isVisible = viewModel.getAvailableJurisdictions().isNotEmpty()
            }
        }
    }

    private fun showJurisdictionPickerDialog() {
        val items = viewModel.getAvailableJurisdictions()
        if (items.isEmpty()) return
        val labels = items.map { it.displayLabel }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.v3_jurisdiction_dialog_title)
            .setItems(labels) { _, which ->
                items.getOrNull(which)?.let { viewModel.selectJurisdictionManually(it) }
            }
            .setNeutralButton(R.string.v3_jurisdiction_clear) { _, _ ->
                viewModel.selectJurisdictionManually(null)
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun renderTranslationPreviewState(state: TranslationPreviewUiState) {
        when (state) {
            is TranslationPreviewUiState.Idle -> {
                binding.tvTranslationPreview.isVisible = false
                binding.btnPreviewTranslation.isEnabled = true
            }
            is TranslationPreviewUiState.Loading -> {
                binding.tvTranslationPreview.isVisible = true
                binding.tvTranslationPreview.setText(R.string.v3_translate_preview_loading)
                binding.btnPreviewTranslation.isEnabled = false
            }
            is TranslationPreviewUiState.Ready -> {
                binding.btnPreviewTranslation.isEnabled = true
                val d = state.preview
                val formatted = buildString {
                    append(getString(R.string.v3_translate_preview_title))
                    d.targetLanguage?.let { append(" (${it.uppercase(Locale.US)})") }
                    d.translatedTitle?.takeIf { it.isNotBlank() }?.let { append("\nTitle: $it") }
                    d.translatedDescription?.takeIf { it.isNotBlank() }?.let { append("\nDescription: $it") }
                    d.translatedText?.takeIf { it.isNotBlank() }?.let { append("\n$it") }
                    if (d.fallbackUsed && !d.message.isNullOrBlank()) {
                        append("\n(${d.message})")
                    }
                }
                binding.tvTranslationPreview.isVisible = true
                binding.tvTranslationPreview.text = formatted
            }
            is TranslationPreviewUiState.Error -> {
                binding.btnPreviewTranslation.isEnabled = true
                binding.tvTranslationPreview.isVisible = true
                binding.tvTranslationPreview.text = state.message
            }
        }
    }

    private fun requestAiDescriptionImprovement() {
        val original = binding.etIssueDescription.text?.toString()?.trim().orEmpty()
        if (original.length < 5) {
            binding.tilIssueDescription.error = "Please enter at least 5 characters first."
            return
        }
        binding.tilIssueDescription.error = null
        binding.btnAiImproveDescription.isEnabled = false
        binding.btnAiImproveDescription.setText(R.string.v4_ai_improving)
        val repo = com.example.repositories.V4EnhancementsRepository()
        val selectedCatId = viewModel.selectedCategoryId.value
        val selectedCat = (viewModel.categoriesState.value as? CategoriesUiState.Success)
            ?.categories
            ?.firstOrNull { it.id == selectedCatId }
            ?.displayName
        lifecycleScope.launch {
            val res = repo.improveDescription(
                description = original,
                title = binding.etIssueTitle.text?.toString()?.trim(),
                categoryName = selectedCat,
                locationText = binding.etAddress.text?.toString()?.trim()
            )
            binding.btnAiImproveDescription.isEnabled = true
            binding.btnAiImproveDescription.setText(R.string.v4_ai_improve_btn)
            when (res) {
                is com.example.network.ApiResult.Success -> showAiImproveReviewDialog(res.data, repo)
                is com.example.network.ApiResult.Error ->
                    com.google.android.material.snackbar.Snackbar.make(
                        binding.root,
                        res.message,
                        com.google.android.material.snackbar.Snackbar.LENGTH_LONG
                    ).show()
            }
        }
    }

    private fun showAiImproveReviewDialog(
        data: com.example.models.ImproveDescriptionResponse,
        repo: com.example.repositories.V4EnhancementsRepository
    ) {
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val tvOrig = android.widget.TextView(this).apply {
            text = "Original Description:\n${data.originalDescription}"
            textSize = 12f
        }
        val etSuggestion = android.widget.EditText(this).apply {
            setText(data.improvedDescription)
            minLines = 3
        }
        val tvLabel = android.widget.TextView(this).apply {
            val mode = if (data.aiGenerated) "AI Improved Description:" else "Suggested Cleanup (AI Unavailable Fallback):"
            text = "\n$mode\n${data.preservedFactsNote.orEmpty()}"
            textSize = 12f
        }
        box.addView(tvOrig)
        box.addView(tvLabel)
        box.addView(etSuggestion)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.v4_ai_improve_dialog_title)
            .setView(box)
            .setNegativeButton(R.string.v4_ai_reject_btn) { _, _ ->
                data.improvementId?.let { id -> lifecycleScope.launch { repo.recordDescriptionAction(id, "rejected") } }
            }
            .setNeutralButton(R.string.v4_ai_accept_btn) { _, _ ->
                binding.etIssueDescription.setText(data.improvedDescription)
                data.improvementId?.let { id -> lifecycleScope.launch { repo.recordDescriptionAction(id, "accepted") } }
            }
            .setPositiveButton("Apply Edited") { _, _ ->
                val edited = etSuggestion.text?.toString()?.trim().orEmpty()
                if (edited.isNotEmpty()) binding.etIssueDescription.setText(edited)
                val act = if (edited == data.improvedDescription) "accepted" else "edited"
                data.improvementId?.let { id -> lifecycleScope.launch { repo.recordDescriptionAction(id, act) } }
            }
            .show()
    }

    private fun resetScreenForAnotherIssue() {
        lastCreatedIssue = null
        userManuallyEditedAddress = false
        lastAutoFilledAddress = null
        binding.etIssueTitle.setText("")
        binding.etIssueDescription.setText("")
        binding.etAddress.setText("")
        binding.etLocality.setText("")
        binding.switchIsPublic.isChecked = true
        binding.tilIssueTitle.error = null
        binding.tilIssueDescription.error = null
        binding.tilAddress.error = null
        binding.tvCategoryError.isVisible = false
        binding.tvGpsError.isVisible = false
        binding.tvAddressDetectedNote.isVisible = false
        binding.tvTranslationPreview.isVisible = false
        binding.layoutJurisdictionCard.isVisible = false
        binding.layoutReportSuccess.isVisible = false
        binding.layoutReportFormContainer.isVisible = true
        binding.scrollReportForm.scrollTo(0, 0)
        viewModel.resetForAnotherReport()
        if (hasLocationPermission()) {
            startGpsCapture()
        }
    }

    companion object {
        const val EXTRA_CREATED_ISSUE_ID = "extra_created_issue_id"
        const val EXTRA_CREATED_ISSUE_REF = "extra_created_issue_ref"
        const val EXTRA_OPEN_CREATED_DETAILS = "extra_open_created_details"
        const val EXTRA_DRAFT_ID = "extra_draft_id"
        private const val STATE_PENDING_CAMERA_PATH = "state_pending_camera_path"
        private const val STATE_PENDING_CAMERA_URI = "state_pending_camera_uri"
        private const val STATE_READY_PHOTO_PATH = "state_ready_photo_path"
        private const val STATE_EDITING_DRAFT_ID = "state_editing_draft_id"
    }
}
