package com.example.activities

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.R
import com.example.databinding.ActivityGrievanceGuidanceBinding
import com.example.models.Department
import com.example.models.GuidanceArticle
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.safeApiCall
import com.example.repositories.V3CivicRepository
import com.example.utils.EdgeToEdgeHelper
import com.example.utils.LocaleHelper
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

class GrievanceGuidanceActivity : AppCompatActivity() {

    private lateinit var binding: ActivityGrievanceGuidanceBinding
    private val v3Repo = V3CivicRepository()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        binding = ActivityGrievanceGuidanceBinding.inflate(layoutInflater)
        setContentView(binding.root)

        EdgeToEdgeHelper.applySystemBarsPadding(binding.headerGuidance, applyTop = true, applyBottom = false)
        EdgeToEdgeHelper.applySystemBarsPadding(binding.layoutGuidanceDepartments, applyTop = false, applyBottom = true)

        binding.btnBack.setOnClickListener { finish() }

        updateLanguageButtonLabel()
        binding.btnGuidanceLanguage.setOnClickListener {
            showLanguageSelectionDialog()
        }

        loadGuidanceAndDepartments()
    }

    private fun updateLanguageButtonLabel() {
        val currentTag = ApiClient.getSessionManager().getAppLanguage()
        binding.btnGuidanceLanguage.text = LocaleHelper.getDisplayLabel(currentTag)
    }

    private fun showLanguageSelectionDialog() {
        val sessionManager = ApiClient.getSessionManager()
        val current = LocaleHelper.normalizeLanguageTag(sessionManager.getAppLanguage())
        val options = arrayOf(
            getString(R.string.language_option_english),
            getString(R.string.language_option_kannada)
        )
        val checkedIndex = if (current == LocaleHelper.LANG_KANNADA) 1 else 0

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.language_dialog_title)
            .setSingleChoiceItems(options, checkedIndex) { dialog, which ->
                val selectedTag = if (which == 1) LocaleHelper.LANG_KANNADA else LocaleHelper.LANG_ENGLISH
                sessionManager.saveAppLanguage(selectedTag)
                dialog.dismiss()
                LocaleHelper.applyLanguage(selectedTag)
            }
            .show()
    }

    private fun loadGuidanceAndDepartments() {
        binding.progressGuidanceDepts.visibility = View.VISIBLE
        binding.tvGuidanceDeptsStatus.visibility = View.VISIBLE
        binding.tvGuidanceDeptsStatus.text = getString(R.string.guidance_departments_loading)
        binding.layoutGuidanceDepartments.removeAllViews()
        binding.layoutLiveGuidanceArticles.removeAllViews()
        binding.tvLiveGuidanceStatus.visibility = View.GONE

        val appLang = LocaleHelper.normalizeLanguageTag(ApiClient.getSessionManager().getAppLanguage())

        lifecycleScope.launch {
            coroutineScope {
                val baseUrl = ApiClient.getSessionManager().getBaseUrl()
                val deptDef = async {
                    safeApiCall(baseUrl) {
                        ApiClient.getService().getDepartments(includeInactive = false)
                    }
                }
                val guideDef = async { v3Repo.getGuidanceArticles(lang = appLang) }

                val deptResult = deptDef.await()
                val guideResult = guideDef.await()
                binding.progressGuidanceDepts.visibility = View.GONE

                when (guideResult) {
                    is ApiResult.Success -> {
                        val articles = guideResult.data.filter { it.isPublished }
                        if (articles.isEmpty()) {
                            binding.tvLiveGuidanceStatus.visibility = View.VISIBLE
                            binding.tvLiveGuidanceStatus.text = "No additional guidance articles published yet."
                        } else {
                            binding.tvLiveGuidanceStatus.visibility = View.GONE
                            articles.forEach { article ->
                                binding.layoutLiveGuidanceArticles.addView(buildGuidanceArticleCard(article, appLang))
                            }
                        }
                    }
                    is ApiResult.Error -> {
                        binding.tvLiveGuidanceStatus.visibility = View.VISIBLE
                        binding.tvLiveGuidanceStatus.text = "Live guidance articles unavailable: ${guideResult.message}"
                    }
                }

                when (deptResult) {
                    is ApiResult.Success -> {
                        val departments = deptResult.data
                        if (departments.isEmpty()) {
                            binding.tvGuidanceDeptsStatus.visibility = View.VISIBLE
                            binding.tvGuidanceDeptsStatus.text = getString(R.string.guidance_departments_empty)
                        } else {
                            binding.tvGuidanceDeptsStatus.visibility = View.GONE
                            departments.forEach { dept ->
                                binding.layoutGuidanceDepartments.addView(buildDepartmentCard(dept))
                            }
                        }
                    }
                    is ApiResult.Error -> {
                        binding.tvGuidanceDeptsStatus.visibility = View.VISIBLE
                        binding.tvGuidanceDeptsStatus.text = deptResult.message
                    }
                }
            }
        }
    }

    private fun buildGuidanceArticleCard(article: GuidanceArticle, lang: String): View {
        val density = resources.displayMetrics.density
        val pad = (14 * density).toInt()
        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * density).toInt() }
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
        container.addView(TextView(this).apply {
            text = article.effectiveTitle(lang)
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.civic_navy))
        })

        val bodyText = buildString {
            article.effectiveBody(lang).takeIf { it.isNotBlank() }?.let { append(it) }
            if (article.steps.isNotEmpty()) {
                if (isNotEmpty()) append("\n\n")
                append("Steps:\n")
                article.steps.forEachIndexed { idx, step -> append("${idx + 1}. $step\n") }
            }
            if (article.evidenceChecklist.isNotEmpty()) {
                if (isNotEmpty()) append("\n")
                append("Evidence Checklist: ${article.evidenceChecklist.joinToString(", ")}")
            }
            article.slaExpectation?.takeIf { it.isNotBlank() }?.let {
                if (isNotEmpty()) append("\n")
                append("SLA Expectation: $it")
            }
            article.escalationPath?.takeIf { it.isNotBlank() }?.let {
                if (isNotEmpty()) append("\n")
                append("Escalation Path:\n$it")
            }
            article.officialChannels?.takeIf { it.isNotBlank() }?.let {
                if (isNotEmpty()) append("\n")
                append("Official Channels: $it")
            }
        }.trim()

        if (bodyText.isNotBlank()) {
            container.addView(TextView(this).apply {
                text = bodyText
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                setPadding(0, (6 * density).toInt(), 0, 0)
            })
        }
        card.addView(container)
        return card
    }

    private fun buildDepartmentCard(dept: Department): View {
        val density = resources.displayMetrics.density
        val pad = (14 * density).toInt()

        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (10 * density).toInt()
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

        val titleTv = TextView(this).apply {
            val codeSuffix = dept.code.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
            text = "${dept.name}$codeSuffix"
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
        }
        container.addView(titleTv)

        if (!dept.description.isNullOrBlank()) {
            val descTv = TextView(this).apply {
                text = dept.description
                textSize = 12f
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                setPadding(0, (4 * density).toInt(), 0, 0)
            }
            container.addView(descTv)
        }

        val details = mutableListOf<String>()
        details.add("Target SLA: ${dept.slaHours}h")
        dept.jurisdiction?.takeIf { it.isNotBlank() }?.let { details.add("Jurisdiction: $it") }
        dept.contactEmail?.takeIf { it.isNotBlank() }?.let { details.add(it) }
        dept.contactPhone?.takeIf { it.isNotBlank() }?.let { details.add(it) }

        if (details.isNotEmpty()) {
            val metaTv = TextView(this).apply {
                text = details.joinToString(" • ")
                textSize = 11f
                setTextColor(ContextCompat.getColor(context, R.color.civic_navy))
                setPadding(0, (6 * density).toInt(), 0, 0)
            }
            container.addView(metaTv)
        }

        card.addView(container)
        return card
    }
}
