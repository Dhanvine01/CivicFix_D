package com.example.repositories

import com.example.models.NotificationItem
import com.example.models.PaginationMeta
import com.example.models.ReadAllData
import com.example.models.UnreadCountData
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.safeApiCall
import com.example.utils.SessionManager

data class PaginatedNotifications(
    val items: List<NotificationItem>,
    val pagination: PaginationMeta,
    val unreadCount: Int
)

/**
 * Repository for verified /api/notifications endpoints.
 */
class NotificationRepository(
    private val sessionManager: SessionManager = ApiClient.getSessionManager()
) {

    suspend fun getUnreadCount(): ApiResult<UnreadCountData> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getUnreadNotificationCount()
        }
    }

    suspend fun getNotifications(
        page: Int = 1,
        limit: Int = 20,
        isRead: Boolean? = null
    ): ApiResult<PaginatedNotifications> {
        val result = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getNotifications(page = page, limit = limit, isRead = isRead)
        }
        return when (result) {
            is ApiResult.Success -> ApiResult.Success(
                data = PaginatedNotifications(
                    items = result.data,
                    pagination = result.meta?.pagination ?: PaginationMeta(
                        page = page,
                        limit = limit,
                        total = result.data.size
                    ),
                    unreadCount = result.meta?.unreadCount ?: 0
                ),
                message = result.message,
                meta = result.meta
            )
            is ApiResult.Error -> result
        }
    }

    suspend fun markAsRead(id: Int): ApiResult<NotificationItem> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().markNotificationRead(id)
        }
    }

    suspend fun markAllAsRead(): ApiResult<ReadAllData> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().markAllNotificationsRead()
        }
    }
}
