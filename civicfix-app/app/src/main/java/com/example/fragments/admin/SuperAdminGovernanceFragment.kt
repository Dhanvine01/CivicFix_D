package com.example.fragments.admin

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.activities.AdminComplaintDetailActivity
import com.example.activities.CivicMapActivity
import com.example.activities.NotificationsActivity
import com.example.activities.SuperAdminCitizenProfileActivity
import com.example.databinding.FragmentSuperAdminGovernanceBinding
import com.example.models.AchievementItem
import com.example.models.AdminDuplicateReviewItem
import com.example.models.AdminFraudAssessmentItem
import com.example.models.CitizenRecognitionItem
import com.example.models.ContributionRuleItem
import com.example.models.CreateDepartmentAdminRequest
import com.example.models.CreateDepartmentRequest
import com.example.models.CreateGuidanceRequest
import com.example.models.CreateJurisdictionRequest
import com.example.models.CreateRecognitionCategoryRequest
import com.example.models.CreateSlaPolicyRequest
import com.example.models.Department
import com.example.models.DepartmentAdminAccount
import com.example.models.DirectoryUserItem
import com.example.models.FraudFlagItem
import com.example.models.GuidanceArticle
import com.example.models.HotspotAlertItem
import com.example.models.JurisdictionItem
import com.example.models.ModerationReportItem
import com.example.models.NominateCitizenRequest
import com.example.models.RecognitionCandidateItem
import com.example.models.RecognitionCategoryItem
import com.example.models.SlaPolicyItem
import com.example.models.UpdateContributionRuleRequest
import com.example.models.UpdateDepartmentRequest
import com.example.models.UpdateGuidanceRequest
import com.example.models.UpdateJurisdictionRequest
import com.example.models.UpdateSlaPolicyRequest
import com.example.models.VerificationScoreWeights
import com.example.utils.DateFormatter
import com.example.utils.EdgeToEdgeHelper
import com.example.viewmodels.GovernanceSection
import com.example.viewmodels.SuperAdminGovernanceUiState
import com.example.viewmodels.SuperAdminGovernanceViewModel
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Super Administrator Governance Control Center (V2.1).
 * Provides 5 real backend-driven sections backed by SuperAdminGovernanceViewModel:
 * 1. Department Performance Leaderboard (/api/super-admin/analytics/departments)
 * 2. Departments Management (/api/super-admin/departments CRUD)
 * 3. Department Admin Accounts (/api/super-admin/department-admins CRUD + activate/deactivate)
 * 4. Moderation Queue (/api/super-admin/moderation/reports + /api/admin/moderation/...)
 * 5. Global Audit Logs & SHA-256 Chain Verification (/api/super-admin/audit-logs & /verify)
 */
class SuperAdminGovernanceFragment : Fragment() {

    private var _binding: FragmentSuperAdminGovernanceBinding? = null
    private val binding get() = _binding!!

    private val viewModel: SuperAdminGovernanceViewModel by viewModels()
    private var suppressChipCallback = false
    private var isDialogLaunchPending = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSuperAdminGovernanceBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        EdgeToEdgeHelper.applySystemBarsPadding(binding.headerGovernance, applyTop = true, applyBottom = false)

        binding.btnGovMap.setOnClickListener {
            startActivity(Intent(requireContext(), CivicMapActivity::class.java))
        }
        binding.btnGovNotifications.setOnClickListener {
            startActivity(Intent(requireContext(), NotificationsActivity::class.java))
        }
        binding.btnGovRefresh.setOnClickListener {
            viewModel.loadActiveSection()
        }

        binding.chipGroupGovSection.setOnCheckedStateChangeListener { _, checkedIds ->
            if (suppressChipCallback) return@setOnCheckedStateChangeListener
            val id = checkedIds.firstOrNull() ?: R.id.chipGovLeaderboard
            val section = when (id) {
                R.id.chipGovCitizens -> GovernanceSection.CITIZENS
                R.id.chipGovRecognition -> GovernanceSection.RECOGNITION
                R.id.chipGovDepartments -> GovernanceSection.DEPARTMENTS
                R.id.chipGovAdmins -> GovernanceSection.DEPT_ADMINS
                R.id.chipGovModeration -> GovernanceSection.MODERATION
                R.id.chipGovAudit -> GovernanceSection.AUDIT_LOGS
                R.id.chipGovWards -> GovernanceSection.WARDS_JURISDICTIONS
                R.id.chipGovSla -> GovernanceSection.SLA_MANAGEMENT
                R.id.chipGovFraud -> GovernanceSection.FRAUD_REVIEW
                R.id.chipGovRulesGuidance -> GovernanceSection.RULES_GUIDANCE
                R.id.chipGovVerification -> GovernanceSection.VERIFICATION_TRUST
                else -> GovernanceSection.LEADERBOARD
            }
            viewModel.selectSection(section)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    renderState(state)
                }
            }
        }

        if (savedInstanceState == null) {
            val initialArg = arguments?.getString(ARG_INITIAL_SECTION)
            val initialSection = initialArg?.let { runCatching { GovernanceSection.valueOf(it) }.getOrNull() }
            if (initialSection != null) {
                viewModel.selectSection(initialSection)
            } else {
                viewModel.loadActiveSection()
            }
        } else {
            syncSectionChip(viewModel.uiState.value.activeSection)
        }
    }

    fun openSection(section: GovernanceSection) {
        if (_binding != null) {
            syncSectionChip(section)
            viewModel.selectSection(section)
        } else {
            arguments = (arguments ?: Bundle()).apply {
                putString(ARG_INITIAL_SECTION, section.name)
            }
        }
    }

    private fun syncSectionChip(section: GovernanceSection) {
        val targetId = when (section) {
            GovernanceSection.LEADERBOARD -> R.id.chipGovLeaderboard
            GovernanceSection.CITIZENS -> R.id.chipGovCitizens
            GovernanceSection.RECOGNITION -> R.id.chipGovRecognition
            GovernanceSection.DEPARTMENTS -> R.id.chipGovDepartments
            GovernanceSection.DEPT_ADMINS -> R.id.chipGovAdmins
            GovernanceSection.MODERATION -> R.id.chipGovModeration
            GovernanceSection.AUDIT_LOGS -> R.id.chipGovAudit
            GovernanceSection.WARDS_JURISDICTIONS -> R.id.chipGovWards
            GovernanceSection.SLA_MANAGEMENT -> R.id.chipGovSla
            GovernanceSection.FRAUD_REVIEW -> R.id.chipGovFraud
            GovernanceSection.RULES_GUIDANCE -> R.id.chipGovRulesGuidance
            GovernanceSection.VERIFICATION_TRUST -> R.id.chipGovVerification
        }
        if (binding.chipGroupGovSection.checkedChipId != targetId) {
            suppressChipCallback = true
            binding.chipGroupGovSection.check(targetId)
            suppressChipCallback = false
        }
    }

    private fun updateActionBar(section: GovernanceSection, isSubmitting: Boolean) {
        binding.btnGovPrimaryAction.isEnabled = !isSubmitting
        when (section) {
            GovernanceSection.DEPARTMENTS -> {
                binding.layoutGovActionBar.isVisible = true
                binding.btnGovPrimaryAction.setText(R.string.gov_create_department)
                binding.btnGovPrimaryAction.setOnClickListener { showCreateDepartmentDialog() }
            }
            GovernanceSection.DEPT_ADMINS -> {
                binding.layoutGovActionBar.isVisible = true
                binding.btnGovPrimaryAction.setText(R.string.gov_create_dept_admin)
                binding.btnGovPrimaryAction.setOnClickListener { launchCreateDeptAdminDialog() }
            }
            GovernanceSection.AUDIT_LOGS -> {
                binding.layoutGovActionBar.isVisible = true
                binding.btnGovPrimaryAction.setText(R.string.gov_verify_audit_chain)
                binding.btnGovPrimaryAction.setOnClickListener { runAuditChainVerification() }
            }
            GovernanceSection.WARDS_JURISDICTIONS -> {
                binding.layoutGovActionBar.isVisible = true
                binding.btnGovPrimaryAction.setText(R.string.gov_jurisdiction_create_btn)
                binding.btnGovPrimaryAction.setOnClickListener { showCreateJurisdictionDialog() }
            }
            GovernanceSection.SLA_MANAGEMENT -> {
                binding.layoutGovActionBar.isVisible = true
                binding.btnGovPrimaryAction.setText(R.string.gov_sla_create_policy_btn)
                binding.btnGovPrimaryAction.setOnClickListener { showCreateSlaPolicyDialog() }
            }
            GovernanceSection.RULES_GUIDANCE -> {
                binding.layoutGovActionBar.isVisible = true
                binding.btnGovPrimaryAction.setText(R.string.gov_guidance_create_btn)
                binding.btnGovPrimaryAction.setOnClickListener { showCreateGuidanceDialog() }
            }
            GovernanceSection.VERIFICATION_TRUST -> {
                binding.layoutGovActionBar.isVisible = true
                binding.btnGovPrimaryAction.setText(R.string.v4_configure_weights_btn)
                binding.btnGovPrimaryAction.setOnClickListener { showTrustWeightsDialog() }
            }
            GovernanceSection.RECOGNITION -> {
                binding.layoutGovActionBar.isVisible = true
                binding.btnGovPrimaryAction.text = "Create Recognition Category"
                binding.btnGovPrimaryAction.setOnClickListener { showCreateRecognitionCategoryDialog() }
            }
            else -> {
                binding.layoutGovActionBar.isVisible = false
            }
        }
    }

    private fun renderState(state: SuperAdminGovernanceUiState) {
        if (_binding == null) return
        syncSectionChip(state.activeSection)
        updateActionBar(state.activeSection, state.isSubmitting)

        binding.progressGov.isVisible = state.isLoading || state.isSubmitting
        binding.tvGovError.isVisible = !state.isLoading && !state.errorMessage.isNullOrBlank()
        binding.tvGovError.text = state.errorMessage.orEmpty()

        val verification = if (state.activeSection == GovernanceSection.AUDIT_LOGS) state.auditVerification else null
        binding.cardAuditVerification.isVisible = verification != null
        if (verification != null) {
            val badge = if (verification.valid) "VERIFIED INTACT" else "CHAIN INTEGRITY VIOLATION"
            binding.tvAuditVerificationResult.text = buildString {
                append("SHA-256 Audit Chain: $badge\n")
                append("Entries Checked: ${verification.checkedCount}  •  Latest Seq: ${verification.latestSequenceNo ?: 0}\n")
                verification.latestHash?.let { append("Latest Hash: ${it.take(32)}…\n") }
                append("Broken Entries: ${verification.brokenEntries.size}")
                verification.threatModelNote?.takeIf { it.isNotBlank() }?.let { append("\nNote: $it") }
            }
            binding.tvAuditVerificationResult.setTextColor(
                ContextCompat.getColor(
                    requireContext(),
                    if (verification.valid) R.color.civic_success else R.color.civic_error
                )
            )
        }

        binding.layoutGovContent.removeAllViews()
        if (state.isLoading && isSectionEmpty(state)) {
            return
        }
        if (!state.errorMessage.isNullOrBlank() && isSectionEmpty(state)) {
            return
        }

        when (state.activeSection) {
            GovernanceSection.LEADERBOARD -> renderLeaderboard(state)
            GovernanceSection.CITIZENS -> renderCitizensDirectory(state)
            GovernanceSection.RECOGNITION -> renderRecognitionGovernance(state)
            GovernanceSection.DEPARTMENTS -> renderDepartments(state)
            GovernanceSection.DEPT_ADMINS -> renderDeptAdmins(state)
            GovernanceSection.MODERATION -> renderModeration(state)
            GovernanceSection.AUDIT_LOGS -> renderAuditLogs(state)
            GovernanceSection.WARDS_JURISDICTIONS -> renderWardsAndJurisdictions(state)
            GovernanceSection.SLA_MANAGEMENT -> renderSlaManagement(state)
            GovernanceSection.FRAUD_REVIEW -> renderFraudReview(state)
            GovernanceSection.RULES_GUIDANCE -> renderRulesAndGuidance(state)
            GovernanceSection.VERIFICATION_TRUST -> renderVerificationTrust(state)
        }
    }

    private fun isSectionEmpty(state: SuperAdminGovernanceUiState): Boolean = when (state.activeSection) {
        GovernanceSection.LEADERBOARD -> state.leaderboardRows.isEmpty()
        GovernanceSection.CITIZENS -> state.directoryUsers.isEmpty()
        GovernanceSection.RECOGNITION -> state.recognitionCategories.isEmpty() && state.recognitions.isEmpty()
        GovernanceSection.DEPARTMENTS -> state.departments.isEmpty()
        GovernanceSection.DEPT_ADMINS -> state.deptAdmins.isEmpty()
        GovernanceSection.MODERATION -> state.moderationReports.isEmpty()
        GovernanceSection.AUDIT_LOGS -> state.auditLogs.isEmpty()
        GovernanceSection.WARDS_JURISDICTIONS -> state.wardDashboard == null && state.jurisdictions.isEmpty()
        GovernanceSection.SLA_MANAGEMENT -> state.slaOverview == null && state.slaPolicies.isEmpty()
        GovernanceSection.FRAUD_REVIEW ->
            state.fraudFlags.isEmpty() && state.adminFraudAssessments.isEmpty() && state.adminDuplicateReviews.isEmpty()
        GovernanceSection.RULES_GUIDANCE -> state.contributionRules.isEmpty() && state.guidanceArticles.isEmpty()
        GovernanceSection.VERIFICATION_TRUST ->
            state.verificationQueue.isEmpty() && state.verificationWeights == null && state.achievementRules.isEmpty()
    }

    private fun renderLeaderboard(state: SuperAdminGovernanceUiState) {
        val ctx = requireContext()
        val d = resources.displayMetrics.density
        val filterRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * d).toInt() }
        }
        listOf(
            "ALL" to getString(R.string.gov_filter_all_time),
            "7D" to getString(R.string.gov_filter_7d),
            "30D" to getString(R.string.gov_filter_30d)
        ).forEach { (tag, label) ->
            val selected = state.selectedDateRangeTag == tag
            val btn = MaterialButton(
                ctx,
                null,
                if (selected) com.google.android.material.R.attr.materialButtonStyle
                else com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = label
                textSize = 11.5f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (8 * d).toInt() }
                setOnClickListener { viewModel.setLeaderboardDateRange(tag) }
            }
            filterRow.addView(btn)
        }
        binding.layoutGovContent.addView(filterRow)

        val rows = state.leaderboardRows
        if (rows.isEmpty()) {
            addEmptyMessage("No department analytics recorded for the selected time window.")
            return
        }

        state.leaderboardSummary?.let { s ->
            val summaryTitle = "Municipal Performance Overview"
            val summaryBody = buildString {
                val parts = mutableListOf<String>()
                s.totalDepartments?.let { parts.add("Departments: $it") }
                (s.totalComplaints ?: s.totalAssigned)?.let { parts.add("Assigned: $it") }
                s.resolvedCount?.let { parts.add("Resolved: $it") }
                s.closedCount?.let { parts.add("Closed: $it") }
                if (parts.isNotEmpty()) append(parts.joinToString("  •  "))
                val rate = s.avgResolutionRatePercent ?: s.resolutionRatePercent
                rate?.let {
                    if (isNotEmpty()) append("\n")
                    append("Overall Resolution Rate: ${String.format(Locale.US, "%.1f%%", it)}")
                }
                val extra = listOfNotNull(
                    s.escalatedCount?.let { "Escalated: $it" },
                    s.overdueCount?.let { "Overdue: $it" }
                )
                if (extra.isNotEmpty()) {
                    if (isNotEmpty()) append("  •  ")
                    append(extra.joinToString("  •  "))
                }
            }
            if (summaryBody.isNotBlank()) {
                binding.layoutGovContent.addView(buildCard(summaryTitle, summaryBody))
            }
        }

        rows.forEachIndexed { idx, row ->
            val rank = row.rank ?: (idx + 1)
            val codeSuffix = row.effectiveCode?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            val title = "#$rank  ${row.effectiveName}$codeSuffix"
            val body = buildString {
                append("Total Assigned: ${row.effectiveTotal}  •  Resolved: ${row.effectiveResolved}  •  Closed: ${row.effectiveClosed}\n")
                append("In Progress: ${row.inProgressCount}  •  Escalated: ${row.escalatedCount}  •  Overdue: ${row.effectiveOverdue}")
                val metricLine = buildString {
                    row.effectiveResolutionRate?.let {
                        append("Resolution Rate: ${String.format(Locale.US, "%.1f%%", it)}")
                    }
                    row.effectiveAvgHours?.let {
                        if (isNotEmpty()) append("  •  ")
                        append("Avg Time: ${String.format(Locale.US, "%.1f hrs", it)}")
                    }
                }
                if (metricLine.isNotEmpty()) {
                    append("\n$metricLine")
                }
                row.effectiveAvgRating?.let {
                    append("\nCitizen Rating: ${String.format(Locale.US, "%.2f / 5 ★", it)} (${row.feedbackCount} reviews)")
                }
                row.accountabilityScore?.let {
                    append(String.format(Locale.US, "\nAccountability Score: %.1f / 100", it))
                }
            }
            binding.layoutGovContent.addView(buildCard(title, body))
        }
    }

    private fun renderDepartments(state: SuperAdminGovernanceUiState) {
        if (state.departments.isEmpty()) {
            addEmptyMessage("No municipal departments configured.")
            return
        }
        state.departments.distinctBy { it.id }.forEach { dept ->
            val statusLabel = if (dept.isActive) "ACTIVE" else "INACTIVE"
            val title = "${dept.name} (${dept.code}) • $statusLabel"
            val body = buildString {
                dept.jurisdiction?.takeIf { it.isNotBlank() }?.let { append("Jurisdiction: $it\n") }
                append("SLA: ${dept.slaHours} hrs")
                dept.activeAdminCount?.let { append("  •  Active Admins: $it") }
                dept.openIssuesCount?.let { append("  •  Open Issues: $it") }
                dept.contactEmail?.takeIf { it.isNotBlank() }?.let { append("\nEmail: $it") }
                dept.contactPhone?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
            }
            val actions = listOf(
                "Edit" to { showEditDepartmentDialog(dept) },
                (if (dept.isActive) "Deactivate" else "Activate") to { toggleDepartmentActive(dept) }
            )
            binding.layoutGovContent.addView(buildCard(title, body, actions))
        }
    }

    private fun renderDeptAdmins(state: SuperAdminGovernanceUiState) {
        val uniqueAdmins = state.deptAdmins.distinctBy { it.id }
        if (uniqueAdmins.isEmpty()) {
            addEmptyMessage("No department administrators found.")
            return
        }
        uniqueAdmins.forEach { admin ->
            val statusLabel = if (admin.isActive) "ACTIVE" else "DEACTIVATED"
            val title = "${admin.name} • $statusLabel"
            val deptLabel = admin.resolveDepartmentName(state.departments)
                ?.let { name ->
                    val code = admin.resolveDepartmentCode(state.departments)
                    if (!code.isNullOrBlank()) "$name ($code)" else name
                } ?: "Unassigned"
            val body = buildString {
                append(admin.email)
                admin.phone?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
                append("\nDepartment: $deptLabel")
                append("  •  Active Workload: ${admin.effectiveWorkload}")
            }
            val actions = listOf(
                "Edit" to { launchEditDeptAdminDialog(admin) },
                (if (admin.isActive) "Deactivate" else "Activate") to { toggleDeptAdminActive(admin) }
            )
            binding.layoutGovContent.addView(buildCard(title, body, actions))
        }
    }

    private fun renderModeration(state: SuperAdminGovernanceUiState) {
        if (state.moderationReports.isEmpty()) {
            addEmptyMessage("Moderation queue is clear.")
            return
        }
        state.moderationReports.distinctBy { it.id }.forEach { report ->
            val title = "[${report.status.uppercase()}] ${report.targetType.uppercase()} Report #${report.id}"
            val body = buildString {
                append("Reason: ${report.reason}\n")
                report.details?.takeIf { it.isNotBlank() }?.let { append("Details: $it\n") }
                report.complaintReference?.let { append("Issue: $it ${report.issueTitle.orEmpty()}\n") }
                report.commentContent?.let { append("Comment: \"$it\"\n") }
                append("Reporter: ${report.reporterName ?: "Citizen"} • ${DateFormatter.formatDateTime(report.createdAt)}")
            }
            val actions = mutableListOf<Pair<String, () -> Unit>>()
            if (report.status.equals("pending", ignoreCase = true)) {
                actions.add(getString(R.string.gov_mod_mark_reviewed) to { reviewReport(report, "reviewed") })
                actions.add("Resolve" to { reviewReport(report, "resolved") })
                actions.add("Dismiss" to { reviewReport(report, "dismissed") })
            } else if (report.status.equals("reviewed", ignoreCase = true)) {
                actions.add("Resolve" to { reviewReport(report, "resolved") })
                actions.add("Dismiss" to { reviewReport(report, "dismissed") })
            }
            val cid = report.commentId
            if (cid != null && cid > 0) {
                actions.add("Hide Comment" to { moderateComment(cid, "hidden") })
                actions.add("Remove Comment" to { moderateComment(cid, "removed") })
            }
            binding.layoutGovContent.addView(buildCard(title, body, actions))
        }
    }

    private fun renderAuditLogs(state: SuperAdminGovernanceUiState) {
        val ctx = requireContext()
        val d = resources.displayMetrics.density
        val filterBtn = MaterialButton(
            ctx,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
            val activeAction = state.selectedAuditAction
            text = if (activeAction.isNullOrBlank()) {
                "${getString(R.string.gov_audit_filter_action)}: All"
            } else {
                "${getString(R.string.gov_audit_filter_action)}: $activeAction"
            }
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * d).toInt() }
            setOnClickListener { showAuditActionFilterDialog(state.selectedAuditAction) }
        }
        binding.layoutGovContent.addView(filterBtn)

        if (state.auditLogs.isEmpty()) {
            addEmptyMessage("No audit log entries recorded.")
            return
        }
        state.auditLogs.distinctBy { it.id }.forEach { log ->
            val seq = log.sequenceNo?.let { "#$it " }.orEmpty()
            val title = "$seq${log.action}"
            val body = buildString {
                append("Actor: ${log.actorName ?: "System"} (${log.actorRole ?: "system"})\n")
                if (!log.targetType.isNullOrBlank()) {
                    append("Target: ${log.targetType} #${log.targetId ?: "-"}")
                    log.departmentName?.let { append(" • Dept: $it") }
                    append("\n")
                }
                log.summary?.takeIf { it.isNotBlank() }?.let { append("$it\n") }
                log.entryHash?.takeIf { it.isNotBlank() }?.let {
                    append("SHA-256: ${it.take(24)}…\n")
                }
                append(DateFormatter.formatDateTime(log.createdAt))
            }
            binding.layoutGovContent.addView(buildCard(title, body))
        }

        if (state.auditHasMore) {
            val loadMoreBtn = MaterialButton(
                ctx,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                setText(R.string.gov_audit_load_more)
                isEnabled = !state.isLoading
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (6 * d).toInt() }
                setOnClickListener { viewModel.loadMoreAuditLogs() }
            }
            binding.layoutGovContent.addView(loadMoreBtn)
        }
    }

    private fun showAuditActionFilterDialog(currentAction: String?) {
        val options = listOf(
            null to "All Actions",
            "ISSUE_CREATED" to "ISSUE_CREATED",
            "ISSUE_VERIFIED" to "ISSUE_VERIFIED",
            "ISSUE_ASSIGNED" to "ISSUE_ASSIGNED",
            "ISSUE_REASSIGNED" to "ISSUE_REASSIGNED",
            "ISSUE_RESOLVED" to "ISSUE_RESOLVED",
            "ISSUE_ESCALATED" to "ISSUE_ESCALATED",
            "ISSUE_REJECTED" to "ISSUE_REJECTED",
            "DEPT_ADMIN_CREATED" to "DEPT_ADMIN_CREATED",
            "DEPT_ADMIN_UPDATED" to "DEPT_ADMIN_UPDATED",
            "COMMENT_MODERATED" to "COMMENT_MODERATED"
        )
        val currentIdx = options.indexOfFirst { it.first == currentAction }.coerceAtLeast(0)
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.gov_audit_filter_action)
            .setSingleChoiceItems(
                options.map { it.second }.toTypedArray(),
                currentIdx
            ) { dialog, which ->
                viewModel.setAuditActionFilter(options.getOrNull(which)?.first)
                dialog.dismiss()
            }
            .show()
    }

    private fun runAuditChainVerification() {
        if (viewModel.uiState.value.isSubmitting) return
        viewLifecycleOwner.lifecycleScope.launch {
            val result = viewModel.verifyAuditChain()
            if (_binding != null && !result.success && !result.ignoredDuplicate) {
                showSnackbar(result.message ?: "Audit chain verification failed.")
            }
        }
    }

    private fun showCreateDepartmentDialog() {
        val ctx = requireContext()
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val etName = EditText(ctx).apply { hint = "Department Name (e.g., Roads & Bridges)" }
        val etCode = EditText(ctx).apply { hint = "Code (e.g., ROADS)" }
        val etJurisdiction = EditText(ctx).apply { hint = "Jurisdiction (optional)" }
        val etSla = EditText(ctx).apply {
            hint = "SLA Hours (default 72)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText("72")
        }
        val etEmail = EditText(ctx).apply {
            hint = "Contact Email (optional)"
            inputType = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        }
        listOf(etName, etCode, etJurisdiction, etSla, etEmail).forEach { box.addView(it) }

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.gov_create_department)
            .setView(box)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save, null)
            .create()

        dialog.setOnShowListener {
            val saveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            saveBtn.setOnClickListener {
                if (viewModel.uiState.value.isSubmitting) return@setOnClickListener
                val name = etName.text?.toString()?.trim().orEmpty()
                val code = etCode.text?.toString()?.trim()?.uppercase(Locale.US).orEmpty()
                if (name.length < 2 || code.length < 2) {
                    showSnackbar("Name and Code are required.")
                    return@setOnClickListener
                }
                saveBtn.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val req = CreateDepartmentRequest(
                        name = name,
                        code = code,
                        jurisdiction = etJurisdiction.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                        contactEmail = etEmail.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                        slaHours = etSla.text?.toString()?.toIntOrNull() ?: 72
                    )
                    val result = viewModel.createDepartment(req)
                    if (_binding == null) return@launch
                    if (result.success) {
                        dialog.dismiss()
                        result.message?.let { showSnackbar(it) }
                    } else if (!result.ignoredDuplicate) {
                        saveBtn.isEnabled = true
                        showSnackbar(result.message ?: "Failed to create department.")
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showEditDepartmentDialog(dept: Department) {
        val ctx = requireContext()
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val etName = EditText(ctx).apply { hint = "Department Name"; setText(dept.name) }
        val etJurisdiction = EditText(ctx).apply { hint = "Jurisdiction"; setText(dept.jurisdiction.orEmpty()) }
        val etSla = EditText(ctx).apply {
            hint = "SLA Hours"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(dept.slaHours.toString())
        }
        listOf(etName, etJurisdiction, etSla).forEach { box.addView(it) }

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle("Edit ${dept.name}")
            .setView(box)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save, null)
            .create()

        dialog.setOnShowListener {
            val saveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            saveBtn.setOnClickListener {
                if (viewModel.uiState.value.isSubmitting) return@setOnClickListener
                saveBtn.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val req = UpdateDepartmentRequest(
                        name = etName.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                        jurisdiction = etJurisdiction.text?.toString()?.trim(),
                        slaHours = etSla.text?.toString()?.toIntOrNull()
                    )
                    val result = viewModel.updateDepartment(dept.id, req)
                    if (_binding == null) return@launch
                    if (result.success) {
                        dialog.dismiss()
                        result.message?.let { showSnackbar(it) }
                    } else if (!result.ignoredDuplicate) {
                        saveBtn.isEnabled = true
                        showSnackbar(result.message ?: "Failed to update department.")
                    }
                }
            }
        }
        dialog.show()
    }

    private fun toggleDepartmentActive(dept: Department) {
        if (viewModel.uiState.value.isSubmitting) return
        viewLifecycleOwner.lifecycleScope.launch {
            val result = viewModel.updateDepartment(
                dept.id,
                UpdateDepartmentRequest(isActive = !dept.isActive)
            )
            if (_binding != null && !result.ignoredDuplicate) {
                showSnackbar(
                    result.message ?: if (result.success) "Department status updated." else "Update failed."
                )
            }
        }
    }

    private fun launchCreateDeptAdminDialog() {
        if (isDialogLaunchPending || viewModel.uiState.value.isSubmitting) return
        isDialogLaunchPending = true
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val activeDepts = viewModel.ensureDepartmentsLoaded().filter { it.isActive }
                if (!isAdded || _binding == null) return@launch
                if (activeDepts.isEmpty()) {
                    showSnackbar("Create an active department first.")
                    return@launch
                }
                showCreateDeptAdminDialog(activeDepts)
            } finally {
                isDialogLaunchPending = false
            }
        }
    }

    private fun showCreateDeptAdminDialog(activeDepts: List<Department>) {
        val ctx = requireContext()
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val etName = EditText(ctx).apply { hint = "Full Name" }
        val etEmail = EditText(ctx).apply {
            hint = "Email"
            inputType = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        }
        val etPassword = EditText(ctx).apply {
            hint = "Initial Password (min 8 chars)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val etPhone = EditText(ctx).apply {
            hint = "Phone (optional)"
            inputType = InputType.TYPE_CLASS_PHONE
        }
        val spinner = Spinner(ctx).apply {
            adapter = ArrayAdapter(
                ctx,
                android.R.layout.simple_spinner_dropdown_item,
                activeDepts.map { "${it.name} (${it.code})" }
            )
        }
        listOf(etName, etEmail, etPassword, etPhone, spinner).forEach { box.addView(it) }

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.gov_create_dept_admin)
            .setView(box)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save, null)
            .create()

        dialog.setOnShowListener {
            val saveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            saveBtn.setOnClickListener {
                if (viewModel.uiState.value.isSubmitting) return@setOnClickListener
                val name = etName.text?.toString()?.trim().orEmpty()
                val email = etEmail.text?.toString()?.trim().orEmpty()
                val password = etPassword.text?.toString().orEmpty()
                val dept = activeDepts.getOrNull(spinner.selectedItemPosition)
                if (dept == null || name.length < 2 || !email.contains("@") || password.length < 6) {
                    showSnackbar("Valid name, email, password, and active department are required.")
                    return@setOnClickListener
                }
                saveBtn.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val req = CreateDepartmentAdminRequest(
                        name = name,
                        email = email,
                        password = password,
                        phone = etPhone.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                        departmentId = dept.id
                    )
                    val result = viewModel.createDepartmentAdmin(req)
                    if (_binding == null) return@launch
                    if (result.success) {
                        dialog.dismiss()
                        result.message?.let { showSnackbar(it) }
                    } else if (!result.ignoredDuplicate) {
                        saveBtn.isEnabled = true
                        showSnackbar(result.message ?: "Failed to create department admin.")
                    }
                }
            }
        }
        dialog.show()
    }

    private fun launchEditDeptAdminDialog(admin: DepartmentAdminAccount) {
        if (isDialogLaunchPending || viewModel.uiState.value.isSubmitting) return
        isDialogLaunchPending = true
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val activeDepts = viewModel.ensureDepartmentsLoaded().filter { it.isActive }
                if (!isAdded || _binding == null) return@launch
                if (activeDepts.isEmpty()) {
                    showSnackbar("Unable to load active departments. Refresh and try again.")
                    return@launch
                }
                showEditDeptAdminDialog(admin, activeDepts)
            } finally {
                isDialogLaunchPending = false
            }
        }
    }

    private fun showEditDeptAdminDialog(
        admin: DepartmentAdminAccount,
        activeDepts: List<Department>
    ) {
        val ctx = requireContext()
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val etName = EditText(ctx).apply { hint = "Full Name"; setText(admin.name) }
        val etPhone = EditText(ctx).apply { hint = "Phone"; setText(admin.phone.orEmpty()) }
        val spinner = Spinner(ctx).apply {
            adapter = ArrayAdapter(
                ctx,
                android.R.layout.simple_spinner_dropdown_item,
                activeDepts.map { "${it.name} (${it.code})" }
            )
            val currentDeptId = admin.effectiveDepartmentId
            val idx = activeDepts.indexOfFirst { it.id == currentDeptId }
            if (idx >= 0) setSelection(idx)
        }
        box.addView(etName)
        box.addView(etPhone)
        box.addView(spinner)

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle("Edit ${admin.name}")
            .setView(box)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save, null)
            .create()

        dialog.setOnShowListener {
            val saveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            saveBtn.setOnClickListener {
                if (viewModel.uiState.value.isSubmitting) return@setOnClickListener
                val chosenDeptId = activeDepts.getOrNull(spinner.selectedItemPosition)?.id
                if (chosenDeptId == null || chosenDeptId <= 0) {
                    showSnackbar("Please select a valid active department.")
                    return@setOnClickListener
                }
                saveBtn.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = viewModel.updateDepartmentAdmin(
                        adminId = admin.id,
                        name = etName.text?.toString(),
                        phone = etPhone.text?.toString(),
                        departmentId = chosenDeptId
                    )
                    if (_binding == null) return@launch
                    if (result.success) {
                        dialog.dismiss()
                        result.message?.let { showSnackbar(it) }
                    } else if (!result.ignoredDuplicate) {
                        saveBtn.isEnabled = true
                        showSnackbar(result.message ?: "Failed to update department admin.")
                    }
                }
            }
        }
        dialog.show()
    }

    private fun toggleDeptAdminActive(admin: DepartmentAdminAccount) {
        if (viewModel.uiState.value.isSubmitting) return
        val actionLabel = if (admin.isActive) "Deactivate" else "Activate"
        val input = EditText(requireContext()).apply {
            hint = "Reason (optional)"
            setPadding(48, 24, 48, 16)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("$actionLabel ${admin.name}?")
            .setMessage(
                if (admin.isActive) {
                    "Deactivating immediately revokes their session."
                } else {
                    "Reactivate this department administrator account."
                }
            )
            .setView(input)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(actionLabel) { _, _ ->
                if (viewModel.uiState.value.isSubmitting) return@setPositiveButton
                val reason = input.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = viewModel.toggleDepartmentAdminActive(admin, reason)
                    if (_binding != null && !result.ignoredDuplicate) {
                        showSnackbar(
                            result.message ?: if (result.success) "Account updated." else "Action failed."
                        )
                    }
                }
            }
            .show()
    }

    private fun reviewReport(report: ModerationReportItem, status: String) {
        if (viewModel.uiState.value.isSubmitting) return
        viewLifecycleOwner.lifecycleScope.launch {
            val result = viewModel.reviewReport(report.id, status)
            if (_binding != null && !result.ignoredDuplicate) {
                showSnackbar(result.message ?: "Action failed.")
            }
        }
    }

    private fun moderateComment(commentId: Int, moderationStatus: String) {
        if (viewModel.uiState.value.isSubmitting) return
        viewLifecycleOwner.lifecycleScope.launch {
            val result = viewModel.moderateComment(commentId, moderationStatus)
            if (_binding != null && !result.ignoredDuplicate) {
                showSnackbar(result.message ?: "Action failed.")
            }
        }
    }

    // =========================================================================
    // V3 Super Admin Governance Renderers & CRUD Dialogs
    // =========================================================================

    private fun renderWardsAndJurisdictions(state: SuperAdminGovernanceUiState) {
        if (state.hotspotAlerts.isNotEmpty()) {
            state.hotspotAlerts.take(8).forEach { alert ->
                val title = "HOTSPOT ALERT • ${alert.locality} (${alert.severity.uppercase(Locale.US)})"
                val body = buildString {
                    append(alert.message.ifBlank { "Cluster threshold reached in ${alert.locality}" })
                    alert.categoryName?.takeIf { it.isNotBlank() }?.let { append("\nCategory: $it") }
                    alert.jurisdictionName?.takeIf { it.isNotBlank() }?.let { append(" • Ward: $it") }
                    append(String.format(Locale.US, "\nRisk Score: %.1f • Complaints: %d • Status: %s", alert.riskScore, alert.complaintCount, alert.alertStatus))
                }
                val actions = buildList {
                    if (alert.alertStatus.equals("active", ignoreCase = true)) {
                        add("Acknowledge" to { acknowledgeHotspotAlert(alert) })
                    }
                    add("Open OSM Map" to { startActivity(Intent(requireContext(), CivicMapActivity::class.java)) })
                }
                binding.layoutGovContent.addView(buildCard(title, body, actions))
            }
        }

        if (state.predictiveHotspots.isNotEmpty()) {
            val topSpots = state.predictiveHotspots.take(4).joinToString("\n") { spot ->
                "• ${spot.effectiveAreaName}: ${spot.riskLevel} risk (score ${String.format(Locale.US, "%.1f", spot.riskScore)})"
            }
            binding.layoutGovContent.addView(
                buildCard(
                    "Predictive Hotspots (${state.predictiveHotspots.size})",
                    topSpots,
                    listOf("Inspect Risk Map" to { startActivity(Intent(requireContext(), CivicMapActivity::class.java)) })
                )
            )
        }

        val wards = state.wardDashboard?.effectiveWards.orEmpty()
        state.wardDashboard?.summary?.let { s ->
            val summaryText = buildString {
                append("Configured Wards: ${s.totalWards ?: wards.size}")
                s.totalIssues?.let { append("  •  Total Issues: $it") }
                s.unassignedWardIssues?.let { append("\nUnassigned Ward Issues: $it") }
                s.overallResolutionRatePercent?.let {
                    append(String.format(Locale.US, "  •  Resolution Rate: %.1f%%", it))
                }
            }
            binding.layoutGovContent.addView(buildCard("Ward Governance Overview", summaryText))
        }

        if (wards.isNotEmpty()) {
            wards.forEach { w ->
                val title = buildString {
                    append(w.effectiveName)
                    w.wardNumber?.takeIf { it.isNotBlank() }?.let { append(" (Ward $it)") }
                    w.zone?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
                }
                val body = buildString {
                    append("Total: ${w.effectiveTotal} • Open: ${w.effectiveOpen} • Resolved: ${w.effectiveResolved}\n")
                    append("Overdue: ${w.effectiveOverdue} • Escalated: ${w.escalatedIssues}")
                    w.slaCompliancePercent?.let { append(String.format(Locale.US, " • SLA: %.1f%%", it)) }
                    w.civicHealthScore?.let { append(String.format(Locale.US, "\nCivic Health Score: %.0f / 100", it)) }
                }
                binding.layoutGovContent.addView(buildCard(title, body))
            }
        } else {
            binding.layoutGovContent.addView(
                buildCard(
                    "Ward Analytics",
                    state.wardDashboard?.message ?: getString(R.string.v3_transparency_no_wards)
                )
            )
        }

        val jurisdictions = state.jurisdictions
        if (jurisdictions.isEmpty()) {
            addEmptyMessage("No jurisdictions configured yet. Tap 'Create Jurisdiction / Ward' above.")
            return
        }
        jurisdictions.forEach { j ->
            val status = if (j.isActive) "ACTIVE" else "INACTIVE"
            val verifiedTag = if (j.isVerified) " • VERIFIED" else ""
            val title = "${j.displayLabel} • $status$verifiedTag"
            val body = buildString {
                append("Type: ${j.jurisdictionType ?: "ward"}")
                j.city?.takeIf { it.isNotBlank() }?.let { append(" • City: $it") }
                if (j.overlapDetected) {
                    append("\n⚠ Overlaps another active verified ward boundary")
                }
                val minLat = j.effectiveMinLat
                val maxLat = j.effectiveMaxLat
                val minLng = j.effectiveMinLng
                val maxLng = j.effectiveMaxLng
                if (minLat != null && maxLat != null && minLng != null && maxLng != null) {
                    append(
                        String.format(
                            Locale.US,
                            "\nBBox: [%.4f..%.4f, %.4f..%.4f]",
                            minLat,
                            maxLat,
                            minLng,
                            maxLng
                        )
                    )
                }
            }
            val actions = listOf(
                "Edit" to { showEditJurisdictionDialog(j) },
                (if (j.isActive) "Deactivate" else "Activate") to { toggleJurisdictionActive(j) }
            )
            binding.layoutGovContent.addView(buildCard(title, body, actions))
        }
    }

    private fun acknowledgeHotspotAlert(alert: HotspotAlertItem) {
        if (viewModel.uiState.value.isSubmitting) return
        viewLifecycleOwner.lifecycleScope.launch {
            val res = viewModel.acknowledgeHotspotAlert(alert.id)
            if (_binding != null && !res.ignoredDuplicate) {
                showSnackbar(res.message ?: if (res.success) "Alert acknowledged." else "Action failed.")
            }
        }
    }

    private fun toggleJurisdictionActive(item: JurisdictionItem) {
        if (viewModel.uiState.value.isSubmitting) return
        viewLifecycleOwner.lifecycleScope.launch {
            val res = viewModel.updateJurisdiction(item.id, UpdateJurisdictionRequest(isActive = !item.isActive))
            if (_binding != null && !res.ignoredDuplicate) {
                showSnackbar(res.message ?: if (res.success) "Jurisdiction updated." else "Update failed.")
            }
        }
    }

    private fun showEditJurisdictionDialog(item: JurisdictionItem) {
        val ctx = requireContext()
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val decType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        val etName = EditText(ctx).apply { hint = "Ward Name"; setText(item.name) }
        val etWardNumber = EditText(ctx).apply { hint = "Ward Number"; setText(item.wardNumber.orEmpty()) }
        val etZone = EditText(ctx).apply { hint = "Zone"; setText(item.zone.orEmpty()) }
        val etMinLat = EditText(ctx).apply {
            hint = "Min Latitude (optional)"
            inputType = decType
            item.effectiveMinLat?.let { setText(it.toString()) }
        }
        val etMaxLat = EditText(ctx).apply {
            hint = "Max Latitude (optional)"
            inputType = decType
            item.effectiveMaxLat?.let { setText(it.toString()) }
        }
        val etMinLng = EditText(ctx).apply {
            hint = "Min Longitude (optional)"
            inputType = decType
            item.effectiveMinLng?.let { setText(it.toString()) }
        }
        val etMaxLng = EditText(ctx).apply {
            hint = "Max Longitude (optional)"
            inputType = decType
            item.effectiveMaxLng?.let { setText(it.toString()) }
        }
        val cbVerified = CheckBox(ctx).apply {
            text = "Mark Boundary Verified for Auto-Detection"
            isChecked = item.isVerified
        }
        listOf(etName, etWardNumber, etZone, etMinLat, etMaxLat, etMinLng, etMaxLng, cbVerified).forEach {
            box.addView(it)
        }

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle("Edit Jurisdiction / Ward")
            .setView(box)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save, null)
            .create()

        dialog.setOnShowListener {
            val saveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            saveBtn.setOnClickListener {
                if (viewModel.uiState.value.isSubmitting) return@setOnClickListener
                val name = etName.text?.toString()?.trim().takeIf { !it.isNullOrBlank() }
                val minLat = etMinLat.text?.toString()?.trim()?.toDoubleOrNull()
                val maxLat = etMaxLat.text?.toString()?.trim()?.toDoubleOrNull()
                val minLng = etMinLng.text?.toString()?.trim()?.toDoubleOrNull()
                val maxLng = etMaxLng.text?.toString()?.trim()?.toDoubleOrNull()
                val bboxFields = listOf(minLat, maxLat, minLng, maxLng)
                if (bboxFields.any { it != null } && bboxFields.any { it == null }) {
                    showSnackbar("Enter all 4 bounding box coordinates or leave all blank.")
                    return@setOnClickListener
                }
                if (minLat != null && maxLat != null && minLng != null && maxLng != null &&
                    (minLat >= maxLat || minLng >= maxLng)
                ) {
                    showSnackbar("Min lat/lng must be strictly smaller than Max lat/lng.")
                    return@setOnClickListener
                }
                saveBtn.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val req = UpdateJurisdictionRequest(
                        name = name,
                        wardNumber = etWardNumber.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                        zone = etZone.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                        minLat = minLat,
                        maxLat = maxLat,
                        minLng = minLng,
                        maxLng = maxLng,
                        isVerified = cbVerified.isChecked
                    )
                    val res = viewModel.updateJurisdiction(item.id, req)
                    if (_binding == null) return@launch
                    if (res.success) {
                        dialog.dismiss()
                        res.message?.let { showSnackbar(it) }
                    } else if (!res.ignoredDuplicate) {
                        saveBtn.isEnabled = true
                        showSnackbar(res.message ?: "Failed to update jurisdiction.")
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showCreateJurisdictionDialog() {
        val ctx = requireContext()
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val decType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        val etName = EditText(ctx).apply { hint = "Ward / Jurisdiction Name (e.g., Indiranagar)" }
        val etCode = EditText(ctx).apply { hint = "Code (e.g., WARD-80)" }
        val etWardNumber = EditText(ctx).apply { hint = "Ward Number (optional)" }
        val etZone = EditText(ctx).apply { hint = "Zone (optional)" }
        val etCity = EditText(ctx).apply { hint = "City (optional)" }
        val etMinLat = EditText(ctx).apply { hint = "Min Latitude (optional)"; inputType = decType }
        val etMaxLat = EditText(ctx).apply { hint = "Max Latitude (optional)"; inputType = decType }
        val etMinLng = EditText(ctx).apply { hint = "Min Longitude (optional)"; inputType = decType }
        val etMaxLng = EditText(ctx).apply { hint = "Max Longitude (optional)"; inputType = decType }
        val cbVerified = CheckBox(ctx).apply {
            text = "Mark Boundary Verified for Auto-Detection"
            isChecked = false
        }
        listOf(etName, etCode, etWardNumber, etZone, etCity, etMinLat, etMaxLat, etMinLng, etMaxLng, cbVerified).forEach {
            box.addView(it)
        }

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.gov_jurisdiction_create_btn)
            .setView(box)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save, null)
            .create()

        dialog.setOnShowListener {
            val saveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            saveBtn.setOnClickListener {
                if (viewModel.uiState.value.isSubmitting) return@setOnClickListener
                val name = etName.text?.toString()?.trim().orEmpty()
                val code = etCode.text?.toString()?.trim()?.uppercase(Locale.US).orEmpty()
                if (name.length < 2 || code.length < 2) {
                    showSnackbar("Name and Code are required.")
                    return@setOnClickListener
                }
                val minLat = etMinLat.text?.toString()?.trim()?.toDoubleOrNull()
                val maxLat = etMaxLat.text?.toString()?.trim()?.toDoubleOrNull()
                val minLng = etMinLng.text?.toString()?.trim()?.toDoubleOrNull()
                val maxLng = etMaxLng.text?.toString()?.trim()?.toDoubleOrNull()
                val bboxFields = listOf(minLat, maxLat, minLng, maxLng)
                if (bboxFields.any { it != null } && bboxFields.any { it == null }) {
                    showSnackbar("Enter all 4 bounding box coordinates or leave all blank.")
                    return@setOnClickListener
                }
                if (minLat != null && maxLat != null && minLng != null && maxLng != null &&
                    (minLat >= maxLat || minLng >= maxLng)
                ) {
                    showSnackbar("Min lat/lng must be strictly smaller than Max lat/lng.")
                    return@setOnClickListener
                }
                saveBtn.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val req = CreateJurisdictionRequest(
                        name = name,
                        code = code,
                        wardNumber = etWardNumber.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                        zone = etZone.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                        city = etCity.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                        minLat = minLat,
                        maxLat = maxLat,
                        minLng = minLng,
                        maxLng = maxLng,
                        isVerified = cbVerified.isChecked
                    )
                    val res = viewModel.createJurisdiction(req)
                    if (_binding == null) return@launch
                    if (res.success) {
                        dialog.dismiss()
                        res.message?.let { showSnackbar(it) }
                    } else if (!res.ignoredDuplicate) {
                        saveBtn.isEnabled = true
                        showSnackbar(res.message ?: "Failed to create jurisdiction.")
                    }
                }
            }
        }
        dialog.show()
    }

    private fun renderSlaManagement(state: SuperAdminGovernanceUiState) {
        val overview = state.slaOverview
        val overviewBody = if (overview != null) {
            buildString {
                append("Monitored: ${overview.effectiveTotal}  •  On Track: ${overview.onTrack}\n")
                append("At Risk: ${overview.effectiveAtRisk}  •  Breached: ${overview.effectiveBreached}\n")
                append("Resolved Within SLA: ${overview.resolvedWithinSla}  •  Escalations: ${overview.escalationsTriggered}")
                overview.slaCompliancePercent?.let {
                    append(String.format(Locale.US, "\nCompliance Rate: %.1f%%", it))
                }
                state.slaLastEvaluation?.let { ev ->
                    append("\nLast Run: ${ev.evaluatedCount} checked • ${ev.breachedCount} breached • ${ev.escalatedCount} escalated")
                }
            }
        } else {
            "SLA overview metrics are not yet available."
        }
        binding.layoutGovContent.addView(
            buildCard(
                "Municipal SLA Engine Overview",
                overviewBody,
                listOf(getString(R.string.gov_sla_evaluate_btn) to { runSlaEvaluation() })
            )
        )

        val policies = state.slaPolicies
        if (policies.isEmpty()) {
            addEmptyMessage("No custom SLA policies configured yet.")
            return
        }
        policies.forEach { policy ->
            val status = if (policy.isActive) "ACTIVE" else "INACTIVE"
            val title = "${policy.name ?: "SLA Policy #${policy.id}"} • $status"
            val body = buildString {
                val scope = listOfNotNull(
                    policy.categoryName?.let { "Category: $it" },
                    policy.departmentName?.let { "Dept: $it" },
                    policy.priorityLevel?.let { "Priority: $it" }
                ).joinToString(" • ").ifBlank { "Global Default Policy" }
                append("$scope\n")
                append("First Response: ${policy.firstResponseHours}h • Progress: ${policy.progressHours}h • Resolution: ${policy.resolutionHours}h")
                policy.escalationHours?.let { append(" • Escalation: ${it}h") }
            }
            val actions = listOf(
                (if (policy.isActive) "Deactivate" else "Activate") to { toggleSlaPolicyActive(policy) }
            )
            binding.layoutGovContent.addView(buildCard(title, body, actions))
        }
    }

    private fun runSlaEvaluation() {
        if (viewModel.uiState.value.isSubmitting) return
        viewLifecycleOwner.lifecycleScope.launch {
            val res = viewModel.evaluateSlaNow()
            if (_binding != null && !res.ignoredDuplicate) {
                showSnackbar(res.message ?: if (res.success) "SLA evaluated." else "Evaluation failed.")
            }
        }
    }

    private fun toggleSlaPolicyActive(policy: SlaPolicyItem) {
        if (viewModel.uiState.value.isSubmitting) return
        viewLifecycleOwner.lifecycleScope.launch {
            val res = viewModel.updateSlaPolicy(policy.id, UpdateSlaPolicyRequest(isActive = !policy.isActive))
            if (_binding != null && !res.ignoredDuplicate) {
                showSnackbar(res.message ?: if (res.success) "SLA policy updated." else "Update failed.")
            }
        }
    }

    private fun showCreateSlaPolicyDialog() {
        val ctx = requireContext()
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val etName = EditText(ctx).apply { hint = "Policy Name (e.g., Critical Water Leak SLA)" }
        val etPriority = EditText(ctx).apply { hint = "Priority (Critical / High / Medium / Low, optional)" }
        val etFirstResp = EditText(ctx).apply {
            hint = "First Response Hours (e.g., 6)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText("12")
        }
        val etProgress = EditText(ctx).apply {
            hint = "Progress Hours (e.g., 24)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText("24")
        }
        val etResolution = EditText(ctx).apply {
            hint = "Resolution Target Hours (e.g., 72)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText("72")
        }
        listOf(etName, etPriority, etFirstResp, etProgress, etResolution).forEach { box.addView(it) }

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.gov_sla_create_policy_btn)
            .setView(box)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save, null)
            .create()

        dialog.setOnShowListener {
            val saveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            saveBtn.setOnClickListener {
                if (viewModel.uiState.value.isSubmitting) return@setOnClickListener
                val name = etName.text?.toString()?.trim().orEmpty()
                val firstH = etFirstResp.text?.toString()?.toIntOrNull()
                val progH = etProgress.text?.toString()?.toIntOrNull()
                val resH = etResolution.text?.toString()?.toIntOrNull()
                if (name.length < 2 || firstH == null || progH == null || resH == null || resH <= 0) {
                    showSnackbar("Provide a policy name and valid positive SLA hours.")
                    return@setOnClickListener
                }
                saveBtn.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val req = CreateSlaPolicyRequest(
                        name = name,
                        priorityLevel = etPriority.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                        firstResponseHours = firstH,
                        progressHours = progH,
                        resolutionHours = resH
                    )
                    val res = viewModel.createSlaPolicy(req)
                    if (_binding == null) return@launch
                    if (res.success) {
                        dialog.dismiss()
                        res.message?.let { showSnackbar(it) }
                    } else if (!res.ignoredDuplicate) {
                        saveBtn.isEnabled = true
                        showSnackbar(res.message ?: "Failed to create SLA policy.")
                    }
                }
            }
        }
        dialog.show()
    }

    private fun renderFraudReview(state: SuperAdminGovernanceUiState) {
        val dupItems = state.adminDuplicateReviews
        val assessItems = state.adminFraudAssessments
        val flags = state.fraudFlags

        if (dupItems.isEmpty() && assessItems.isEmpty() && flags.isEmpty()) {
            addEmptyMessage("No duplicate candidates, risk assessments, or fraud flags awaiting review.")
            return
        }

        // 1. Multi-Factor Duplicate Comparison Queue
        if (dupItems.isNotEmpty()) {
            binding.layoutGovContent.addView(
                buildCard(
                    "Duplicate Candidate Comparisons (${dupItems.size})",
                    "Compare suspected duplicate pairs side-by-side (locations, descriptions, images, confidence). Confirmed links preserve both original complaints."
                )
            )
            dupItems.forEach { dup ->
                val src = dup.sourceIssue
                val cand = dup.candidateIssue
                val title = "[${dup.confidenceBand.replace('_', ' ').uppercase(Locale.US)} ${dup.confidenceScore.toInt()}%] ${src?.complaintReference.orEmpty()} ↔ ${cand?.complaintReference.orEmpty()}"
                val body = buildString {
                    append("Source: ${src?.title.orEmpty()} (${src?.status.orEmpty()})\n")
                    append("  \"${src?.description.orEmpty().take(110)}\"\n")
                    append("Candidate: ${cand?.title.orEmpty()} (${cand?.status.orEmpty()})\n")
                    append("  \"${cand?.description.orEmpty().take(110)}\"\n")
                    dup.distanceMeters?.let { append("Distance: ${it}m • ") }
                    append("Affected Citizens: ${cand?.affectedCitizenCount ?: 1}\n")
                    append("Citizen Decision: ${dup.citizenDecision} • Admin: ${dup.adminDecision}")
                    if (dup.detectionReasons.isNotEmpty()) {
                        append("\nSignals: ${dup.detectionReasons.joinToString(" • ")}")
                    }
                    if (dup.isLinked) append("\nStatus: LINKED (active link #${dup.activeLinkId})")
                }
                val actions = mutableListOf<Pair<String, () -> Unit>>()
                if (dup.adminDecision == "pending") {
                    actions.add("Confirm Duplicate" to { adjudicateDuplicateMatch(dup, "confirm_duplicate") })
                    actions.add("Reject Suggestion" to { adjudicateDuplicateMatch(dup, "reject_suggestion") })
                }
                src?.id?.let { sid ->
                    actions.add("Inspect Source" to {
                        startActivity(AdminComplaintDetailActivity.createIntent(requireContext(), sid, src.complaintReference))
                    })
                }
                binding.layoutGovContent.addView(buildCard(title, body, actions))
            }
        }

        // 2. Multi-Factor Fraud Verification Panel
        if (assessItems.isNotEmpty()) {
            binding.layoutGovContent.addView(
                buildCard(
                    "Fraud Risk Verification Panel (${assessItems.size})",
                    "Independent multi-factor risk assessments (Image Reuse, AI Vision, EXIF GPS, Text/Category, Behaviour). Missing EXIF never adds risk."
                )
            )
            assessItems.forEach { item ->
                val badge = item.riskClassification.uppercase(Locale.US)
                val statusLabel = item.verificationStatus.replace('_', ' ').uppercase(Locale.US)
                val incompleteTag = if (item.isAssessmentComplete == false ||
                    (item.assessmentCompleteness?.startsWith("incomplete") == true)
                ) {
                    " • INCOMPLETE"
                } else {
                    ""
                }
                val aiRaw = item.aiVerificationStatus
                    ?: item.factorScores["ai_image_description_inconsistency"]?.verificationStatus
                    ?: item.factorScores["ai_image_description_inconsistency"]?.status
                    ?: "ai_unavailable"
                val aiLabel = when (aiRaw.lowercase(Locale.US)) {
                    "verified", "consistent", "partially_consistent", "contradictory" -> "VERIFIED"
                    "quota_exceeded" -> "QUOTA EXCEEDED"
                    "missing_evidence" -> "MISSING EVIDENCE"
                    else -> "AI UNAVAILABLE"
                }
                val title = "[$badge ${String.format(Locale.US, "%.0f", item.riskScore)}/100$incompleteTag] ${item.complaintReference} • $statusLabel"
                val body = buildString {
                    append("${item.title} (${item.categoryName ?: "Category"})\n")
                    append("AI Verification: $aiLabel")
                    item.aiVerificationMessage?.takeIf { it.isNotBlank() }?.let {
                        append(" — $it")
                    }
                    append("\nReported: ${item.latitude}, ${item.longitude}")
                    if (item.exifPresent && item.exifLatitude != null && item.exifLongitude != null) {
                        append(" | EXIF GPS: ${item.exifLatitude}, ${item.exifLongitude}")
                    }
                    append("\nCoverage: ${item.evidenceCoveragePercent.toInt()}%")
                    item.factorScores.entries
                        .filter { it.value.available && (it.value.score ?: 0.0) >= 35.0 }
                        .forEach { (k, v) ->
                            append("\n• ${k.replace('_', ' ')}: ${v.explanation}")
                        }
                    item.adminDecisionReason?.takeIf { it.isNotBlank() }?.let {
                        append("\nAdmin Reason: $it")
                    }
                }
                val actions = listOf(
                    "Inspect Full Detail" to {
                        startActivity(AdminComplaintDetailActivity.createIntent(requireContext(), item.issueId, item.complaintReference))
                    },
                    "Re-Evaluate AI" to { adjudicateFraudAssessment(item, "review_again", false) },
                    "Mark Genuine" to { adjudicateFraudAssessment(item, "mark_genuine", false) },
                    "Req Evidence" to { adjudicateFraudAssessment(item, "request_additional_evidence", false) },
                    "Mark Fraudulent" to { adjudicateFraudAssessment(item, "mark_fraudulent", true) },
                    "Override AI" to { adjudicateFraudAssessment(item, "override_ai_decision", true) }
                )
                binding.layoutGovContent.addView(buildCard(title, body, actions))
            }
        }

        // 3. Automated & Legacy Fraud/Spam Flags
        flags.forEach { flag ->
            val riskBadge = flag.effectiveRiskLevel?.let { " • $it" }.orEmpty()
            val title = "[${flag.status.replace('_', ' ').uppercase(Locale.US)}] Flag #${flag.id} • Score ${String.format(Locale.US, "%.0f", flag.effectiveRiskScore)}$riskBadge"
            val body = buildString {
                flag.complaintReference?.let { append("Issue: $it ${flag.issueTitle.orEmpty()}\n") }
                flag.effectiveUserName?.let { append("Citizen: $it\n") }
                append("Reason: ${flag.effectiveSummaryReason}")
                flag.appealReason?.takeIf { it.isNotBlank() }?.let {
                    append("\nCitizen Appeal: \"$it\"")
                }
                flag.reviewNotes?.takeIf { it.isNotBlank() }?.let {
                    append("\nReview Notes: $it")
                }
            }
            val actions = mutableListOf<Pair<String, () -> Unit>>()
            if (!flag.status.equals("confirmed_fraud", ignoreCase = true) &&
                !flag.status.equals("false_positive", ignoreCase = true)
            ) {
                actions.add("Under Review" to { adjudicateFraudFlag(flag, "under_review") })
                actions.add("Confirm Fraud" to { adjudicateFraudFlag(flag, "confirmed_fraud") })
                actions.add("False Positive" to { adjudicateFraudFlag(flag, "false_positive") })
            }
            binding.layoutGovContent.addView(buildCard(title, body, actions))
        }
    }

    private fun adjudicateDuplicateMatch(dup: AdminDuplicateReviewItem, decision: String) {
        if (viewModel.uiState.value.isSubmitting) return
        val requireReason = decision == "reject_suggestion"
        val input = EditText(requireContext()).apply {
            hint = if (requireReason) "Reason for rejecting suggestion (min 5 chars)" else "Optional note"
            setPadding(48, 24, 48, 16)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (decision == "confirm_duplicate") "Confirm Duplicate Relationship?" else "Reject Duplicate Suggestion?")
            .setView(input)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton("Confirm") { _, _ ->
                val reason = input.text?.toString()?.trim().orEmpty()
                if (requireReason && reason.length < 5) {
                    showSnackbar("Provide a reason of at least 5 characters.")
                    return@setPositiveButton
                }
                viewLifecycleOwner.lifecycleScope.launch {
                    val res = viewModel.decideAdminDuplicate(dup.id, decision, reason.ifBlank { null })
                    if (_binding != null && !res.ignoredDuplicate) {
                        showSnackbar(res.message ?: "Updated.")
                    }
                }
            }
            .show()
    }

    private fun adjudicateFraudAssessment(item: AdminFraudAssessmentItem, action: String, requireReason: Boolean) {
        if (viewModel.uiState.value.isSubmitting) return
        val input = EditText(requireContext()).apply {
            hint = if (requireReason) "Mandatory administrator reason (min 5 chars)" else "Optional note"
            setPadding(48, 24, 48, 16)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("${action.replace('_', ' ').uppercase(Locale.US)} — ${item.complaintReference}")
            .setView(input)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton("Confirm") { _, _ ->
                val reason = input.text?.toString()?.trim().orEmpty()
                if (requireReason && reason.length < 5) {
                    showSnackbar("Reason (min 5 chars) is required for confirming fraud or overriding AI.")
                    return@setPositiveButton
                }
                viewLifecycleOwner.lifecycleScope.launch {
                    val res = viewModel.decideAdminFraud(item.issueId, action, reason.ifBlank { null })
                    if (_binding != null && !res.ignoredDuplicate) {
                        showSnackbar(res.message ?: "Updated.")
                    }
                }
            }
            .show()
    }

    private fun adjudicateFraudFlag(flag: FraudFlagItem, targetStatus: String) {
        if (viewModel.uiState.value.isSubmitting) return
        val input = EditText(requireContext()).apply {
            hint = "Super Admin review notes (optional)"
            setPadding(48, 24, 48, 16)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Mark Flag #${flag.id} as ${targetStatus.replace('_', ' ')}?")
            .setView(input)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton("Confirm") { _, _ ->
                val notes = input.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                viewLifecycleOwner.lifecycleScope.launch {
                    val res = viewModel.reviewFraudFlag(flag.id, targetStatus, notes)
                    if (_binding != null && !res.ignoredDuplicate) {
                        showSnackbar(res.message ?: if (res.success) "Flag updated." else "Review failed.")
                    }
                }
            }
            .show()
    }

    private fun renderRulesAndGuidance(state: SuperAdminGovernanceUiState) {
        binding.layoutGovContent.addView(
            buildCard(
                "Contribution Point Rules",
                "Manage community points awarded for verified civic actions (recognition only, grants_admin_privileges=false).",
                listOf("Adjust / Reverse Citizen Points" to { showContributionAdjustmentDialog() })
            )
        )
        if (state.contributionRules.isEmpty()) {
            addEmptyMessage("No contribution rules returned by server.")
        } else {
            state.contributionRules.forEach { rule ->
                val status = if (rule.isActive) "ACTIVE" else "PAUSED"
                val title = "${rule.effectiveTitle} (${rule.actionCode}) • $status"
                val body = buildString {
                    append("Points: +${rule.effectivePoints}")
                    rule.effectiveDailyCap?.let { append("  •  Daily Cap: $it") }
                    rule.description?.takeIf { it.isNotBlank() }?.let { append("\n$it") }
                }
                val actions = listOf(
                    "Edit Points" to { showEditContributionRuleDialog(rule) },
                    (if (rule.isActive) "Pause" else "Activate") to { toggleContributionRuleActive(rule) }
                )
                binding.layoutGovContent.addView(buildCard(title, body, actions))
            }
        }

        binding.layoutGovContent.addView(
            buildCard(
                "Bilingual Grievance Guidance CMS",
                "Published articles appear live inside Citizens' Grievance Guidance screen in English and Kannada."
            )
        )
        if (state.guidanceArticles.isEmpty()) {
            addEmptyMessage("No guidance articles configured yet. Tap 'Create Guidance Article' above.")
        } else {
            state.guidanceArticles.forEach { article ->
                val status = if (article.isPublished) "PUBLISHED" else "DRAFT"
                val title = "${article.effectiveTitle("en")} • $status"
                val body = buildString {
                    article.slug?.let { append("Slug: $it\n") }
                    append(article.effectiveBody("en").take(140))
                    article.slaExpectation?.takeIf { it.isNotBlank() }?.let { append("\nSLA: $it") }
                }
                val actions = listOf(
                    (if (article.isPublished) "Unpublish" else "Publish") to { toggleGuidancePublished(article) }
                )
                binding.layoutGovContent.addView(buildCard(title, body, actions))
            }
        }
    }

    private fun showEditContributionRuleDialog(rule: ContributionRuleItem) {
        val ctx = requireContext()
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val etPoints = EditText(ctx).apply {
            hint = "Points"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(rule.effectivePoints.toString())
        }
        val etCap = EditText(ctx).apply {
            hint = "Daily Cap (optional)"
            inputType = InputType.TYPE_CLASS_NUMBER
            rule.effectiveDailyCap?.let { setText(it.toString()) }
        }
        box.addView(etPoints)
        box.addView(etCap)

        MaterialAlertDialogBuilder(ctx)
            .setTitle("Edit ${rule.effectiveTitle}")
            .setView(box)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save) { _, _ ->
                val pts = etPoints.text?.toString()?.toIntOrNull()
                if (pts == null || pts < 0) {
                    showSnackbar("Enter a valid non-negative points value.")
                    return@setPositiveButton
                }
                val cap = etCap.text?.toString()?.toIntOrNull()
                viewLifecycleOwner.lifecycleScope.launch {
                    val res = viewModel.updateContributionRule(
                        rule.actionCode,
                        UpdateContributionRuleRequest(points = pts, dailyCap = cap)
                    )
                    if (_binding != null && !res.ignoredDuplicate) {
                        showSnackbar(res.message ?: if (res.success) "Rule updated." else "Update failed.")
                    }
                }
            }
            .show()
    }

    private fun toggleContributionRuleActive(rule: ContributionRuleItem) {
        if (viewModel.uiState.value.isSubmitting) return
        viewLifecycleOwner.lifecycleScope.launch {
            val res = viewModel.updateContributionRule(
                rule.actionCode,
                UpdateContributionRuleRequest(isActive = !rule.isActive)
            )
            if (_binding != null && !res.ignoredDuplicate) {
                showSnackbar(res.message ?: if (res.success) "Rule updated." else "Update failed.")
            }
        }
    }

    private fun toggleGuidancePublished(article: GuidanceArticle) {
        if (viewModel.uiState.value.isSubmitting) return
        viewLifecycleOwner.lifecycleScope.launch {
            val res = viewModel.updateGuidanceArticle(
                article.id,
                UpdateGuidanceRequest(isPublished = !article.isPublished)
            )
            if (_binding != null && !res.ignoredDuplicate) {
                showSnackbar(res.message ?: if (res.success) "Article updated." else "Update failed.")
            }
        }
    }

    private fun showCreateGuidanceDialog() {
        val ctx = requireContext()
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val etSlug = EditText(ctx).apply { hint = "Slug (e.g., water-supply-outage)" }
        val etTitleEn = EditText(ctx).apply { hint = "English Title" }
        val etTitleKn = EditText(ctx).apply { hint = "Kannada Title (optional)" }
        val etBodyEn = EditText(ctx).apply { hint = "English Guidance Body"; minLines = 2 }
        val etBodyKn = EditText(ctx).apply { hint = "Kannada Body (optional)"; minLines = 2 }
        val etSla = EditText(ctx).apply { hint = "SLA Expectation (optional, e.g., 48 hours)" }
        listOf(etSlug, etTitleEn, etTitleKn, etBodyEn, etBodyKn, etSla).forEach { box.addView(it) }

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.gov_guidance_create_btn)
            .setView(box)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save, null)
            .create()

        dialog.setOnShowListener {
            val saveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            saveBtn.setOnClickListener {
                if (viewModel.uiState.value.isSubmitting) return@setOnClickListener
                val slug = etSlug.text?.toString()?.trim()?.lowercase(Locale.US)?.replace(' ', '-').orEmpty()
                val titleEn = etTitleEn.text?.toString()?.trim().orEmpty()
                val bodyEn = etBodyEn.text?.toString()?.trim().orEmpty()
                if (slug.length < 3 || titleEn.length < 3 || bodyEn.length < 5) {
                    showSnackbar("Slug, English Title, and English Body are required.")
                    return@setOnClickListener
                }
                saveBtn.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val req = CreateGuidanceRequest(
                        slug = slug,
                        titleEn = titleEn,
                        titleKn = etTitleKn.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                        bodyEn = bodyEn,
                        bodyKn = etBodyKn.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                        slaExpectation = etSla.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                        isPublished = true
                    )
                    val res = viewModel.createGuidanceArticle(req)
                    if (_binding == null) return@launch
                    if (res.success) {
                        dialog.dismiss()
                        res.message?.let { showSnackbar(it) }
                    } else if (!res.ignoredDuplicate) {
                        saveBtn.isEnabled = true
                        showSnackbar(res.message ?: "Failed to create guidance article.")
                    }
                }
            }
        }
        dialog.show()
    }

    private fun renderVerificationTrust(state: SuperAdminGovernanceUiState) {
        val w = state.verificationWeights ?: VerificationScoreWeights()
        val weightsBody = buildString {
            append("Image Relevance: ${w.imageRelevanceWeight}%  •  Location Plausibility: ${w.locationPlausibilityWeight}%\n")
            append("Description Consistency: ${w.descriptionConsistencyWeight}%  •  Duplicate Similarity: ${w.duplicateSimilarityWeight}%\n")
            append("Community Evidence: ${w.communityEvidenceWeight}%  •  Citizen History: ${w.citizenHistoryWeight}%\n")
            append("AI-assisted trust scores support admin review and never automatically reject complaints.")
        }
        binding.layoutGovContent.addView(
            buildCard(
                "Explainable Trust Scoring Weights (Total: 100%)",
                weightsBody,
                listOf("Edit Trust Weights" to { showTrustWeightsDialog() })
            )
        )

        if (state.verificationQueue.isEmpty()) {
            addEmptyMessage("No complaints awaiting verification review.")
        } else {
            state.verificationQueue.forEach { item ->
                val title = "${item.complaintReference} • ${item.title}"
                val body = buildString {
                    append("Status: ${item.status} • Dept: ${item.departmentName ?: "Unassigned"}\n")
                    append("Citizen: ${item.citizenName ?: "Citizen"} • Category: ${item.categoryName ?: "General"}\n")
                    val trustStr = item.trustScore?.let { String.format(Locale.US, "%.1f/100", it) } ?: "Not computed"
                    val covStr = item.evidenceCoveragePercent?.let { String.format(Locale.US, "%.0f%%", it) } ?: "N/A"
                    append("Trust: $trustStr (${item.confidenceBand ?: "needs_review"}) • Coverage: $covStr")
                    item.verificationDecision?.let { append("\nDecision: ${it.uppercase(Locale.US)}") }
                    item.priorityScore?.let { append(" • Priority Score: ${String.format(Locale.US, "%.1f", it)}") }
                }
                binding.layoutGovContent.addView(
                    buildCard(
                        title,
                        body,
                        listOf("Inspect & Decide" to {
                            startActivity(
                                AdminComplaintDetailActivity.createIntent(
                                    requireContext(),
                                    item.id,
                                    item.complaintReference
                                )
                            )
                        })
                    )
                )
            }
        }

        if (state.achievementRules.isNotEmpty()) {
            binding.layoutGovContent.addView(
                buildCard(
                    "Citizen Achievement Milestone Rules (${state.achievementRules.size})",
                    state.achievementRules.joinToString("\n\n") { a ->
                        val activeLabel = if (a.isActive) "ACTIVE" else "INACTIVE"
                        "• ${a.title} ($activeLabel, target=${a.threshold})\n  ${a.description}"
                    }
                )
            )
        }
    }

    private fun showTrustWeightsDialog() {
        if (viewModel.uiState.value.isSubmitting) return
        val w = viewModel.uiState.value.verificationWeights ?: VerificationScoreWeights()
        val ctx = requireContext()
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        fun numInput(label: String, value: Int): EditText {
            box.addView(TextView(ctx).apply { text = label; textSize = 12f })
            return EditText(ctx).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(value.toString())
                box.addView(this)
            }
        }
        val etImg = numInput("Image Relevance (%)", w.imageRelevanceWeight)
        val etLoc = numInput("Location Plausibility (%)", w.locationPlausibilityWeight)
        val etDesc = numInput("Description Consistency (%)", w.descriptionConsistencyWeight)
        val etDup = numInput("Duplicate Similarity (%)", w.duplicateSimilarityWeight)
        val etComm = numInput("Community Evidence (%)", w.communityEvidenceWeight)
        val etHist = numInput("Citizen History (%)", w.citizenHistoryWeight)

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.v4_configure_weights_btn)
            .setMessage("Weights must sum to exactly 100%.")
            .setView(box)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save, null)
            .create()

        dialog.setOnShowListener {
            val saveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            saveBtn.setOnClickListener {
                val updated = VerificationScoreWeights(
                    imageRelevanceWeight = etImg.text?.toString()?.toIntOrNull() ?: 0,
                    locationPlausibilityWeight = etLoc.text?.toString()?.toIntOrNull() ?: 0,
                    descriptionConsistencyWeight = etDesc.text?.toString()?.toIntOrNull() ?: 0,
                    duplicateSimilarityWeight = etDup.text?.toString()?.toIntOrNull() ?: 0,
                    communityEvidenceWeight = etComm.text?.toString()?.toIntOrNull() ?: 0,
                    citizenHistoryWeight = etHist.text?.toString()?.toIntOrNull() ?: 0
                )
                saveBtn.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val res = viewModel.updateVerificationWeights(updated)
                    if (_binding == null) return@launch
                    if (res.success) {
                        dialog.dismiss()
                        res.message?.let { showSnackbar(it) }
                    } else if (!res.ignoredDuplicate) {
                        saveBtn.isEnabled = true
                        showSnackbar(res.message ?: "Failed to update trust weights.")
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showContributionAdjustmentDialog() {
        if (viewModel.uiState.value.isSubmitting) return
        val ctx = requireContext()
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val etUserId = EditText(ctx).apply {
            hint = "Citizen User ID (optional if reversing ledger entry)"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val etDelta = EditText(ctx).apply {
            hint = "Points Delta (e.g. -10 or 15)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
        }
        val etLedgerId = EditText(ctx).apply {
            hint = "Or Reverse Ledger Entry ID (optional)"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val etReason = EditText(ctx).apply {
            hint = "Audit Reason (required, min 3 chars)"
        }
        listOf(etUserId, etDelta, etLedgerId, etReason).forEach { box.addView(it) }

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle("Adjust / Reverse Citizen Contribution Points")
            .setView(box)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton("Submit Adjustment", null)
            .create()

        dialog.setOnShowListener {
            val saveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            saveBtn.setOnClickListener {
                val userId = etUserId.text?.toString()?.trim()?.toIntOrNull()
                val delta = etDelta.text?.toString()?.trim()?.toIntOrNull()
                val reverseId = etLedgerId.text?.toString()?.trim()?.toIntOrNull()
                val reason = etReason.text?.toString()?.trim().orEmpty()
                if ((reverseId == null && (userId == null || delta == null)) || reason.length < 3) {
                    showSnackbar("Provide User ID + Points Delta (or Ledger Entry ID) and a clear audit reason.")
                    return@setOnClickListener
                }
                saveBtn.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val res = viewModel.adjustCitizenContribution(userId, delta, reason, reverseId)
                    if (_binding == null) return@launch
                    if (res.success) {
                        dialog.dismiss()
                        res.message?.let { showSnackbar(it) }
                    } else if (!res.ignoredDuplicate) {
                        saveBtn.isEnabled = true
                        showSnackbar(res.message ?: "Adjustment failed.")
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showSnackbar(message: String) {
        if (_binding != null) {
            Snackbar.make(binding.rootGovernance, message, Snackbar.LENGTH_LONG).show()
        }
    }

    private fun addEmptyMessage(msg: String) {
        val ctx = requireContext()
        binding.layoutGovContent.addView(TextView(ctx).apply {
            text = msg
            textSize = 14f
            setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
            setPadding(16, 32, 16, 32)
        })
    }

    private fun buildCard(
        title: String,
        body: String,
        actions: List<Pair<String, () -> Unit>> = emptyList()
    ): MaterialCardView {
        val ctx = requireContext()
        val d = resources.displayMetrics.density
        return MaterialCardView(ctx).apply {
            radius = 12f * d
            cardElevation = 0f
            setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.civic_surface))
            strokeColor = ContextCompat.getColor(ctx, R.color.civic_outline)
            strokeWidth = (1 * d).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * d).toInt() }

            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                val p = (14 * d).toInt()
                setPadding(p, p, p, p)
            }
            box.addView(TextView(ctx).apply {
                text = title
                textSize = 14f
                setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                setTypeface(null, android.graphics.Typeface.BOLD)
            })
            box.addView(TextView(ctx).apply {
                text = body
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
                setPadding(0, (6 * d).toInt(), 0, 0)
            })
            if (actions.isNotEmpty()) {
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, (8 * d).toInt(), 0, 0)
                }
                actions.forEach { (label, onClick) ->
                    val btn = MaterialButton(
                        ctx,
                        null,
                        com.google.android.material.R.attr.materialButtonOutlinedStyle
                    ).apply {
                        text = label
                        textSize = 11.5f
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = (8 * d).toInt() }
                        setOnClickListener { onClick() }
                    }
                    row.addView(btn)
                }
                box.addView(row)
            }
            addView(box)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    // =========================================================================
    // Citizen Management Directory & Government Recognition Renderers
    // =========================================================================

    private fun renderCitizensDirectory(state: SuperAdminGovernanceUiState) {
        val ctx = requireContext()
        val d = resources.displayMetrics.density
        val content = binding.layoutGovContent

        val sum = state.directorySummary
        content.addView(
            buildCard(
                "Registered Users Directory Overview",
                "Citizens: ${sum.totalCitizens} • Dept Admins: ${sum.totalDepartmentAdmins} • Super Admins: ${sum.totalSuperAdmins}\nManually Trusted: ${sum.manuallyTrustedUsers} • Under Review: ${sum.underReviewUsers}"
            )
        )

        // Search + Locality + Filter Card
        val filterCard = MaterialCardView(ctx).apply {
            radius = 12 * d
            cardElevation = 0f
            strokeWidth = (1 * d).toInt()
            strokeColor = ContextCompat.getColor(ctx, R.color.civic_outline_subtle)
            setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.civic_surface))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * d).toInt() }
        }
        val fCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * d).toInt()
            setPadding(p, p, p, p)
        }
        val etSearch = EditText(ctx).apply {
            hint = "Search by name, email, or user ID"
            setText(state.directorySearch)
            textSize = 13f
        }
        val etLoc = EditText(ctx).apply {
            hint = "Filter by locality (optional)"
            setText(state.directoryLocality)
            textSize = 13f
        }
        val roleOptions = listOf("Citizens Only" to "citizen", "All Roles" to "", "Department Admins" to "department_admin", "Super Admins" to "super_admin")
        val spRole = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, roleOptions.map { it.first })
            setSelection(roleOptions.indexOfFirst { it.second == (state.directoryRoleFilter ?: "") }.coerceAtLeast(0))
        }
        val trustOptions = listOf("All Trust Statuses" to "", "Trusted" to "trusted", "Under Review" to "under_review", "Revoked" to "revoked", "Unverified" to "unverified")
        val spTrust = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, trustOptions.map { it.first })
            setSelection(trustOptions.indexOfFirst { it.second == (state.directoryTrustFilter ?: "") }.coerceAtLeast(0))
        }
        val sortOptions = listOf("Sort: Verified Impact (Default)" to "verified_impact", "Sort: Civic Points" to "points", "Sort: Name (A-Z)" to "name", "Sort: Trust Status" to "trust_status", "Sort: Registration Date" to "created_at", "Sort: Locality" to "locality")
        val spSort = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, sortOptions.map { it.first })
            setSelection(sortOptions.indexOfFirst { it.second == state.directorySortBy }.coerceAtLeast(0))
        }
        val btnApply = MaterialButton(ctx).apply {
            text = "Search & Apply Filters"
            setOnClickListener {
                val r = roleOptions[spRole.selectedItemPosition].second.takeIf { it.isNotEmpty() }
                val t = trustOptions[spTrust.selectedItemPosition].second.takeIf { it.isNotEmpty() }
                val s = sortOptions[spSort.selectedItemPosition].second
                viewModel.updateDirectoryFilters(
                    roleFilter = r,
                    trustFilter = t,
                    search = etSearch.text?.toString()?.trim().orEmpty(),
                    locality = etLoc.text?.toString()?.trim().orEmpty(),
                    sortBy = s,
                    page = 1
                )
            }
        }
        fCol.addView(etSearch)
        fCol.addView(etLoc)
        fCol.addView(spRole)
        fCol.addView(spTrust)
        fCol.addView(spSort)
        fCol.addView(btnApply)
        filterCard.addView(fCol)
        content.addView(filterCard)

        if (state.directoryUsers.isEmpty()) {
            content.addView(buildCard("No Users Found", "Try clearing filters or search keywords."))
            return
        }

        state.directoryUsers.forEach { u ->
            content.addView(buildDirectoryUserCard(u))
        }

        // Pagination footer
        val navRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (6 * d).toInt() }
        }
        navRow.addView(MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Prev"
            isEnabled = state.directoryPage > 1
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = (6 * d).toInt() }
            setOnClickListener { viewModel.updateDirectoryFilters(page = state.directoryPage - 1) }
        })
        navRow.addView(TextView(ctx).apply {
            text = "Page ${state.directoryPage}/${state.directoryTotalPages} (${state.directoryTotal})"
            gravity = android.view.Gravity.CENTER
            textSize = 12f
            setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f)
        })
        navRow.addView(MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Next"
            isEnabled = state.directoryPage < state.directoryTotalPages
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = (6 * d).toInt() }
            setOnClickListener { viewModel.updateDirectoryFilters(page = state.directoryPage + 1) }
        })
        content.addView(navRow)
    }

    private fun buildDirectoryUserCard(u: DirectoryUserItem): MaterialCardView {
        val trustTag = when (u.manualTrustStatus) {
            "trusted" -> "TRUSTED CITIZEN ✓"
            "under_review" -> "UNDER REVIEW"
            "revoked" -> "TRUST REVOKED"
            else -> "Unverified"
        }
        val title = "${u.name}  [ID #${u.id}] • $trustTag"
        val body = buildString {
            append("${u.email} • ${u.role.replace('_', ' ')}\n")
            append("Locality: ${u.locality ?: "Unspecified"} • Joined ${DateFormatter.formatDateOnly(u.createdAt)}\n")
            append("Submitted: ${u.complaintsSubmittedCount} • Verified: ${u.verifiedComplaintsCount} • Resolved: ${u.resolvedComplaintsCount}\n")
            append("Flagged/Rejected: ${u.rejectedOrFlaggedCount} • Peer Verifications: ${u.communityVerificationsCount}\n")
            append("Points: ${u.civicPoints} • Badges: ${u.achievementsCount} • Awards: ${u.recognitionsCount}")
            u.leaderboardRank?.let { append(" • Rank #$it") }
            append("\nSystem Avg Trust: ${u.systemTrustScoreAvg} (Auto Only)")
        }
        return buildCard(
            title = title,
            body = body,
            actions = listOf(
                "Open Full Profile & Trust / Recognition" to {
                    startActivity(SuperAdminCitizenProfileActivity.createIntent(requireContext(), u.id))
                }
            )
        )
    }

    private fun renderRecognitionGovernance(state: SuperAdminGovernanceUiState) {
        val ctx = requireContext()
        val d = resources.displayMetrics.density
        val content = binding.layoutGovContent

        // Timeframe & Category Filters for Candidate Evaluation
        val filterRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * d).toInt() }
        }
        listOf("all" to "All-Time", "monthly" to "Monthly", "yearly" to "Yearly").forEach { (tf, label) ->
            val selected = state.recognitionTimeframeFilter == tf
            filterRow.addView(
                MaterialButton(
                    ctx,
                    null,
                    if (selected) com.google.android.material.R.attr.materialButtonStyle
                    else com.google.android.material.R.attr.materialButtonOutlinedStyle
                ).apply {
                    text = label
                    textSize = 11.5f
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = (4 * d).toInt() }
                    setOnClickListener { viewModel.updateRecognitionFilters(timeframeFilter = tf) }
                }
            )
        }
        content.addView(filterRow)

        // Section A: Top Eligible Candidates Comparison
        content.addView(buildGovSectionHeading("Eligible Candidates (${state.recognitionCandidates.size})"))
        if (state.recognitionCandidates.isEmpty()) {
            content.addView(buildCard("No Candidates", "No citizens match the selected criteria."))
        } else {
            state.recognitionCandidates.take(15).forEach { cand ->
                val badge = if (cand.isManuallyTrusted) "TRUSTED ✓" else cand.manualTrustStatus.uppercase()
                val title = "#${cand.rank} ${cand.name} (${cand.locality ?: "No locality"}) • $badge"
                val body = buildString {
                    append("${cand.email}\n")
                    append("Verified: ${cand.verifiedComplaints} • Resolved: ${cand.resolvedComplaints} • Verifications: ${cand.communityVerifications} • Pts: ${cand.civicPoints}\n")
                    append("Eligibility Score: ${cand.eligibilityScore}/100 • Eligible: ${if (cand.isEligible) "YES" else "NO"}")
                    cand.alreadyRecognizedStatusThisYear?.let { append(" • This Year: $it") }
                    if (cand.blockingReasons.isNotEmpty()) {
                        append("\nNotes: ${cand.blockingReasons.joinToString("; ")}")
                    }
                }
                val actions = mutableListOf<Pair<String, () -> Unit>>(
                    "Inspect Profile" to {
                        startActivity(SuperAdminCitizenProfileActivity.createIntent(ctx, cand.citizenId))
                    }
                )
                if (state.recognitionCategories.isNotEmpty()) {
                    actions.add(
                        "Nominate" to {
                            showNominateCandidateDialog(cand, state.recognitionCategories)
                        }
                    )
                }
                content.addView(buildCard(title, body, actions))
            }
        }

        // Section B: Nominations & Issued Awards Queue
        content.addView(buildGovSectionHeading("Nominations & Awards Queue (${state.recognitions.size})"))
        if (state.recognitions.isEmpty()) {
            content.addView(buildCard("No Nominations Yet", "Nominate an eligible citizen above to start committee review."))
        } else {
            state.recognitions.forEach { rec ->
                val title = "${rec.awardTitle} (${rec.awardYear}) • ${rec.recognitionStatus}"
                val body = buildString {
                    append("Recipient: ${rec.citizenName ?: "Citizen #${rec.citizenId}"} (${rec.citizenEmail.orEmpty()})\n")
                    append("Category: ${rec.categoryTitle ?: rec.categoryCode.orEmpty()} • Authority: ${rec.issuingAuthority}\n")
                    append(if (rec.isOfficialGovernmentAward) "Authorized Gov Award" else "CivicFix Platform Recognition Certificate")
                    append("\nReason: ${rec.reason}")
                    rec.certificateNumber?.let { append("\nCertificate #: $it") }
                }
                val actions = mutableListOf<Pair<String, () -> Unit>>()
                if (rec.recognitionStatus in listOf("Nominated", "Under Review")) {
                    actions.add("Approve" to { showDecideRecognitionDialog(rec, "Approved") })
                    actions.add("Reject" to { showDecideRecognitionDialog(rec, "Rejected") })
                } else if (rec.recognitionStatus == "Approved") {
                    actions.add("Issue Award" to { showDecideRecognitionDialog(rec, "Awarded") })
                }
                if (rec.recognitionStatus in listOf("Approved", "Awarded")) {
                    actions.add("PDF Cert" to { downloadAndOpenCertificatePdf(rec.id) })
                }
                content.addView(buildCard(title, body, actions))
            }
        }

        // Section C: Configured Recognition Categories
        content.addView(buildGovSectionHeading("Recognition Categories (${state.recognitionCategories.size})"))
        state.recognitionCategories.forEach { cat ->
            val typeLabel = if (cat.isGovernmentAuthorized) "Gov Authorized" else "CivicFix Board"
            content.addView(
                buildCard(
                    "${cat.title} (${cat.code})",
                    "${cat.description}\nAuthority: ${cat.issuingAuthorityDefault} ($typeLabel)\nMin Criteria: ${cat.minVerifiedComplaints} verified, ${cat.minResolvedComplaints} resolved • Awarded: ${cat.awardedCount}"
                )
            )
        }
    }

    private fun buildGovSectionHeading(text: String): TextView = TextView(requireContext()).apply {
        val d = resources.displayMetrics.density
        this.text = text.uppercase()
        textSize = 11.5f
        setTypeface(null, android.graphics.Typeface.BOLD)
        setTextColor(ContextCompat.getColor(requireContext(), R.color.text_secondary))
        setPadding(0, (12 * d).toInt(), 0, (6 * d).toInt())
    }

    private fun showCreateRecognitionCategoryDialog() {
        val ctx = requireContext()
        val d = resources.displayMetrics.density
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = (18 * d).toInt()
            setPadding(p, (10 * d).toInt(), p, (4 * d).toInt())
        }
        val etTitle = EditText(ctx).apply { hint = "Category Title (e.g., Water Conservation Champion)" }
        val etDesc = EditText(ctx).apply { hint = "Description" }
        val etAuthority = EditText(ctx).apply {
            hint = "Default Issuing Authority"
            setText("CivicFix Municipal Recognition Board")
        }
        val etMinVer = EditText(ctx).apply {
            hint = "Min Verified Complaints"
            setText("2")
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val etMinRes = EditText(ctx).apply {
            hint = "Min Resolved Complaints"
            setText("1")
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        col.addView(etTitle)
        col.addView(etDesc)
        col.addView(etAuthority)
        col.addView(etMinVer)
        col.addView(etMinRes)

        MaterialAlertDialogBuilder(ctx)
            .setTitle("Create Recognition Category")
            .setView(col)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton("Create") { _, _ ->
                val title = etTitle.text?.toString()?.trim().orEmpty()
                val desc = etDesc.text?.toString()?.trim().orEmpty()
                if (title.length < 3 || desc.length < 5) {
                    Snackbar.make(binding.root, "Title & description are required.", Snackbar.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                viewLifecycleOwner.lifecycleScope.launch {
                    val res = viewModel.createRecognitionCategory(
                        CreateRecognitionCategoryRequest(
                            title = title,
                            description = desc,
                            issuingAuthorityDefault = etAuthority.text?.toString()?.trim().orEmpty().ifBlank { "CivicFix Municipal Recognition Board" },
                            minVerifiedComplaints = etMinVer.text?.toString()?.toIntOrNull() ?: 1,
                            minResolvedComplaints = etMinRes.text?.toString()?.toIntOrNull() ?: 0
                        )
                    )
                    res.message?.let { Snackbar.make(binding.root, it, Snackbar.LENGTH_SHORT).show() }
                }
            }
            .show()
    }

    private fun showNominateCandidateDialog(cand: RecognitionCandidateItem, categories: List<RecognitionCategoryItem>) {
        val ctx = requireContext()
        val d = resources.displayMetrics.density
        val activeCats = categories.filter { it.isActive }.ifEmpty { categories }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = (18 * d).toInt()
            setPadding(p, (10 * d).toInt(), p, (4 * d).toInt())
        }
        val spinner = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, activeCats.map { it.title })
        }
        val etTitle = EditText(ctx).apply { hint = "Custom award title (optional)" }
        val etReason = EditText(ctx).apply {
            hint = "Citation / Verified contribution reason (min 5 chars)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        col.addView(spinner)
        col.addView(etTitle)
        col.addView(etReason)

        MaterialAlertDialogBuilder(ctx)
            .setTitle("Nominate ${cand.name}")
            .setView(col)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton("Nominate") { _, _ ->
                val cat = activeCats[spinner.selectedItemPosition]
                val reason = etReason.text?.toString()?.trim().orEmpty()
                if (reason.length < 5) {
                    Snackbar.make(binding.root, "Reason must be at least 5 characters.", Snackbar.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                viewLifecycleOwner.lifecycleScope.launch {
                    val res = viewModel.nominateCitizen(
                        NominateCitizenRequest(
                            citizenId = cand.citizenId,
                            categoryId = cat.id,
                            awardTitle = etTitle.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                            reason = reason
                        )
                    )
                    res.message?.let { Snackbar.make(binding.root, it, Snackbar.LENGTH_LONG).show() }
                }
            }
            .show()
    }

    private fun showDecideRecognitionDialog(rec: CitizenRecognitionItem, targetStatus: String) {
        val ctx = requireContext()
        val etReason = EditText(ctx).apply {
            hint = "Committee note / reason"
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle("${rec.awardTitle} → $targetStatus")
            .setView(etReason)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton("Confirm") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val res = viewModel.decideRecognition(
                        rec.id,
                        targetStatus,
                        etReason.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                            ?: "Updated to $targetStatus by Super Admin"
                    )
                    res.message?.let { Snackbar.make(binding.root, it, Snackbar.LENGTH_SHORT).show() }
                }
            }
            .show()
    }

    private fun downloadAndOpenCertificatePdf(recognitionId: Int) {
        val ctx = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            Snackbar.make(binding.root, "Generating certificate PDF...", Snackbar.LENGTH_SHORT).show()
            when (val res = com.example.repositories.SuperAdminRepository().downloadCertificatePdf(recognitionId, ctx.cacheDir)) {
                is com.example.network.ApiResult.Success -> {
                    try {
                        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", res.data)
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "application/pdf")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(intent, "Open Certificate PDF"))
                    } catch (e: Exception) {
                        Snackbar.make(binding.root, "Saved certificate: ${res.data.name}", Snackbar.LENGTH_LONG).show()
                    }
                }
                is com.example.network.ApiResult.Error -> Snackbar.make(binding.root, res.message, Snackbar.LENGTH_LONG).show()
            }
        }
    }

    companion object {
        private const val ARG_INITIAL_SECTION = "arg_initial_section"

        fun newInstance(initialSection: GovernanceSection? = null): SuperAdminGovernanceFragment =
            SuperAdminGovernanceFragment().apply {
                if (initialSection != null) {
                    arguments = Bundle().apply {
                        putString(ARG_INITIAL_SECTION, initialSection.name)
                    }
                }
            }
    }
}
