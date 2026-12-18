package com.example.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemCategoryStatBinding
import com.example.models.CategoryStat

/**
 * Renders live complaints_by_category distribution bars on the Admin Dashboard.
 */
class CategoryStatAdapter :
    ListAdapter<CategoryStat, CategoryStatAdapter.CategoryStatViewHolder>(DiffCallback) {

    private var maxCategoryCount: Int = 1

    fun submitStats(stats: List<CategoryStat>) {
        maxCategoryCount = (stats.maxOfOrNull { it.totalCount } ?: 1).coerceAtLeast(1)
        submitList(stats)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CategoryStatViewHolder {
        val binding = ItemCategoryStatBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return CategoryStatViewHolder(binding)
    }

    override fun onBindViewHolder(holder: CategoryStatViewHolder, position: Int) {
        holder.bind(getItem(position), maxCategoryCount)
    }

    class CategoryStatViewHolder(
        private val binding: ItemCategoryStatBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(stat: CategoryStat, maxCount: Int) {
            val ctx = binding.root.context
            binding.tvCategoryStatName.text = stat.categoryName
            binding.tvCategoryStatCount.text = stat.totalCount.toString()
            binding.tvCategoryStatDetail.text = ctx.getString(
                R.string.admin_category_row_detail,
                stat.totalCount,
                stat.pendingCount,
                stat.resolvedCount
            )
            val pct = ((stat.totalCount.toFloat() / maxCount.toFloat()) * 100f).toInt().coerceIn(0, 100)
            binding.progressCategoryStat.setIndicatorColor(
                ContextCompat.getColor(
                    ctx,
                    if (stat.escalatedCount > 0) R.color.status_escalated_fg else R.color.civic_teal
                )
            )
            binding.progressCategoryStat.trackColor = ContextCompat.getColor(ctx, R.color.civic_surface_variant)
            binding.progressCategoryStat.progress = pct
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<CategoryStat>() {
        override fun areItemsTheSame(oldItem: CategoryStat, newItem: CategoryStat): Boolean =
            oldItem.categoryId == newItem.categoryId

        override fun areContentsTheSame(oldItem: CategoryStat, newItem: CategoryStat): Boolean =
            oldItem == newItem
    }
}
