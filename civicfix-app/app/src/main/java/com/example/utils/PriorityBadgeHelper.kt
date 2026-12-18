package com.example.utils

import android.content.Context
import android.content.res.ColorStateList
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import com.example.R
import java.util.Locale

/**
 * Renders server-computed Smart Priority tiers (Critical, High, Medium, Low) and numeric score.
 * Priority is always calculated strictly on the backend — never invented client-side.
 */
object PriorityBadgeHelper {

    data class PriorityStyle(
        @ColorRes val foregroundColorRes: Int,
        @ColorRes val backgroundColorRes: Int
    )

    fun styleFor(priorityLevel: String?): PriorityStyle {
        return when (priorityLevel?.trim()?.lowercase(Locale.US)) {
            "critical" -> PriorityStyle(R.color.priority_critical_fg, R.color.priority_critical_bg)
            "high" -> PriorityStyle(R.color.priority_high_fg, R.color.priority_high_bg)
            "medium" -> PriorityStyle(R.color.priority_medium_fg, R.color.priority_medium_bg)
            "low" -> PriorityStyle(R.color.priority_low_fg, R.color.priority_low_bg)
            else -> PriorityStyle(R.color.text_secondary, R.color.civic_surface_variant)
        }
    }

    fun formatLabel(priorityLevel: String?, priorityScore: Double?): String? {
        val level = priorityLevel?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (priorityScore != null) {
            String.format(Locale.US, "%s (%.0f)", level, priorityScore)
        } else {
            level
        }
    }

    fun applyToBadge(
        context: Context,
        textView: TextView,
        priorityLevel: String?,
        priorityScore: Double? = null
    ) {
        val label = formatLabel(priorityLevel, priorityScore)
        if (label == null) {
            textView.isVisible = false
            return
        }
        val style = styleFor(priorityLevel)
        textView.isVisible = true
        textView.text = label
        textView.setTextColor(ContextCompat.getColor(context, style.foregroundColorRes))
        textView.setBackgroundResource(R.drawable.bg_badge_pill)
        ViewCompat.setBackgroundTintList(
            textView,
            ColorStateList.valueOf(ContextCompat.getColor(context, style.backgroundColorRes))
        )
    }
}
