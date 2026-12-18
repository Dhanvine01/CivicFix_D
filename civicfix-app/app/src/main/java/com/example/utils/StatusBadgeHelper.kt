package com.example.utils

import android.content.Context
import android.content.res.ColorStateList
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import com.example.R

/**
 * Maps all 8 CivicFix V2/V2.1 complaint status values
 * (Pending, Verified, Assigned, In Progress, Resolved, Closed, Rejected, Escalated)
 * to consistent Material 3 civic badge colors.
 */
object StatusBadgeHelper {

    data class StatusStyle(
        @ColorRes val foregroundColorRes: Int,
        @ColorRes val backgroundColorRes: Int
    )

    fun styleFor(status: String?): StatusStyle {
        return when (status?.trim()) {
            "Pending" -> StatusStyle(R.color.status_pending_fg, R.color.status_pending_bg)
            "Verified" -> StatusStyle(R.color.status_verified_fg, R.color.status_verified_bg)
            "Assigned" -> StatusStyle(R.color.status_assigned_fg, R.color.status_assigned_bg)
            "In Progress" -> StatusStyle(R.color.status_in_progress_fg, R.color.status_in_progress_bg)
            "Resolved" -> StatusStyle(R.color.status_resolved_fg, R.color.status_resolved_bg)
            "Closed" -> StatusStyle(R.color.status_closed_fg, R.color.status_closed_bg)
            "Rejected" -> StatusStyle(R.color.status_rejected_fg, R.color.status_rejected_bg)
            "Escalated" -> StatusStyle(R.color.status_escalated_fg, R.color.status_escalated_bg)
            else -> StatusStyle(R.color.text_secondary, R.color.civic_surface_variant)
        }
    }

    fun applyToBadge(context: Context, textView: TextView, status: String?) {
        val style = styleFor(status)
        textView.text = status?.takeIf { it.isNotBlank() } ?: "Unknown"
        textView.setTextColor(ContextCompat.getColor(context, style.foregroundColorRes))
        textView.setBackgroundResource(R.drawable.bg_badge_pill)
        ViewCompat.setBackgroundTintList(
            textView,
            ColorStateList.valueOf(ContextCompat.getColor(context, style.backgroundColorRes))
        )
    }
}
