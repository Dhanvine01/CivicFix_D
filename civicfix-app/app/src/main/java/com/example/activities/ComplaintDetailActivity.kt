package com.example.activities

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RatingBar
import android.widget.TextView
import android.widget.Toast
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
import com.example.adapters.UnifiedTimelineAdapter
import com.example.databinding.ActivityComplaintDetailBinding
import com.example.models.FeedbackItem
import com.example.models.Issue
import com.example.models.ResolutionEvidenceItem
import com.example.network.ApiClient
import com.example.network.SessionExpiryBus
import com.example.utils.DateFormatter
import com.example.utils.EdgeToEdgeHelper
import com.example.utils.EvidenceTimelineBuilder
import com.example.utils.MediaUrlHelper
import com.example.utils.PriorityBadgeHelper
import com.example.utils.SlaHelper
import com.example.utils.StatusBadgeHelper
import com.example.utils.ValidationUtils
import com.example.viewmodels.ComplaintDetailActionState
import com.example.viewmodels.ComplaintDetailUiState
import com.example.viewmodels.ComplaintDetailViewModel
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Citizen Complaint Detail & Status History Timeline screen (V2.1).
 * Displays Priority badge, Locality -> CivicMemory shortcut, Share button,
 * authenticated original photo + resolution evidence gallery,
 * Pending (Edit/Delete), Resolved (Confirm -> Closed / Dispute -> Escalated),
 * and Resolved/Closed (Citizen Feedback submission & display).
 */
class ComplaintDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityComplaintDetailBinding
    private val viewModel: ComplaintDetailViewModel by viewModels()
    private val timelineAdapter = UnifiedTimelineAdapter { imageUrl, title ->
        showAuthenticatedPhotoDialog(imageUrl, title)
    }

    private var issueId: Int = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        binding = ActivityComplaintDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        EdgeToEdgeHelper.applySystemBarsPadding(
            binding.headerComplaintDetail,
            applyTop = true,
            applyBottom = false
        )
        EdgeToEdgeHelper.applySystemBarsPadding(
            binding.scrollDetailContent,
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
            binding.tvDetailHeaderRef.text = initialRef
        }

        setupViews()
        setupBackHandling()
        observeStates()

        if (savedInstanceState == null) {
            viewModel.loadComplaint(issueId, isPullToRefresh = false)
        }
    }

    private fun setupViews() {
        binding.rvDetailTimeline.layoutManager = LinearLayoutManager(this)
        binding.rvDetailTimeline.adapter = timelineAdapter

        binding.btnDetailBack.setOnClickListener { finishWithResultIfMutated() }
        binding.btnDetailRefresh.setOnClickListener {
            viewModel.loadComplaint(issueId, isPullToRefresh = true)
        }
        binding.btnDetailShare.setOnClickListener {
            viewModel.uiState.value.issue?.let { shareComplaint(it) }
        }
        binding.btnDetailSubscribe.setOnClickListener {
            viewModel.toggleIssueSubscription(issueId)
        }
        binding.swipeRefreshDetail.setColorSchemeResources(R.color.civic_navy, R.color.civic_teal)
        binding.swipeRefreshDetail.setOnRefreshListener {
            viewModel.loadComplaint(issueId, isPullToRefresh = true)
        }
        binding.btnDetailRetry.setOnClickListener {
            viewModel.loadComplaint(issueId, isPullToRefresh = false)
        }

        binding.btnDetailEdit.setOnClickListener {
            viewModel.uiState.value.issue?.let { showEditPendingDialog(it) }
        }
        binding.btnDetailDelete.setOnClickListener {
            viewModel.uiState.value.issue?.let { showDeleteConfirmDialog(it) }
        }
        binding.btnDetailConfirmResolution.setOnClickListener {
            showConfirmResolutionDialog()
        }
        binding.btnDetailDisputeResolution.setOnClickListener {
            showDisputeResolutionDialog()
        }
        binding.btnDetailReopenIssue.setOnClickListener {
            showReopenIssueDialog()
        }
        binding.btnDetailRateFeedback.setOnClickListener {
            showFeedbackDialog()
        }
    }

    private fun setupBackHandling() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finishWithResultIfMutated()
            }
        })
    }

    private fun finishWithResultIfMutated() {
        if (viewModel.hasMutatedIssue) {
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
                    viewModel.actionState.collect { renderActionState(it) }
                }
                launch {
                    SessionExpiryBus.sessionExpired.collect {
                        startActivity(
                            RoleRouter.createLoginIntent(
                                this@ComplaintDetailActivity,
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

    private fun renderUiState(state: ComplaintDetailUiState) {
        binding.swipeRefreshDetail.isRefreshing = state.isRefreshing

        val showLoading = state.isLoading && state.issue == null
        val showError = !showLoading && state.errorMessage != null && state.issue == null
        val showContent = !showLoading && state.issue != null

        binding.layoutDetailLoading.isVisible = showLoading
        binding.layoutDetailError.isVisible = showError
        binding.scrollDetailContent.isVisible = showContent

        if (showError) {
            binding.tvDetailErrorMessage.text = state.errorMessage
        }

        val issue = state.issue ?: return
        bindIssue(issue, state.feedbackList, state.subscriptionId != null)
        renderEvidence(issue, state.evidence)

        val unifiedEvents = if (state.backendTimeline.isNotEmpty()) {
            EvidenceTimelineBuilder.fromBackendTimeline(
                issueId = issue.id,
                backendEvents = state.backendTimeline
            )
        } else {
            EvidenceTimelineBuilder.buildForCitizenIssue(
                issue = issue,
                history = state.history,
                evidence = state.evidence
            )
        }
        timelineAdapter.submitList(unifiedEvents)
        binding.rvDetailTimeline.isVisible = unifiedEvents.isNotEmpty()
        binding.tvDetailTimelineEmpty.isVisible = unifiedEvents.isEmpty()
    }

    private fun bindIssue(issue: Issue, feedbackList: List<FeedbackItem>, isSubscribed: Boolean) {
        binding.btnDetailSubscribe.imageTintList = android.content.res.ColorStateList.valueOf(
            ContextCompat.getColor(this, if (isSubscribed) R.color.civic_warning else R.color.white)
        )
        binding.btnDetailSubscribe.contentDescription = getString(
            if (isSubscribed) R.string.v3_sub_subscribed_issue else R.string.v3_sub_subscribe_issue
        )

        binding.tvDetailHeaderRef.text = issue.complaintReference
        binding.tvDetailRef.text = issue.complaintReference
        StatusBadgeHelper.applyToBadge(this, binding.tvDetailStatusBadge, issue.status)

        if (!issue.priorityLevel.isNullOrBlank()) {
            binding.tvDetailPriorityBadge.isVisible = true
            PriorityBadgeHelper.applyToBadge(this, binding.tvDetailPriorityBadge, issue.priorityLevel, issue.priorityScore)
        } else {
            binding.tvDetailPriorityBadge.isVisible = false
        }

        binding.tvDetailTitle.text = issue.title
        val categoryWithSupporters = buildString {
            append(issue.categoryName?.takeIf { it.isNotBlank() } ?: getString(R.string.category_uncategorized))
            issue.jurisdictionName?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
            if (issue.supporterCount > 0) append(" • ${issue.supporterCount} supporters")
            if (issue.reporterIsManuallyTrusted) append(" • ✓ Trusted Citizen Reporter")
        }
        binding.tvDetailCategory.text = categoryWithSupporters

        val sla = SlaHelper.evaluate(
            status = issue.status,
            submittedAtIso = issue.submittedAt,
            slaTargetHours = issue.slaTargetHours ?: SlaHelper.DEFAULT_SLA_HOURS,
            slaStatusFromServer = issue.slaStatus,
            resolutionDueAtIso = issue.resolutionDueAt
        )
        binding.tvDetailSubmittedAt.text = buildString {
            append(getString(R.string.detail_submitted_on, DateFormatter.formatDateTime(issue.submittedAt)))
            append("\n${sla.label}")
        }

        if (!issue.resolvedAt.isNullOrBlank()) {
            binding.tvDetailResolvedAt.isVisible = true
            binding.tvDetailResolvedAt.text = getString(
                R.string.detail_resolved_on,
                DateFormatter.formatDateTime(issue.resolvedAt)
            )
        } else {
            binding.tvDetailResolvedAt.isVisible = false
        }

        val descText = buildString {
            append(issue.description)
            if (!issue.translatedDescription.isNullOrBlank() && issue.translatedDescription != issue.description) {
                append("\n\n[${(issue.translatedLanguage ?: "EN").uppercase(Locale.US)} Translation]\n${issue.translatedDescription}")
            }
        }
        binding.tvDetailDescription.text = descText

        // Photo evidence via authenticated Coil ImageLoader
        val resolvedUrl = ApiClient.getSessionManager().resolveAbsoluteUrl(issue.imageUrl)
        if (resolvedUrl != null) {
            binding.ivDetailPhoto.isVisible = true
            binding.tvDetailPhotoFallback.isVisible = false
            binding.ivDetailPhoto.load(resolvedUrl, ApiClient.getAuthenticatedImageLoader()) {
                crossfade(true)
                placeholder(R.drawable.ic_image_placeholder)
                listener(
                    onError = { _, _ ->
                        binding.ivDetailPhoto.isVisible = false
                        binding.tvDetailPhotoFallback.isVisible = true
                        binding.tvDetailPhotoFallback.setText(R.string.detail_photo_unavailable)
                    }
                )
            }
        } else {
            binding.ivDetailPhoto.isVisible = false
            binding.tvDetailPhotoFallback.isVisible = true
            binding.tvDetailPhotoFallback.setText(R.string.detail_no_photo)
        }

        // Location & Locality -> CivicMemory
        binding.tvDetailAddress.text = listOfNotNull(
            issue.address,
            issue.locality?.takeIf { it.isNotBlank() }?.let { "Locality: $it" },
            issue.jurisdictionName?.takeIf { it.isNotBlank() }?.let { "Ward / Jurisdiction: $it" }
        ).joinToString("\n")

        val lat = issue.latitude
        val lng = issue.longitude
        val validCoords = ValidationUtils.isValidCoordinates(lat, lng)
        if (validCoords && lat != null && lng != null) {
            binding.tvDetailCoords.isVisible = true
            binding.tvDetailCoords.text = getString(R.string.report_gps_coords_format, lat, lng)
            binding.btnDetailPreviewMaps.isVisible = true
            binding.btnDetailPreviewMaps.setOnClickListener {
                openMapsPreview(lat, lng, issue.complaintReference)
            }
        } else {
            binding.tvDetailCoords.isVisible = false
            binding.btnDetailPreviewMaps.isVisible = false
        }

        val locality = issue.locality?.takeIf { it.isNotBlank() }
        binding.btnDetailLocalityMemory.isVisible = locality != null
        binding.btnDetailLocalityMemory.setOnClickListener {
            if (locality != null) {
                startActivity(CivicMemoryActivity.createIntent(this, locality))
            }
        }

        // Municipal response
        val deptDisplay = buildString {
            append(issue.assignedDepartment?.takeIf { it.isNotBlank() } ?: getString(R.string.detail_department_unassigned))
            issue.assignedAdminName?.takeIf { it.isNotBlank() }?.let { append(" • Officer: $it") }
        }
        binding.tvDetailDepartment.text = deptDisplay

        val remarksDisplay = buildString {
            issue.rejectionReason?.takeIf { it.isNotBlank() }?.let {
                append("Rejection Reason: $it\n")
            }
            if (issue.reopenCount > 0) {
                append("Reopened ${issue.reopenCount} time(s)")
                issue.lastReopenedReason?.takeIf { it.isNotBlank() }?.let { append(": $it") }
                append("\n")
            }
            append(issue.adminRemarks?.takeIf { it.isNotBlank() } ?: getString(R.string.detail_no_remarks))
        }
        binding.tvDetailAdminRemarks.text = remarksDisplay

        // Contextual V2.1 Citizen actions
        val isPending = issue.status.equals("Pending", ignoreCase = true)
        val isResolved = issue.status.equals("Resolved", ignoreCase = true)
        val isClosed = issue.status.equals("Closed", ignoreCase = true)
        val canReopen = (isResolved || isClosed) && issue.reopenCount < 3
        val canFeedback = (isResolved || isClosed) && feedbackList.isEmpty()

        binding.layoutCitizenActionsSection.isVisible = isPending || isResolved || isClosed
        binding.layoutPendingActions.isVisible = isPending
        binding.layoutResolvedActions.isVisible = isResolved
        binding.btnDetailReopenIssue.isVisible = canReopen
        binding.btnDetailRateFeedback.isVisible = canFeedback

        if (feedbackList.isNotEmpty()) {
            val latest = feedbackList.first()
            binding.tvDetailFeedbackSummary.isVisible = true
            binding.tvDetailFeedbackSummary.text = buildString {
                append("Your Feedback: Resolution ${latest.resolutionRating}/5 ★ • Service ${latest.serviceRating}/5 ★")
                latest.feedbackComment?.takeIf { it.isNotBlank() }?.let { append("\n\"$it\"") }
            }
        } else {
            binding.tvDetailFeedbackSummary.isVisible = false
        }

        com.example.utils.V4IssueGovernanceHelper.bindIssueV4Section(
            context = this,
            container = binding.layoutDetailV4Container,
            scope = lifecycleScope,
            issueId = issue.id,
            isAdmin = false
        ) {
            viewModel.loadComplaint(issue.id, isPullToRefresh = true)
        }
    }

    private fun renderEvidence(issue: Issue, items: List<ResolutionEvidenceItem>) {
        val beforeRaw = issue.beforeImageUrl?.takeIf { it.isNotBlank() } ?: issue.effectiveImageUrl
        val beforeUrl = ApiClient.getSessionManager().resolveAbsoluteUrl(beforeRaw)
        val afterUrl = items.firstOrNull()?.let { MediaUrlHelper.evidenceImageUrl(issue.id, it) }
            ?: issue.afterImageUrls.firstOrNull()?.let { ApiClient.getSessionManager().resolveAbsoluteUrl(it) }

        binding.layoutEvidenceSection.isVisible = items.isNotEmpty() || (!beforeUrl.isNullOrBlank() && !afterUrl.isNullOrBlank())
        binding.layoutEvidenceContainer.removeAllViews()

        val d = resources.displayMetrics.density
        if (!beforeUrl.isNullOrBlank() && !afterUrl.isNullOrBlank()) {
            val comparisonCard = MaterialCardView(this).apply {
                radius = 12f * d
                cardElevation = 0f
                setCardBackgroundColor(ContextCompat.getColor(this@ComplaintDetailActivity, R.color.civic_surface))
                strokeColor = ContextCompat.getColor(this@ComplaintDetailActivity, R.color.civic_outline)
                strokeWidth = (1 * d).toInt()
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (12 * d).toInt() }
            }
            val wrapper = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val p = (12 * d).toInt()
                setPadding(p, p, p, p)
            }
            wrapper.addView(TextView(this).apply {
                text = "BEFORE & AFTER COMPARISON"
                textSize = 11f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@ComplaintDetailActivity, R.color.civic_navy))
                setPadding(0, 0, 0, (8 * d).toInt())
            })
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            fun buildComparePane(label: String, colorRes: Int, url: String, marginStartPx: Int): LinearLayout {
                return LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = marginStartPx
                    }
                    addView(TextView(this@ComplaintDetailActivity).apply {
                        text = label
                        textSize = 10f
                        setTypeface(null, android.graphics.Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(this@ComplaintDetailActivity, colorRes))
                        setPadding(0, 0, 0, (4 * d).toInt())
                    })
                    addView(ImageView(this@ComplaintDetailActivity).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            (130 * d).toInt()
                        )
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        contentDescription = label
                        load(url, ApiClient.getAuthenticatedImageLoader()) {
                            placeholder(R.drawable.ic_image_placeholder)
                            error(R.drawable.ic_image_placeholder)
                        }
                        setOnClickListener { showAuthenticatedPhotoDialog(url, label) }
                    })
                }
            }
            row.addView(buildComparePane(getString(R.string.detail_before_photo_label), R.color.civic_warning, beforeUrl, 0))
            row.addView(buildComparePane(getString(R.string.detail_after_photo_label), R.color.civic_success, afterUrl, (8 * d).toInt()))
            wrapper.addView(row)
            comparisonCard.addView(wrapper)
            binding.layoutEvidenceContainer.addView(comparisonCard)
        }

        items.forEach { ev ->
            val card = MaterialCardView(this).apply {
                radius = 12f * resources.displayMetrics.density
                cardElevation = 0f
                setCardBackgroundColor(ContextCompat.getColor(this@ComplaintDetailActivity, R.color.civic_surface))
                strokeColor = ContextCompat.getColor(this@ComplaintDetailActivity, R.color.civic_outline)
                strokeWidth = (1 * resources.displayMetrics.density).toInt()
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (10 * resources.displayMetrics.density).toInt() }
            }
            val inner = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val p = (12 * resources.displayMetrics.density).toInt()
                setPadding(p, p, p, p)
            }
            val badgeLabel = TextView(this).apply {
                text = getString(R.string.detail_after_photo_label)
                textSize = 11f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@ComplaintDetailActivity, R.color.civic_success))
                setPadding(0, 0, 0, (6 * resources.displayMetrics.density).toInt())
            }
            val img = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (190 * resources.displayMetrics.density).toInt()
                )
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = getString(R.string.detail_after_photo_label)
            }
            val evidenceUrl = MediaUrlHelper.evidenceImageUrl(issue.id, ev)
            img.load(evidenceUrl, ApiClient.getAuthenticatedImageLoader()) {
                placeholder(R.drawable.ic_image_placeholder)
                error(R.drawable.ic_image_placeholder)
            }
            img.setOnClickListener {
                showAuthenticatedPhotoDialog(evidenceUrl, getString(R.string.detail_after_photo_label))
            }
            val caption = TextView(this).apply {
                val meta = buildString {
                    append((ev.verificationStatus ?: "Resolution Evidence").replaceFirstChar { it.uppercase() })
                    ev.uploadedByName?.let { append(" • By $it") }
                    ev.effectiveCreatedAt?.let { append(" • ${DateFormatter.formatDateTime(it)}") }
                    ev.notes?.takeIf { it.isNotBlank() }?.let { append("\n$it") }
                }
                text = meta
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@ComplaintDetailActivity, R.color.text_secondary))
                setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, 0)
            }
            inner.addView(badgeLabel)
            inner.addView(img)
            inner.addView(caption)
            card.addView(inner)
            binding.layoutEvidenceContainer.addView(card)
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

    private fun renderActionState(state: ComplaintDetailActionState) {
        val submitting = state is ComplaintDetailActionState.Submitting
        binding.progressDetailAction.isVisible = submitting
        binding.btnDetailEdit.isEnabled = !submitting
        binding.btnDetailDelete.isEnabled = !submitting
        binding.btnDetailConfirmResolution.isEnabled = !submitting
        binding.btnDetailDisputeResolution.isEnabled = !submitting
        binding.btnDetailReopenIssue.isEnabled = !submitting
        binding.btnDetailRateFeedback.isEnabled = !submitting

        when (state) {
            is ComplaintDetailActionState.Success -> {
                viewModel.clearActionState()
                if (state.deleted) {
                    Toast.makeText(this, state.message, Toast.LENGTH_SHORT).show()
                    setResult(RESULT_OK)
                    finish()
                } else {
                    Snackbar.make(binding.rootComplaintDetail, state.message, Snackbar.LENGTH_LONG).show()
                }
            }
            is ComplaintDetailActionState.Error -> {
                viewModel.clearActionState()
                Snackbar.make(binding.rootComplaintDetail, state.message, Snackbar.LENGTH_LONG).show()
            }
            else -> Unit
        }
    }

    private fun showEditPendingDialog(issue: Issue) {
        val padding = (20 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
        }

        val tilTitle = TextInputLayout(this).apply {
            hint = getString(R.string.report_title_hint)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val etTitle = TextInputEditText(this).apply { setText(issue.title) }
        tilTitle.addView(etTitle)

        val tilDesc = TextInputLayout(this).apply {
            hint = getString(R.string.report_description_hint)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val etDesc = TextInputEditText(this).apply {
            setText(issue.description)
            minLines = 3
        }
        tilDesc.addView(etDesc)

        val tilAddr = TextInputLayout(this).apply {
            hint = getString(R.string.report_address_hint)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val etAddr = TextInputEditText(this).apply { setText(issue.address) }
        tilAddr.addView(etAddr)

        val marginTop = (12 * resources.displayMetrics.density).toInt()
        container.addView(tilTitle)
        container.addView(tilDesc, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = marginTop })
        container.addView(tilAddr, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = marginTop })

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.detail_edit_dialog_title)
            .setView(container)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.detail_save_changes, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val title = etTitle.text?.toString().orEmpty()
                val desc = etDesc.text?.toString().orEmpty()
                val addr = etAddr.text?.toString().orEmpty()

                var valid = true
                if (!ValidationUtils.isValidIssueTitle(title)) {
                    tilTitle.error = getString(R.string.error_issue_title_invalid)
                    valid = false
                } else tilTitle.error = null
                if (!ValidationUtils.isValidIssueDescription(desc)) {
                    tilDesc.error = getString(R.string.error_issue_description_invalid)
                    valid = false
                } else tilDesc.error = null
                if (!ValidationUtils.isValidAddress(addr)) {
                    tilAddr.error = getString(R.string.error_address_invalid)
                    valid = false
                } else tilAddr.error = null

                if (valid) {
                    dialog.dismiss()
                    viewModel.updatePendingIssue(issue.id, title, desc, addr)
                }
            }
        }
        dialog.show()
    }

    private fun showDeleteConfirmDialog(issue: Issue) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.detail_delete_confirm_title)
            .setMessage(getString(R.string.detail_delete_confirm_message, issue.complaintReference))
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.detail_action_delete) { _, _ ->
                viewModel.deletePendingIssue(issue.id)
            }
            .show()
    }

    private fun showConfirmResolutionDialog() {
        val padding = (20 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
        }
        val tilNotes = TextInputLayout(this).apply {
            hint = getString(R.string.detail_confirm_notes_hint)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val etNotes = TextInputEditText(this).apply { minLines = 2 }
        tilNotes.addView(etNotes)
        container.addView(tilNotes)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.detail_confirm_dialog_title)
            .setMessage(R.string.detail_confirm_dialog_message)
            .setView(container)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.detail_action_confirm_resolution) { _, _ ->
                viewModel.confirmResolution(issueId, etNotes.text?.toString())
            }
            .show()
    }

    private fun showDisputeResolutionDialog() {
        val padding = (20 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
        }
        val tilReason = TextInputLayout(this).apply {
            hint = getString(R.string.detail_dispute_reason_hint)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val etReason = TextInputEditText(this).apply { minLines = 2 }
        tilReason.addView(etReason)
        container.addView(tilReason)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.detail_dispute_dialog_title)
            .setMessage(R.string.detail_dispute_dialog_message)
            .setView(container)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.detail_action_dispute_resolution, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val reason = etReason.text?.toString()?.trim().orEmpty()
                if (reason.length < 5) {
                    tilReason.error = "Reason must be at least 5 characters."
                    return@setOnClickListener
                }
                dialog.dismiss()
                viewModel.disputeResolution(issueId, reason)
            }
        }
        dialog.show()
    }

    private fun showReopenIssueDialog() {
        val padding = (20 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
        }
        val tilRemarks = TextInputLayout(this).apply {
            hint = getString(R.string.detail_reopen_remarks_hint)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val etRemarks = TextInputEditText(this).apply { minLines = 2 }
        tilRemarks.addView(etRemarks)
        container.addView(tilRemarks)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.detail_reopen_dialog_title)
            .setMessage(R.string.detail_reopen_dialog_message)
            .setView(container)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.detail_reopen_confirm) { _, _ ->
                viewModel.reopenResolvedIssue(issueId, etRemarks.text?.toString())
            }
            .show()
    }

    private fun showFeedbackDialog() {
        val padding = (20 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
        }

        val lblRes = TextView(this).apply {
            setText(R.string.feedback_resolution_rating)
            textSize = 13f
        }
        val rbRes = RatingBar(this).apply {
            numStars = 5
            stepSize = 1f
            rating = 5f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val lblSrv = TextView(this).apply {
            setText(R.string.feedback_service_rating)
            textSize = 13f
            setPadding(0, 16, 0, 0)
        }
        val rbSrv = RatingBar(this).apply {
            numStars = 5
            stepSize = 1f
            rating = 5f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val tilComment = TextInputLayout(this).apply {
            hint = getString(R.string.feedback_comment_hint)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val etComment = TextInputEditText(this).apply { minLines = 2 }
        tilComment.addView(etComment)

        val swPublic = MaterialSwitch(this).apply {
            setText(R.string.feedback_public_switch)
            isChecked = true
            setPadding(0, 12, 0, 0)
        }

        container.addView(lblRes)
        container.addView(rbRes)
        container.addView(lblSrv)
        container.addView(rbSrv)
        container.addView(tilComment)
        container.addView(swPublic)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.feedback_dialog_title)
            .setView(container)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.feedback_rate_action) { _, _ ->
                viewModel.submitFeedback(
                    issueId = issueId,
                    resolutionRating = rbRes.rating.toInt().coerceIn(1, 5),
                    serviceRating = rbSrv.rating.toInt().coerceIn(1, 5),
                    comment = etComment.text?.toString(),
                    isPublicComment = swPublic.isChecked
                )
            }
            .show()
    }

    private fun shareComplaint(issue: Issue) {
        val text = buildString {
            append("${issue.title} (${issue.complaintReference})\n")
            append("Status: ${issue.status}")
            issue.locality?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
            issue.shareToken?.takeIf { it.isNotBlank() }?.let {
                append("\n${MediaUrlHelper.sharedIssueUrl(it)}")
            }
        }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, issue.title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(shareIntent, getString(R.string.feed_share_chooser_title)))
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
            val webUri = com.example.utils.MapsAvailability.buildOpenStreetMapWebUri(lat, lng)
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, webUri)) }
        }
    }

    companion object {
        const val EXTRA_ISSUE_ID = "extra_issue_id"
        const val EXTRA_COMPLAINT_REF = "extra_complaint_ref"

        fun createIntent(context: Context, issueId: Int, complaintRef: String? = null): Intent {
            return Intent(context, ComplaintDetailActivity::class.java).apply {
                putExtra(EXTRA_ISSUE_ID, issueId)
                if (!complaintRef.isNullOrBlank()) {
                    putExtra(EXTRA_COMPLAINT_REF, complaintRef)
                }
            }
        }
    }
}
