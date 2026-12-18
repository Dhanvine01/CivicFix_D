package com.example.activities

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import com.example.R
import com.example.adapters.EscalationLogAdapter
import com.example.adapters.UnifiedTimelineAdapter
import com.example.databinding.ActivityAdminComplaintDetailBinding
import com.example.models.AdminIssueDetail
import com.example.models.Department
import com.example.models.DepartmentAdminAccount
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.SessionExpiryBus
import com.example.utils.DateFormatter
import com.example.utils.EdgeToEdgeHelper
import com.example.utils.EvidenceTimelineBuilder
import com.example.utils.MediaUrlHelper
import com.example.utils.PriorityBadgeHelper
import com.example.utils.SlaHelper
import com.example.utils.StatusBadgeHelper
import com.example.utils.ValidationUtils
import com.example.viewmodels.AdminComplaintDetailUiState
import com.example.viewmodels.AdminComplaintDetailViewModel
import com.example.viewmodels.AdminStatusUpdateState
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Super Admin Complaint Detail & Governance Workflow screen (V2.1).
 * Enforces super_admin-only role access, renders full backend detail from
 * GET /api/super-admin/issues/:id, provides Verify/Assign/Reassign/Reject/Priority actions,
 * and preserves dynamic allowed_next_statuses transitions.
 */
class AdminComplaintDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAdminComplaintDetailBinding
    private val viewModel: AdminComplaintDetailViewModel by viewModels()

    private val timelineAdapter = UnifiedTimelineAdapter { imageUrl, title ->
        showAuthenticatedPhotoDialog(imageUrl, title)
    }
    private val escalationAdapter = EscalationLogAdapter()

    private var issueId: Int = -1
    private var selectedNextStatus: String? = null
    private var renderedAllowedStatuses: List<String> = emptyList()
    private var hasInitializedFormFields = false
    private var showingOriginalPhoto = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        binding = ActivityAdminComplaintDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (!ensureAdminSession()) return

        EdgeToEdgeHelper.applySystemBarsPadding(
            binding.headerAdminDetail,
            applyTop = true,
            applyBottom = false
        )
        EdgeToEdgeHelper.applySystemBarsPadding(
            binding.scrollAdminDetailContent,
            applyTop = false,
            applyBottom = true
        )

        issueId = intent.getIntExtra(EXTRA_ISSUE_ID, -1)
        if (issueId <= 0) {
            finish()
            return
        }

        val initialRef = intent.getStringExtra(EXTRA_COMPLAINT_REF)
        if (!initialRef.isNullOrBlank()) {
            binding.tvAdminDetailHeaderRef.text = initialRef
        }

        setupViews()
        setupBackHandling()
        observeStates()

        if (savedInstanceState == null) {
            viewModel.loadDetail(issueId, isPullToRefresh = false)
        }
    }

    private fun ensureAdminSession(): Boolean {
        val session = ApiClient.getSessionManager()
        val user = session.getCachedUser()
        if (user == null || !session.isLoggedIn() || !user.isSuperAdmin) {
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

    private fun setupViews() {
        binding.rvAdminDetailTimeline.layoutManager = LinearLayoutManager(this)
        binding.rvAdminDetailTimeline.adapter = timelineAdapter

        binding.rvAdminEscalationLogs.layoutManager = LinearLayoutManager(this)
        binding.rvAdminEscalationLogs.adapter = escalationAdapter

        binding.btnAdminDetailBack.setOnClickListener {
            finishWithResultIfUpdated()
        }
        binding.btnAdminDetailRefresh.setOnClickListener {
            viewModel.loadDetail(issueId, isPullToRefresh = true)
        }
        binding.swipeRefreshAdminDetail.setColorSchemeResources(R.color.admin_slate, R.color.civic_teal)
        binding.swipeRefreshAdminDetail.setOnRefreshListener {
            viewModel.loadDetail(issueId, isPullToRefresh = true)
        }
        binding.btnAdminDetailRetry.setOnClickListener {
            viewModel.loadDetail(issueId, isPullToRefresh = false)
        }

        binding.chipGroupAllowedStatuses.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: View.NO_ID
            val chip = if (checkedId != View.NO_ID) {
                binding.chipGroupAllowedStatuses.findViewById<Chip>(checkedId)
            } else {
                null
            }
            selectedNextStatus = chip?.tag as? String
        }

        binding.btnAdminUpdateStatus.setOnClickListener {
            confirmAndSubmitStatusUpdate()
        }

        binding.btnSuperAdminVerify.setOnClickListener {
            viewModel.uiState.value.detail?.let { showVerifyDialog(it) }
        }
        binding.btnSuperAdminReject.setOnClickListener {
            viewModel.uiState.value.detail?.let { showRejectDialog(it) }
        }
        binding.btnSuperAdminAssign.setOnClickListener {
            viewModel.uiState.value.detail?.let { openAssignmentDialog(it, isReassign = false) }
        }
        binding.btnSuperAdminReassign.setOnClickListener {
            viewModel.uiState.value.detail?.let { openAssignmentDialog(it, isReassign = true) }
        }
        binding.btnSuperAdminPriority.setOnClickListener {
            viewModel.uiState.value.detail?.let { showPriorityFactorsDialog(it) }
        }
    }

    private fun setupBackHandling() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finishWithResultIfUpdated()
            }
        })
    }

    private fun finishWithResultIfUpdated() {
        if (viewModel.hasUpdatedStatus) {
            setResult(RESULT_OK)
        }
        finish()
    }

    private fun observeStates() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { renderUiState(it) }
                }
                launch {
                    viewModel.updateState.collect { renderUpdateState(it) }
                }
                launch {
                    SessionExpiryBus.sessionExpired.collect {
                        startActivity(
                            RoleRouter.createLoginIntent(
                                this@AdminComplaintDetailActivity,
                                sessionExpired = true,
                                revokedReason = SessionExpiryBus.consumeReason()
                            )
                        )
                        finish()
                    }
                }
            }
        }
    }

    private fun renderUiState(state: AdminComplaintDetailUiState) {
        binding.swipeRefreshAdminDetail.isRefreshing = state.isRefreshing

        val showLoading = state.isLoading && state.detail == null
        val showError = !showLoading && state.errorMessage != null && state.detail == null
        val showContent = !showLoading && state.detail != null

        binding.layoutAdminDetailLoading.isVisible = showLoading
        binding.layoutAdminDetailError.isVisible = showError
        binding.scrollAdminDetailContent.isVisible = showContent

        if (showError) {
            binding.tvAdminDetailErrorMessage.text = state.errorMessage
        }

        val detail = state.detail ?: return
        bindDetail(detail)
    }

    private fun bindDetail(detail: AdminIssueDetail) {
        binding.tvAdminDetailHeaderRef.text = detail.complaintReference
        binding.tvAdminDetailRef.text = detail.complaintReference
        StatusBadgeHelper.applyToBadge(this, binding.tvAdminDetailStatus, detail.status)
        PriorityBadgeHelper.applyToBadge(this, binding.tvAdminDetailPriority, detail.priorityLevel, detail.priorityScore)

        binding.tvAdminDetailTitle.text = detail.title
        binding.tvAdminDetailCategory.text = detail.categoryName?.takeIf { it.isNotBlank() }
            ?: getString(R.string.category_uncategorized)

        val summaryParts = buildList {
            detail.effectiveDepartmentName?.let { add("Dept: $it") }
            detail.assignedAdminName?.takeIf { it.isNotBlank() }?.let { add("Admin: $it") }
            add("Ward: ${detail.jurisdictionName?.takeIf { it.isNotBlank() } ?: "Unassigned (Tap to set)"}")
            detail.locality?.takeIf { it.isNotBlank() }?.let { add("Locality: $it") }
            if (detail.supporterCount > 0) add("Supporters: ${detail.supporterCount}")
        }
        binding.tvAdminDetailAssignmentSummary.isVisible = summaryParts.isNotEmpty()
        binding.tvAdminDetailAssignmentSummary.text = summaryParts.joinToString(" • ")
        binding.tvAdminDetailAssignmentSummary.setOnClickListener {
            openJurisdictionCorrectionDialog(detail)
        }

        val sla = SlaHelper.evaluate(
            status = detail.status,
            submittedAtIso = detail.submittedAt,
            hoursElapsedFromServer = detail.hoursElapsed,
            hoursOverdueFromServer = detail.hoursOverdue,
            slaTargetHours = detail.slaTargetHours ?: SlaHelper.DEFAULT_SLA_HOURS,
            slaStatusFromServer = detail.slaStatus,
            resolutionDueAtIso = detail.resolutionDueAt
        )
        binding.tvAdminDetailSubmittedAt.text = buildString {
            append(getString(R.string.detail_submitted_on, DateFormatter.formatDateTime(detail.submittedAt)))
            append("\n${sla.label}")
        }
        val descDisplay = buildString {
            append(detail.description)
            if (!detail.translatedDescription.isNullOrBlank() && detail.translatedDescription != detail.description) {
                append("\n\n[${(detail.translatedLanguage ?: "EN").uppercase()} Translation]\n${detail.translatedDescription}")
            }
        }
        binding.tvAdminDetailDescription.text = descDisplay

        // Super Admin V2.1 Governance buttons gated strictly by current workflow status
        val isPending = detail.status.equals("Pending", ignoreCase = true)
        val isVerified = detail.status.equals("Verified", ignoreCase = true)
        val isAssigned = detail.status.equals("Assigned", ignoreCase = true)
        val isInProgress = detail.status.equals("In Progress", ignoreCase = true)
        val isEscalated = detail.status.equals("Escalated", ignoreCase = true)
        val isTerminal = detail.status.equals("Closed", ignoreCase = true) ||
            detail.status.equals("Rejected", ignoreCase = true)

        binding.btnSuperAdminVerify.isVisible = isPending
        binding.btnSuperAdminAssign.isVisible = isVerified || (isEscalated && detail.departmentId == null)
        binding.btnSuperAdminReassign.isVisible = isAssigned || isInProgress || (isEscalated && detail.departmentId != null)
        binding.btnSuperAdminReject.isVisible = isPending || isVerified || isAssigned || isInProgress || isEscalated
        binding.btnSuperAdminPriority.isVisible = !isTerminal

        // Status transition panel driven strictly by backend allowed_next_statuses
        val allowed = detail.allowedNextStatuses
        if (allowed.isEmpty()) {
            binding.layoutAdminStatusForm.isVisible = false
            binding.tvAdminTerminalNote.isVisible = true
            binding.tvAdminTerminalNote.text =
                getString(R.string.admin_terminal_status_note, detail.status)
        } else {
            binding.layoutAdminStatusForm.isVisible = true
            binding.tvAdminTerminalNote.isVisible = false
            populateAllowedStatusChips(allowed)
            if (!hasInitializedFormFields) {
                binding.etAdminDepartment.setText(detail.effectiveDepartmentName.orEmpty())
                hasInitializedFormFields = true
            }
        }

        // Citizen reporter info
        val citizen = detail.citizen
        binding.layoutAdminCitizenSection.isVisible = citizen != null
        if (citizen != null) {
            binding.tvAdminCitizenName.text = citizen.name
            val viewer = ApiClient.getSessionManager().getCachedUser()
            if (viewer?.isSuperAdmin == true && citizen.id != null && citizen.id > 0) {
                binding.tvAdminCitizenName.text = "${citizen.name}  (Tap to open Profile & Trust)"
                binding.tvAdminCitizenName.setOnClickListener {
                    startActivity(SuperAdminCitizenProfileActivity.createIntent(this, citizen.id))
                }
            }
            binding.tvAdminCitizenEmail.text = citizen.email.orEmpty()
            val phone = citizen.phone?.takeIf { it.isNotBlank() }
            binding.tvAdminCitizenPhone.text = phone ?: getString(R.string.profile_phone_not_set)
            binding.btnAdminCallCitizen.isVisible = phone != null
            if (phone != null) {
                binding.btnAdminCallCitizen.setOnClickListener {
                    runCatching { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone"))) }
                }
            }
            binding.btnAdminEmailCitizen.isVisible = !citizen.email.isNullOrBlank()
            binding.btnAdminEmailCitizen.setOnClickListener {
                val emailIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${citizen.email}")).apply {
                    putExtra(Intent.EXTRA_SUBJECT, "CivicFix Complaint ${detail.complaintReference}")
                }
                runCatching { startActivity(emailIntent) }
            }
        }

        // Photo via authenticated Coil (privacy-blurred by default; authorized admins may toggle original)
        val rawPhotoUrl = detail.effectiveImageUrl
        val resolvedProtectedUrl = ApiClient.getSessionManager().resolveAbsoluteUrl(rawPhotoUrl)
        val resolvedOriginalUrl = rawPhotoUrl?.let { raw ->
            val sep = if (raw.contains("?")) "&" else "?"
            ApiClient.getSessionManager().resolveAbsoluteUrl("${raw}${sep}variant=original")
        }
        if (resolvedProtectedUrl != null) {
            binding.ivAdminDetailPhoto.isVisible = true
            binding.tvAdminDetailPhotoFallback.isVisible = false
            val facesCount = detail.privacyFacesDetected ?: 0
            val platesCount = detail.privacyPlatesDetected ?: 0
            binding.tvAdminPhotoPrivacyStatus.isVisible = true
            binding.tvAdminPhotoPrivacyStatus.text = getString(
                R.string.admin_photo_privacy_protected,
                facesCount,
                platesCount
            )
            binding.btnAdminToggleOriginalPhoto.isVisible = resolvedOriginalUrl != null
            val activeUrl = if (showingOriginalPhoto && resolvedOriginalUrl != null) {
                resolvedOriginalUrl
            } else {
                resolvedProtectedUrl
            }
            binding.btnAdminToggleOriginalPhoto.setText(
                if (showingOriginalPhoto) R.string.admin_photo_view_protected else R.string.admin_photo_view_original
            )
            binding.btnAdminToggleOriginalPhoto.setOnClickListener {
                showingOriginalPhoto = !showingOriginalPhoto
                bindDetail(detail)
            }
            binding.ivAdminDetailPhoto.load(activeUrl, ApiClient.getAuthenticatedImageLoader()) {
                crossfade(true)
                placeholder(R.drawable.ic_image_placeholder)
                listener(
                    onError = { _, _ ->
                        binding.ivAdminDetailPhoto.isVisible = false
                        binding.tvAdminDetailPhotoFallback.isVisible = true
                        binding.tvAdminDetailPhotoFallback.setText(R.string.detail_photo_unavailable)
                    }
                )
            }
        } else {
            binding.ivAdminDetailPhoto.isVisible = false
            binding.tvAdminPhotoPrivacyStatus.isVisible = false
            binding.btnAdminToggleOriginalPhoto.isVisible = false
            binding.tvAdminDetailPhotoFallback.isVisible = true
            binding.tvAdminDetailPhotoFallback.setText(R.string.detail_no_photo)
        }

        // Location
        binding.tvAdminDetailAddress.text = detail.address
        val lat = detail.latitude
        val lng = detail.longitude
        if (ValidationUtils.isValidCoordinates(lat, lng) && lat != null && lng != null) {
            binding.tvAdminDetailCoords.isVisible = true
            binding.tvAdminDetailCoords.text = getString(R.string.report_gps_coords_format, lat, lng)
            binding.btnAdminDetailMaps.isVisible = true
            binding.btnAdminDetailMaps.setOnClickListener {
                openMapsPreview(lat, lng, detail.complaintReference)
            }
        } else {
            binding.tvAdminDetailCoords.isVisible = false
            binding.btnAdminDetailMaps.isVisible = false
        }

        // Resolution Evidence Gallery (V2.1)
        renderEvidenceList(detail)

        // Assignment History (V2.1)
        renderAssignmentHistory(detail)

        // Escalation logs
        escalationAdapter.submitList(detail.escalationLogs)
        binding.rvAdminEscalationLogs.isVisible = detail.escalationLogs.isNotEmpty()
        binding.tvAdminEscalationEmpty.isVisible = detail.escalationLogs.isEmpty()

        // Unified Chronological Evidence & Audit Timeline (prefer backend /api/issues/:id/timeline)
        val backendEvents = viewModel.uiState.value.backendTimeline
        val unifiedEvents = if (backendEvents.isNotEmpty()) {
            EvidenceTimelineBuilder.fromBackendTimeline(detail.id, backendEvents)
        } else {
            EvidenceTimelineBuilder.buildForAdminIssue(detail)
        }
        timelineAdapter.submitList(unifiedEvents)
        binding.rvAdminDetailTimeline.isVisible = unifiedEvents.isNotEmpty()
        binding.tvAdminTimelineEmpty.isVisible = unifiedEvents.isEmpty()

        com.example.utils.V4IssueGovernanceHelper.bindIssueV4Section(
            context = this,
            container = binding.layoutAdminV4Container,
            scope = lifecycleScope,
            issueId = detail.id,
            isAdmin = true,
            canModifyLinksAndDecisions = true
        ) {
            viewModel.loadDetail(detail.id)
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

    private fun renderEvidenceList(detail: AdminIssueDetail) {
        binding.layoutAdminEvidenceList.removeAllViews()
        val d = resources.displayMetrics.density
        if (detail.resolutionEvidence.isEmpty()) {
            binding.layoutAdminEvidenceList.addView(TextView(this).apply {
                setText(R.string.detail_no_evidence)
                textSize = 13f
                setTextColor(ContextCompat.getColor(this@AdminComplaintDetailActivity, R.color.text_tertiary))
            })
            return
        }
        detail.resolutionEvidence.forEach { ev ->
            val card = MaterialCardView(this).apply {
                radius = 12f * d
                cardElevation = 0f
                setCardBackgroundColor(ContextCompat.getColor(this@AdminComplaintDetailActivity, R.color.civic_surface))
                strokeColor = ContextCompat.getColor(this@AdminComplaintDetailActivity, R.color.civic_outline)
                strokeWidth = (1 * d).toInt()
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * d).toInt() }
            }
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val p = (12 * d).toInt()
                setPadding(p, p, p, p)
            }
            val labelTv = TextView(this).apply {
                text = getString(R.string.detail_after_photo_label)
                textSize = 11f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@AdminComplaintDetailActivity, R.color.civic_success))
                setPadding(0, 0, 0, (6 * d).toInt())
            }
            val iv = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (180 * d).toInt()
                )
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = getString(R.string.detail_after_photo_label)
            }
            val proofUrl = MediaUrlHelper.evidenceImageUrl(detail.id, ev.id)
            iv.load(proofUrl, ApiClient.getAuthenticatedImageLoader()) {
                placeholder(R.drawable.ic_image_placeholder)
            }
            iv.setOnClickListener {
                showAuthenticatedPhotoDialog(proofUrl, getString(R.string.detail_after_photo_label))
            }
            val tv = TextView(this).apply {
                text = buildString {
                    append(ev.verificationStatus?.uppercase() ?: "PROOF")
                    ev.uploadedByName?.let { append(" • By $it") }
                    ev.createdAt?.let { append(" • ${DateFormatter.formatDateTime(it)}") }
                    ev.notes?.takeIf { it.isNotBlank() }?.let { append("\n$it") }
                }
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@AdminComplaintDetailActivity, R.color.text_secondary))
                setPadding(0, (8 * d).toInt(), 0, 0)
            }
            box.addView(labelTv)
            box.addView(iv)
            box.addView(tv)
            card.addView(box)
            binding.layoutAdminEvidenceList.addView(card)
        }
    }

    private fun renderAssignmentHistory(detail: AdminIssueDetail) {
        binding.layoutAdminAssignmentsList.removeAllViews()
        val d = resources.displayMetrics.density
        if (detail.assignments.isEmpty()) {
            binding.layoutAdminAssignmentsList.addView(TextView(this).apply {
                text = "No department assignments yet."
                textSize = 13f
                setTextColor(ContextCompat.getColor(this@AdminComplaintDetailActivity, R.color.text_tertiary))
            })
            return
        }
        detail.assignments.forEach { a ->
            val card = MaterialCardView(this).apply {
                radius = 12f * d
                cardElevation = 0f
                setCardBackgroundColor(ContextCompat.getColor(this@AdminComplaintDetailActivity, R.color.civic_surface))
                strokeColor = ContextCompat.getColor(this@AdminComplaintDetailActivity, R.color.civic_outline)
                strokeWidth = (1 * d).toInt()
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * d).toInt() }
            }
            val tv = TextView(this).apply {
                val p = (12 * d).toInt()
                setPadding(p, p, p, p)
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(this@AdminComplaintDetailActivity, R.color.text_primary))
                text = buildString {
                    append(a.departmentName ?: "Department #${a.departmentId ?: "-"}")
                    val adminName = a.assignedAdminName ?: a.assignedToName
                    if (!adminName.isNullOrBlank()) append(" -> $adminName")
                    if (a.isActive) append(" [ACTIVE]")
                    a.reason?.takeIf { it.isNotBlank() }?.let { append("\nReason: $it") }
                    a.remarks?.takeIf { it.isNotBlank() }?.let { append("\nRemarks: $it") }
                    (a.assignedAt ?: a.createdAt)?.let { append("\n${DateFormatter.formatDateTime(it)}") }
                }
            }
            card.addView(tv)
            binding.layoutAdminAssignmentsList.addView(card)
        }
    }

    private fun showVerifyDialog(detail: AdminIssueDetail) {
        val input = EditText(this).apply {
            hint = "Verification remarks (optional)"
            setPadding(48, 24, 48, 16)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Verify ${detail.complaintReference}?")
            .setMessage("Moves complaint from Pending to Verified so it can be routed to a department.")
            .setView(input)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.super_admin_action_verify) { _, _ ->
                viewModel.verifyIssue(detail.id, input.text?.toString())
            }
            .show()
    }

    private fun showRejectDialog(detail: AdminIssueDetail) {
        val input = EditText(this).apply {
            hint = "Mandatory rejection reason (min 5 characters)"
            minLines = 2
            setPadding(48, 24, 48, 16)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Reject ${detail.complaintReference}?")
            .setView(input)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.super_admin_action_reject) { _, _ ->
                val reason = input.text?.toString()?.trim().orEmpty()
                if (reason.length < 5) {
                    Snackbar.make(binding.rootAdminComplaintDetail, "Rejection reason must be at least 5 characters.", Snackbar.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                viewModel.rejectIssue(detail.id, reason)
            }
            .show()
    }

    private fun openAssignmentDialog(detail: AdminIssueDetail, isReassign: Boolean) {
        binding.progressAdminStatusUpdate.isVisible = true
        lifecycleScope.launch {
            val deptRes = viewModel.loadActiveDepartments()
            val adminRes = viewModel.loadActiveDepartmentAdmins()
            binding.progressAdminStatusUpdate.isVisible = false

            if (deptRes !is ApiResult.Success || adminRes !is ApiResult.Success) {
                val err = (deptRes as? ApiResult.Error)?.message
                    ?: (adminRes as? ApiResult.Error)?.message
                    ?: "Could not load active departments or admins."
                Snackbar.make(binding.rootAdminComplaintDetail, err, Snackbar.LENGTH_LONG).show()
                return@launch
            }
            val departments = deptRes.data.filter { it.isActive }
            val allAdmins = adminRes.data.filter { it.isActive }
            if (departments.isEmpty() || allAdmins.isEmpty()) {
                Snackbar.make(
                    binding.rootAdminComplaintDetail,
                    "At least one active department and one active department_admin are required.",
                    Snackbar.LENGTH_LONG
                ).show()
                return@launch
            }
            showAssignmentPickerDialog(detail, departments, allAdmins, isReassign)
        }
    }

    private fun showAssignmentPickerDialog(
        detail: AdminIssueDetail,
        departments: List<Department>,
        allAdmins: List<DepartmentAdminAccount>,
        isReassign: Boolean
    ) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val deptSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@AdminComplaintDetailActivity,
                android.R.layout.simple_spinner_dropdown_item,
                departments.map { "${it.name} (${it.code})" }
            )
        }
        val adminSpinner = Spinner(this)
        val tvWorkloadAdvisory = TextView(this).apply {
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@AdminComplaintDetailActivity, R.color.civic_teal_dark))
            setPadding(0, 10, 0, 6)
            setText(R.string.gov_workload_advisory_label)
        }
        val cbUseWorkloadBalancer = android.widget.CheckBox(this).apply {
            setText(R.string.gov_workload_auto_balance_checkbox)
            textSize = 12.5f
            isVisible = !isReassign
        }
        var filteredAdmins: List<DepartmentAdminAccount> = emptyList()
        var positiveButton: android.widget.Button? = null

        fun refreshAdminsForSelectedDept() {
            val selectedDept = departments.getOrNull(deptSpinner.selectedItemPosition)
            filteredAdmins = SlaHelper.sortAdminsByLowestWorkload(
                allAdmins.filter { it.effectiveDepartmentId == selectedDept?.id }
            )
            val labels = if (filteredAdmins.isNotEmpty()) {
                adminSpinner.isEnabled = !cbUseWorkloadBalancer.isChecked
                filteredAdmins.mapIndexed { index, admin ->
                    val lowestTag = if (index == 0 && filteredAdmins.size > 1) " [Lowest Load]" else ""
                    "${admin.name} (${admin.resolveDepartmentName(departments) ?: "Unassigned"}) • Load ${admin.effectiveWorkload}$lowestTag"
                }
            } else {
                adminSpinner.isEnabled = false
                listOf("No active department_admin in selected department")
            }
            adminSpinner.adapter = ArrayAdapter(
                this@AdminComplaintDetailActivity,
                android.R.layout.simple_spinner_dropdown_item,
                labels
            )
            positiveButton?.isEnabled = filteredAdmins.isNotEmpty() || (!isReassign && cbUseWorkloadBalancer.isChecked)

            // Feature 16: Live advisory workload recommendation from GET /api/workload/suggest-assignee
            if (selectedDept != null) {
                tvWorkloadAdvisory.text = "${getString(R.string.gov_workload_advisory_label)}\nLoading live workload suggestion…"
                lifecycleScope.launch {
                    when (val wRes = viewModel.suggestWorkloadAssignee(selectedDept.id, detail.id)) {
                        is ApiResult.Success -> {
                            val data = wRes.data
                            val rec = data.recommendedAssignee ?: data.candidates.firstOrNull { it.isRecommended }
                                ?: data.candidates.firstOrNull()
                            if (rec != null) {
                                val scoreStr = String.format(java.util.Locale.US, "%.1f", rec.effectiveWeightedScore)
                                tvWorkloadAdvisory.text = buildString {
                                    append("${getString(R.string.gov_workload_advisory_label)}\n")
                                    append("Recommended: ${rec.name} (Active: ${rec.effectiveActiveCount}, Overdue: ${rec.overdueIssues}, Score: $scoreStr)")
                                    rec.reason?.takeIf { it.isNotBlank() }?.let { append("\n$it") }
                                }
                                // Pre-select recommended admin in spinner if present (still advisory — Super Admin can override)
                                val recIdx = filteredAdmins.indexOfFirst { it.id == rec.effectiveAdminId }
                                if (recIdx >= 0) {
                                    adminSpinner.setSelection(recIdx)
                                }
                            } else {
                                tvWorkloadAdvisory.text = data.explanation
                                    ?: "No workload candidates found in ${selectedDept.name}."
                            }
                        }
                        is ApiResult.Error -> {
                            tvWorkloadAdvisory.text = "Advisory workload suggestion unavailable (${wRes.message}). Manual selection active."
                        }
                    }
                }
            }
        }
        cbUseWorkloadBalancer.setOnCheckedChangeListener { _, checked ->
            adminSpinner.isEnabled = !checked && filteredAdmins.isNotEmpty()
            positiveButton?.isEnabled = checked || filteredAdmins.isNotEmpty()
        }
        deptSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                refreshAdminsForSelectedDept()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        refreshAdminsForSelectedDept()

        val etReason = EditText(this).apply {
            hint = "Mandatory reassignment reason (min 5 chars)"
            isVisible = isReassign
        }
        val etRemarks = EditText(this).apply {
            hint = "Remarks (optional)"
        }
        box.addView(TextView(this).apply { text = "Department"; textSize = 12f })
        box.addView(deptSpinner)
        box.addView(tvWorkloadAdvisory)
        if (!isReassign) box.addView(cbUseWorkloadBalancer)
        box.addView(TextView(this).apply { text = "Department Admin"; textSize = 12f; setPadding(0, 8, 0, 0) })
        box.addView(adminSpinner)
        if (isReassign) box.addView(etReason)
        box.addView(etRemarks)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (isReassign) R.string.super_admin_action_reassign else R.string.super_admin_action_assign)
            .setView(box)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save, null)
            .create()

        dialog.setOnShowListener {
            val saveBtn = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
            positiveButton = saveBtn
            saveBtn.isEnabled = filteredAdmins.isNotEmpty() || (!isReassign && cbUseWorkloadBalancer.isChecked)
            saveBtn.setOnClickListener {
                val chosenDept = departments.getOrNull(deptSpinner.selectedItemPosition) ?: return@setOnClickListener
                val useAutoBalance = !isReassign && cbUseWorkloadBalancer.isChecked
                val chosenAdmin = filteredAdmins.getOrNull(adminSpinner.selectedItemPosition)
                if (!useAutoBalance && chosenAdmin == null) {
                    Snackbar.make(
                        binding.rootAdminComplaintDetail,
                        "Selected department has no active department_admin.",
                        Snackbar.LENGTH_LONG
                    ).show()
                    return@setOnClickListener
                }
                val remarks = etRemarks.text?.toString()
                if (isReassign) {
                    val reason = etReason.text?.toString()?.trim().orEmpty()
                    if (reason.length < 5) {
                        Snackbar.make(binding.rootAdminComplaintDetail, "Reassignment reason must be at least 5 characters.", Snackbar.LENGTH_LONG).show()
                        return@setOnClickListener
                    }
                    dialog.dismiss()
                    viewModel.reassignIssue(detail.id, chosenDept.id, chosenAdmin!!.id, reason, remarks)
                } else {
                    dialog.dismiss()
                    viewModel.assignIssue(
                        issueId = detail.id,
                        departmentId = chosenDept.id,
                        adminId = chosenAdmin?.id,
                        remarks = remarks,
                        useWorkloadBalancer = if (useAutoBalance) true else null
                    )
                }
            }
        }
        dialog.show()
    }

    private fun showPriorityFactorsDialog(detail: AdminIssueDetail) {
        val severities = listOf("low", "medium", "high", "critical")
        val impacts = listOf(1, 2, 3, 4, 5)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val sevSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@AdminComplaintDetailActivity, android.R.layout.simple_spinner_dropdown_item, severities.map { it.uppercase() })
            val idx = severities.indexOfFirst { it.equals(detail.severityLevel, ignoreCase = true) }
            if (idx >= 0) setSelection(idx)
        }
        val impSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@AdminComplaintDetailActivity, android.R.layout.simple_spinner_dropdown_item, impacts.map { "Safety Impact: $it / 5" })
            val idx = impacts.indexOfFirst { it == detail.publicSafetyImpact }
            if (idx >= 0) setSelection(idx)
        }
        val etRemarks = EditText(this).apply { hint = "Reason / remarks (optional)" }
        box.addView(TextView(this).apply { text = "Severity Level"; textSize = 12f })
        box.addView(sevSpinner)
        box.addView(TextView(this).apply { text = "Public Safety Impact"; textSize = 12f; setPadding(0, 12, 0, 0) })
        box.addView(impSpinner)
        box.addView(etRemarks)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.super_admin_action_priority)
            .setView(box)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save) { _, _ ->
                viewModel.updatePriorityFactors(
                    issueId = detail.id,
                    severityLevel = severities[sevSpinner.selectedItemPosition],
                    safetyImpact = impacts[impSpinner.selectedItemPosition],
                    remarks = etRemarks.text?.toString()
                )
            }
            .show()
    }

    private fun populateAllowedStatusChips(allowed: List<String>) {
        if (allowed == renderedAllowedStatuses) return
        renderedAllowedStatuses = allowed
        selectedNextStatus = null
        binding.chipGroupAllowedStatuses.removeAllViews()

        allowed.forEach { statusValue ->
            val chip = Chip(
                this,
                null,
                com.google.android.material.R.attr.chipStyle
            ).apply {
                id = View.generateViewId()
                text = statusValue
                tag = statusValue
                isCheckable = true
                isClickable = true
            }
            binding.chipGroupAllowedStatuses.addView(chip)
        }
    }

    private fun confirmAndSubmitStatusUpdate() {
        if (viewModel.updateState.value is AdminStatusUpdateState.Submitting) return
        val detail = viewModel.uiState.value.detail ?: return
        val chosenStatus = selectedNextStatus
        if (chosenStatus.isNullOrBlank()) {
            Snackbar.make(
                binding.rootAdminComplaintDetail,
                R.string.admin_select_status_error,
                Snackbar.LENGTH_SHORT
            ).show()
            return
        }

        val department = binding.etAdminDepartment.text?.toString()
        val remarks = binding.etAdminRemarks.text?.toString()

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.admin_status_confirm_title)
            .setMessage(
                getString(
                    R.string.admin_status_confirm_message,
                    detail.complaintReference,
                    detail.status,
                    chosenStatus
                )
            )
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.admin_status_confirm_action) { _, _ ->
                viewModel.updateStatus(
                    issueId = detail.id,
                    nextStatus = chosenStatus,
                    assignedDepartment = department,
                    remarks = remarks
                )
            }
            .show()
    }

    private fun renderUpdateState(state: AdminStatusUpdateState) {
        val submitting = state is AdminStatusUpdateState.Submitting
        binding.progressAdminStatusUpdate.isVisible = submitting
        binding.btnAdminUpdateStatus.isEnabled = !submitting
        binding.btnAdminUpdateStatus.setText(
            if (submitting) R.string.admin_updating_status else R.string.admin_update_status_button
        )
        binding.etAdminDepartment.isEnabled = !submitting
        binding.etAdminRemarks.isEnabled = !submitting

        when (state) {
            is AdminStatusUpdateState.Success -> {
                binding.etAdminRemarks.setText("")
                hasInitializedFormFields = false
                renderedAllowedStatuses = emptyList()
                selectedNextStatus = null
                Snackbar.make(
                    binding.rootAdminComplaintDetail,
                    state.message,
                    Snackbar.LENGTH_LONG
                ).show()
                viewModel.clearUpdateState()
            }
            is AdminStatusUpdateState.Error -> {
                Snackbar.make(
                    binding.rootAdminComplaintDetail,
                    state.message,
                    Snackbar.LENGTH_LONG
                ).show()
                viewModel.clearUpdateState()
            }
            else -> Unit
        }
    }

    private fun openJurisdictionCorrectionDialog(detail: AdminIssueDetail) {
        lifecycleScope.launch {
            when (val res = viewModel.loadAvailableJurisdictions()) {
                is ApiResult.Success -> {
                    val items = res.data
                    if (items.isEmpty()) {
                        Snackbar.make(
                            binding.rootAdminComplaintDetail,
                            R.string.v3_transparency_no_wards,
                            Snackbar.LENGTH_LONG
                        ).show()
                        return@launch
                    }
                    val labels = items.map { it.displayLabel }.toTypedArray()
                    val currentIdx = items.indexOfFirst { it.id == detail.jurisdictionId }.coerceAtLeast(0)
                    var selectedIdx = currentIdx
                    MaterialAlertDialogBuilder(this@AdminComplaintDetailActivity)
                        .setTitle("Correct Complaint Ward / Jurisdiction")
                        .setSingleChoiceItems(labels, currentIdx) { _, which ->
                            selectedIdx = which
                        }
                        .setNegativeButton(R.string.action_cancel, null)
                        .setPositiveButton(R.string.action_save) { _, _ ->
                            val chosen = items.getOrNull(selectedIdx) ?: return@setPositiveButton
                            viewModel.updateIssueJurisdiction(detail.id, chosen.id)
                        }
                        .show()
                }
                is ApiResult.Error -> {
                    Snackbar.make(binding.rootAdminComplaintDetail, res.message, Snackbar.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun openMapsPreview(lat: Double, lng: Double, label: String) {
        val encodedLabel = Uri.encode("CivicFix $label")
        val geoUri = Uri.parse(
            String.format(Locale.US, "geo:%.6f,%.6f?q=%.6f,%.6f(%s)", lat, lng, lat, lng, encodedLabel)
        )
        val mapIntent = Intent(Intent.ACTION_VIEW, geoUri)
        if (mapIntent.resolveActivity(packageManager) != null) {
            startActivity(mapIntent)
        } else {
            val osmWebUri = com.example.utils.MapsAvailability.buildOpenStreetMapWebUri(lat, lng)
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, osmWebUri)) }
        }
    }

    companion object {
        const val EXTRA_ISSUE_ID = "extra_admin_issue_id"
        const val EXTRA_COMPLAINT_REF = "extra_admin_complaint_ref"

        fun createIntent(context: Context, issueId: Int, complaintRef: String? = null): Intent {
            return Intent(context, AdminComplaintDetailActivity::class.java).apply {
                putExtra(EXTRA_ISSUE_ID, issueId)
                if (!complaintRef.isNullOrBlank()) {
                    putExtra(EXTRA_COMPLAINT_REF, complaintRef)
                }
            }
        }
    }
}
