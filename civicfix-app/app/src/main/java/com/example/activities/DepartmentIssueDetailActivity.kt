package com.example.activities

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import coil.request.CachePolicy
import com.example.R
import com.example.adapters.UnifiedTimelineAdapter
import com.example.databinding.ActivityDepartmentIssueDetailBinding
import com.example.models.AdminIssueDetail
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.SessionExpiryBus
import com.example.models.BackendTimelineEvent
import com.example.repositories.DepartmentAdminRepository
import com.example.repositories.IssueRepository
import com.example.utils.DateFormatter
import com.example.utils.EdgeToEdgeHelper
import com.example.utils.EvidenceTimelineBuilder
import com.example.utils.ImageCompressor
import com.example.utils.MediaUrlHelper
import com.example.utils.PriorityBadgeHelper
import com.example.utils.SlaHelper
import com.example.utils.StatusBadgeHelper
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.io.File

/**
 * Department Administrator Issue Detail screen (V2.1).
 * Calls GET /api/department-admin/issues/:id (strictly scoped to own department)
 * and enforces exact backend transitions:
 * - Assigned -> Start Work (PATCH /start) or Escalate (PATCH /escalate with mandatory reason)
 * - In Progress -> Upload Resolution Photo & Resolve (POST /resolve multipart) or Escalate
 */
class DepartmentIssueDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDepartmentIssueDetailBinding
    private val repo = DepartmentAdminRepository()
    private val issueRepo = IssueRepository()
    private val timelineAdapter = UnifiedTimelineAdapter { imageUrl, title ->
        showAuthenticatedPhotoDialog(imageUrl, title)
    }

    private var issueId: Int = -1
    private var hasMutated: Boolean = false
    private var pendingCameraFile: File? = null
    private var readyProofFile: File? = null

    private val photoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) compressProofFromUri(uri) }

    private val openDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) compressProofFromUri(uri) }

    private val takePictureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { ok ->
        val file = pendingCameraFile
        pendingCameraFile = null
        if (ok && file != null && file.exists() && file.length() > 0L) {
            compressProofFromFile(file)
        } else {
            runCatching { file?.delete() }
        }
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchCamera()
        else Snackbar.make(binding.rootDeptDetail, R.string.report_camera_permission_denied, Snackbar.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        binding = ActivityDepartmentIssueDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (!ensureDepartmentAdminSession()) return

        EdgeToEdgeHelper.applySystemBarsPadding(binding.headerDeptDetail, applyTop = true, applyBottom = false)
        EdgeToEdgeHelper.applySystemBarsPadding(binding.layoutDeptDetailBody, applyTop = false, applyBottom = true)

        issueId = intent.getIntExtra(EXTRA_ISSUE_ID, -1)
        if (issueId <= 0) {
            finish()
            return
        }
        binding.tvDeptDetailHeaderRef.text = intent.getStringExtra(EXTRA_REF).orEmpty()

        binding.rvDeptTimeline.layoutManager = LinearLayoutManager(this)
        binding.rvDeptTimeline.adapter = timelineAdapter

        binding.btnDeptDetailBack.setOnClickListener {
            if (hasMutated) setResult(RESULT_OK)
            finish()
        }
        binding.btnDeptDetailRefresh.setOnClickListener { loadDetail() }

        binding.btnDeptStartWork.setOnClickListener { confirmStartWork() }
        binding.btnDeptPickCamera.setOnClickListener { requestCameraAndLaunch() }
        binding.btnDeptPickGallery.setOnClickListener { launchGallery() }
        binding.btnDeptSubmitResolve.setOnClickListener { submitResolution() }
        binding.btnDeptEscalate.setOnClickListener { showEscalateDialog() }

        observeSessionExpiry()
        loadDetail()
    }

    private fun ensureDepartmentAdminSession(): Boolean {
        val session = ApiClient.getSessionManager()
        val user = session.getCachedUser()
        if (user == null || !session.isLoggedIn() || !user.isDepartmentAdmin) {
            if (user != null && session.isLoggedIn()) {
                startActivity(RoleRouter.createRoleHomeIntent(this, user))
            } else {
                startActivity(RoleRouter.createLoginIntent(this))
            }
            finish()
            return false
        }
        return true
    }

    private fun observeSessionExpiry() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                SessionExpiryBus.sessionExpired.collect {
                    startActivity(
                        RoleRouter.createLoginIntent(
                            this@DepartmentIssueDetailActivity,
                            sessionExpired = true,
                            revokedReason = SessionExpiryBus.consumeReason()
                        )
                    )
                    finish()
                }
            }
        }
    }

    private fun loadDetail() {
        binding.progressDeptDetail.isVisible = true
        binding.tvDeptDetailError.isVisible = false
        lifecycleScope.launch {
            coroutineScope {
                val detailDeferred = async { repo.getIssueDetail(issueId) }
                val timelineDeferred = async { issueRepo.getIssueTimeline(issueId) }

                val res = detailDeferred.await()
                val timelineRes = timelineDeferred.await()

                when (res) {
                    is ApiResult.Success -> {
                        binding.progressDeptDetail.isVisible = false
                        val backendEvents = (timelineRes as? ApiResult.Success)?.data?.effectiveEvents.orEmpty()
                        bindDetail(res.data, backendEvents)
                    }
                    is ApiResult.Error -> {
                        binding.progressDeptDetail.isVisible = false
                        binding.tvDeptDetailError.isVisible = true
                        binding.tvDeptDetailError.text = res.message
                    }
                }
            }
        }
    }

    private fun bindDetail(detail: AdminIssueDetail, backendTimeline: List<BackendTimelineEvent> = emptyList()) {
        binding.cardDeptIssueOverview.isVisible = true
        binding.cardDeptActions.isVisible = true

        binding.tvDeptDetailHeaderRef.text = detail.complaintReference
        binding.tvDeptDetailRef.text = detail.complaintReference
        binding.tvDeptDetailTitle.text = detail.title
        binding.tvDeptDetailDescription.text = buildString {
            append(detail.description)
            if (!detail.translatedDescription.isNullOrBlank() && detail.translatedDescription != detail.description) {
                append("\n\n[${(detail.translatedLanguage ?: "EN").uppercase()} Translation]\n${detail.translatedDescription}")
            }
        }

        StatusBadgeHelper.applyToBadge(this, binding.tvDeptDetailStatus, detail.status)
        PriorityBadgeHelper.applyToBadge(this, binding.tvDeptDetailPriority, detail.priorityLevel, detail.priorityScore)

        val sla = SlaHelper.evaluate(
            status = detail.status,
            submittedAtIso = detail.submittedAt,
            hoursElapsedFromServer = detail.hoursElapsed,
            hoursOverdueFromServer = detail.hoursOverdue,
            slaTargetHours = detail.slaTargetHours ?: SlaHelper.DEFAULT_SLA_HOURS,
            slaStatusFromServer = detail.slaStatus,
            resolutionDueAtIso = detail.resolutionDueAt
        )
        binding.tvDeptDetailMeta.text = buildString {
            append("Address: ${detail.address}")
            detail.locality?.takeIf { it.isNotBlank() }?.let { append(" ($it)") }
            detail.jurisdictionName?.takeIf { it.isNotBlank() }?.let { append("\nWard / Jurisdiction: $it") }
            detail.citizen?.name?.takeIf { it.isNotBlank() }?.let { append("\nCitizen: $it") }
            detail.citizen?.phone?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
            if (detail.submittedAt.isNotBlank()) {
                append("\nSubmitted: ${DateFormatter.formatDateTime(detail.submittedAt)}")
            }
            append("\n${sla.label}")
        }

        val resolvedImg = ApiClient.getSessionManager().resolveAbsoluteUrl(detail.effectiveImageUrl)
        binding.ivDeptDetailPhoto.isVisible = resolvedImg != null
        if (resolvedImg != null) {
            binding.ivDeptDetailPhoto.load(resolvedImg, ApiClient.getAuthenticatedImageLoader()) {
                crossfade(true)
                placeholder(R.drawable.ic_image_placeholder)
                error(R.drawable.ic_image_placeholder)
            }
        }

        // Strict V2.1 Department Admin state machine
        val isAssigned = detail.status.equals("Assigned", ignoreCase = true)
        val isInProgress = detail.status.equals("In Progress", ignoreCase = true)
        binding.btnDeptStartWork.isVisible = isAssigned
        binding.layoutDeptResolveBox.isVisible = isInProgress
        binding.btnDeptEscalate.isVisible = isAssigned || isInProgress
        binding.tvDeptNoActionsNote.isVisible = !isAssigned && !isInProgress
        if (!isAssigned && !isInProgress) {
            binding.tvDeptNoActionsNote.text =
                "Complaint is currently \"${detail.status}\". No further Department Admin transitions are permitted."
        }

        // Render evidence gallery
        binding.layoutDeptEvidenceList.removeAllViews()
        if (detail.resolutionEvidence.isEmpty()) {
            binding.layoutDeptEvidenceList.addView(TextView(this).apply {
                setText(R.string.detail_no_evidence)
                textSize = 13f
                setTextColor(ContextCompat.getColor(this@DepartmentIssueDetailActivity, R.color.text_secondary))
            })
        } else {
            detail.resolutionEvidence.forEach { ev ->
                val card = MaterialCardView(this).apply {
                    radius = 12f * resources.displayMetrics.density
                    cardElevation = 0f
                    setCardBackgroundColor(ContextCompat.getColor(this@DepartmentIssueDetailActivity, R.color.civic_surface))
                    strokeColor = ContextCompat.getColor(this@DepartmentIssueDetailActivity, R.color.civic_outline)
                    strokeWidth = (1 * resources.displayMetrics.density).toInt()
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (8 * resources.displayMetrics.density).toInt() }
                }
                val box = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    val p = (10 * resources.displayMetrics.density).toInt()
                    setPadding(p, p, p, p)
                }
                val labelTv = TextView(this).apply {
                    text = getString(R.string.detail_after_photo_label)
                    textSize = 11f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@DepartmentIssueDetailActivity, R.color.civic_success))
                    setPadding(0, 0, 0, (6 * resources.displayMetrics.density).toInt())
                }
                val iv = ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        (180 * resources.displayMetrics.density).toInt()
                    )
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    contentDescription = getString(R.string.detail_after_photo_label)
                }
                val proofUrl = MediaUrlHelper.evidenceImageUrl(detail.id, ev)
                iv.load(proofUrl, ApiClient.getAuthenticatedImageLoader())
                iv.setOnClickListener {
                    showAuthenticatedPhotoDialog(proofUrl, getString(R.string.detail_after_photo_label))
                }
                val statusTag = ev.verificationStatus?.uppercase() ?: "EVIDENCE"
                val tv = TextView(this).apply {
                    text = "$statusTag • ${ev.notes.orEmpty()} • ${DateFormatter.formatDateTime(ev.effectiveCreatedAt)}"
                    textSize = 12f
                    setPadding(0, 8, 0, 0)
                }
                box.addView(labelTv)
                box.addView(iv)
                box.addView(tv)
                card.addView(box)
                binding.layoutDeptEvidenceList.addView(card)
            }
        }

        val timelineEvents = if (backendTimeline.isNotEmpty()) {
            EvidenceTimelineBuilder.fromBackendTimeline(detail.id, backendTimeline)
        } else {
            EvidenceTimelineBuilder.buildForAdminIssue(detail)
        }
        timelineAdapter.submitList(timelineEvents)

        com.example.utils.V4IssueGovernanceHelper.bindIssueV4Section(
            context = this,
            container = binding.layoutDeptV4Container,
            scope = lifecycleScope,
            issueId = detail.id,
            isAdmin = true,
            canModifyLinksAndDecisions = true
        ) {
            loadDetail()
        }
    }

    private fun showAuthenticatedPhotoDialog(imageUrl: String, title: String) {
        val iv = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (320 * resources.displayMetrics.density).toInt()
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = title
        }
        iv.load(imageUrl, ApiClient.getAuthenticatedImageLoader()) {
            placeholder(R.drawable.ic_image_placeholder)
            error(R.drawable.ic_image_placeholder)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(iv)
            .setPositiveButton(R.string.action_close, null)
            .show()
    }

    private fun confirmStartWork() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dept_start_confirm_title)
            .setMessage(R.string.dept_start_confirm_message)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.dept_action_start_work) { _, _ ->
                binding.progressDeptDetail.isVisible = true
                lifecycleScope.launch {
                    when (val res = repo.startWork(issueId, null)) {
                        is ApiResult.Success -> {
                            hasMutated = true
                            Snackbar.make(binding.rootDeptDetail, R.string.dept_started_success, Snackbar.LENGTH_LONG).show()
                            loadDetail()
                        }
                        is ApiResult.Error -> {
                            binding.progressDeptDetail.isVisible = false
                            Snackbar.make(binding.rootDeptDetail, res.message, Snackbar.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .show()
    }

    private fun submitResolution() {
        val file = readyProofFile
        if (file == null || !file.exists() || file.length() <= 0L) {
            Snackbar.make(binding.rootDeptDetail, "Please capture or select a resolution proof photo first.", Snackbar.LENGTH_LONG).show()
            return
        }
        binding.progressDeptDetail.isVisible = true
        binding.btnDeptSubmitResolve.isEnabled = false
        lifecycleScope.launch {
            when (val res = repo.resolveIssueWithEvidence(issueId, file, binding.etDeptResolveNotes.text?.toString())) {
                is ApiResult.Success -> {
                    hasMutated = true
                    runCatching { readyProofFile?.delete() }
                    readyProofFile = null
                    binding.ivDeptResolvePreview.isVisible = false
                    binding.tvDeptResolvePhotoMeta.isVisible = false
                    binding.etDeptResolveNotes.setText("")
                    binding.btnDeptSubmitResolve.isEnabled = true
                    Snackbar.make(binding.rootDeptDetail, R.string.dept_resolved_success, Snackbar.LENGTH_LONG).show()
                    loadDetail()
                }
                is ApiResult.Error -> {
                    binding.progressDeptDetail.isVisible = false
                    binding.btnDeptSubmitResolve.isEnabled = true
                    Snackbar.make(binding.rootDeptDetail, res.message, Snackbar.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showEscalateDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.dept_escalate_reason_hint)
            minLines = 2
            setPadding(48, 32, 48, 24)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dept_escalate_dialog_title)
            .setView(input)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.dept_action_escalate) { _, _ ->
                val reason = input.text?.toString()?.trim().orEmpty()
                if (reason.length < 5) {
                    Snackbar.make(binding.rootDeptDetail, "Mandatory escalation reason must be at least 5 characters.", Snackbar.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                binding.progressDeptDetail.isVisible = true
                lifecycleScope.launch {
                    when (val res = repo.escalateIssue(issueId, reason)) {
                        is ApiResult.Success -> {
                            hasMutated = true
                            Snackbar.make(binding.rootDeptDetail, R.string.dept_escalated_success, Snackbar.LENGTH_LONG).show()
                            loadDetail()
                        }
                        is ApiResult.Error -> {
                            binding.progressDeptDetail.isVisible = false
                            Snackbar.make(binding.rootDeptDetail, res.message, Snackbar.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .show()
    }

    private fun requestCameraAndLaunch() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (granted) launchCamera() else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }

    private fun launchCamera() {
        runCatching {
            val f = ImageCompressor.createTempCameraFile(this)
            val uri = FileProvider.getUriForFile(this, "${applicationContext.packageName}.fileprovider", f)
            pendingCameraFile = f
            takePictureLauncher.launch(uri)
        }.onFailure {
            Snackbar.make(binding.rootDeptDetail, R.string.report_camera_unavailable, Snackbar.LENGTH_LONG).show()
        }
    }

    private fun launchGallery() {
        val available = runCatching { ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(this) }.getOrDefault(false)
        if (available) {
            runCatching {
                photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                return
            }
        }
        runCatching { openDocumentLauncher.launch(arrayOf("image/*")) }
    }

    private fun compressProofFromUri(uri: Uri) {
        lifecycleScope.launch {
            runCatching { ImageCompressor.compressToJpeg(this@DepartmentIssueDetailActivity, uri) }
                .onSuccess { onProofReady(it.file, it.sizeBytes) }
                .onFailure { Snackbar.make(binding.rootDeptDetail, it.message ?: "Image error", Snackbar.LENGTH_LONG).show() }
        }
    }

    private fun compressProofFromFile(file: File) {
        lifecycleScope.launch {
            runCatching { ImageCompressor.compressFileToJpeg(this@DepartmentIssueDetailActivity, file, deleteSourceAfter = true) }
                .onSuccess { onProofReady(it.file, it.sizeBytes) }
                .onFailure { Snackbar.make(binding.rootDeptDetail, it.message ?: "Image error", Snackbar.LENGTH_LONG).show() }
        }
    }

    private fun onProofReady(file: File, sizeBytes: Long) {
        runCatching { readyProofFile?.delete() }
        readyProofFile = file
        binding.ivDeptResolvePreview.isVisible = true
        binding.ivDeptResolvePreview.load(file) {
            memoryCachePolicy(CachePolicy.DISABLED)
            diskCachePolicy(CachePolicy.DISABLED)
        }
        binding.tvDeptResolvePhotoMeta.isVisible = true
        binding.tvDeptResolvePhotoMeta.text = getString(
            R.string.report_photo_ready_format,
            ImageCompressor.formatFileSize(sizeBytes)
        )
    }

    override fun onDestroy() {
        runCatching { readyProofFile?.delete() }
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_ISSUE_ID = "extra_dept_issue_id"
        private const val EXTRA_REF = "extra_dept_ref"

        fun createIntent(context: Context, issueId: Int, ref: String? = null): Intent {
            return Intent(context, DepartmentIssueDetailActivity::class.java).apply {
                putExtra(EXTRA_ISSUE_ID, issueId)
                if (!ref.isNullOrBlank()) putExtra(EXTRA_REF, ref)
            }
        }
    }
}
