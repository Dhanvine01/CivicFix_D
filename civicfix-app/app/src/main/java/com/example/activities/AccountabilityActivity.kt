package com.example.activities

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.databinding.ActivityAccountabilityBinding
import com.example.models.AccountabilityData
import com.example.models.DepartmentRatingSummary
import com.example.models.FeedbackItem
import com.example.models.Issue
import com.example.models.LocalityItem
import com.example.models.TransparencySummaryData
import com.example.models.WardDashboardData
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.SessionExpiryBus
import com.example.repositories.FeedbackRepository
import com.example.repositories.MapAndMemoryRepository
import com.example.repositories.V3CivicRepository
import com.example.utils.DateFormatter
import com.example.utils.EdgeToEdgeHelper
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Features 10, 19 & 20: Public Accountability, Ward Governance & Municipal Transparency Portal.
 * Consumes GET /api/analytics/accountability, GET /api/feedback/departments,
 * GET /api/localities, GET /api/transparency/summary, GET /api/transparency/issues,
 * GET /api/wards/dashboard, and (when authenticated) GET /api/feedback/my.
 */
class AccountabilityActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAccountabilityBinding
    private val repository = FeedbackRepository()
    private val mapAndMemoryRepository = MapAndMemoryRepository()
    private val v3Repo = V3CivicRepository()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityAccountabilityBinding.inflate(layoutInflater)
        setContentView(binding.root)

        EdgeToEdgeHelper.applySystemBarsPadding(
            binding.headerAccountability,
            applyTop = true,
            applyBottom = false
        )
        EdgeToEdgeHelper.applySystemBarsPadding(
            binding.layoutAccountabilityBody,
            applyTop = false,
            applyBottom = true
        )

        binding.btnAccountabilityBack.setOnClickListener { finish() }
        binding.btnAccountabilityRefresh.setOnClickListener { loadAll() }

        observeSessionExpiry()
        loadAll()
    }

    private fun observeSessionExpiry() {
        if (!ApiClient.getSessionManager().isLoggedIn()) return

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                SessionExpiryBus.sessionExpired.collect {
                    startActivity(
                        RoleRouter.createLoginIntent(
                            this@AccountabilityActivity,
                            sessionExpired = true,
                            revokedReason = SessionExpiryBus.consumeReason()
                        )
                    )
                    finish()
                }
            }
        }
    }

    private fun loadAll() {
        binding.progressAccountability.isVisible = true
        binding.tvAccountabilityError.isVisible = false

        val isLoggedIn = ApiClient.getSessionManager().isLoggedIn()
        binding.tvMyFeedbackSectionLabel.isVisible = isLoggedIn
        binding.layoutMyFeedback.isVisible = isLoggedIn

        lifecycleScope.launch {
            val accDeferred = async { repository.getPublicAccountability() }
            val deptDeferred = async { repository.getDepartmentRatings() }
            val localitiesDeferred = async { mapAndMemoryRepository.getLocalities(limit = 10) }
            val transparencySummaryDeferred = async { v3Repo.getTransparencySummary() }
            val transparencyIssuesDeferred = async { v3Repo.getTransparencyIssues(page = 1, limit = 10) }
            val wardsDeferred = async { v3Repo.getWardsDashboard() }
            val myDeferred = if (isLoggedIn) {
                async { repository.getMyFeedback(limit = 20) }
            } else {
                null
            }

            val accRes = accDeferred.await()
            val deptRes = deptDeferred.await()
            val localitiesRes = localitiesDeferred.await()
            val transparencySummaryRes = transparencySummaryDeferred.await()
            val transparencyIssuesRes = transparencyIssuesDeferred.await()
            val wardsRes = wardsDeferred.await()
            val myRes = myDeferred?.await()

            binding.progressAccountability.isVisible = false

            val tSummary = (transparencySummaryRes as? ApiResult.Success)?.data
            tSummary?.privacyNotice?.takeIf { it.isNotBlank() }?.let {
                binding.tvTransparencyPrivacyNote.text = it
            }

            when (accRes) {
                is ApiResult.Success -> renderSummary(accRes.data, tSummary)
                is ApiResult.Error -> {
                    if (tSummary != null) {
                        renderTransparencyOnlySummary(tSummary)
                    } else {
                        binding.tvAccountabilityError.isVisible = true
                        binding.tvAccountabilityError.text = accRes.message
                    }
                }
            }

            val deptList = when (deptRes) {
                is ApiResult.Success -> deptRes.data
                is ApiResult.Error -> (accRes as? ApiResult.Success)?.data?.effectiveDepartments.orEmpty()
            }
            renderDepartments(deptList)

            val localitiesList = when (localitiesRes) {
                is ApiResult.Success -> localitiesRes.data.items
                is ApiResult.Error -> emptyList()
            }
            renderPublicLocalities(localitiesList)

            renderWardDashboard(wardsRes)

            val publicIssues = when (transparencyIssuesRes) {
                is ApiResult.Success -> transparencyIssuesRes.data.items
                is ApiResult.Error -> emptyList()
            }
            renderRecentPublicIssues(publicIssues, (transparencyIssuesRes as? ApiResult.Error)?.message)

            if (isLoggedIn && myRes != null) {
                when (myRes) {
                    is ApiResult.Success -> renderMyFeedback(myRes.data)
                    is ApiResult.Error -> renderMyFeedback(emptyList())
                }
            }
        }
    }

    private fun renderSummary(data: AccountabilityData, transparency: TransparencySummaryData?) {
        binding.cardAccountabilitySummary.isVisible = true
        val sum = data.summary
        val total = sum?.totalComplaints ?: data.totalComplaints ?: transparency?.effectiveTotal ?: 0
        val resolved = sum?.resolvedComplaints ?: data.resolvedComplaints ?: transparency?.resolvedIssues ?: 0
        val reopened = sum?.reopenedComplaints ?: data.reopenedComplaints ?: 0
        val rate = sum?.resolutionRatePercent ?: data.resolutionRatePercent
            ?: transparency?.resolutionRatePercent
            ?: if (total > 0) (resolved * 100.0 / total) else 0.0
        val avgHrs = sum?.avgResolutionHours ?: data.avgResolutionHours ?: transparency?.avgResolutionHours ?: 0.0
        val avgRating = sum?.avgResolutionRating ?: transparency?.avgCitizenRating

        binding.tvAccountabilityMetrics.text = buildString {
            append(
                String.format(
                    Locale.US,
                    "Total Issues: %d  •  Resolved: %d (%.1f%%)",
                    total,
                    resolved,
                    rate
                )
            )
            append(
                String.format(
                    Locale.US,
                    "\nReopened Disputes: %d  •  Avg Turnaround: %.1f hrs",
                    reopened,
                    avgHrs
                )
            )
            transparency?.slaCompliancePercent?.let {
                append(String.format(Locale.US, "\nPublic SLA Compliance: %.1f%%", it))
            }
            transparency?.activeIssues?.let {
                append("  •  Active Public: $it")
            }
            transparency?.civicHealthScore?.let {
                append(String.format(Locale.US, "\nCivic Health Score: %.1f / 100", it))
            }
            avgRating?.let {
                append(String.format(Locale.US, "\nOverall Citizen Rating: ★ %.1f / 5.0", it))
            }
        }
    }

    private fun renderTransparencyOnlySummary(t: TransparencySummaryData) {
        binding.cardAccountabilitySummary.isVisible = true
        binding.tvAccountabilityMetrics.text = buildString {
            append("Public Issues: ${t.effectiveTotal}  •  Resolved: ${t.resolvedIssues ?: 0}")
            t.resolutionRatePercent?.let { append(String.format(Locale.US, " (%.1f%%)", it)) }
            t.slaCompliancePercent?.let { append(String.format(Locale.US, "\nSLA Compliance: %.1f%%", it)) }
            t.avgResolutionHours?.let { append(String.format(Locale.US, "  •  Avg Resolution: %.1f hrs", it)) }
        }
    }

    private fun renderWardDashboard(result: ApiResult<WardDashboardData>) {
        binding.layoutPublicWards.removeAllViews()
        val d = resources.displayMetrics.density
        when (result) {
            is ApiResult.Success -> {
                val data = result.data
                val wards = data.effectiveWards
                if (wards.isEmpty()) {
                    val tv = TextView(this).apply {
                        text = data.message?.takeIf { it.isNotBlank() }
                            ?: getString(R.string.v3_transparency_no_wards)
                        setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                        textSize = 13f
                    }
                    binding.layoutPublicWards.addView(tv)
                    return
                }
                wards.forEach { ward ->
                    val card = MaterialCardView(this).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = (8 * d).toInt() }
                        radius = 12 * d
                        strokeWidth = (1 * d).toInt()
                        strokeColor = ContextCompat.getColor(context, R.color.civic_outline_subtle)
                        setCardBackgroundColor(ContextCompat.getColor(context, R.color.civic_surface))
                    }
                    val inner = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        val p = (12 * d).toInt()
                        setPadding(p, p, p, p)
                    }
                    val headerText = buildString {
                        append(ward.effectiveName)
                        ward.wardNumber?.takeIf { it.isNotBlank() }?.let { append(" (Ward $it)") }
                        ward.zone?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
                    }
                    inner.addView(TextView(this).apply {
                        text = headerText
                        setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                        textSize = 14f
                        setTypeface(typeface, Typeface.BOLD)
                    })
                    val metricsText = buildString {
                        append("Total: ${ward.effectiveTotal} • Open: ${ward.effectiveOpen} • Resolved: ${ward.resolvedIssues}")
                        if (ward.overdueIssues > 0 || ward.escalatedIssues > 0) {
                            append(" • Overdue: ${ward.overdueIssues} • Escalated: ${ward.escalatedIssues}")
                        }
                        ward.slaCompliancePercent?.let {
                            append(String.format(Locale.US, "\nSLA Compliance: %.1f%%", it))
                        }
                        ward.civicHealthScore?.let {
                            append(String.format(Locale.US, " • Health: %.0f/100", it))
                        }
                        ward.avgResolutionHours?.let {
                            append(String.format(Locale.US, " • Avg Resolution: %.1f hrs", it))
                        }
                    }
                    inner.addView(TextView(this).apply {
                        text = metricsText
                        setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                        textSize = 12f
                        setPadding(0, (4 * d).toInt(), 0, 0)
                    })
                    card.addView(inner)
                    binding.layoutPublicWards.addView(card)
                }
            }
            is ApiResult.Error -> {
                binding.layoutPublicWards.addView(TextView(this).apply {
                    text = "Ward metrics unavailable: ${result.message}"
                    setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                    textSize = 13f
                })
            }
        }
    }

    private fun renderRecentPublicIssues(items: List<Issue>, errorMessage: String?) {
        binding.layoutRecentPublicIssues.removeAllViews()
        val d = resources.displayMetrics.density
        if (items.isEmpty()) {
            binding.layoutRecentPublicIssues.addView(TextView(this).apply {
                text = errorMessage ?: "No public issues published yet."
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 13f
            })
            return
        }
        items.forEach { issue ->
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (8 * d).toInt() }
                radius = 12 * d
                strokeWidth = (1 * d).toInt()
                strokeColor = ContextCompat.getColor(context, R.color.civic_outline_subtle)
                setCardBackgroundColor(ContextCompat.getColor(context, R.color.civic_surface))
                isClickable = issue.id > 0
                isFocusable = issue.id > 0
                setOnClickListener {
                    if (issue.id > 0) {
                        startActivity(FeedIssueDetailActivity.createIntent(this@AccountabilityActivity, issue.id))
                    }
                }
            }
            val inner = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val p = (12 * d).toInt()
                setPadding(p, p, p, p)
            }
            inner.addView(TextView(this).apply {
                text = "${issue.complaintReference} • ${issue.title}"
                setTextColor(ContextCompat.getColor(context, R.color.civic_navy))
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
            })
            val meta = listOfNotNull(
                issue.status,
                issue.categoryName?.takeIf { it.isNotBlank() },
                issue.jurisdictionName?.takeIf { it.isNotBlank() } ?: issue.locality?.takeIf { it.isNotBlank() }
            ).joinToString(" • ")
            inner.addView(TextView(this).apply {
                text = meta
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 12f
                setPadding(0, (4 * d).toInt(), 0, 0)
            })
            card.addView(inner)
            binding.layoutRecentPublicIssues.addView(card)
        }
    }

    private fun renderDepartments(items: List<DepartmentRatingSummary>) {
        binding.layoutDepartmentRatings.removeAllViews()
        val d = resources.displayMetrics.density
        if (items.isEmpty()) {
            val tv = TextView(this).apply {
                text = "No department feedback recorded yet."
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 13f
            }
            binding.layoutDepartmentRatings.addView(tv)
            return
        }

        items.forEach { dept ->
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (8 * d).toInt() }
                radius = 12 * d
                strokeWidth = (1 * d).toInt()
                strokeColor = ContextCompat.getColor(context, R.color.civic_outline_subtle)
                setCardBackgroundColor(ContextCompat.getColor(context, R.color.civic_surface))
            }
            val inner = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val p = (14 * d).toInt()
                setPadding(p, p, p, p)
            }
            val title = TextView(this).apply {
                text = dept.effectiveName
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                textSize = 15f
                setTypeface(typeface, Typeface.BOLD)
            }
            val ratingStr = dept.avgResolutionRating?.let {
                String.format(Locale.US, "★ %.1f / 5", it)
            } ?: "No ratings"
            val serviceStr = dept.avgServiceRating?.let {
                String.format(Locale.US, " • Service ★ %.1f", it)
            }.orEmpty()
            val sub = TextView(this).apply {
                text = "$ratingStr$serviceStr  (${dept.effectiveCount} citizen reviews)"
                setTextColor(ContextCompat.getColor(context, R.color.civic_teal_dark))
                textSize = 13f
                setPadding(0, (4 * d).toInt(), 0, 0)
            }
            inner.addView(title)
            inner.addView(sub)
            card.addView(inner)
            binding.layoutDepartmentRatings.addView(card)
        }
    }

    private fun renderPublicLocalities(items: List<LocalityItem>) {
        binding.layoutPublicLocalities.removeAllViews()
        val d = resources.displayMetrics.density
        if (items.isEmpty()) {
            val tv = TextView(this).apply {
                text = getString(R.string.transparency_no_localities)
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 13f
            }
            binding.layoutPublicLocalities.addView(tv)
            return
        }

        items.forEach { loc ->
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (8 * d).toInt() }
                radius = 12 * d
                strokeWidth = (1 * d).toInt()
                strokeColor = ContextCompat.getColor(context, R.color.civic_outline_subtle)
                setCardBackgroundColor(ContextCompat.getColor(context, R.color.civic_surface))
            }
            val inner = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val p = (12 * d).toInt()
                setPadding(p, p, p, p)
            }
            val title = TextView(this).apply {
                text = loc.locality
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
            }
            val sub = TextView(this).apply {
                text = String.format(
                    Locale.US,
                    "Total: %d • Resolved: %d • Active: %d • Escalated: %d",
                    loc.effectiveTotal,
                    loc.resolvedComplaints,
                    loc.activeComplaints,
                    loc.escalatedComplaints
                )
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 12f
                setPadding(0, (4 * d).toInt(), 0, 0)
            }
            inner.addView(title)
            inner.addView(sub)
            card.addView(inner)
            binding.layoutPublicLocalities.addView(card)
        }
    }

    private fun renderMyFeedback(items: List<FeedbackItem>) {
        binding.layoutMyFeedback.removeAllViews()
        val d = resources.displayMetrics.density
        if (items.isEmpty()) {
            val tv = TextView(this).apply {
                text = "You haven't submitted any resolution ratings yet."
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 13f
            }
            binding.layoutMyFeedback.addView(tv)
            return
        }

        items.forEach { fb ->
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (8 * d).toInt() }
                radius = 12 * d
                strokeWidth = (1 * d).toInt()
                strokeColor = ContextCompat.getColor(context, R.color.civic_outline_subtle)
                setCardBackgroundColor(ContextCompat.getColor(context, R.color.civic_surface))
                isClickable = fb.issueId > 0
                isFocusable = fb.issueId > 0
                setOnClickListener {
                    if (fb.issueId > 0) {
                        val intent = Intent(this@AccountabilityActivity, ComplaintDetailActivity::class.java)
                            .putExtra(ComplaintDetailActivity.EXTRA_ISSUE_ID, fb.issueId)
                        startActivity(intent)
                    }
                }
            }
            val inner = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val p = (12 * d).toInt()
                setPadding(p, p, p, p)
            }
            val title = TextView(this).apply {
                val ref = fb.complaintReference?.takeIf { it.isNotBlank() } ?: "#${fb.issueId}"
                text = "$ref • ★ ${fb.resolutionRating}/5"
                setTextColor(ContextCompat.getColor(context, R.color.civic_navy))
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
            }
            inner.addView(title)
            fb.feedbackComment?.takeIf { it.isNotBlank() }?.let { comment ->
                val body = TextView(this).apply {
                    text = comment
                    setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                    textSize = 13f
                    setPadding(0, (4 * d).toInt(), 0, 0)
                }
                inner.addView(body)
            }
            val dateTv = TextView(this).apply {
                text = DateFormatter.formatRelativeOrDate(fb.createdAt)
                setTextColor(ContextCompat.getColor(context, R.color.text_tertiary))
                textSize = 11f
                setPadding(0, (4 * d).toInt(), 0, 0)
            }
            inner.addView(dateTv)
            card.addView(inner)
            binding.layoutMyFeedback.addView(card)
        }
    }
}
