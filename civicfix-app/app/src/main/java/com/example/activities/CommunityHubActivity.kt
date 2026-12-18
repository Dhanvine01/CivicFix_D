package com.example.activities

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.databinding.ActivityCommunityHubBinding
import com.example.models.AchievementsMeData
import com.example.models.CommunityImpactData
import com.example.models.ContributionLeaderboardData
import com.example.models.ContributionMeData
import com.example.models.ContributionRuleItem
import com.example.models.EnhancedLeaderboardData
import com.example.models.FraudFlagItem
import com.example.network.ApiResult
import com.example.network.SessionExpiryBus
import com.example.repositories.V3CivicRepository
import com.example.repositories.V4EnhancementsRepository
import com.example.utils.DateFormatter
import com.example.utils.EdgeToEdgeHelper
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * V3 Features 24 & 25: Community Impact, Leaderboard & Fraud Flag Appeals.
 * - My Impact: GET /api/contributions/me + GET /api/contributions/rules (explicit grants_admin_privileges=false notice)
 * - Leaderboard: GET /api/contributions/leaderboard?limit=25 (masked citizen display names)
 * - My Flags: GET /api/fraud/my-flags + POST /api/fraud/flags/:id/appeal (min 10 chars)
 */
class CommunityHubActivity : AppCompatActivity() {

    private enum class HubSection { IMPACT, LEADERBOARD, FLAGS }

    private lateinit var binding: ActivityCommunityHubBinding
    private val v3Repo = V3CivicRepository()
    private val v4Repo = V4EnhancementsRepository()
    private var currentSection: HubSection = HubSection.IMPACT
    private var selectedLeaderboardTimeframe: String = "all"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        binding = ActivityCommunityHubBinding.inflate(layoutInflater)
        setContentView(binding.root)

        EdgeToEdgeHelper.applySystemBarsPadding(binding.headerCommunityHub, applyTop = true, applyBottom = false)
        EdgeToEdgeHelper.applySystemBarsPadding(binding.layoutCommunityHubBody, applyTop = false, applyBottom = true)

        binding.btnCommunityHubBack.setOnClickListener { finish() }

        binding.chipGroupCommunityHub.setOnCheckedStateChangeListener { _, checkedIds ->
            currentSection = when (checkedIds.firstOrNull()) {
                R.id.chipHubLeaderboard -> HubSection.LEADERBOARD
                R.id.chipHubFlags -> HubSection.FLAGS
                else -> HubSection.IMPACT
            }
            loadCurrentSection()
        }

        binding.swipeRefreshCommunityHub.setColorSchemeResources(R.color.civic_navy, R.color.civic_teal)
        binding.swipeRefreshCommunityHub.setOnRefreshListener {
            loadCurrentSection()
        }

        observeSessionExpiry()
        loadCurrentSection()
    }

    private fun observeSessionExpiry() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                SessionExpiryBus.sessionExpired.collect {
                    startActivity(
                        RoleRouter.createLoginIntent(
                            this@CommunityHubActivity,
                            sessionExpired = true,
                            revokedReason = SessionExpiryBus.consumeReason()
                        )
                    )
                    finish()
                }
            }
        }
    }

    private fun loadCurrentSection() {
        binding.progressCommunityHub.isVisible = true
        when (currentSection) {
            HubSection.IMPACT -> loadMyImpact()
            HubSection.LEADERBOARD -> loadLeaderboard()
            HubSection.FLAGS -> loadMyFlags()
        }
    }

    private var leaderboardLocalityFilter: String? = null

    private fun loadMyImpact() {
        lifecycleScope.launch {
            coroutineScope {
                val meDef = async { v3Repo.getMyContributions() }
                val rulesDef = async { v3Repo.getContributionRules() }
                val impactDef = async { v4Repo.getCommunityImpactDashboard() }
                val achDef = async { v4Repo.getMyAchievements() }
                val trustDef = async { v4Repo.getMyTrustStatusAndRecognitions() }

                val meRes = meDef.await()
                val rulesRes = rulesDef.await()
                val impactRes = impactDef.await()
                val achRes = achDef.await()
                val trustRes = trustDef.await()

                binding.progressCommunityHub.isVisible = false
                binding.swipeRefreshCommunityHub.isRefreshing = false
                binding.layoutCommunityHubBody.removeAllViews()

                when (meRes) {
                    is ApiResult.Success -> renderMyImpact(
                        data = meRes.data,
                        rules = (rulesRes as? ApiResult.Success)?.data.orEmpty(),
                        impact = (impactRes as? ApiResult.Success)?.data,
                        achievementsData = (achRes as? ApiResult.Success)?.data,
                        trustAndRecognitions = (trustRes as? ApiResult.Success)?.data
                    )
                    is ApiResult.Error -> {
                        binding.layoutCommunityHubBody.addView(
                            buildCard("Unable to load contribution profile", meRes.message, R.color.civic_error_bg)
                        )
                    }
                }
            }
        }
    }

    private fun renderMyImpact(
        data: ContributionMeData,
        rules: List<ContributionRuleItem>,
        impact: CommunityImpactData?,
        achievementsData: AchievementsMeData?,
        trustAndRecognitions: com.example.models.CitizenSelfTrustResponse? = null
    ) {
        val heroBody = buildString {
            append("Total Points: ${data.effectivePoints}\n")
            append("Tier / Badge: ${data.effectiveTier}")
            data.rank?.let { append(" • Community Rank #$it") }
            if (!data.nextTier.isNullOrBlank() && data.pointsToNextTier != null) {
                append("\n${data.pointsToNextTier} points to ${data.nextTier}")
            }
        }
        binding.layoutCommunityHubBody.addView(
            buildCard("Your Civic Contribution Summary", heroBody, R.color.civic_teal_container)
        )

        val disclaimer = data.disclaimer?.takeIf { it.isNotBlank() }
            ?: getString(R.string.v3_contrib_no_admin_notice)
        binding.layoutCommunityHubBody.addView(
            buildCard("Recognition Only (No Admin Privileges)", disclaimer, R.color.civic_warning_bg)
        )

        // Manual Trust Status & Citizen Recognition Awards (Separate from Points & Leaderboard)
        trustAndRecognitions?.let { tr ->
            val trustTitle = when {
                tr.isManuallyTrusted -> "Manual Trust Status: TRUSTED CITIZEN ✓"
                tr.manualTrustStatus == "under_review" -> "Manual Trust Status: UNDER REVIEW"
                tr.manualTrustStatus == "revoked" -> "Manual Trust Status: REVOKED"
                else -> "Manual Trust Status: Unverified (Default)"
            }
            val trustBg = when {
                tr.isManuallyTrusted -> R.color.civic_success_bg
                tr.manualTrustStatus == "revoked" -> R.color.civic_error_bg
                else -> R.color.civic_surface
            }
            val trustBody = buildString {
                append("Trusted Citizen status can only be granted by a Super Admin after manual verification.\n")
                tr.manualTrustReason?.takeIf { it.isNotBlank() }?.let { append("Note: $it") }
            }
            binding.layoutCommunityHubBody.addView(buildCard(trustTitle, trustBody.trim(), trustBg))

            val btnAppeal = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Submit / Request Trust Verification Appeal"
                setOnClickListener { showTrustAppealDialog() }
            }
            binding.layoutCommunityHubBody.addView(btnAppeal)

            if (tr.recognitions.isNotEmpty()) {
                binding.layoutCommunityHubBody.addView(buildSectionLabel("Your Recognition & Medals (${tr.recognitions.size})"))
                tr.recognitions.forEach { rec ->
                    val recBody = buildString {
                        append("Category: ${rec.categoryTitle ?: rec.categoryCode.orEmpty()} (${rec.awardYear})\n")
                        append("Status: ${rec.recognitionStatus} • Authority: ${rec.issuingAuthority}\n")
                        append("Reason: ${rec.reason}")
                        rec.certificateNumber?.let { append("\nCertificate #: $it") }
                    }
                    binding.layoutCommunityHubBody.addView(buildCard(rec.awardTitle, recBody, R.color.civic_teal_container))
                    if (rec.recognitionStatus in listOf("Approved", "Awarded")) {
                        binding.layoutCommunityHubBody.addView(
                            MaterialButton(this).apply {
                                text = "Download Certificate PDF (${rec.certificateNumber ?: "#${rec.id}"})"
                                setOnClickListener { downloadCitizenCertificatePdf(rec.id) }
                            }
                        )
                    }
                }
            }
        }

        // Section 11: Separated Personal Impact vs Locality Civic Impact
        impact?.let { imp ->
            imp.personalImpact?.let { p ->
                binding.layoutCommunityHubBody.addView(buildSectionLabel(getString(R.string.v4_personal_impact_header)))
                val pText = buildString {
                    append("Reported: ${p.totalComplaintsReported} • Verified: ${p.verifiedComplaints} • Resolved: ${p.resolvedComplaints}\n")
                    append("Awaiting Action: ${p.awaitingActionComplaints} • Disputed/Reopened: ${p.disputedOrReopenedComplaints}\n")
                    append("Civic Points: ${p.civicPoints} • Achievements Earned: ${p.earnedAchievementsCount}")
                }
                binding.layoutCommunityHubBody.addView(buildCard("Your Verified Complaint Impact", pText, R.color.civic_surface))
            }

            imp.localityImpact?.let { loc ->
                binding.layoutCommunityHubBody.addView(buildSectionLabel(getString(R.string.v4_locality_impact_header)))
                val locText = buildString {
                    imp.attributionNote?.takeIf { it.isNotBlank() }?.let { append("$it\n\n") }
                    append("Total Resolved Issues: ${loc.totalResolvedIssues}\n")
                    append("Roads Repaired: ${loc.roadsRepaired} • Drainage Addressed: ${loc.drainageAddressed}\n")
                    append("Waste Addressed: ${loc.wasteAddressed} • Water Improvements: ${loc.waterImprovements}\n")
                    append("Streetlights Restored: ${loc.streetlightsRestored} • Sanitation: ${loc.sanitationImprovements}")
                    loc.avgResolutionHours?.let {
                        append(String.format(Locale.US, "\nAvg Resolution Time: %.1f hrs", it))
                    }
                }
                binding.layoutCommunityHubBody.addView(buildCard("Community Resolution Outcomes", locText, R.color.civic_success_bg))

                loc.recentResolutions.take(5).forEach { rr ->
                    val rrBody = buildString {
                        append("${rr.complaintReference} • ${rr.categoryName ?: "Issue"}")
                        rr.locality?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
                        append("\nBefore Photo: ${if (rr.beforeImageUrl.isNullOrBlank()) "N/A" else "Recorded"}")
                        append(" | After Photo: ${if (rr.afterImageUrl.isNullOrBlank()) "N/A" else "Verified"}")
                    }
                    binding.layoutCommunityHubBody.addView(buildCard(rr.title, rrBody))
                }
            }
        }

        // Section 7: Achievements & Milestones
        val achievements = achievementsData?.achievements ?: impact?.personalImpact?.achievements.orEmpty()
        if (achievements.isNotEmpty()) {
            val earnedCount = achievementsData?.earnedCount ?: achievements.count { it.earned }
            binding.layoutCommunityHubBody.addView(
                buildSectionLabel("${getString(R.string.v4_achievements_header)} ($earnedCount/${achievements.size})")
            )
            achievements.forEach { ach ->
                val badgeStatus = if (ach.earned) "EARNED" else "LOCKED (Target: ${ach.threshold})"
                val detail = buildString {
                    append("$badgeStatus\n${ach.description}")
                    ach.unlockedAt?.takeIf { it.isNotBlank() }?.let {
                        append("\nUnlocked: ${DateFormatter.formatDateTime(it)}")
                    }
                }
                binding.layoutCommunityHubBody.addView(
                    buildCard(
                        title = "${if (ach.earned) "[★] " else "[ ] "}${ach.title}",
                        body = detail,
                        bgColorRes = if (ach.earned) R.color.civic_teal_container else R.color.civic_surface
                    )
                )
            }
        }

        binding.layoutCommunityHubBody.addView(buildSectionLabel(getString(R.string.v3_contrib_rules_header)))
        if (rules.isEmpty()) {
            binding.layoutCommunityHubBody.addView(buildCard("Earning Rules", "No active point rules configured yet."))
        } else {
            rules.filter { it.isActive }.forEach { rule ->
                val detail = buildString {
                    append("+${rule.points} pts")
                    rule.dailyCap?.let { append(" • Daily cap: $it") }
                    rule.description?.takeIf { it.isNotBlank() }?.let { append("\n$it") }
                }
                binding.layoutCommunityHubBody.addView(buildCard(rule.effectiveTitle, detail))
            }
        }

        binding.layoutCommunityHubBody.addView(buildSectionLabel(getString(R.string.v3_contrib_ledger_header)))
        val ledger = data.effectiveLedger
        if (ledger.isEmpty()) {
            binding.layoutCommunityHubBody.addView(
                buildCard("Activity History", getString(R.string.v3_contrib_empty_ledger))
            )
        } else {
            ledger.forEach { entry ->
                val title = entry.actionName?.takeIf { it.isNotBlank() }
                    ?: entry.actionCode.replace('_', ' ').replaceFirstChar { it.uppercase() }
                val sign = if (entry.points >= 0) "+" else ""
                val detail = buildString {
                    append("$sign${entry.points} pts")
                    entry.complaintReference?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
                    entry.createdAt?.takeIf { it.isNotBlank() }?.let {
                        append(" • ${DateFormatter.formatDateTime(it)}")
                    }
                    entry.description?.takeIf { it.isNotBlank() }?.let { append("\n$it") }
                }
                binding.layoutCommunityHubBody.addView(buildCard(title, detail))
            }
        }
    }

    private fun loadLeaderboard() {
        lifecycleScope.launch {
            val v4Res = v4Repo.getEnhancedLeaderboard(
                timeframe = selectedLeaderboardTimeframe,
                locality = leaderboardLocalityFilter
            )
            if (v4Res is ApiResult.Success) {
                binding.progressCommunityHub.isVisible = false
                binding.swipeRefreshCommunityHub.isRefreshing = false
                binding.layoutCommunityHubBody.removeAllViews()
                renderEnhancedLeaderboard(v4Res.data)
                return@launch
            }

            val res = v3Repo.getContributionLeaderboard(limit = 25)
            binding.progressCommunityHub.isVisible = false
            binding.swipeRefreshCommunityHub.isRefreshing = false
            binding.layoutCommunityHubBody.removeAllViews()

            when (res) {
                is ApiResult.Success -> renderLeaderboard(res.data)
                is ApiResult.Error -> {
                    binding.layoutCommunityHubBody.addView(
                        buildCard("Unable to load leaderboard", res.message, R.color.civic_error_bg)
                    )
                }
            }
        }
    }

    private fun renderEnhancedLeaderboard(data: EnhancedLeaderboardData) {
        // Timeframe switcher row (All / Weekly / Monthly / Yearly)
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val d = resources.displayMetrics.density
            setPadding(0, 0, 0, (8 * d).toInt())
        }
        listOf("all" to "All", "weekly" to "Week", "monthly" to "Month", "yearly" to "Year").forEach { (tf, label) ->
            val btn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = label
                textSize = 11.5f
                isEnabled = selectedLeaderboardTimeframe != tf
                setOnClickListener {
                    selectedLeaderboardTimeframe = tf
                    binding.progressCommunityHub.isVisible = true
                    loadLeaderboard()
                }
            }
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = 4
            }
            filterRow.addView(btn, lp)
        }
        binding.layoutCommunityHubBody.addView(filterRow)

        // Optional Locality filter bar
        val locRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val d = resources.displayMetrics.density
            setPadding(0, 0, 0, (8 * d).toInt())
        }
        val etLoc = android.widget.EditText(this).apply {
            hint = "Filter by locality..."
            setText(leaderboardLocalityFilter.orEmpty())
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 6 }
        }
        val btnLoc = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Filter"
            textSize = 12f
            setOnClickListener {
                leaderboardLocalityFilter = etLoc.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                binding.progressCommunityHub.isVisible = true
                loadLeaderboard()
            }
        }
        locRow.addView(etLoc)
        locRow.addView(btnLoc)
        binding.layoutCommunityHubBody.addView(locRow)

        val disclaimer = buildString {
            append(getString(R.string.v3_contrib_no_admin_notice))
            data.privacyNote?.takeIf { it.isNotBlank() }?.let { append("\n$it") }
        }
        binding.layoutCommunityHubBody.addView(
            buildCard("Community Recognition (${data.timeframe.uppercase(Locale.US)})", disclaimer, R.color.civic_warning_bg)
        )

        if (data.leaders.isEmpty()) {
            binding.layoutCommunityHubBody.addView(
                buildCard(
                    "Leaderboard",
                    data.emptyStateMessage ?: getString(R.string.v3_leaderboard_empty)
                )
            )
            return
        }

        data.leaders.forEach { entry ->
            val trustTag = if (entry.isManuallyTrusted) " • ✓ Trusted" else ""
            val title = "#${entry.rank} • ${entry.displayName}$trustTag"
            val detail = buildString {
                append("${entry.totalPoints} pts • ${entry.verifiedContributions} verified • ${entry.resolvedComplaints} resolved")
                append("\n${entry.communityVerifications} verifications • ${entry.badgesCount} badges • ${entry.recognitionCount} awards")
                entry.locality?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
            }
            binding.layoutCommunityHubBody.addView(buildCard(title, detail))
        }
    }

    private fun showTrustAppealDialog() {
        val etReason = android.widget.EditText(this).apply {
            hint = "Explain why your account should be verified/reviewed (min 5 chars)"
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Trust Verification Appeal")
            .setView(etReason)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton("Submit Appeal") { _, _ ->
                val reason = etReason.text?.toString()?.trim().orEmpty()
                if (reason.length < 5) {
                    com.google.android.material.snackbar.Snackbar.make(binding.root, "Please enter at least 5 characters.", com.google.android.material.snackbar.Snackbar.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                lifecycleScope.launch {
                    when (val res = v4Repo.submitTrustAppeal(reason)) {
                        is ApiResult.Success -> {
                            com.google.android.material.snackbar.Snackbar.make(binding.root, "Trust appeal submitted to Super Admin.", com.google.android.material.snackbar.Snackbar.LENGTH_SHORT).show()
                            loadMyImpact()
                        }
                        is ApiResult.Error -> com.google.android.material.snackbar.Snackbar.make(binding.root, res.message, com.google.android.material.snackbar.Snackbar.LENGTH_LONG).show()
                    }
                }
            }
            .show()
    }

    private fun downloadCitizenCertificatePdf(recId: Int) {
        lifecycleScope.launch {
            com.google.android.material.snackbar.Snackbar.make(binding.root, "Downloading certificate PDF...", com.google.android.material.snackbar.Snackbar.LENGTH_SHORT).show()
            when (val res = v4Repo.downloadMyCertificatePdf(recId, cacheDir)) {
                is ApiResult.Success -> {
                    try {
                        val uri = androidx.core.content.FileProvider.getUriForFile(this@CommunityHubActivity, "$packageName.fileprovider", res.data)
                        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "application/pdf")
                            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(android.content.Intent.createChooser(intent, "Open Recognition Certificate PDF"))
                    } catch (e: Exception) {
                        com.google.android.material.snackbar.Snackbar.make(binding.root, "Saved certificate: ${res.data.name}", com.google.android.material.snackbar.Snackbar.LENGTH_LONG).show()
                    }
                }
                is ApiResult.Error -> com.google.android.material.snackbar.Snackbar.make(binding.root, res.message, com.google.android.material.snackbar.Snackbar.LENGTH_LONG).show()
            }
        }
    }

    private fun renderLeaderboard(data: ContributionLeaderboardData) {
        val disclaimer = data.disclaimer?.takeIf { it.isNotBlank() }
            ?: getString(R.string.v3_contrib_no_admin_notice)
        binding.layoutCommunityHubBody.addView(
            buildCard("Community Recognition Notice", disclaimer, R.color.civic_warning_bg)
        )

        val entries = data.effectiveEntries
        if (entries.isEmpty()) {
            binding.layoutCommunityHubBody.addView(
                buildCard("Leaderboard", getString(R.string.v3_leaderboard_empty))
            )
            return
        }

        entries.forEachIndexed { idx, entry ->
            val rank = entry.rank ?: (idx + 1)
            val title = "#$rank • ${entry.effectiveName}"
            val detail = buildString {
                append("${entry.effectivePoints} pts • ${entry.effectiveTier}")
                entry.issuesReported?.let { append(" • $it reports") }
                entry.verificationsCount?.let { append(" • $it verifications") }
            }
            binding.layoutCommunityHubBody.addView(buildCard(title, detail))
        }
    }

    private fun loadMyFlags() {
        lifecycleScope.launch {
            val res = v3Repo.getMyFraudFlags()
            binding.progressCommunityHub.isVisible = false
            binding.swipeRefreshCommunityHub.isRefreshing = false
            binding.layoutCommunityHubBody.removeAllViews()

            when (res) {
                is ApiResult.Success -> {
                    val flags = res.data
                    if (flags.isEmpty()) {
                        binding.layoutCommunityHubBody.addView(
                            buildCard("Automated Quality Checks", getString(R.string.v3_flags_empty), R.color.civic_success_bg)
                        )
                    } else {
                        flags.forEach { flag ->
                            binding.layoutCommunityHubBody.addView(buildFraudFlagCard(flag))
                        }
                    }
                }
                is ApiResult.Error -> {
                    binding.layoutCommunityHubBody.addView(
                        buildCard("Unable to load quality flags", res.message, R.color.civic_error_bg)
                    )
                }
            }
        }
    }

    private fun buildFraudFlagCard(flag: FraudFlagItem): MaterialCardView {
        val d = resources.displayMetrics.density
        val pad = (14 * d).toInt()
        val statusLabel = flag.status.replace('_', ' ').uppercase(Locale.US)
        val header = listOfNotNull(
            flag.complaintReference?.takeIf { it.isNotBlank() },
            flag.issueTitle?.takeIf { it.isNotBlank() }
        ).joinToString(" • ").ifBlank { "Flag #${flag.id}" }

        val details = buildString {
            append("Status: $statusLabel • Risk Score: ${String.format(Locale.US, "%.0f", flag.effectiveRiskScore)}")
            append("\nReason: ${flag.effectiveSummaryReason}")
            flag.appealReason?.takeIf { it.isNotBlank() }?.let {
                append("\nYour Appeal: $it")
            }
            flag.appealStatus?.takeIf { it.isNotBlank() }?.let {
                append(" (${it.replace('_', ' ')})")
            }
            flag.reviewNotes?.takeIf { it.isNotBlank() }?.let {
                append("\nReviewer Notes: $it")
            }
        }

        return MaterialCardView(this).apply {
            radius = 12f * d
            cardElevation = 0f
            setCardBackgroundColor(ContextCompat.getColor(this@CommunityHubActivity, R.color.civic_surface))
            strokeColor = ContextCompat.getColor(this@CommunityHubActivity, R.color.civic_outline)
            strokeWidth = (1 * d).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * d).toInt() }

            val col = LinearLayout(this@CommunityHubActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad, pad, pad)
            }
            col.addView(TextView(this@CommunityHubActivity).apply {
                text = header
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@CommunityHubActivity, R.color.text_primary))
            })
            col.addView(TextView(this@CommunityHubActivity).apply {
                text = details
                textSize = 13f
                setPadding(0, (6 * d).toInt(), 0, 0)
                setTextColor(ContextCompat.getColor(this@CommunityHubActivity, R.color.text_secondary))
            })

            if (flag.canAppeal) {
                col.addView(MaterialButton(this@CommunityHubActivity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = getString(R.string.v3_flag_appeal_btn)
                    minHeight = (48 * d).toInt()
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = (10 * d).toInt() }
                    setOnClickListener { showAppealDialog(flag) }
                })
            }

            addView(col)
        }
    }

    private fun showAppealDialog(flag: FraudFlagItem) {
        val d = resources.displayMetrics.density
        val pad = (18 * d).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * d).toInt(), pad, 0)
        }
        val tilReason = TextInputLayout(this).apply {
            hint = getString(R.string.v3_flag_appeal_hint)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val etReason = TextInputEditText(this).apply {
            minLines = 3
        }
        tilReason.addView(etReason)
        container.addView(tilReason)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.v3_flag_appeal_dialog_title)
            .setView(container)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.v3_flag_appeal_btn, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val reason = etReason.text?.toString()?.trim().orEmpty()
                if (reason.length < 10) {
                    tilReason.error = getString(R.string.v3_flag_appeal_min_error)
                    return@setOnClickListener
                }
                tilReason.error = null
                dialog.dismiss()
                submitAppeal(flag.id, reason)
            }
        }
        dialog.show()
    }

    private fun submitAppeal(flagId: Int, reason: String) {
        binding.progressCommunityHub.isVisible = true
        lifecycleScope.launch {
            when (val res = v3Repo.appealFraudFlag(flagId, reason)) {
                is ApiResult.Success -> {
                    Snackbar.make(binding.rootCommunityHub, R.string.v3_flag_appeal_submitted, Snackbar.LENGTH_LONG).show()
                    loadMyFlags()
                }
                is ApiResult.Error -> {
                    binding.progressCommunityHub.isVisible = false
                    Snackbar.make(binding.rootCommunityHub, res.message, Snackbar.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun buildSectionLabel(label: String): TextView {
        val d = resources.displayMetrics.density
        return TextView(this).apply {
            text = label.uppercase(Locale.US)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@CommunityHubActivity, R.color.civic_navy))
            setPadding(0, (14 * d).toInt(), 0, (6 * d).toInt())
        }
    }

    private fun buildCard(title: String, body: String, bgColorRes: Int = R.color.civic_surface): MaterialCardView {
        val d = resources.displayMetrics.density
        val pad = (14 * d).toInt()
        return MaterialCardView(this).apply {
            radius = 12f * d
            cardElevation = 0f
            setCardBackgroundColor(ContextCompat.getColor(this@CommunityHubActivity, bgColorRes))
            strokeColor = ContextCompat.getColor(this@CommunityHubActivity, R.color.civic_outline)
            strokeWidth = (1 * d).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * d).toInt() }
            addView(LinearLayout(this@CommunityHubActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad, pad, pad)
                addView(TextView(this@CommunityHubActivity).apply {
                    text = title
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@CommunityHubActivity, R.color.text_primary))
                })
                addView(TextView(this@CommunityHubActivity).apply {
                    text = body
                    textSize = 13f
                    setPadding(0, (4 * d).toInt(), 0, 0)
                    setTextColor(ContextCompat.getColor(this@CommunityHubActivity, R.color.text_secondary))
                })
            })
        }
    }

    companion object {
        fun createIntent(context: Context): Intent = Intent(context, CommunityHubActivity::class.java)
    }
}
