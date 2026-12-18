package com.example.adapters

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemStatusHistoryBinding
import com.example.utils.DateFormatter
import com.example.utils.TimelineEventType
import com.example.utils.UnifiedTimelineEvent

/**
 * Feature 22: Chronological Evidence & Audit Timeline Adapter.
 * Renders unified citizen/admin timeline events (Creation, Status Changes,
 * Department Assignments, Escalations, and Resolution Evidence) using Material 3 styling.
 */
class UnifiedTimelineAdapter(
    private val onEvidencePhotoClick: ((imageUrl: String, title: String) -> Unit)? = null
) : ListAdapter<UnifiedTimelineEvent, UnifiedTimelineAdapter.TimelineViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TimelineViewHolder {
        val binding = ItemStatusHistoryBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return TimelineViewHolder(binding)
    }

    override fun onBindViewHolder(holder: TimelineViewHolder, position: Int) {
        holder.bind(getItem(position), position == itemCount - 1)
    }

    inner class TimelineViewHolder(
        private val binding: ItemStatusHistoryBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(event: UnifiedTimelineEvent, isLast: Boolean) {
            val ctx = binding.root.context

            binding.tvTimelineStatus.text = event.title
            binding.tvTimelineDate.text = if (event.timestampRaw.isNotBlank()) {
                DateFormatter.formatDateTime(event.timestampRaw)
            } else {
                ""
            }

            val dotColorRes = when (event.type) {
                TimelineEventType.CREATED -> R.color.civic_navy
                TimelineEventType.STATUS_CHANGE -> R.color.civic_teal
                TimelineEventType.ASSIGNMENT -> R.color.status_in_progress_fg
                TimelineEventType.RESOLUTION_EVIDENCE -> R.color.civic_success
                TimelineEventType.ESCALATION -> R.color.civic_error
            }
            binding.viewTimelineDot.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(ctx, dotColorRes)
            )
            binding.viewTimelineLine.isVisible = !isLast

            val actorLine = listOfNotNull(
                event.subtitle.takeIf { it.isNotBlank() },
                event.actorLabel?.takeIf { it.isNotBlank() }
            ).joinToString(" • ")
            binding.tvTimelineActor.isVisible = actorLine.isNotBlank()
            binding.tvTimelineActor.text = actorLine

            val hasPhoto = !event.evidenceImageUrl.isNullOrBlank()
            val remarksBody = buildString {
                event.notes?.takeIf { it.isNotBlank() }?.let { append(it) }
                if (hasPhoto) {
                    if (isNotEmpty()) append("\n")
                    append("📷 ${ctx.getString(R.string.detail_timeline_view_photo)}")
                }
            }
            binding.tvTimelineRemarks.isVisible = remarksBody.isNotBlank()
            binding.tvTimelineRemarks.text = remarksBody

            if (hasPhoto && onEvidencePhotoClick != null) {
                binding.root.isClickable = true
                binding.root.setOnClickListener {
                    onEvidencePhotoClick.invoke(event.evidenceImageUrl!!, event.title)
                }
            } else {
                binding.root.setOnClickListener(null)
                binding.root.isClickable = false
            }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<UnifiedTimelineEvent>() {
        override fun areItemsTheSame(oldItem: UnifiedTimelineEvent, newItem: UnifiedTimelineEvent): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: UnifiedTimelineEvent, newItem: UnifiedTimelineEvent): Boolean =
            oldItem == newItem
    }
}
