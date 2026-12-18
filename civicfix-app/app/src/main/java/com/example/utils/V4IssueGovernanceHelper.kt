package com.example.utils

import android.content.Context
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleCoroutineScope
import com.example.R
import com.example.models.AdminFraudAssessmentItem
import com.example.models.AiIssueSummaryData
import com.example.models.CitizenFraudVerificationSummary
import com.example.models.ComplaintLinksSummaryData
import com.example.models.FieldInspectionItem
import com.example.models.IssueMilestonesData
import com.example.models.TrustAssessmentData
import com.example.models.VerificationRequestItem
import com.example.network.ApiResult
import com.example.repositories.V4EnhancementsRepository
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Shared UI helper rendering V4 AI Summary, Duplicate Linking, Granular Lifecycle Milestones,
 * Field Inspections, Explainable Trust Score, Appeals, Dashboard Insights, and Predictive Maintenance.
 * Keeps Citizen, Department Admin, and Super Admin screens modular without duplicating card builders.
 */
object V4IssueGovernanceHelper {

    private val v4Repo = V4EnhancementsRepository()

    fun bindIssueV4Section(
        context: Context,
        container: LinearLayout,
        scope: LifecycleCoroutineScope,
        issueId: Int,
        isAdmin: Boolean,
        canModifyLinksAndDecisions: Boolean = isAdmin,
        onMutated: () -> Unit = {}
    ) {
        container.removeAllViews()
        val d = context.resources.displayMetrics.density
        val progress = CircularProgressIndicator(context).apply {
            isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = (8 * d).toInt()
                bottomMargin = (8 * d).toInt()
            }
        }
        container.addView(progress)

        scope.launch {
            coroutineScope {
                val summaryDef = async { v4Repo.getIssueAiSummary(issueId) }
                val linksDef = async { v4Repo.getComplaintLinks(issueId) }
                val msDef = async { v4Repo.getIssueMilestones(issueId) }
                val inspDef = async { v4Repo.getIssueInspections(issueId) }
                val reqsDef = async { v4Repo.getVerificationRequests(issueId) }
                val trustDef = if (isAdmin) async { v4Repo.getTrustAssessment(issueId) } else null
                val fraudAdminDef = if (isAdmin) async { v4Repo.getAdminFraudAssessmentDetail(issueId) } else null
                val fraudCitizenDef = if (!isAdmin) async { v4Repo.getCitizenFraudVerification(issueId) } else null

                val summaryRes = summaryDef.await()
                val linksRes = linksDef.await()
                val msRes = msDef.await()
                val inspRes = inspDef.await()
                val reqsRes = reqsDef.await()
                val trustRes = trustDef?.await()
                val fraudAdminRes = fraudAdminDef?.await()
                val fraudCitizenRes = fraudCitizenDef?.await()

                container.removeAllViews()

                // 0. Evidence Verification Card (Citizen-safe guidance OR Admin 5-action Fraud Verification Panel)
                if (isAdmin && fraudAdminRes is ApiResult.Success) {
                    renderAdminFraudVerificationCard(context, container, scope, issueId, canModifyLinksAndDecisions, fraudAdminRes.data) {
                        onMutated()
                        bindIssueV4Section(context, container, scope, issueId, isAdmin, canModifyLinksAndDecisions, onMutated)
                    }
                } else if (!isAdmin && fraudCitizenRes is ApiResult.Success) {
                    renderCitizenFraudStatusCard(context, container, scope, issueId, fraudCitizenRes.data) {
                        onMutated()
                        bindIssueV4Section(context, container, scope, issueId, isAdmin, canModifyLinksAndDecisions, onMutated)
                    }
                }

                // 1. AI-Generated Case Summary
                renderSummaryCard(context, container, scope, issueId, isAdmin, summaryRes) {
                    bindIssueV4Section(context, container, scope, issueId, isAdmin, canModifyLinksAndDecisions, onMutated)
                }

                // 2. Duplicate Linking & Master Progress
                renderLinksCard(context, container, scope, issueId, canModifyLinksAndDecisions, linksRes) {
                    onMutated()
                    bindIssueV4Section(context, container, scope, issueId, isAdmin, canModifyLinksAndDecisions, onMutated)
                }

                // 3. Admin Trust Score & Hybrid Verification Decisions
                if (isAdmin && trustRes != null) {
                    renderTrustCard(context, container, scope, issueId, canModifyLinksAndDecisions, trustRes) {
                        onMutated()
                        bindIssueV4Section(context, container, scope, issueId, isAdmin, canModifyLinksAndDecisions, onMutated)
                    }
                }

                // 4. Granular Lifecycle Milestones & Field Inspections
                renderMilestonesAndInspections(context, container, scope, issueId, isAdmin, msRes, inspRes) {
                    onMutated()
                    bindIssueV4Section(context, container, scope, issueId, isAdmin, canModifyLinksAndDecisions, onMutated)
                }

                // 5. Verification Requests & Citizen Appeals
                renderRequestsAndAppeals(context, container, scope, issueId, isAdmin, reqsRes) {
                    onMutated()
                    bindIssueV4Section(context, container, scope, issueId, isAdmin, canModifyLinksAndDecisions, onMutated)
                }
            }
        }
    }

    private fun renderSummaryCard(
        context: Context,
        container: LinearLayout,
        scope: LifecycleCoroutineScope,
        issueId: Int,
        isAdmin: Boolean,
        res: ApiResult<AiIssueSummaryData>,
        onReload: () -> Unit
    ) {
        when (res) {
            is ApiResult.Success -> {
                val s = res.data
                val title = s.aiLabel ?: if (s.generatedByAi) "AI-Generated Summary" else "Structured Case Summary"
                val body = buildString {
                    append(s.summaryText)
                    s.reportedVsVerified?.let { rvv ->
                        if (rvv.verifiedFacts.isNotEmpty()) {
                            append("\n\nVerified Facts:\n• ${rvv.verifiedFacts.joinToString("\n• ")}")
                        }
                    }
                    if (s.unresolvedDetails.isNotEmpty()) {
                        append("\n\nOpen / Unresolved:\n• ${s.unresolvedDetails.joinToString("\n• ")}")
                    }
                }
                val actions = if (isAdmin) {
                    listOf("Regenerate Summary" to {
                        scope.launch {
                            when (val r = v4Repo.regenerateIssueAiSummary(issueId)) {
                                is ApiResult.Success -> onReload()
                                is ApiResult.Error -> Snackbar.make(container, r.message, Snackbar.LENGTH_LONG).show()
                            }
                        }
                        Unit
                    })
                } else emptyList()
                container.addView(buildCard(context, title, body, actions, R.color.civic_surface))
            }
            is ApiResult.Error -> {
                container.addView(
                    buildCard(context, "Case Summary Unavailable", res.message, listOf("Retry" to onReload), R.color.civic_surface_variant)
                )
            }
        }
    }

    private fun renderLinksCard(
        context: Context,
        container: LinearLayout,
        scope: LifecycleCoroutineScope,
        issueId: Int,
        canLink: Boolean,
        res: ApiResult<ComplaintLinksSummaryData>,
        onChanged: () -> Unit
    ) {
        if (res !is ApiResult.Success) return
        val data = res.data
        val body = buildString {
            data.masterComplaint?.let { m ->
                append("Linked to Master: ${m.complaintReference} (${m.status})\n")
                data.masterProgressNote?.takeIf { it.isNotBlank() }?.let { append("$it\n\n") }
            }
            if (data.linkedComplaints.isNotEmpty()) {
                append("Related Linked Reports (${data.linkedCount}):\n")
                data.linkedComplaints.forEach { child ->
                    append("• ${child.complaintReference} [${child.status}]: ${child.title}\n")
                }
            } else if (data.masterComplaint == null) {
                append("No duplicate complaint links recorded. Original reports remain independent.")
            }
        }.trim()

        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (canLink) {
            actions.add("Link Complaint" to {
                showLinkComplaintDialog(context, container, scope, issueId, onChanged)
            })
            data.masterComplaint?.linkId?.let { lid ->
                actions.add("Unlink Master" to {
                    scope.launch {
                        when (val u = v4Repo.unlinkComplaint(lid, "Unlinked by administrator")) {
                            is ApiResult.Success -> onChanged()
                            is ApiResult.Error -> Snackbar.make(container, u.message, Snackbar.LENGTH_LONG).show()
                        }
                    }
                })
            }
            data.linkedComplaints.firstOrNull()?.linkId?.let { childLid ->
                actions.add("Unlink First Child" to {
                    scope.launch {
                        when (val u = v4Repo.unlinkComplaint(childLid, "Unlinked by administrator")) {
                            is ApiResult.Success -> onChanged()
                            is ApiResult.Error -> Snackbar.make(container, u.message, Snackbar.LENGTH_LONG).show()
                        }
                    }
                })
            }
        }
        container.addView(buildCard(context, "Duplicate Complaint Links (${data.linkedCount})", body, actions))
    }

    private fun renderTrustCard(
        context: Context,
        container: LinearLayout,
        scope: LifecycleCoroutineScope,
        issueId: Int,
        canDecide: Boolean,
        res: ApiResult<TrustAssessmentData>,
        onChanged: () -> Unit
    ) {
        when (res) {
            is ApiResult.Success -> {
                val t = res.data
                val scoreLabel = t.trustScore?.let { String.format(Locale.US, "%.1f/100", it) } ?: "N/A"
                val title = "Trust Score: $scoreLabel (${t.confidenceBand.replace('_', ' ').uppercase(Locale.US)})"
                val body = buildString {
                    append("Evidence Coverage: ${String.format(Locale.US, "%.0f%%", t.evidenceCoveragePercent)}\n")
                    t.locationVerification?.status?.let { append("Location Check: ${it.replace('_', ' ')}\n") }
                    t.aiEvidenceAnalysis?.explanation?.takeIf { it.isNotBlank() }?.let { append("Evidence Analysis: $it\n") }
                    if (t.componentScores.isNotEmpty()) {
                        append("\nFactors:\n")
                        t.componentScores.forEach { (k, v) ->
                            val s = if (v.available) "${v.score0To100?.toInt() ?: 0}/100" else "Unknown"
                            append("• ${k.replace('_', ' ')} (w=${v.weight}): $s\n")
                        }
                    }
                    t.disclaimer?.let { append("\n$it") }
                }.trim()

                val actions = mutableListOf<Pair<String, () -> Unit>>()
                if (canDecide) {
                    actions.add("Evaluate AI Trust" to {
                        scope.launch {
                            when (val e = v4Repo.evaluateTrustAssessment(issueId)) {
                                is ApiResult.Success -> onChanged()
                                is ApiResult.Error -> Snackbar.make(container, e.message, Snackbar.LENGTH_LONG).show()
                            }
                        }
                    })
                    actions.add("Verify" to { decideVerificationAction(context, container, scope, issueId, "verify", false, onChanged) })
                    actions.add("Request Info" to { decideVerificationAction(context, container, scope, issueId, "request_info", false, onChanged) })
                    actions.add("Flag" to { decideVerificationAction(context, container, scope, issueId, "flag", false, onChanged) })
                    actions.add("Reject" to { decideVerificationAction(context, container, scope, issueId, "reject", true, onChanged) })
                }
                container.addView(buildCard(context, title, body, actions, R.color.civic_surface))
            }
            is ApiResult.Error -> {
                container.addView(
                    buildCard(context, "Trust Assessment Unavailable", res.message, listOf("Retry" to onChanged))
                )
            }
        }
    }

    private fun renderMilestonesAndInspections(
        context: Context,
        container: LinearLayout,
        scope: LifecycleCoroutineScope,
        issueId: Int,
        isAdmin: Boolean,
        msRes: ApiResult<IssueMilestonesData>,
        inspRes: ApiResult<List<FieldInspectionItem>>,
        onChanged: () -> Unit
    ) {
        val msBody = when (msRes) {
            is ApiResult.Success -> {
                if (msRes.data.milestones.isEmpty()) "No milestones recorded yet."
                else msRes.data.milestones.joinToString("\n") { m ->
                    val ts = m.occurredAt?.let { DateFormatter.formatDateTime(it) } ?: ""
                    "• ${m.label} ($ts)${m.notes?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: ""}"
                }
            }
            is ApiResult.Error -> "Milestones unavailable: ${msRes.message}"
        }
        val msActions = if (isAdmin) {
            listOf("Add Milestone" to { showMilestoneDialog(context, container, scope, issueId, onChanged) })
        } else emptyList()
        container.addView(buildCard(context, "Granular Lifecycle Milestones", msBody, msActions))

        val inspections = (inspRes as? ApiResult.Success)?.data.orEmpty()
        val inspBody = if (inspections.isEmpty()) {
            "No officer field inspections logged yet."
        } else {
            inspections.joinToString("\n") { ins ->
                "• [${ins.outcome.uppercase(Locale.US)}] By ${ins.officerName ?: "Officer"}" +
                    (ins.recommendation?.let { " • Rec: ${it.replace('_', ' ')}" } ?: "") +
                    (ins.notes?.takeIf { it.isNotBlank() }?.let { "\n  $it" } ?: "")
            }
        }
        val inspActions = if (isAdmin) {
            listOf("Log Field Inspection" to { showInspectionDialog(context, container, scope, issueId, onChanged) })
        } else emptyList()
        container.addView(buildCard(context, "Field Inspections", inspBody, inspActions))
    }

    private fun renderRequestsAndAppeals(
        context: Context,
        container: LinearLayout,
        scope: LifecycleCoroutineScope,
        issueId: Int,
        isAdmin: Boolean,
        reqsRes: ApiResult<List<VerificationRequestItem>>,
        onChanged: () -> Unit
    ) {
        val requests = (reqsRes as? ApiResult.Success)?.data.orEmpty()
        val body = if (requests.isEmpty()) {
            if (isAdmin) "No additional evidence requests or citizen appeals." else "No pending verification requests. You may appeal if rejected or disputed."
        } else {
            requests.joinToString("\n\n") { r ->
                "[${r.requestType.replace('_', ' ').uppercase(Locale.US)} • ${r.status.uppercase(Locale.US)}]\n${r.message}" +
                    (r.resolvedNotes?.takeIf { it.isNotBlank() }?.let { "\nResolution: $it" } ?: "")
            }
        }

        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (!isAdmin) {
            actions.add("Submit Verification Appeal" to {
                showCitizenAppealDialog(context, container, scope, issueId, onChanged)
            })
        } else {
            requests.firstOrNull { it.status == "open" || it.status == "submitted" }?.let { openReq ->
                actions.add("Approve Request #${openReq.id}" to {
                    scope.launch {
                        when (val res = v4Repo.resolveVerificationRequest(openReq.id, "approved", "Reviewed & approved by admin")) {
                            is ApiResult.Success -> onChanged()
                            is ApiResult.Error -> Snackbar.make(container, res.message, Snackbar.LENGTH_LONG).show()
                        }
                    }
                })
                actions.add("Reject Request #${openReq.id}" to {
                    scope.launch {
                        when (val res = v4Repo.resolveVerificationRequest(openReq.id, "rejected", "Insufficient clarification")) {
                            is ApiResult.Success -> onChanged()
                            is ApiResult.Error -> Snackbar.make(container, res.message, Snackbar.LENGTH_LONG).show()
                        }
                    }
                })
            }
        }
        container.addView(buildCard(context, "Verification Requests & Appeals", body, actions))
    }

    fun loadAndRenderDashboardInsights(
        context: Context,
        container: LinearLayout,
        scope: LifecycleCoroutineScope,
        departmentId: Int? = null
    ) {
        container.removeAllViews()
        container.addView(buildCard(context, "AI Dashboard Insights", "Calculating database trends & maintenance estimates…"))
        scope.launch {
            coroutineScope {
                val insDef = async { v4Repo.getDashboardInsights(departmentId = departmentId) }
                val maintDef = async { v4Repo.getPredictiveMaintenance() }
                val insRes = insDef.await()
                val maintRes = maintDef.await()

                container.removeAllViews()
                when (insRes) {
                    is ApiResult.Success -> {
                        val d = insRes.data
                        val body = buildString {
                            append(d.executiveNarrative)
                            d.observedMetrics?.currentPeriod?.let { cp ->
                                append("\n\nObserved (${d.periodDays}d): ${cp.totalInPeriod} reports • ${cp.resolvedInPeriod} resolved • ${cp.overdueOrEscalated} overdue/escalated")
                            }
                            if (d.aiRecommendations.isNotEmpty()) {
                                append("\n\nRecommended Actions:\n• ${d.aiRecommendations.joinToString("\n• ")}")
                            }
                        }
                        container.addView(buildCard(context, d.label ?: "AI Dashboard Insights", body))
                    }
                    is ApiResult.Error -> {
                        container.addView(
                            buildCard(context, "AI Dashboard Insights Unavailable", insRes.message, listOf("Retry" to {
                                loadAndRenderDashboardInsights(context, container, scope, departmentId)
                            }))
                        )
                    }
                }

                when (maintRes) {
                    is ApiResult.Success -> {
                        val m = maintRes.data
                        val body = if (!m.sufficientData || m.recommendations.isEmpty()) {
                            m.message ?: "Insufficient historical data for predictive maintenance estimates."
                        } else {
                            m.recommendations.joinToString("\n\n") { rec ->
                                "[ESTIMATE • ${rec.riskLevel.uppercase(Locale.US)}] ${rec.affectedCategory} — ${rec.affectedLocation}\n" +
                                    "Confidence: ${String.format(Locale.US, "%.0f%%", rec.predictionConfidence * 100)} (${rec.dataPeriodDays}d history)\n${rec.recommendedInspection}"
                            }
                        }
                        container.addView(buildCard(context, "Predictive Maintenance (Estimates Only)", body))
                    }
                    is ApiResult.Error -> {
                        container.addView(buildCard(context, "Predictive Maintenance", maintRes.message))
                    }
                }
            }
        }
    }

    private fun showLinkComplaintDialog(
        context: Context,
        anchor: LinearLayout,
        scope: LifecycleCoroutineScope,
        masterIssueId: Int,
        onDone: () -> Unit
    ) {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etLinkedId = EditText(context).apply {
            hint = "Related Complaint Numeric ID (to link under #$masterIssueId)"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val etReason = EditText(context).apply {
            hint = "Reason (e.g., Duplicate report of same pothole)"
        }
        box.addView(etLinkedId)
        box.addView(etReason)
        MaterialAlertDialogBuilder(context)
            .setTitle("Link Duplicate Complaint")
            .setView(box)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton("Link") { _, _ ->
                val childId = etLinkedId.text?.toString()?.toIntOrNull()
                if (childId == null || childId <= 0) {
                    Snackbar.make(anchor, "Enter a valid complaint ID.", Snackbar.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                scope.launch {
                    when (val res = v4Repo.linkComplaints(masterIssueId, childId, etReason.text?.toString()?.trim())) {
                        is ApiResult.Success -> onDone()
                        is ApiResult.Error -> Snackbar.make(anchor, res.message, Snackbar.LENGTH_LONG).show()
                    }
                }
            }
            .show()
    }

    private fun decideVerificationAction(
        context: Context,
        anchor: LinearLayout,
        scope: LifecycleCoroutineScope,
        issueId: Int,
        decision: String,
        mandatoryReason: Boolean,
        onDone: () -> Unit
    ) {
        val et = EditText(context).apply {
            hint = if (mandatoryReason) "Mandatory reason (min 5 chars)" else "Notes / reason (optional)"
            setPadding(48, 24, 48, 16)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle("Confirm ${decision.replace('_', ' ').replaceFirstChar { it.uppercase() }}")
            .setView(et)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton("Apply") { _, _ ->
                val reason = et.text?.toString()?.trim().orEmpty()
                if (mandatoryReason && reason.length < 5) {
                    Snackbar.make(anchor, "Reason of at least 5 characters is required.", Snackbar.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                scope.launch {
                    when (val res = v4Repo.decideVerification(issueId, decision, reason.takeIf { it.isNotEmpty() })) {
                        is ApiResult.Success -> onDone()
                        is ApiResult.Error -> Snackbar.make(anchor, res.message, Snackbar.LENGTH_LONG).show()
                    }
                }
            }
            .show()
    }

    private fun showMilestoneDialog(
        context: Context,
        anchor: LinearLayout,
        scope: LifecycleCoroutineScope,
        issueId: Int,
        onDone: () -> Unit
    ) {
        val codes = listOf(
            "under_verification",
            "inspection_scheduled",
            "inspection_completed",
            "work_started",
            "work_in_progress",
            "awaiting_citizen_confirmation"
        )
        val spinner = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, codes.map { it.replace('_', ' ') })
        }
        val etNotes = EditText(context).apply { hint = "Milestone notes (optional)" }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
            addView(spinner)
            addView(etNotes)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle("Record Lifecycle Milestone")
            .setView(box)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton("Save") { _, _ ->
                val code = codes[spinner.selectedItemPosition]
                scope.launch {
                    when (val res = v4Repo.recordIssueMilestone(issueId, code, etNotes.text?.toString()?.trim())) {
                        is ApiResult.Success -> onDone()
                        is ApiResult.Error -> Snackbar.make(anchor, res.message, Snackbar.LENGTH_LONG).show()
                    }
                }
            }
            .show()
    }

    private fun showInspectionDialog(
        context: Context,
        anchor: LinearLayout,
        scope: LifecycleCoroutineScope,
        issueId: Int,
        onDone: () -> Unit
    ) {
        val outcomes = listOf("scheduled", "completed")
        val recs = listOf("recommend_verify", "needs_more_info", "recommend_reject")
        val spOutcome = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, outcomes)
        }
        val spRec = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, recs.map { it.replace('_', ' ') })
        }
        val etNotes = EditText(context).apply { hint = "Officer field inspection observations" }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
            addView(spOutcome)
            addView(spRec)
            addView(etNotes)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle("Log Field Inspection")
            .setView(box)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton("Save Inspection") { _, _ ->
                scope.launch {
                    when (val res = v4Repo.saveInspection(
                        issueId = issueId,
                        outcome = outcomes[spOutcome.selectedItemPosition],
                        recommendation = recs[spRec.selectedItemPosition],
                        notes = etNotes.text?.toString()?.trim()
                    )) {
                        is ApiResult.Success -> onDone()
                        is ApiResult.Error -> Snackbar.make(anchor, res.message, Snackbar.LENGTH_LONG).show()
                    }
                }
            }
            .show()
    }

    private fun showCitizenAppealDialog(
        context: Context,
        anchor: LinearLayout,
        scope: LifecycleCoroutineScope,
        issueId: Int,
        onDone: () -> Unit
    ) {
        val et = EditText(context).apply {
            hint = "Provide clarification or appeal reason (min 5 chars)"
            setPadding(48, 24, 48, 16)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle("Verification Appeal / Info Submission")
            .setView(et)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton("Submit") { _, _ ->
                val msg = et.text?.toString()?.trim().orEmpty()
                if (msg.length < 5) {
                    Snackbar.make(anchor, "Please enter at least 5 characters.", Snackbar.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                scope.launch {
                    when (val res = v4Repo.submitVerificationRequestOrAppeal(issueId, msg)) {
                        is ApiResult.Success -> {
                            Snackbar.make(anchor, "Appeal submitted for review.", Snackbar.LENGTH_LONG).show()
                            onDone()
                        }
                        is ApiResult.Error -> Snackbar.make(anchor, res.message, Snackbar.LENGTH_LONG).show()
                    }
                }
            }
            .show()
    }

    private fun renderCitizenFraudStatusCard(
        context: Context,
        container: LinearLayout,
        scope: LifecycleCoroutineScope,
        issueId: Int,
        summary: CitizenFraudVerificationSummary,
        onChanged: () -> Unit
    ) {
        val statusLabel = summary.verificationStatus.replace('_', ' ').uppercase(Locale.US)
        val title = "Evidence Verification: $statusLabel"
        val rawGuidance = summary.guidanceMessage
        val lower = rawGuidance.lowercase(Locale.US)
        val body = if (
            rawGuidance.isBlank() ||
            lower.contains("gemini") ||
            lower.contains("quota") ||
            lower.contains("429") ||
            lower.contains("resource_exhausted") ||
            lower.contains("api_key")
        ) {
            "Your complaint has been submitted for standard verification."
        } else {
            rawGuidance
        }
        val bgColor = if (summary.requiresAdditionalVerification) R.color.civic_warning_bg else R.color.civic_surface
        val actions = listOf(
            "Clarify Description / Location" to {
                showClarifyEvidenceDialog(context, container, scope, issueId, onChanged)
            }
        )
        container.addView(buildCard(context, title, body, actions, bgColor))
    }

    private fun showClarifyEvidenceDialog(
        context: Context,
        container: LinearLayout,
        scope: LifecycleCoroutineScope,
        issueId: Int,
        onChanged: () -> Unit
    ) {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val etDesc = EditText(context).apply { hint = "Updated description / details (optional)" }
        val etAddr = EditText(context).apply { hint = "Corrected address / landmark (optional)" }
        box.addView(etDesc)
        box.addView(etAddr)

        MaterialAlertDialogBuilder(context)
            .setTitle("Clarify Complaint Evidence")
            .setView(box)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton("Submit Clarification") { _, _ ->
                val d = etDesc.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                val a = etAddr.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                if (d == null && a == null) {
                    Snackbar.make(container, "Enter an updated description or address first.", Snackbar.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                scope.launch {
                    when (val res = v4Repo.submitEvidenceClarification(issueId, d, a)) {
                        is ApiResult.Success -> {
                            Snackbar.make(container, res.data.guidanceMessage.ifBlank { "Clarification saved." }, Snackbar.LENGTH_LONG).show()
                            onChanged()
                        }
                        is ApiResult.Error -> Snackbar.make(container, res.message, Snackbar.LENGTH_LONG).show()
                    }
                }
            }
            .show()
    }

    private fun renderAdminFraudVerificationCard(
        context: Context,
        container: LinearLayout,
        scope: LifecycleCoroutineScope,
        issueId: Int,
        canDecide: Boolean,
        item: AdminFraudAssessmentItem,
        onChanged: () -> Unit
    ) {
        val completenessTag = if (item.isAssessmentComplete == false ||
            (item.assessmentCompleteness?.startsWith("incomplete") == true)
        ) {
            " • INCOMPLETE ASSESSMENT"
        } else {
            ""
        }
        val title = "Fraud Risk Verification: ${String.format(Locale.US, "%.1f", item.riskScore)}/100 (${item.riskClassification.uppercase(Locale.US)}$completenessTag) • ${item.verificationStatus.replace('_', ' ').uppercase(Locale.US)}"
        val aiStatusRaw = item.aiVerificationStatus
            ?: item.factorScores["ai_image_description_inconsistency"]?.verificationStatus
            ?: item.factorScores["ai_image_description_inconsistency"]?.status
            ?: "ai_unavailable"
        val aiStatusLabel = when (aiStatusRaw.lowercase(Locale.US)) {
            "verified", "consistent", "partially_consistent", "contradictory" -> "VERIFIED"
            "quota_exceeded" -> "QUOTA EXCEEDED"
            "missing_evidence" -> "MISSING EVIDENCE"
            else -> "AI UNAVAILABLE"
        }
        val body = buildString {
            append("AI Verification: $aiStatusLabel")
            item.aiVerificationMessage?.takeIf { it.isNotBlank() }?.let {
                append("\n$it")
            }
            append("\nCoverage: ${String.format(Locale.US, "%.0f%%", item.evidenceCoveragePercent)}")
            if (item.isAiOverridden) append(" • AI Overridden by Admin")
            append("\nReported GPS: ${item.latitude}, ${item.longitude}")
            if (item.exifPresent && item.exifLatitude != null && item.exifLongitude != null) {
                append("\nImage EXIF GPS: ${item.exifLatitude}, ${item.exifLongitude}")
            } else {
                append("\nImage EXIF GPS: Unavailable (not treated as fraud)")
            }
            if (item.factorScores.isNotEmpty()) {
                append("\n\nRisk Factors:")
                item.factorScores.forEach { (key, detail) ->
                    val scoreTxt = if (detail.available) "${detail.score?.toInt() ?: 0}/100" else "Not Evaluated"
                    append("\n• ${key.replace('_', ' ')} (w=${detail.weight}%): $scoreTxt — ${detail.explanation}")
                }
            }
            item.adminDecisionReason?.takeIf { it.isNotBlank() }?.let {
                append("\n\nAdmin Decision Note: $it")
            }
            if (item.history.isNotEmpty()) {
                append("\n\nRecent Verification History:")
                item.history.take(3).forEach { h ->
                    append("\n• ${h.actionType} (${h.newStatus ?: ""})${h.reason?.let { r -> ": $r" } ?: ""}")
                }
            }
        }
        val actions = if (canDecide) {
            listOf(
                "Mark as Genuine" to { showFraudDecisionDialog(context, container, scope, issueId, "mark_genuine", false, onChanged) },
                "Request Additional Evidence" to { showFraudDecisionDialog(context, container, scope, issueId, "request_additional_evidence", false, onChanged) },
                "Mark as Fraudulent" to { showFraudDecisionDialog(context, container, scope, issueId, "mark_fraudulent", true, onChanged) },
                "Re-Evaluate AI / Review Again" to {
                    scope.launch {
                        when (val r = v4Repo.decideAdminFraud(issueId, "review_again", "Admin requested AI and fraud re-evaluation")) {
                            is ApiResult.Success -> onChanged()
                            is ApiResult.Error -> Snackbar.make(container, r.message, Snackbar.LENGTH_LONG).show()
                        }
                    }
                    Unit
                },
                "Override AI Decision" to { showFraudDecisionDialog(context, container, scope, issueId, "override_ai_decision", true, onChanged) }
            )
        } else emptyList()

        val bg = when (item.riskClassification.lowercase(Locale.US)) {
            "critical", "high" -> R.color.civic_error_bg
            "medium" -> R.color.civic_warning_bg
            else -> R.color.civic_surface
        }
        container.addView(buildCard(context, title, body, actions, bg))
    }

    private fun showFraudDecisionDialog(
        context: Context,
        container: LinearLayout,
        scope: LifecycleCoroutineScope,
        issueId: Int,
        action: String,
        requireReason: Boolean,
        onChanged: () -> Unit
    ) {
        val input = EditText(context).apply {
            hint = if (requireReason) "Mandatory administrator reason (min 5 chars)" else "Optional note for citizen / audit log"
            setPadding(48, 24, 48, 12)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle("Confirm ${action.replace('_', ' ').uppercase(Locale.US)}")
            .setView(input)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton("Confirm") { _, _ ->
                val reason = input.text?.toString()?.trim().orEmpty()
                if (requireReason && reason.length < 5) {
                    Snackbar.make(container, "A reason of at least 5 characters is required.", Snackbar.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                scope.launch {
                    when (val res = v4Repo.decideAdminFraud(issueId, action, reason.ifBlank { null })) {
                        is ApiResult.Success -> onChanged()
                        is ApiResult.Error -> Snackbar.make(container, res.message, Snackbar.LENGTH_LONG).show()
                    }
                }
            }
            .show()
    }

    fun buildCard(
        context: Context,
        title: String,
        body: String,
        actions: List<Pair<String, () -> Unit>> = emptyList(),
        bgColorRes: Int = R.color.civic_surface
    ): MaterialCardView {
        val d = context.resources.displayMetrics.density
        val pad = (14 * d).toInt()
        return MaterialCardView(context).apply {
            radius = 12f * d
            cardElevation = 0f
            setCardBackgroundColor(ContextCompat.getColor(context, bgColorRes))
            strokeColor = ContextCompat.getColor(context, R.color.civic_outline)
            strokeWidth = (1 * d).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * d).toInt() }
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad, pad, pad)
                addView(TextView(context).apply {
                    text = title
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(context, R.color.civic_navy))
                })
                addView(TextView(context).apply {
                    text = body
                    textSize = 13f
                    setPadding(0, (6 * d).toInt(), 0, 0)
                    setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                })
                if (actions.isNotEmpty()) {
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(0, (8 * d).toInt(), 0, 0)
                    }
                    actions.forEach { (label, handler) ->
                        row.addView(MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                            text = label
                            textSize = 12f
                            setOnClickListener { handler() }
                        })
                    }
                    addView(row)
                }
            })
        }
    }
}
