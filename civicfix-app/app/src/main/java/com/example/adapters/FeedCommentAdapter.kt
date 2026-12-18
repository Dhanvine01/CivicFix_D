package com.example.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.databinding.ItemFeedCommentBinding
import com.example.models.FeedComment
import com.example.utils.DateFormatter

class FeedCommentAdapter(
    private val currentUserId: Int,
    private val isSuperAdmin: Boolean,
    private val onDeleteClick: (FeedComment) -> Unit,
    private val onReportClick: (FeedComment) -> Unit
) : ListAdapter<FeedComment, FeedCommentAdapter.ViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemFeedCommentBinding.inflate(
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
        private val binding: ItemFeedCommentBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(comment: FeedComment) {
            val author = comment.effectiveAuthorName
            val roleSuffix = comment.authorRole?.takeIf { it != "citizen" }?.let {
                " (${it.replace('_', ' ').uppercase()})"
            }.orEmpty()
            binding.tvCommentAuthor.text = "$author$roleSuffix"
            binding.tvCommentDate.text = DateFormatter.formatDateTime(comment.createdAt)
            binding.tvCommentBody.text = comment.content

            val canDelete = comment.userId == currentUserId || isSuperAdmin
            binding.btnCommentDelete.isVisible = canDelete
            binding.btnCommentDelete.setOnClickListener { onDeleteClick(comment) }
            binding.btnCommentReport.setOnClickListener { onReportClick(comment) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<FeedComment>() {
            override fun areItemsTheSame(oldItem: FeedComment, newItem: FeedComment) =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: FeedComment, newItem: FeedComment) =
                oldItem == newItem
        }
    }
}
