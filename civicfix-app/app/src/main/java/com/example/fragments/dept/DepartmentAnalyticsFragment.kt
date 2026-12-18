package com.example.fragments.dept

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.example.R
import com.example.databinding.FragmentDepartmentAnalyticsBinding
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.repositories.DepartmentAdminRepository
import com.example.repositories.V3CivicRepository
import com.example.utils.DateFormatter
import com.example.utils.V4IssueGovernanceHelper
import com.example.utils.EdgeToEdgeHelper
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.Locale

class DepartmentAnalyticsFragment : Fragment() {

    private var _binding: FragmentDepartmentAnalyticsBinding? = null
    private val binding get() = _binding!!

    private val repo = DepartmentAdminRepository()
    private val v3Repo = V3CivicRepository()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentDepartmentAnalyticsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        EdgeToEdgeHelper.applySystemBarsPadding(binding.headerDeptAnalytics, applyTop = true, applyBottom = false)
        binding.swipeDeptAnalytics.setOnRefreshListener { refreshData() }
        refreshData()
    }

    fun refreshData() {
        if (!isAdded || _binding == null) return
        binding.swipeDeptAnalytics.isRefreshing = true
        val deptId = ApiClient.getSessionManager().getCachedUser()?.departmentId
        viewLifecycleOwner.lifecycleScope.launch {
            coroutineScope {
                val analyticsDef = async { repo.getAnalytics() }
                val logsDef = async { repo.getAuditLogs(page = 1, limit = 25) }
                val slaDef = async { v3Repo.getSlaOverview(departmentId = deptId) }
                val wardsDef = async { v3Repo.getWardsDashboard(departmentId = deptId) }

                val analyticsRes = analyticsDef.await()
                val logsRes = logsDef.await()
                val slaRes = slaDef.await()
                val wardsRes = wardsDef.await()

                val b = _binding ?: return@coroutineScope
                b.swipeDeptAnalytics.isRefreshing = false

                V4IssueGovernanceHelper.loadAndRenderDashboardInsights(
                    context = requireContext(),
                    container = b.layoutDeptAiInsightsContainer,
                    scope = viewLifecycleOwner.lifecycleScope,
                    departmentId = deptId
                )

                when (analyticsRes) {
                    is ApiResult.Success -> {
                        val m = analyticsRes.data
                        b.tvDeptAnalyticsMetrics.text = buildString {
                            append("Department: ${m.effectiveName}\n")
                            append("Total Issues: ${m.effectiveTotal} • Resolved: ${m.resolvedCount} (${String.format(Locale.US, "%.1f%%", m.effectiveResolutionRate ?: 0.0)})\n")
                            append("SLA Compliance: ${String.format(Locale.US, "%.1f%%", m.slaCompliancePercent ?: 0.0)}\n")
                            m.effectiveAvgHours?.let {
                                append("Avg Resolution Time: ${String.format(Locale.US, "%.1f hrs", it)}\n")
                            }
                            append("Overdue: ${m.overdueCount} • Escalated: ${m.escalatedCount}\n")
                            append("Avg Rating: ${m.effectiveAvgRating?.let { String.format(Locale.US, "%.2f / 5 ★", it) } ?: "N/A"}")
                        }
                    }
                    is ApiResult.Error -> {
                        b.tvDeptAnalyticsMetrics.text = analyticsRes.message
                    }
                }

                when (slaRes) {
                    is ApiResult.Success -> {
                        val s = slaRes.data
                        b.tvDeptSlaOverview.text = buildString {
                            append("Monitored: ${s.effectiveTotal} • On Track: ${s.onTrack}\n")
                            append("At Risk: ${s.effectiveAtRisk} • Breached: ${s.effectiveBreached}\n")
                            append("Resolved within SLA: ${s.resolvedWithinSla} • Escalations: ${s.escalationsTriggered}")
                            s.slaCompliancePercent?.let {
                                append(String.format(Locale.US, "\nCompliance Rate: %.1f%%", it))
                            }
                        }
                    }
                    is ApiResult.Error -> {
                        b.tvDeptSlaOverview.text = "SLA overview unavailable: ${slaRes.message}"
                    }
                }

                b.layoutDeptWards.removeAllViews()
                when (wardsRes) {
                    is ApiResult.Success -> {
                        val wards = wardsRes.data.effectiveWards
                        if (wards.isEmpty()) {
                            b.layoutDeptWards.addView(
                                buildLogCard(wardsRes.data.message ?: getString(R.string.v3_transparency_no_wards))
                            )
                        } else {
                            wards.forEach { w ->
                                val row = buildString {
                                    append("${w.effectiveName}")
                                    w.wardNumber?.takeIf { it.isNotBlank() }?.let { append(" (Ward $it)") }
                                    append("\nTotal: ${w.effectiveTotal} • Open: ${w.effectiveOpen} • Resolved: ${w.resolvedIssues} • Overdue: ${w.overdueIssues}")
                                    w.slaCompliancePercent?.let {
                                        append(String.format(Locale.US, " • SLA: %.1f%%", it))
                                    }
                                }
                                b.layoutDeptWards.addView(buildLogCard(row))
                            }
                        }
                    }
                    is ApiResult.Error -> {
                        b.layoutDeptWards.addView(buildLogCard("Ward breakdown unavailable: ${wardsRes.message}"))
                    }
                }

                b.layoutDeptAuditLogs.removeAllViews()
                if (logsRes is ApiResult.Success && logsRes.data.items.isNotEmpty()) {
                    logsRes.data.items.forEach { log ->
                        val text = buildString {
                            append("#${log.sequenceNo ?: log.id} • ${log.action} (${log.targetType ?: "system"})\n")
                            append("By ${log.actorName ?: log.actorRole ?: "User"} • ${DateFormatter.formatDateTime(log.createdAt)}")
                            log.entryHash?.take(14)?.let { append("\nHash: $it…") }
                        }
                        b.layoutDeptAuditLogs.addView(buildLogCard(text))
                    }
                } else {
                    b.layoutDeptAuditLogs.addView(buildLogCard("No department audit entries recorded yet."))
                }
            }
        }
    }

    private fun buildLogCard(text: String): MaterialCardView {
        val ctx = requireContext()
        val d = resources.displayMetrics.density
        return MaterialCardView(ctx).apply {
            radius = 10f * d
            cardElevation = 0f
            setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.civic_surface))
            strokeColor = ContextCompat.getColor(ctx, R.color.civic_outline)
            strokeWidth = (1 * d).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * d).toInt() }
            addView(TextView(ctx).apply {
                this.text = text
                textSize = 12f
                setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                val p = (12 * d).toInt()
                setPadding(p, p, p, p)
            })
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
