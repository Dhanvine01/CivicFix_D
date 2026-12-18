package com.example.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.models.Issue
import com.example.network.ApiResult
import com.example.repositories.IssueRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class MyComplaintsUiState(
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val items: List<Issue> = emptyList(),
    val selectedStatus: String? = null, // null == All (never sent as "All" to backend)
    val selectedPriority: String? = null, // null == All Priorities; critical | high | medium | low
    val searchQuery: String = "",
    val currentPage: Int = 1,
    val totalCount: Int = 0,
    val hasNextPage: Boolean = false,
    val errorMessage: String? = null,
    val isNetworkError: Boolean = false
)

/**
 * ViewModel for Phase 6 Citizen My Complaints tab.
 * Uses GET /api/issues/my with exact backend status filters, Smart Priority filter,
 * search, and pagination metadata.
 */
class MyComplaintsViewModel(
    private val issueRepository: IssueRepository = IssueRepository()
) : ViewModel() {

    private val _uiState = MutableStateFlow(MyComplaintsUiState(isLoading = true))
    val uiState: StateFlow<MyComplaintsUiState> = _uiState.asStateFlow()

    private var activeLoadJob: Job? = null
    private var activeLoadSeq: Long = 0L

    fun setStatusFilter(status: String?, forceReload: Boolean = false) {
        val normalized = status?.trim()?.takeIf { it.isNotEmpty() && !it.equals("All", ignoreCase = true) }
        if (!forceReload && normalized == _uiState.value.selectedStatus && _uiState.value.items.isNotEmpty()) {
            return
        }
        _uiState.value = _uiState.value.copy(selectedStatus = normalized)
        loadFirstPage(isPullToRefresh = false)
    }

    fun setPriorityFilter(priority: String?, forceReload: Boolean = false) {
        val normalized = normalizePriority(priority)
        if (!forceReload && normalized == _uiState.value.selectedPriority && _uiState.value.items.isNotEmpty()) {
            return
        }
        _uiState.value = _uiState.value.copy(selectedPriority = normalized)
        loadFirstPage(isPullToRefresh = false)
    }

    fun setSearchQuery(query: String) {
        val trimmed = query.trim()
        if (trimmed == _uiState.value.searchQuery) return
        _uiState.value = _uiState.value.copy(searchQuery = trimmed)
        loadFirstPage(isPullToRefresh = false)
    }

    fun clearFilters() {
        _uiState.value = _uiState.value.copy(
            selectedStatus = null,
            selectedPriority = null,
            searchQuery = ""
        )
        loadFirstPage(isPullToRefresh = false)
    }

    fun loadFirstPage(isPullToRefresh: Boolean = false) {
        activeLoadJob?.cancel()
        val seq = ++activeLoadSeq
        val current = _uiState.value
        _uiState.value = current.copy(
            isLoading = !isPullToRefresh && current.items.isEmpty(),
            isRefreshing = isPullToRefresh,
            isLoadingMore = false,
            errorMessage = null,
            isNetworkError = false
        )

        activeLoadJob = viewModelScope.launch {
            when (
                val res = issueRepository.getMyIssues(
                    page = 1,
                    limit = PAGE_SIZE,
                    status = _uiState.value.selectedStatus,
                    priorityLevel = _uiState.value.selectedPriority,
                    search = _uiState.value.searchQuery.takeIf { it.isNotBlank() }
                )
            ) {
                is ApiResult.Success -> {
                    if (seq != activeLoadSeq) return@launch
                    val paged = res.data
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        items = paged.items,
                        currentPage = paged.pagination.page,
                        totalCount = paged.pagination.total,
                        hasNextPage = paged.pagination.hasNext,
                        errorMessage = null,
                        isNetworkError = false
                    )
                }
                is ApiResult.Error -> {
                    if (seq != activeLoadSeq) return@launch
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
        if (state.isLoading || state.isRefreshing || state.isLoadingMore || !state.hasNextPage) {
            return
        }
        val seq = activeLoadSeq
        val nextPage = state.currentPage + 1
        _uiState.value = state.copy(isLoadingMore = true)

        viewModelScope.launch {
            when (
                val res = issueRepository.getMyIssues(
                    page = nextPage,
                    limit = PAGE_SIZE,
                    status = state.selectedStatus,
                    priorityLevel = state.selectedPriority,
                    search = state.searchQuery.takeIf { it.isNotBlank() }
                )
            ) {
                is ApiResult.Success -> {
                    if (seq != activeLoadSeq) return@launch
                    val paged = res.data
                    val combined = (_uiState.value.items + paged.items).distinctBy { it.id }
                    _uiState.value = _uiState.value.copy(
                        isLoadingMore = false,
                        items = combined,
                        currentPage = paged.pagination.page,
                        totalCount = paged.pagination.total,
                        hasNextPage = paged.pagination.hasNext
                    )
                }
                is ApiResult.Error -> {
                    if (seq != activeLoadSeq) return@launch
                    _uiState.value = _uiState.value.copy(isLoadingMore = false)
                }
            }
        }
    }

    companion object {
        private const val PAGE_SIZE = 15

        fun normalizePriority(raw: String?): String? {
            val trimmed = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            return when (trimmed) {
                "all", "all priorities" -> null
                "low" -> "Low"
                "medium" -> "Medium"
                "high" -> "High"
                "critical" -> "Critical"
                else -> raw.trim()
            }
        }
    }
}
