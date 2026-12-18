package com.example.adapters

import android.util.Log
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.example.BuildConfig
import com.example.R
import com.example.databinding.ItemComplaintCardBinding
import com.example.models.Issue
import com.example.network.ApiClient
import com.example.utils.DateFormatter
import com.example.utils.PriorityBadgeHelper
import com.example.utils.StatusBadgeHelper

/**
 * Reusable RecyclerView adapter for Citizen, Department Admin & Super Admin complaint cards.
 * Displays V2/V2.1 status pills, server-computed Smart Priority badges, supporter counts,
 * and authenticated Coil photos.
 */
class ComplaintAdapter(
    private val showAdminMetadata: Boolean = false,
    private val onItemClick: (Issue) -> Unit
) : ListAdapter<Issue, ComplaintAdapter.ComplaintViewHolder>(IssueDiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ComplaintViewHolder {
        val binding = ItemComplaintCardBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ComplaintViewHolder(binding, showAdminMetadata, onItemClick)
    }

    override fun onBindViewHolder(holder: ComplaintViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class ComplaintViewHolder(
        private val binding: ItemComplaintCardBinding,
        private val showAdminMetadata: Boolean,
        private val onItemClick: (Issue) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(issue: Issue) {
            val context = binding.root.context

            binding.tvComplaintRef.text = issue.complaintReference
            binding.tvComplaintTitle.text = issue.title
            binding.tvCategoryName.text = issue.categoryName?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.category_uncategorized)
            val addrDisplay = if (!issue.locality.isNullOrBlank()) {
                "${issue.locality} • ${issue.address}"
            } else {
                issue.address
            }
            binding.tvAddress.text = addrDisplay
            binding.tvSubmittedDate.text = DateFormatter.formatDateOnly(issue.submittedAt)

            StatusBadgeHelper.applyToBadge(context, binding.tvStatusBadge, issue.status)
            PriorityBadgeHelper.applyToBadge(
                context,
                binding.tvPriorityBadge,
                issue.priorityLevel,
                issue.priorityScore
            )

            if (issue.supporterCount > 0) {
                binding.tvSupporterMeta.isVisible = true
                binding.tvSupporterMeta.text = "▲ ${issue.supporterCount}"
            } else {
                binding.tvSupporterMeta.isVisible = false
            }

            val isUrgent = issue.status.equals("Escalated", ignoreCase = true) ||
                issue.priorityLevel.equals("Critical", ignoreCase = true) ||
                (issue.hoursOverdue != null && issue.hoursOverdue > 0.0)
            binding.cardComplaintItem.strokeColor = ContextCompat.getColor(
                context,
                if (isUrgent) R.color.status_escalated_border else R.color.civic_outline_subtle
            )
            binding.cardComplaintItem.strokeWidth = context.resources.getDimensionPixelSize(
                R.dimen.card_stroke_width
            ) * if (isUrgent) 2 else 1

            if (showAdminMetadata) {
                val metaParts = buildList {
                    issue.citizen?.name?.takeIf { it.isNotBlank() }?.let {
                        add(context.getString(R.string.admin_citizen_by_format, it))
                    }
                    issue.effectiveDepartmentName?.let { add(it) }
                }
                binding.tvCitizenMeta.isVisible = metaParts.isNotEmpty()
                if (metaParts.isNotEmpty()) {
                    binding.tvCitizenMeta.text = metaParts.joinToString(" • ")
                }
            } else {
                binding.tvCitizenMeta.isVisible = false
            }

            val alertText = when {
                showAdminMetadata && issue.hoursOverdue != null && issue.hoursOverdue > 0.0 ->
                    context.getString(R.string.admin_overdue_badge_format, issue.hoursOverdue)
                showAdminMetadata && issue.escalation?.escalationLevel != null -> {
                    val level = context.getString(
                        R.string.admin_escalation_level_format,
                        issue.escalation.escalationLevel
                    )
                    val reason = issue.escalation.escalationReason?.takeIf { it.isNotBlank() }
                    if (reason != null) "$level • $reason" else level
                }
                else -> null
            }
            binding.tvAlertMeta.isVisible = alertText != null
            if (alertText != null) {
                binding.tvAlertMeta.text = alertText
            }

            val resolvedImageUrl = ApiClient.getSessionManager().resolveAbsoluteUrl(
                issue.effectiveImageUrl
                    ?: issue.afterImageUrls.firstOrNull()
                    ?: if (issue.imageAvailable != false && !issue.imagePath.isNullOrBlank()) {
                        "/api/issues/${issue.id}/image"
                    } else {
                        null
                    }
            )
            if (resolvedImageUrl != null) {
                binding.ivComplaintThumbnail.load(resolvedImageUrl, ApiClient.getAuthenticatedImageLoader()) {
                    crossfade(true)
                    placeholder(R.drawable.ic_image_placeholder)
                    error(R.drawable.ic_image_placeholder)
                    fallback(R.drawable.ic_image_placeholder)
                    if (BuildConfig.DEBUG) {
                        listener(
                            onError = { _, result ->
                                Log.w("CivicFixImg", "Thumbnail load failed url=$resolvedImageUrl: ${result.throwable.message}")
                            }
                        )
                    }
                }
            } else {
                binding.ivComplaintThumbnail.setImageResource(R.drawable.ic_image_placeholder)
            }

            binding.cardComplaintItem.setOnClickListener {
                onItemClick(issue)
            }
        }
    }

    private object IssueDiffCallback : DiffUtil.ItemCallback<Issue>() {
        override fun areItemsTheSame(oldItem: Issue, newItem: Issue): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: Issue, newItem: Issue): Boolean =
            oldItem == newItem
    }
}
