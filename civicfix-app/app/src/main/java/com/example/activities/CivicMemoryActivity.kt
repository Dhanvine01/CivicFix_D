package com.example.activities

import android.content.Context
import android.content.Intent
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
import com.example.databinding.ActivityCivicMemoryBinding
import com.example.models.PredictiveHotspotItem
import com.example.network.ApiResult
import com.example.network.SessionExpiryBus
import com.example.repositories.MapAndMemoryRepository
import com.example.repositories.V3CivicRepository
import com.example.repositories.V4EnhancementsRepository
import com.example.utils.EdgeToEdgeHelper
import com.google.android.material.card.MaterialCardView
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.Locale

class CivicMemoryActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCivicMemoryBinding
    private val repo = MapAndMemoryRepository()
    private val v3Repo = V3CivicRepository()
    private val v4Repo = V4EnhancementsRepository()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        binding = ActivityCivicMemoryBinding.inflate(layoutInflater)
        setContentView(binding.root)

        EdgeToEdgeHelper.applySystemBarsPadding(binding.headerCivicMemory, applyTop = true, applyBottom = false)
        EdgeToEdgeHelper.applySystemBarsPadding(binding.layoutMemoryBody, applyTop = false, applyBottom = true)

        binding.btnMemoryBack.setOnClickListener { finish() }
        binding.btnMemorySearch.setOnClickListener {
            loadOverview(binding.etMemorySearch.text?.toString()?.trim())
        }

        val initialLocality = intent.getStringExtra(EXTRA_LOCALITY)
        if (!initialLocality.isNullOrBlank()) {
            binding.etMemorySearch.setText(initialLocality)
            loadLocalityDetail(initialLocality)
        }
        observeSessionExpiry()
        loadOverview(initialLocality)
    }

    private fun observeSessionExpiry() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                SessionExpiryBus.sessionExpired.collect {
                    startActivity(
                        RoleRouter.createLoginIntent(
                            this@CivicMemoryActivity,
                            sessionExpired = true,
                            revokedReason = SessionExpiryBus.consumeReason()
                        )
                    )
                    finish()
                }
            }
        }
    }

    private fun loadOverview(search: String?) {
        binding.progressMemory.isVisible = true
        binding.layoutPredictiveHotspots.removeAllViews()
        binding.layoutPredictiveHotspots.addView(buildCard(getString(R.string.v3_predictive_loading), null))

        lifecycleScope.launch {
            coroutineScope {
                val locDef = async { repo.getLocalities(search?.takeIf { it.isNotEmpty() }) }
                val recDef = async { repo.getRecurringClusters() }
                val predDef = async { v3Repo.getPredictiveHotspots() }

                val locRes = locDef.await()
                val recRes = recDef.await()
                val predRes = predDef.await()
                binding.progressMemory.isVisible = false

                binding.layoutLocalitiesList.removeAllViews()
                if (locRes is ApiResult.Success && locRes.data.items.isNotEmpty()) {
                    locRes.data.items.forEach { loc ->
                        val text = "${loc.locality}\n${loc.effectiveTotal} total • ${loc.activeComplaints} active • ${loc.resolvedComplaints} resolved • ${loc.escalatedComplaints} escalated"
                        binding.layoutLocalitiesList.addView(
                            buildCard(text) { loadLocalityDetail(loc.locality) }
                        )
                    }
                } else {
                    binding.layoutLocalitiesList.addView(buildCard(getString(R.string.memory_empty), null))
                }

                binding.layoutRecurringClusters.removeAllViews()
                binding.layoutRecurringClusters.addView(
                    buildCard(getString(R.string.memory_predictive_note), null)
                )
                val clusters = (recRes as? ApiResult.Success)?.data?.effectiveClusters.orEmpty()
                if (clusters.isNotEmpty()) {
                    clusters.forEach { cluster ->
                        val text = "${cluster.locality ?: "Area"} • ${cluster.categoryName ?: "Category"}\n${cluster.effectiveCount} recurring complaints • Reopened: ${cluster.reopenTotal}"
                        binding.layoutRecurringClusters.addView(
                            buildCard(text) {
                                cluster.locality?.takeIf { it.isNotBlank() }?.let { loadLocalityDetail(it) }
                            }
                        )
                    }
                } else {
                    binding.layoutRecurringClusters.addView(buildCard("No recurring clusters detected yet.", null))
                }

                renderPredictiveHotspots(predRes)
            }
        }
    }

    private fun renderPredictiveHotspots(result: ApiResult<com.example.models.PredictiveHotspotsData>) {
        binding.layoutPredictiveHotspots.removeAllViews()
        when (result) {
            is ApiResult.Success -> {
                val data = result.data
                data.disclaimer?.takeIf { it.isNotBlank() }?.let {
                    binding.tvPredictiveDisclaimer.text = it
                }
                val predictions = data.effectivePredictions
                if (!data.sufficientData || predictions.isEmpty()) {
                    val emptyMsg = data.message?.takeIf { it.isNotBlank() }
                        ?: getString(R.string.v3_predictive_insufficient_data)
                    binding.layoutPredictiveHotspots.addView(buildCard(emptyMsg, null))
                    return
                }
                predictions.forEach { hotspot ->
                    binding.layoutPredictiveHotspots.addView(buildPredictiveCard(hotspot))
                }
            }
            is ApiResult.Error -> {
                binding.layoutPredictiveHotspots.addView(
                    buildCard("Predictive risk advisories unavailable: ${result.message}", null)
                )
            }
        }
    }

    private fun buildPredictiveCard(item: PredictiveHotspotItem): MaterialCardView {
        val d = resources.displayMetrics.density
        val riskLevel = item.riskLevel.uppercase(Locale.US)
        val borderColorRes = when {
            riskLevel.contains("HIGH") || riskLevel.contains("CRITICAL") -> R.color.status_escalated_border
            riskLevel.contains("MEDIUM") -> R.color.status_pending_fg
            else -> R.color.civic_teal
        }
        val bgColorRes = when {
            riskLevel.contains("HIGH") || riskLevel.contains("CRITICAL") -> R.color.civic_error_bg
            riskLevel.contains("MEDIUM") -> R.color.civic_warning_bg
            else -> R.color.civic_surface
        }

        val summary = buildString {
            append("[PREDICTION • $riskLevel RISK] ${item.effectiveAreaName}")
            item.categoryName?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
            append("\nRisk Score: ${String.format(Locale.US, "%.0f", item.riskScore)}")
            item.historicalCount?.let { append(" • Historical: $it") }
            item.recentCount?.let { append(" • Recent: $it") }
            item.predictedIssueCount?.let { append(" • Est. Upcoming: $it") }
            item.explanation?.takeIf { it.isNotBlank() }?.let { append("\n$it") }
            item.recommendedAction?.takeIf { it.isNotBlank() }?.let { append("\nSuggested Action: $it") }
        }

        return MaterialCardView(this).apply {
            radius = 12f * d
            cardElevation = 0f
            setCardBackgroundColor(ContextCompat.getColor(this@CivicMemoryActivity, bgColorRes))
            strokeColor = ContextCompat.getColor(this@CivicMemoryActivity, borderColorRes)
            strokeWidth = (1.5f * d).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * d).toInt() }
            if (!item.locality.isNullOrBlank()) {
                isClickable = true
                setOnClickListener { loadLocalityDetail(item.locality) }
            }
            addView(TextView(this@CivicMemoryActivity).apply {
                text = summary
                textSize = 13f
                setTextColor(ContextCompat.getColor(this@CivicMemoryActivity, R.color.text_primary))
                val p = (14 * d).toInt()
                setPadding(p, p, p, p)
            })
        }
    }

    private fun loadLocalityDetail(locality: String) {
        binding.progressMemory.isVisible = true
        lifecycleScope.launch {
            coroutineScope {
                val memDef = async { repo.getLocalityMemory(locality) }
                val intelDef = async { v4Repo.getLocalityIntelligence(locality) }
                val res = memDef.await()
                val intelRes = intelDef.await()

                when (res) {
                    is ApiResult.Success -> {
                        binding.progressMemory.isVisible = false
                        val mem = res.data
                        binding.layoutLocalityDetailSection.isVisible = true
                        binding.tvLocalityDetailTitle.text = "LOCALITY MEMORY: ${mem.locality.uppercase()}"
                        binding.layoutLocalityDetailCards.removeAllViews()

                        val s = mem.summary
                        val trend = (mem.trendDirection ?: s?.trendDirection ?: "stable").uppercase()
                        val summaryText = buildString {
                            if (s != null) {
                                append("Total Issues: ${s.totalComplaints} • Resolved: ${s.resolvedComplaints} (${String.format(Locale.US, "%.0f%%", s.resolutionRatePercent ?: 0.0)})\n")
                                append("Active: ${s.activeComplaints} • Escalated: ${s.escalatedComplaints} • Reopened: ${s.reopenedComplaints}\n")
                                append("Trend: $trend")
                                s.avgResolutionHours?.let {
                                    append(" • Avg Resolution: ${String.format(Locale.US, "%.1f", it)} hrs")
                                }
                            }
                            if (mem.frequentlyAffectedCategories.isNotEmpty()) {
                                append("\nTop Categories: ")
                                append(mem.frequentlyAffectedCategories.take(4).joinToString { "${it.effectiveName} (${it.effectiveCount})" })
                            }
                            if (mem.monthlyFrequency.isNotEmpty()) {
                                append("\nMonthly Volume: ")
                                append(mem.monthlyFrequency.takeLast(6).joinToString { "${it.month}: ${it.effectiveCount}" })
                            }
                        }
                        binding.layoutLocalityDetailCards.addView(buildCard(summaryText, null))

                        if (intelRes is ApiResult.Success) {
                            val intel = intelRes.data
                            val intelText = buildString {
                                append("Locality Intelligence (Historical Facts)\n")
                                intel.historicalFacts?.trends?.let { t ->
                                    append("Last 30d: ${t.last30d} • Prev 30d: ${t.prev30d}\n")
                                }
                                intel.historicalFacts?.attentionAreas?.takeIf { it.isNotEmpty() }?.let { areas ->
                                    append("Attention Areas: ${areas.joinToString { "${it.locality} (${it.openHighPriority} high-priority)" }}\n")
                                }
                                intel.predictiveEstimates?.recommendations?.take(2)?.takeIf { it.isNotEmpty() }?.let { recs ->
                                    append("\nMaintenance Estimates (Advisory Only):\n")
                                    recs.forEach { r ->
                                        append("• [${r.riskLevel}] ${r.affectedCategory}: ${r.recommendedInspection}\n")
                                    }
                                }
                                intel.privacyNote?.takeIf { it.isNotBlank() }?.let { append("\n$it") }
                            }
                            binding.layoutLocalityDetailCards.addView(buildCard(intelText.trim(), null))
                        }

                        mem.previousComplaints.take(5).forEach { issue ->
                            val row = "${issue.complaintReference} • ${issue.title}\nStatus: ${issue.status} • ${issue.categoryName.orEmpty()}"
                            binding.layoutLocalityDetailCards.addView(
                                buildCard(row) {
                                    startActivity(FeedIssueDetailActivity.createIntent(this@CivicMemoryActivity, issue.id))
                                }
                            )
                        }
                    }
                    is ApiResult.Error -> {
                        binding.progressMemory.isVisible = false
                        Snackbar.make(binding.root, res.message, Snackbar.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun buildCard(body: String, onClick: (() -> Unit)?): MaterialCardView {
        val d = resources.displayMetrics.density
        return MaterialCardView(this).apply {
            radius = 12f * d
            cardElevation = 0f
            setCardBackgroundColor(ContextCompat.getColor(this@CivicMemoryActivity, R.color.civic_surface))
            strokeColor = ContextCompat.getColor(this@CivicMemoryActivity, R.color.civic_outline)
            strokeWidth = (1 * d).toInt()
            isClickable = onClick != null
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * d).toInt() }
            if (onClick != null) setOnClickListener { onClick() }
            addView(TextView(this@CivicMemoryActivity).apply {
                text = body
                textSize = 13f
                setTextColor(ContextCompat.getColor(this@CivicMemoryActivity, R.color.text_primary))
                val p = (14 * d).toInt()
                setPadding(p, p, p, p)
            })
        }
    }

    companion object {
        private const val EXTRA_LOCALITY = "extra_locality"

        fun createIntent(context: Context, locality: String? = null): Intent {
            return Intent(context, CivicMemoryActivity::class.java).apply {
                if (!locality.isNullOrBlank()) putExtra(EXTRA_LOCALITY, locality)
            }
        }
    }
}
