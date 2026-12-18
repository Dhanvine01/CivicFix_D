package com.example.models

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class NotificationItem(
    @Json(name = "id") val id: Int,
    @Json(name = "user_id") val userId: Int,
    @Json(name = "issue_id") val issueId: Int? = null,
    @Json(name = "title") val title: String,
    @Json(name = "message") val message: String,
    @Json(name = "is_read") val isRead: Boolean = false,
    @Json(name = "created_at") val createdAt: String,
    @Json(name = "complaint_reference") val complaintReference: String? = null,
    @Json(name = "issue_status") val issueStatus: String? = null
)

@JsonClass(generateAdapter = true)
data class UnreadCountData(
    @Json(name = "unread_count") val unreadCount: Int = 0
)

@JsonClass(generateAdapter = true)
data class ReadAllData(
    @Json(name = "updated_count") val updatedCount: Int = 0
)
