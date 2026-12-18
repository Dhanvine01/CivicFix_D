package com.example.models

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class ApiResponse<T>(
    @Json(name = "success") val success: Boolean = false,
    @Json(name = "message") val message: String = "",
    @Json(name = "data") val data: T? = null,
    @Json(name = "meta") val meta: ApiMeta? = null
)

@JsonClass(generateAdapter = true)
data class ApiMeta(
    @Json(name = "pagination") val pagination: PaginationMeta? = null,
    @Json(name = "unread_count") val unreadCount: Int? = null,
    @Json(name = "escalation_threshold_hours") val escalationThresholdHours: Int? = null,
    @Json(name = "count") val count: Int? = null
)

@JsonClass(generateAdapter = true)
data class PaginationMeta(
    @Json(name = "page") val page: Int = 1,
    @Json(name = "limit") val limit: Int = 20,
    @Json(name = "total") val total: Int = 0,
    @Json(name = "total_pages") val totalPages: Int = 0,
    @Json(name = "has_next") val hasNext: Boolean = false,
    @Json(name = "has_prev") val hasPrev: Boolean = false
)

data class FieldValidationError(
    val field: String,
    val message: String
)
