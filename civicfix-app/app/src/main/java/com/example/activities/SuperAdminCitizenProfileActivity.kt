package com.example.activities

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.example.R
import com.example.databinding.ActivitySuperAdminCitizenProfileBinding
import com.example.models.CitizenFullProfileData
import com.example.models.CitizenRecognitionItem
import com.example.models.NominateCitizenRequest
import com.example.models.RecognitionCategoryItem
import com.example.network.ApiResult
import com.example.repositories.SuperAdminRepository
import com.example.utils.DateFormatter
import com.example.utils.EdgeToEdgeHelper
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import java.io.File

class SuperAdminCitizenProfileActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySuperAdminCitizenProfileBinding
    private val repo = SuperAdminRepository()
    private var userId: Int = -1
    private var cachedCategories: List<RecognitionCategoryItem> = emptyList()
    private var lastProfile: CitizenFullProfileData? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        binding = ActivitySuperAdminCitizenProfileBinding.inflate(layoutInflater)
        setContentView(binding.root)

        EdgeToEdgeHelper.applySystemBarsPadding(binding.headerCitizenProfile, applyTop = true, applyBottom = false)
        EdgeToEdgeHelper.applySystemBarsPadding(binding.scrollCitizenProfile, applyTop = false, applyBottom = true)

        userId = intent.getIntExtra(EXTRA_USER_ID, -1)
        if (userId <= 0) {
            finish()
            return
        }

        binding.btnBackCitizenProfile.setOnClickListener { finish() }
        binding.btnRefreshCitizenProfile.setOnClickListener { loadProfile() }

        loadProfile()
    }

    private fun loadProfile() {
        binding.progressCitizenProfile.isVisible = true
        binding.tvCitizenProfileError.isVisible = false
        lifecycleScope.launch {
            if (cachedCategories.isEmpty()) {
                when (val catRes = repo.getRecognitionCategories(activeOnly = true)) {
                    is ApiResult.Success -> cachedCategories = catRes.data
                    is ApiResult.Error -> Unit
                }
            }
            when (val res = repo.getCitizenFullProfile(userId)) {
                is ApiResult.Success -> {
                    binding.progressCitizenProfile.isVisible = false
                    lastProfile = res.data
                    renderProfile(res.data)
                }
                is ApiResult.Error -> {
                    binding.progressCitizenProfile.isVisible = false
                    binding.tvCitizenProfileError.isVisible = true
                    binding.tvCitizenProfileError.text = res.message
                }
            }
        }
    }

    private fun renderProfile(data: CitizenFullProfileData) {
        val u = data.user
        val mt = data.manualTrust
        val m = data.metrics
        binding.tvCitizenProfileHeaderTitle.text = u.name
        binding.tvCitizenProfileHeaderSub.text =
            "User #${u.id} • ${u.role.replace('_', ' ').uppercase()}"

        val body = binding.layoutCitizenProfileBody
        body.removeAllViews()

        // 1. Identity & Manual Trust Banner Card
        val badgeColorRes = when (mt.manualTrustStatus) {
            "trusted" -> R.color.civic_success_bg
            "under_review" -> R.color.civic_warning_bg
            "revoked" -> R.color.civic_error_bg
            else -> R.color.civic_surface
        }
        val trustLabel = when (mt.manualTrustStatus) {
            "trusted" -> "TRUSTED CITIZEN (Super Admin Verified)"
            "under_review" -> "UNDER MANUAL REVIEW"
            "revoked" -> "TRUST REVOKED"
            else -> "UNVERIFIED (Default)"
        }
        val headerSummary = buildString {
            append("${u.email}\n")
            u.phone?.takeIf { it.isNotBlank() }?.let { append("Phone: $it • ") }
            append("Locality: ${u.locality ?: "Unspecified"}\n")
            append("Registered: ${DateFormatter.formatDateTime(u.createdAt)}\n")
            append("Status: $trustLabel")
            mt.manualTrustReason?.takeIf { it.isNotBlank() }?.let { append("\nDecision Reason: $it") }
            mt.manualTrustUpdatedByName?.takeIf { it.isNotBlank() }?.let {
                append("\nReviewed by $it on ${DateFormatter.formatDateTime(mt.manualTrustUpdatedAt)}")
            }
        }
        body.addView(buildInfoCard(u.name, headerSummary, badgeColorRes))

        // 2. Super Admin Manual Trust Action Controls
        body.addView(buildSectionLabel("Super Admin Manual Trust Verification"))
        body.addView(buildManualTrustControlsCard(data))

        // 3. Contribution & Impact Metrics
        body.addView(buildSectionLabel("Verified Impact & Contributions"))
        val metricsBody = buildString {
            append("Complaints Submitted: ${m.complaintsSubmitted}\n")
            append("Verified: ${m.verifiedComplaints} • Resolved: ${m.resolvedComplaints} • Rejected: ${m.rejectedComplaints}\n")
            append("Community Verifications: ${m.communityVerifications}\n")
            append("Civic Points: ${m.civicPoints} (30d: ${m.monthlyPoints} • 1y: ${m.yearlyPoints})\n")
            append("Achievements: ${m.achievementsCount} • Recognitions/Awards: ${m.awardsCount}\n")
            val rAll = m.leaderboardRanks.allTime?.let { "#$it" } ?: "Unranked"
            val rMonth = m.leaderboardRanks.monthly?.let { "#$it" } ?: "Unranked"
            val rYear = m.leaderboardRanks.yearly?.let { "#$it" } ?: "Unranked"
            append("Leaderboard Rank — All-Time: $rAll | Monthly: $rMonth | Yearly: $rYear")
            if (data.localityStats.isNotEmpty()) {
                append("\n\nLocality Breakdown:")
                data.localityStats.forEach { loc ->
                    append("\n• ${loc.locality}: ${loc.verified}/${loc.total} verified (${loc.resolved} resolved)")
                }
            }
        }
        body.addView(buildInfoCard("Contribution Metrics & Locality Impact", metricsBody, R.color.civic_surface))

        // 4. Separate Automated System Trust & Fraud Flags Card
        val sys = data.systemTrustAssessment
        body.addView(buildSectionLabel("Automated System Signals (Separate from Manual Trust)"))
        val sysBody = buildString {
            append("${sys.automatedOnlyNotice ?: "Automated score does NOT auto-approve Trusted Citizen status."}\n\n")
            append("Avg Automated Complaint Trust Score: ${sys.avgComplaintTrustScore} (${sys.assessedComplaintsCount} assessed)\n")
            append("Total Fraud Flags: ${sys.totalFraudFlags} • Open Flags: ${sys.openFraudFlags} • High/Critical: ${sys.highRiskFlags}")
        }
        body.addView(buildInfoCard("System Risk & Fraud Telemetry", sysBody, R.color.civic_surface_variant))

        // 5. Recognition Eligibility & Awards Management
        body.addView(buildSectionLabel("Government Recognition & Certificates"))
        body.addView(buildRecognitionCard(data))

        // 6. Immutable Manual Trust History
        if (data.trustHistory.isNotEmpty()) {
            body.addView(buildSectionLabel("Manual Trust Decision & Appeal History"))
            data.trustHistory.forEach { h ->
                val hBody = buildString {
                    append("${h.previousStatus} → ${h.newStatus} (${h.action})\n")
                    append("Reason: ${h.reason}\n")
                    h.privateAdminNotes?.takeIf { it.isNotBlank() }?.let { append("Private Admin Note: $it\n") }
                    append("By ${h.actorName ?: "System"} • ${DateFormatter.formatDateTime(h.createdAt)}")
                }
                body.addView(buildInfoCard(h.action.replace('_', ' ').uppercase(), hBody, R.color.civic_surface))
            }
        }

        // 7. Complete Complaint History
        body.addView(buildSectionLabel("Citizen Complaint History (${data.complaints.size})"))
        if (data.complaints.isEmpty()) {
            body.addView(buildInfoCard("No Complaints", "This user has not submitted any complaints.", R.color.civic_surface))
        } else {
            data.complaints.take(30).forEach { c ->
                val cCard = buildInfoCard(
                    "${c.complaintReference ?: "#${c.id}"} • ${c.status}",
                    buildString {
                        append("${c.title}\n")
                        append("${c.categoryName ?: "Civic"} • ${c.locality ?: c.address ?: "No locality"}\n")
                        c.assignedDepartmentName?.let { append("Dept: $it • ") }
                        append("Submitted: ${DateFormatter.formatDateTime(c.submittedAt)}")
                        c.adminRemarks?.takeIf { it.isNotBlank() }?.let { append("\nRemark: $it") }
                    },
                    R.color.civic_surface
                )
                cCard.isClickable = true
                cCard.isFocusable = true
                cCard.setOnClickListener {
                    startActivity(AdminComplaintDetailActivity.createIntent(this, c.id, c.complaintReference))
                }
                body.addView(cCard)
            }
        }

        // 8. Chronological Activity Timeline
        if (data.timeline.isNotEmpty()) {
            body.addView(buildSectionLabel("Chronological Activity Timeline"))
            data.timeline.take(35).forEach { t ->
                body.addView(
                    buildInfoCard(
                        t.title,
                        "${t.description}\n${DateFormatter.formatDateTime(t.timestamp)}",
                        R.color.civic_surface
                    )
                )
            }
        }
    }

    private fun buildManualTrustControlsCard(data: CitizenFullProfileData): MaterialCardView {
        val card = createBaseCard(R.color.civic_surface)
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        inner.addView(
            TextView(this).apply {
                text = "Only a Super Administrator can grant, review, or revoke Trusted Citizen status. Decisions write immutable audit logs and notify the citizen (excluding private notes)."
                setTextColor(ContextCompat.getColor(this@SuperAdminCitizenProfileActivity, R.color.text_secondary))
                textSize = 12f
            }
        )

        val btnRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        val btnTrust = MaterialButton(this).apply {
            text = "Mark Trusted"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { showTrustActionDialog("mark_trusted", "Confirm: Mark Citizen as Trusted") }
        }
        val btnReview = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Mark Review"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { showTrustActionDialog("mark_for_review", "Confirm: Mark Account for Review") }
        }
        btnRow1.addView(btnTrust)
        btnRow1.addView(btnReview)
        inner.addView(btnRow1)

        val btnRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        val btnRevoke = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Revoke Trust"
            setTextColor(ContextCompat.getColor(this@SuperAdminCitizenProfileActivity, R.color.civic_error))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { showTrustActionDialog("revoke_trusted", "Confirm: Revoke Trusted Status") }
        }
        val btnClear = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Clear Review"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { showTrustActionDialog("clear_review", "Confirm: Clear Review Status") }
        }
        btnRow2.addView(btnRevoke)
        btnRow2.addView(btnClear)
        inner.addView(btnRow2)

        card.addView(inner)
        return card
    }

    private fun buildRecognitionCard(data: CitizenFullProfileData): MaterialCardView {
        val card = createBaseCard(R.color.civic_surface)
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        val el = data.eligibility
        val elText = buildString {
            append("Eligibility Score: ${el.eligibilityScore}/100 • Eligible: ${if (el.isEligibleOverall) "YES" else "NO"}\n")
            if (el.eligibleCategories.isNotEmpty()) {
                append("Eligible Categories: ${el.eligibleCategories.joinToString(", ") { it.title }}\n")
            }
            if (el.blockingReasons.isNotEmpty()) {
                append("Blocking Factors: ${el.blockingReasons.joinToString("; ")}\n")
            }
        }
        inner.addView(
            TextView(this).apply {
                text = elText.trim()
                setTextColor(ContextCompat.getColor(this@SuperAdminCitizenProfileActivity, R.color.text_primary))
                textSize = 12f
            }
        )

        if (data.user.role.equals("citizen", ignoreCase = true)) {
            inner.addView(
                MaterialButton(this).apply {
                    text = "Nominate for Recognition / Medal"
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(10) }
                    setOnClickListener { showNominateDialog(data) }
                }
            )
        }

        if (data.recognitions.isNotEmpty()) {
            data.recognitions.forEach { rec ->
                inner.addView(buildSingleRecognitionSubCard(rec))
            }
        }

        card.addView(inner)
        return card
    }

    private fun buildSingleRecognitionSubCard(rec: CitizenRecognitionItem): MaterialCardView {
        val sub = createBaseCard(R.color.civic_surface_variant)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        col.addView(
            TextView(this).apply {
                text = "${rec.awardTitle} (${rec.awardYear}) • ${rec.recognitionStatus}"
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@SuperAdminCitizenProfileActivity, R.color.text_primary))
                textSize = 13f
            }
        )
        col.addView(
            TextView(this).apply {
                text = buildString {
                    append("${rec.issuingAuthority}\n")
                    append(if (rec.isOfficialGovernmentAward) "Authorized Government Recognition" else "CivicFix Platform Recognition Certificate")
                    append("\nReason: ${rec.reason}")
                    rec.certificateNumber?.let { append("\nCertificate #: $it") }
                }
                setTextColor(ContextCompat.getColor(this@SuperAdminCitizenProfileActivity, R.color.text_secondary))
                textSize = 12f
            }
        )

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        if (rec.recognitionStatus in listOf("Nominated", "Under Review")) {
            actionRow.addView(
                MaterialButton(this).apply {
                    text = "Approve"
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) }
                    setOnClickListener { showRecognitionDecisionDialog(rec.id, "Approved") }
                }
            )
            actionRow.addView(
                MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = "Reject"
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener { showRecognitionDecisionDialog(rec.id, "Rejected") }
                }
            )
        } else if (rec.recognitionStatus == "Approved") {
            actionRow.addView(
                MaterialButton(this).apply {
                    text = "Issue Award"
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) }
                    setOnClickListener { showRecognitionDecisionDialog(rec.id, "Awarded") }
                }
            )
        }
        if (rec.recognitionStatus in listOf("Approved", "Awarded")) {
            actionRow.addView(
                MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = "PDF Cert"
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener { downloadAndOpenCertificate(rec.id) }
                }
            )
        }
        if (actionRow.childCount > 0) col.addView(actionRow)
        sub.addView(col)
        return sub
    }

    private fun showTrustActionDialog(action: String, title: String) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val etReason = EditText(this).apply {
            hint = "Mandatory citizen-visible reason (min 3 chars)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val etPrivate = EditText(this).apply {
            hint = "Optional private admin notes (hidden from citizen)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        layout.addView(etReason)
        layout.addView(etPrivate)

        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(layout)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton("Confirm Decision") { _, _ ->
                val reason = etReason.text?.toString()?.trim().orEmpty()
                if (reason.length < 3) {
                    Snackbar.make(binding.root, "Reason must be at least 3 characters.", Snackbar.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val notes = etPrivate.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                lifecycleScope.launch {
                    when (val res = repo.updateCitizenManualTrustStatus(userId, action, reason, notes)) {
                        is ApiResult.Success -> {
                            Snackbar.make(binding.root, "Trust status updated: ${res.data.manualTrustStatus}", Snackbar.LENGTH_SHORT).show()
                            setResult(RESULT_OK)
                            loadProfile()
                        }
                        is ApiResult.Error -> Snackbar.make(binding.root, res.message, Snackbar.LENGTH_LONG).show()
                    }
                }
            }
            .show()
    }

    private fun showNominateDialog(data: CitizenFullProfileData) {
        if (cachedCategories.isEmpty()) {
            Snackbar.make(binding.root, "No active recognition categories loaded.", Snackbar.LENGTH_SHORT).show()
            return
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@SuperAdminCitizenProfileActivity,
                android.R.layout.simple_spinner_dropdown_item,
                cachedCategories.map { it.title }
            )
        }
        val etTitle = EditText(this).apply { hint = "Custom award title (optional)" }
        val etReason = EditText(this).apply {
            hint = "Verified contribution rationale (mandatory, min 5 chars)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        layout.addView(spinner)
        layout.addView(etTitle)
        layout.addView(etReason)

        MaterialAlertDialogBuilder(this)
            .setTitle("Nominate ${data.user.name}")
            .setView(layout)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton("Submit Nomination") { _, _ ->
                val cat = cachedCategories[spinner.selectedItemPosition]
                val reason = etReason.text?.toString()?.trim().orEmpty()
                if (reason.length < 5) {
                    Snackbar.make(binding.root, "Nomination rationale must be at least 5 characters.", Snackbar.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                lifecycleScope.launch {
                    val req = NominateCitizenRequest(
                        citizenId = userId,
                        categoryId = cat.id,
                        awardTitle = etTitle.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                        reason = reason
                    )
                    when (val res = repo.nominateCitizenForRecognition(req)) {
                        is ApiResult.Success -> {
                            Snackbar.make(binding.root, "Nominated for ${res.data.awardTitle}", Snackbar.LENGTH_SHORT).show()
                            loadProfile()
                        }
                        is ApiResult.Error -> Snackbar.make(binding.root, res.message, Snackbar.LENGTH_LONG).show()
                    }
                }
            }
            .show()
    }

    private fun showRecognitionDecisionDialog(recId: Int, targetStatus: String) {
        val etReason = EditText(this).apply {
            hint = "Committee review / decision note"
            setPadding(dp(20), dp(16), dp(20), dp(12))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Update Recognition → $targetStatus")
            .setView(etReason)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton("Confirm") { _, _ ->
                lifecycleScope.launch {
                    val reason = etReason.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                        ?: "Updated to $targetStatus by Super Admin"
                    when (val res = repo.decideOrAwardRecognition(recId, targetStatus, reason)) {
                        is ApiResult.Success -> {
                            Snackbar.make(binding.root, "Recognition marked ${res.data.recognitionStatus}", Snackbar.LENGTH_SHORT).show()
                            loadProfile()
                        }
                        is ApiResult.Error -> Snackbar.make(binding.root, res.message, Snackbar.LENGTH_LONG).show()
                    }
                }
            }
            .show()
    }

    private fun downloadAndOpenCertificate(recId: Int) {
        lifecycleScope.launch {
            Snackbar.make(binding.root, "Downloading personalized PDF certificate...", Snackbar.LENGTH_SHORT).show()
            when (val res = repo.downloadCertificatePdf(recId, cacheDir)) {
                is ApiResult.Success -> openPdfFile(res.data)
                is ApiResult.Error -> Snackbar.make(binding.root, res.message, Snackbar.LENGTH_LONG).show()
            }
        }
    }

    private fun openPdfFile(file: File) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/pdf")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Open Recognition Certificate PDF"))
        } catch (e: Exception) {
            Snackbar.make(binding.root, "Saved certificate to ${file.name}", Snackbar.LENGTH_LONG).show()
        }
    }

    private fun buildSectionLabel(text: String): TextView = TextView(this).apply {
        this.text = text.uppercase()
        setTypeface(null, Typeface.BOLD)
        textSize = 11f
        setTextColor(ContextCompat.getColor(this@SuperAdminCitizenProfileActivity, R.color.text_secondary))
        setPadding(dp(2), dp(14), dp(2), dp(6))
    }

    private fun buildInfoCard(title: String, body: String, bgColorRes: Int): MaterialCardView {
        val card = createBaseCard(bgColorRes)
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        inner.addView(
            TextView(this).apply {
                text = title
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@SuperAdminCitizenProfileActivity, R.color.text_primary))
                textSize = 14f
            }
        )
        inner.addView(
            TextView(this).apply {
                text = body
                setTextColor(ContextCompat.getColor(this@SuperAdminCitizenProfileActivity, R.color.text_secondary))
                textSize = 12.5f
                setPadding(0, dp(4), 0, 0)
            }
        )
        card.addView(inner)
        return card
    }

    private fun createBaseCard(bgColorRes: Int): MaterialCardView =
        MaterialCardView(this).apply {
            radius = dp(12).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            strokeColor = ContextCompat.getColor(this@SuperAdminCitizenProfileActivity, R.color.civic_outline_subtle)
            setCardBackgroundColor(ContextCompat.getColor(this@SuperAdminCitizenProfileActivity, bgColorRes))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val EXTRA_USER_ID = "extra_user_id"

        fun createIntent(context: Context, userId: Int): Intent =
            Intent(context, SuperAdminCitizenProfileActivity::class.java).putExtra(EXTRA_USER_ID, userId)
    }
}
