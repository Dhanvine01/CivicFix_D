package com.example.models

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class Category(
    @Json(name = "id") val id: Int,
    @Json(name = "category_name") val categoryName: String,
    @Json(name = "localized_name") val localizedName: String? = null,
    @Json(name = "category_name_kn") val categoryNameKn: String? = null,
    @Json(name = "description") val description: String? = null,
    @Json(name = "is_active") val isActive: Boolean = true,
    @Json(name = "suggested_department") val suggestedDepartment: SuggestedDepartmentInfo? = null,
    @Json(name = "created_at") val createdAt: String? = null
) {
    val displayName: String
        get() = localizedName?.takeIf { it.isNotBlank() } ?: categoryName
}
