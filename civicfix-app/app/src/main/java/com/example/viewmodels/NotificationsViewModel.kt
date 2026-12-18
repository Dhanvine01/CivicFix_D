package com.example.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.models.NotificationItem
import com.example.network.ApiResult
import com.example.repositories.NotificationRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class NotificationsUiState(
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isMarkingAll: Boolean = false,
    val unreadOnly: Boolean = false,
    val items: List<NotificationItem> = emptyList(),
    val unreadCount: Int = 0,
    val currentPage: Int = 1,
    val hasNextPage: Boolean = false,
    val errorMessage: String? = null,
    val isNetworkError: Boolean = false,
    val toastMessage: String? = null
)

/**
 * ViewModel for Phase 7 Notifications screen.
 * Integrates GET /api/notifications, PUT /api/notifications/:id/read, and PUT /api/notifications/read-all.
 */
class NotificationsViewModel(
    private val repository: NotificationRepository = NotificationRepository()
) : ViewModel() {

    private val _uiState = MutableStateFlow(NotificationsUiState(isLoading = true))
    val uiState: StateFlow<NotificationsUiState> = _uiState.asStateFlow()

    private var activeLoadJob: Job? = null

    fun setFilter(unreadOnly: Boolean) {
        if (unreadOnly == _uiState.value.unreadOnly && _uiState.value.items.isNotEmpty()) return
        _uiState.value = _uiState.value.copy(unreadOnly = unreadOnly)
        loadFirstPage(isPullToRefresh = false)
    }

    fun loadFirstPage(isPullToRefresh: Boolean = false) {
        activeLoadJob?.cancel()
        val current = _uiState.value
        _uiState.value = current.copy(
            isLoading = !isPullToRefresh && current.items.isEmpty(),
            isRefreshing = isPullToRefresh,
            isLoadingMore = false,
            errorMessage = null,
            isNetworkError = false
        )

        val isReadFilter = if (_uiState.value.unreadOnly) false else null
        activeLoadJob = viewModelScope.launch {
            when (val res = repository.getNotifications(page = 1, limit = PAGE_SIZE, isRead = isReadFilter)) {
                is ApiResult.Success -> {
                    val paged = res.data
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        items = paged.items,
                        unreadCount = paged.unreadCount,
                        currentPage = paged.pagination.page,
                        hasNextPage = paged.pagination.hasNext,
                        errorMessage = null,
                        isNetworkError = false
                    )
                }
                is ApiResult.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        errorMessage = res.message,
                        isNetworkError = res.isNetworkError
                    )
                }
            }
        }
    }

    fun loadNextPage() {
        val state = _uiState.value
        if (state.isLoading || state.isRefreshing || state.isLoadingMore || !state.hasNextPage) return

        val nextPage = state.currentPage + 1
        val isReadFilter = if (state.unreadOnly) false else null
        _uiState.value = state.copy(isLoadingMore = true)

        viewModelScope.launch {
            when (val res = repository.getNotifications(page = nextPage, limit = PAGE_SIZE, isRead = isReadFilter)) {
                is ApiResult.Success -> {
                    val paged = res.data
                    val combined = (_uiState.value.items + paged.items).distinctBy { it.id }
                    _uiState.value = _uiState.value.copy(
                        isLoadingMore = false,
                        items = combined,
                        unreadCount = paged.unreadCount,
                        currentPage = paged.pagination.page,
                        hasNextPage = paged.pagination.hasNext
                    )
                }
                is ApiResult.Error -> {
                    _uiState.value = _uiState.value.copy(isLoadingMore = false)
                }
            }
        }
    }

    fun markAsRead(item: NotificationItem) {
        if (item.isRead) return
        viewModelScope.launch {
            when (val res = repository.markAsRead(item.id)) {
                is ApiResult.Success -> {
                    val current = _uiState.value
                    val updatedList = if (current.unreadOnly) {
                        current.items.filterNot { it.id == item.id }
                    } else {
                        current.items.map { if (it.id == item.id) it.copy(isRead = true) else it }
                    }
                    _uiState.value = current.copy(
                        items = updatedList,
                        unreadCount = (current.unreadCount - 1).coerceAtLeast(0)
                    )
                }
                is ApiResult.Error -> {
                    _uiState.value = _uiState.value.copy(toastMessage = res.message)
                }
            }
        }
    }

    fun markAllAsRead() {
        if (_uiState.value.isMarkingAll || _uiState.value.unreadCount <= 0) return
        _uiState.value = _uiState.value.copy(isMarkingAll = true)

        viewModelScope.launch {
            when (val res = repository.markAllAsRead()) {
                is ApiResult.Success -> {
                    val current = _uiState.value
                    val updatedList = if (current.unreadOnly) {
                        emptyList()
                    } else {
                        current.items.map { it.copy(isRead = true) }
                    }
                    _uiState.value = current.copy(
                        isMarkingAll = false,
                        items = updatedList,
                        unreadCount = 0,
                        toastMessage = res.message.takeIf { it.isNotBlank() }
                            ?: "All notifications marked as read."
                    )
                }
                is ApiResult.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isMarkingAll = false,
                        toastMessage = res.message
                    )
                }
            }
        }
    }

    fun consumeToast() {
        _uiState.value = _uiState.value.copy(toastMessage = null)
    }

    companion object {
        private const val PAGE_SIZE = 20
    }
}
