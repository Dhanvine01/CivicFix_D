package com.example.adapters

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemStatusHistoryBinding
import com.example.models.StatusHistoryItem
import com.example.utils.DateFormatter
import com.example.utils.StatusBadgeHelper
import java.util.Locale

/**
 * Reusable vertical status history timeline adapter for Citizen and Admin complaint details.
 */
class StatusHistoryAdapter :
    ListAdapter<StatusHistoryItem, StatusHistoryAdapter.TimelineViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TimelineViewHolder {
        val binding = ItemStatusHistoryBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return TimelineViewHolder(binding)
    }

    override fun onBindViewHolder(holder: TimelineViewHolder, position: Int) {
        holder.bind(getItem(position), isLast = position == itemCount - 1)
    }

    class TimelineViewHolder(
        private val binding: ItemStatusHistoryBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: StatusHistoryItem, isLast: Boolean) {
            val ctx = binding.root.context
            val style = StatusBadgeHelper.styleFor(item.newStatus)
            ViewCompat.setBackgroundTintList(
                binding.viewTimelineDot,
                ColorStateList.valueOf(ContextCompat.getColor(ctx, style.foregroundColorRes))
            )
            binding.viewTimelineLine.isVisible = !isLast

            binding.tvTimelineStatus.text = if (!item.previousStatus.isNullOrBlank()) {
                ctx.getString(R.string.timeline_transition_format, item.previousStatus, item.newStatus)
            } else {
                item.newStatus
            }
            binding.tvTimelineDate.text = DateFormatter.formatDateTime(item.createdAt)

            val actorName = item.updatedByName?.takeIf { it.isNotBlank() } ?: "System"
            val actorRole = item.updatedByRole?.takeIf { it.isNotBlank() }
                ?.replaceFirstChar { it.titlecase(Locale.getDefault()) } ?: "System"
            binding.tvTimelineActor.text = ctx.getString(R.string.timeline_by_format, actorName, actorRole)

            val remarks = item.remarks?.trim()
            binding.tvTimelineRemarks.isVisible = !remarks.isNullOrEmpty()
            binding.tvTimelineRemarks.text = remarks.orEmpty()
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<StatusHistoryItem>() {
        override fun areItemsTheSame(oldItem: StatusHistoryItem, newItem: StatusHistoryItem): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: StatusHistoryItem, newItem: StatusHistoryItem): Boolean =
            oldItem == newItem
    }
}
