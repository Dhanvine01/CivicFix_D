package com.example.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.example.R
import com.example.databinding.ItemFeedIssueBinding
import com.example.models.Issue
import com.example.network.ApiClient
import com.example.utils.DateFormatter
import com.example.utils.MediaUrlHelper
import com.example.utils.PriorityBadgeHelper
import com.example.utils.StatusBadgeHelper

class FeedIssueAdapter(
    private val onIssueClick: (Issue) -> Unit,
    private val onSupportClick: (Issue) -> Unit,
    private val onShareClick: (Issue) -> Unit
) : ListAdapter<Issue, FeedIssueAdapter.ViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemFeedIssueBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemFeedIssueBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: Issue) {
            val ctx = binding.root.context
            binding.tvFeedRef.text = item.complaintReference
            binding.tvFeedTitle.text = item.title
            binding.tvFeedDescription.text = item.description

            StatusBadgeHelper.applyToBadge(ctx, binding.tvFeedStatus, item.status)
            PriorityBadgeHelper.applyToBadge(ctx, binding.tvFeedPriority, item.priorityLevel, item.priorityScore)

            val metaParts = buildList {
                item.categoryName?.takeIf { it.isNotBlank() }?.let { add(it) }
                item.locality?.takeIf { it.isNotBlank() }?.let { add(it) }
                item.citizen?.name?.takeIf { it.isNotBlank() }?.let { add("By $it") }
                item.submittedAt.takeIf { it.isNotBlank() }?.let { add(DateFormatter.formatRelativeOrDate(it)) }
            }
            binding.tvFeedMeta.text = metaParts.joinToString(" • ")

            val hasPhoto = !item.effectiveImageUrl.isNullOrBlank() || !item.imagePath.isNullOrBlank()
            binding.cardFeedImage.isVisible = hasPhoto
            if (hasPhoto) {
                binding.ivFeedPhoto.load(
                    MediaUrlHelper.feedIssueImageUrl(item.id),
                    ApiClient.getAuthenticatedImageLoader()
                ) {
                    placeholder(R.drawable.ic_image_placeholder)
                    error(R.drawable.ic_image_placeholder)
                }
            }

            binding.btnFeedSupport.text = if (item.userHasSupported) {
                "${ctx.getString(R.string.feed_supported_action)} (${item.supporterCount})"
            } else {
                "${ctx.getString(R.string.feed_support_action)} (${item.supporterCount})"
            }
            binding.btnFeedComments.text = "${item.commentCount}"

            binding.root.setOnClickListener { onIssueClick(item) }
            binding.btnFeedComments.setOnClickListener { onIssueClick(item) }
            binding.btnFeedSupport.setOnClickListener { onSupportClick(item) }
            binding.btnFeedShare.setOnClickListener { onShareClick(item) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<Issue>() {
            override fun areItemsTheSame(oldItem: Issue, newItem: Issue) =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: Issue, newItem: Issue) =
                oldItem == newItem
        }
    }
}
