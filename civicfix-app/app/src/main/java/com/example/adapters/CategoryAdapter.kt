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
import com.example.databinding.ItemCategoryCardBinding
import com.example.models.Category
import com.example.utils.CategoryIconMapper

/**
 * 2-column selectable civic category grid adapter with Material 3 visual selection state.
 */
class CategoryAdapter(
    private val onCategorySelected: (Category) -> Unit
) : ListAdapter<Category, CategoryAdapter.CategoryViewHolder>(CategoryDiffCallback) {

    private var selectedCategoryId: Int? = null

    fun setSelectedCategoryId(categoryId: Int?) {
        val previous = selectedCategoryId
        if (previous == categoryId) return
        selectedCategoryId = categoryId
        currentList.forEachIndexed { index, item ->
            if (item.id == previous || item.id == categoryId) {
                notifyItemChanged(index)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CategoryViewHolder {
        val binding = ItemCategoryCardBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return CategoryViewHolder(binding)
    }

    override fun onBindViewHolder(holder: CategoryViewHolder, position: Int) {
        val category = getItem(position)
        holder.bind(category, category.id == selectedCategoryId)
    }

    inner class CategoryViewHolder(
        private val binding: ItemCategoryCardBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(category: Category, isSelected: Boolean) {
            val ctx = binding.root.context
            val visual = CategoryIconMapper.visualFor(category.categoryName)

            binding.tvCategoryTitle.text = category.displayName
            binding.ivCategoryIcon.setImageResource(visual.iconRes)
            binding.ivCategoryIcon.imageTintList = ColorStateList.valueOf(
                ContextCompat.getColor(
                    ctx,
                    if (isSelected) R.color.white else visual.iconTintRes
                )
            )
            ViewCompat.setBackgroundTintList(
                binding.containerCategoryIcon,
                ColorStateList.valueOf(
                    ContextCompat.getColor(
                        ctx,
                        if (isSelected) R.color.civic_teal else visual.containerTintRes
                    )
                )
            )

            binding.cardCategory.setCardBackgroundColor(
                ContextCompat.getColor(
                    ctx,
                    if (isSelected) R.color.civic_teal_container else R.color.civic_surface
                )
            )
            binding.cardCategory.strokeColor = ContextCompat.getColor(
                ctx,
                if (isSelected) R.color.civic_teal else R.color.civic_outline_subtle
            )
            val baseStroke = ctx.resources.getDimensionPixelSize(R.dimen.card_stroke_width)
            binding.cardCategory.strokeWidth = if (isSelected) baseStroke * 2 else baseStroke
            binding.tvCategoryTitle.setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (isSelected) R.color.civic_on_teal_container else R.color.text_primary
                )
            )
            binding.ivCategorySelected.isVisible = isSelected

            binding.cardCategory.setOnClickListener {
                onCategorySelected(category)
            }
        }
    }

    private object CategoryDiffCallback : DiffUtil.ItemCallback<Category>() {
        override fun areItemsTheSame(oldItem: Category, newItem: Category): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: Category, newItem: Category): Boolean =
            oldItem == newItem
    }
}
