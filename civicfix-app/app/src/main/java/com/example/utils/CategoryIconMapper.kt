package com.example.utils

import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import com.example.R

/**
 * Maps backend civic categories (`GET /api/categories`) to crisp Material icons and badge colors.
 */
object CategoryIconMapper {

    data class CategoryVisual(
        @DrawableRes val iconRes: Int,
        @ColorRes val iconTintRes: Int,
        @ColorRes val containerTintRes: Int
    )

    fun visualFor(categoryName: String): CategoryVisual {
        val lower = categoryName.lowercase()
        return when {
            lower.contains("road") || lower.contains("pothole") -> CategoryVisual(
                iconRes = R.drawable.ic_cat_roads,
                iconTintRes = R.color.civic_navy,
                containerTintRes = R.color.civic_navy_container
            )
            lower.contains("waste") || lower.contains("garbage") -> CategoryVisual(
                iconRes = R.drawable.ic_cat_waste,
                iconTintRes = R.color.status_resolved_fg,
                containerTintRes = R.color.status_resolved_bg
            )
            lower.contains("drain") -> CategoryVisual(
                iconRes = R.drawable.ic_cat_drainage,
                iconTintRes = R.color.status_pending_fg,
                containerTintRes = R.color.status_pending_bg
            )
            lower.contains("waterlogging") || lower.contains("flood") -> CategoryVisual(
                iconRes = R.drawable.ic_cat_waterlogging,
                iconTintRes = R.color.status_in_progress_fg,
                containerTintRes = R.color.status_in_progress_bg
            )
            lower.contains("water") -> CategoryVisual(
                iconRes = R.drawable.ic_cat_water,
                iconTintRes = R.color.civic_teal_dark,
                containerTintRes = R.color.civic_teal_container
            )
            lower.contains("light") -> CategoryVisual(
                iconRes = R.drawable.ic_cat_streetlight,
                iconTintRes = R.color.status_pending_fg,
                containerTintRes = R.color.status_pending_bg
            )
            lower.contains("sanitation") || lower.contains("clean") -> CategoryVisual(
                iconRes = R.drawable.ic_cat_sanitation,
                iconTintRes = R.color.admin_badge_fg,
                containerTintRes = R.color.admin_badge_bg
            )
            else -> CategoryVisual(
                iconRes = R.drawable.ic_cat_other,
                iconTintRes = R.color.text_secondary,
                containerTintRes = R.color.civic_surface_variant
            )
        }
    }
}
