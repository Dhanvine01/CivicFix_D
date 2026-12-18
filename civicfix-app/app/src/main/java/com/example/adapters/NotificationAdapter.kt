package com.example.adapters

import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemNotificationBinding
import com.example.models.NotificationItem
import com.example.utils.DateFormatter
import com.example.utils.StatusBadgeHelper

/**
 * RecyclerView adapter for Citizen Notifications (Phase 7).
 * Visually distinguishes unread vs read notifications with dot, subtle tint, and bold title.
 */
class NotificationAdapter(
    private val onNotificationClick: (NotificationItem) -> Unit
) : ListAdapter<NotificationItem, NotificationAdapter.NotificationViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): NotificationViewHolder {
        val binding = ItemNotificationBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return NotificationViewHolder(binding, onNotificationClick)
    }

    override fun onBindViewHolder(holder: NotificationViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class NotificationViewHolder(
        private val binding: ItemNotificationBinding,
        private val onNotificationClick: (NotificationItem) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: NotificationItem) {
            val ctx = binding.root.context
            val isUnread = !item.isRead

            binding.viewUnreadDot.isVisible = isUnread
            binding.cardNotificationItem.setCardBackgroundColor(
                ContextCompat.getColor(
                    ctx,
                    if (isUnread) R.color.civic_navy_container else R.color.civic_surface
                )
            )
            binding.cardNotificationItem.strokeColor = ContextCompat.getColor(
                ctx,
                if (isUnread) R.color.civic_teal else R.color.civic_outline_subtle
            )

            binding.tvNotificationTitle.text = item.title
            binding.tvNotificationTitle.setTypeface(
                binding.tvNotificationTitle.typeface,
                if (isUnread) Typeface.BOLD else Typeface.NORMAL
            )
            binding.tvNotificationMessage.text = item.message
            binding.tvNotificationTime.text = DateFormatter.formatDateTime(item.createdAt)

            if (!item.complaintReference.isNullOrBlank()) {
                binding.tvNotificationRef.isVisible = true
                binding.tvNotificationRef.text = item.complaintReference
            } else {
                binding.tvNotificationRef.isVisible = false
            }

            if (!item.issueStatus.isNullOrBlank()) {
                binding.tvNotificationStatus.isVisible = true
                StatusBadgeHelper.applyToBadge(ctx, binding.tvNotificationStatus, item.issueStatus)
            } else {
                binding.tvNotificationStatus.isVisible = false
            }

            binding.cardNotificationItem.setOnClickListener {
                onNotificationClick(item)
            }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<NotificationItem>() {
        override fun areItemsTheSame(oldItem: NotificationItem, newItem: NotificationItem): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: NotificationItem, newItem: NotificationItem): Boolean =
            oldItem == newItem
    }
}
