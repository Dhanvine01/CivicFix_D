package com.example.activities

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.R
import com.example.databinding.ActivityOfflineDraftsBinding
import com.example.models.OfflineComplaintDraft
import com.example.models.OfflineDraftStatus
import com.example.repositories.OfflineSyncRepository
import com.example.utils.DateFormatter
import com.example.utils.EdgeToEdgeHelper
import com.example.utils.OfflineDraftStore
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

class OfflineDraftsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOfflineDraftsBinding
    private lateinit var draftStore: OfflineDraftStore
    private lateinit var syncRepository: OfflineSyncRepository
    private var connectivityCallback: ConnectivityManager.NetworkCallback? = null
    private var autoSyncInFlight: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        binding = ActivityOfflineDraftsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        EdgeToEdgeHelper.applySystemBarsPadding(binding.headerOfflineDrafts, applyTop = true, applyBottom = false)
        EdgeToEdgeHelper.applySystemBarsPadding(binding.layoutOfflineDraftsContainer, applyTop = false, applyBottom = true)

        draftStore = OfflineDraftStore.forContext(this)
        syncRepository = OfflineSyncRepository(draftStore)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnRefreshOffline.setOnClickListener { refreshList() }

        binding.btnSyncAllOffline.setOnClickListener {
            syncAllPendingDrafts()
        }

        binding.btnClearSubmittedOffline.setOnClickListener {
            val removed = draftStore.clearSubmittedDrafts()
            if (removed > 0) {
                refreshList()
            }
        }
        registerConnectivityAutoSync()
    }

    private fun registerConnectivityAutoSync() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                runOnUiThread {
                    if (isDestroyed || autoSyncInFlight) return@runOnUiThread
                    if (draftStore.getAllDrafts().any { it.isSyncable }) {
                        autoSyncInFlight = true
                        syncAllPendingDrafts()
                    }
                }
            }
        }
        connectivityCallback = cb
        runCatching { cm.registerNetworkCallback(req, cb) }
    }

    override fun onDestroy() {
        connectivityCallback?.let { cb ->
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            runCatching { cm?.unregisterNetworkCallback(cb) }
        }
        connectivityCallback = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        draftStore.recoverInterruptedSyncs()
        refreshList()
    }

    private fun refreshList() {
        val drafts = draftStore.getAllDrafts()
        binding.layoutOfflineDraftsContainer.removeAllViews()

        val hasSyncable = drafts.any { it.isSyncable }
        val hasSubmitted = drafts.any { it.parsedStatus == OfflineDraftStatus.SUBMITTED }
        binding.btnSyncAllOffline.isEnabled = hasSyncable
        binding.btnClearSubmittedOffline.isEnabled = hasSubmitted

        if (drafts.isEmpty()) {
            binding.cardOfflineEmpty.visibility = View.VISIBLE
            return
        }
        binding.cardOfflineEmpty.visibility = View.GONE

        drafts.forEach { draft ->
            binding.layoutOfflineDraftsContainer.addView(buildDraftCard(draft))
        }
    }

    private fun syncAllPendingDrafts() {
        binding.progressOfflineSync.visibility = View.VISIBLE
        binding.btnSyncAllOffline.isEnabled = false

        lifecycleScope.launch {
            val summary = syncRepository.syncAllPending()
            autoSyncInFlight = false
            binding.progressOfflineSync.visibility = View.GONE
            Toast.makeText(
                this@OfflineDraftsActivity,
                getString(
                    R.string.offline_sync_summary_toast,
                    summary.succeeded,
                    summary.failed,
                    summary.skipped
                ),
                Toast.LENGTH_LONG
            ).show()
            refreshList()
        }
    }

    private fun syncSingleDraft(clientRequestId: String) {
        binding.progressOfflineSync.visibility = View.VISIBLE
        lifecycleScope.launch {
            val res = syncRepository.syncSingleDraft(clientRequestId)
            val toastMsg = when {
                res.skippedAlreadySubmitted -> getString(R.string.offline_status_submitted)
                res.success -> {
                    val refSuffix = res.submittedIssue?.complaintReference
                        ?.takeIf { it.isNotBlank() }
                        ?.let { " ($it)" }
                        .orEmpty()
                    getString(R.string.offline_status_submitted) + refSuffix
                }
                else -> res.errorMessage ?: getString(R.string.offline_status_failed)
            }
            Toast.makeText(this@OfflineDraftsActivity, toastMsg, Toast.LENGTH_LONG).show()
            binding.progressOfflineSync.visibility = View.GONE
            refreshList()
        }
    }

    private fun buildDraftCard(draft: OfflineComplaintDraft): View {
        val density = resources.displayMetrics.density
        val pad = (14 * density).toInt()
        val marginBottom = (12 * density).toInt()
        val parsedStatus = draft.parsedStatus

        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = marginBottom
            }
            radius = 12 * density
            cardElevation = 0f
            strokeWidth = (1 * density).toInt()
            strokeColor = ContextCompat.getColor(context, R.color.civic_outline_subtle)
            setCardBackgroundColor(ContextCompat.getColor(context, R.color.civic_surface))
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        // Top row: status badge + updated timestamp
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val statusBadge = TextView(this).apply {
            text = formatStatusLabel(parsedStatus)
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(getStatusColor(parsedStatus))
        }

        val timeText = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            gravity = Gravity.END
            text = DateFormatter.formatDateTime(draft.updatedAtIso)
            textSize = 11f
            setTextColor(ContextCompat.getColor(context, R.color.text_tertiary))
        }

        topRow.addView(statusBadge)
        topRow.addView(timeText)
        container.addView(topRow)

        // Title
        val titleTv = TextView(this).apply {
            text = draft.title.ifBlank { getString(R.string.offline_drafts_title) }
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setPadding(0, (6 * density).toInt(), 0, 0)
        }
        container.addView(titleTv)

        // Category + Photo indicator
        val metaParts = mutableListOf<String>()
        draft.categoryName.takeIf { it.isNotBlank() }?.let { metaParts.add(it) }
        val hasPhoto = draft.localPhotoPath?.let { File(it).exists() } == true
        if (hasPhoto) {
            metaParts.add("Photo attached")
        }
        if (metaParts.isNotEmpty()) {
            val metaTv = TextView(this).apply {
                text = metaParts.joinToString(" • ")
                textSize = 12f
                setTextColor(ContextCompat.getColor(context, R.color.civic_navy))
                setPadding(0, (2 * density).toInt(), 0, 0)
            }
            container.addView(metaTv)
        }

        if (draft.description.isNotBlank()) {
            val descTv = TextView(this).apply {
                text = draft.description
                textSize = 13f
                maxLines = 2
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                setPadding(0, (4 * density).toInt(), 0, 0)
            }
            container.addView(descTv)
        }

        // Location info
        val locText = buildString {
            if (draft.latitude != 0.0 || draft.longitude != 0.0) {
                append(String.format(Locale.US, "GPS: %.5f, %.5f", draft.latitude, draft.longitude))
            }
            draft.locality?.takeIf { it.isNotBlank() }?.let {
                if (isNotEmpty()) append(" • ")
                append(it)
            }
        }
        if (locText.isNotBlank()) {
            val locTv = TextView(this).apply {
                text = locText
                textSize = 11f
                setTextColor(ContextCompat.getColor(context, R.color.text_tertiary))
                setPadding(0, (4 * density).toInt(), 0, 0)
            }
            container.addView(locTv)
        }

        // Submitted reference
        if (parsedStatus == OfflineDraftStatus.SUBMITTED && !draft.submittedReference.isNullOrBlank()) {
            val refTv = TextView(this).apply {
                text = "Tracking ID: ${draft.submittedReference}"
                textSize = 12f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.status_resolved_fg))
                setPadding(0, (6 * density).toInt(), 0, 0)
            }
            container.addView(refTv)
        }

        // Error message if failed
        if (!draft.lastError.isNullOrBlank() && parsedStatus != OfflineDraftStatus.SUBMITTED) {
            val errTv = TextView(this).apply {
                text = draft.lastError
                textSize = 12f
                setTextColor(ContextCompat.getColor(context, R.color.civic_error))
                setPadding(0, (6 * density).toInt(), 0, 0)
            }
            container.addView(errTv)
        }

        // Action row
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, (10 * density).toInt(), 0, 0)
        }

        if (draft.isSyncable) {
            val syncBtn = MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = getString(R.string.offline_btn_sync_now)
                textSize = 12f
                setOnClickListener { syncSingleDraft(draft.clientRequestId) }
            }
            actionRow.addView(syncBtn)

            val editBtn = MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = getString(R.string.offline_btn_edit)
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = (6 * density).toInt()
                }
                setOnClickListener {
                    startActivity(
                        Intent(this@OfflineDraftsActivity, ReportIssueActivity::class.java)
                            .putExtra(ReportIssueActivity.EXTRA_DRAFT_ID, draft.clientRequestId)
                    )
                }
            }
            actionRow.addView(editBtn)
        } else {
            val submittedId = draft.submittedIssueId
            if (parsedStatus == OfflineDraftStatus.SUBMITTED && submittedId != null && submittedId > 0) {
                val viewBtn = MaterialButton(
                    this,
                    null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle
                ).apply {
                    text = getString(R.string.offline_btn_open_issue)
                    textSize = 12f
                    setOnClickListener {
                        val intent = Intent(this@OfflineDraftsActivity, ComplaintDetailActivity::class.java)
                            .putExtra(ComplaintDetailActivity.EXTRA_ISSUE_ID, submittedId)
                            .putExtra(ComplaintDetailActivity.EXTRA_COMPLAINT_REF, draft.submittedReference)
                        startActivity(intent)
                    }
                }
                actionRow.addView(viewBtn)
            }
        }

        val deleteBtn = MaterialButton(
            this,
            null,
            com.google.android.material.R.attr.borderlessButtonStyle
        ).apply {
            text = getString(R.string.offline_btn_delete)
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.civic_error))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = (6 * density).toInt()
            }
            setOnClickListener {
                draftStore.deleteDraft(draft.clientRequestId)
                refreshList()
            }
        }
        actionRow.addView(deleteBtn)

        container.addView(actionRow)
        card.addView(container)
        return card
    }

    private fun formatStatusLabel(status: OfflineDraftStatus): String {
        return when (status) {
            OfflineDraftStatus.DRAFT -> getString(R.string.offline_status_draft)
            OfflineDraftStatus.PENDING_SYNC -> getString(R.string.offline_status_pending)
            OfflineDraftStatus.SYNCING -> getString(R.string.offline_status_syncing)
            OfflineDraftStatus.SUBMITTED -> getString(R.string.offline_status_submitted)
            OfflineDraftStatus.FAILED -> getString(R.string.offline_status_failed)
        }
    }

    private fun getStatusColor(status: OfflineDraftStatus): Int {
        return when (status) {
            OfflineDraftStatus.DRAFT -> ContextCompat.getColor(this, R.color.text_secondary)
            OfflineDraftStatus.PENDING_SYNC -> ContextCompat.getColor(this, R.color.status_pending_fg)
            OfflineDraftStatus.SYNCING -> ContextCompat.getColor(this, R.color.civic_navy)
            OfflineDraftStatus.SUBMITTED -> ContextCompat.getColor(this, R.color.status_resolved_fg)
            OfflineDraftStatus.FAILED -> ContextCompat.getColor(this, R.color.civic_error)
        }
    }
}
