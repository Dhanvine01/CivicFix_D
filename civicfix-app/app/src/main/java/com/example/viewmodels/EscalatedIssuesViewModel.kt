package com.example.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.models.Issue
import com.example.network.ApiResult
import com.example.repositories.SuperAdminRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class EscalationListMode {
    ESCALATED,
    OVERDUE
}

data class EscalatedIssuesUiState(
    val mode: EscalationListMode = EscalationListMode.ESCALATED,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val items: List<Issue> = emptyList(),
    val currentPage: Int = 1,
    val totalCount: Int = 0,
    val hasNextPage: Boolean = false,
    val escalationThresholdHours: Int = 72,
    val errorMessage: String? = null,
    val isNetworkError: Boolean = false
)

/**
 * ViewModel for Super Admin Escalated & Overdue Issues screen (V2.1).
 * Switches cleanly between GET /api/super-admin/escalations and GET /api/super-admin/overdue.
 */
class EscalatedIssuesViewModel(
    private val superAdminRepository: SuperAdminRepository = SuperAdminRepository()
) : ViewModel() {

    private val _uiState = MutableStateFlow(EscalatedIssuesUiState(isLoading = true))
    val uiState: StateFlow<EscalatedIssuesUiState> = _uiState.asStateFlow()

    private var activeLoadJob: Job? = null

    fun setMode(mode: EscalationListMode, forceReload: Boolean = false) {
        if (!forceReload && mode == _uiState.value.mode && _uiState.value.items.isNotEmpty()) return
        _uiState.value = _uiState.value.copy(mode = mode, items = emptyList())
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

        val mode = _uiState.value.mode
        activeLoadJob = viewModelScope.launch {
            val res = when (mode) {
                EscalationListMode.ESCALATED -> superAdminRepository.getEscalations(page = 1, limit = PAGE_SIZE)
                EscalationListMode.OVERDUE -> superAdminRepository.getOverdue(page = 1, limit = PAGE_SIZE)
            }
            when (res) {
                is ApiResult.Success -> {
                    val paged = res.data
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        items = paged.items,
                        currentPage = paged.pagination.page,
                        totalCount = paged.pagination.total,
                        hasNextPage = paged.pagination.hasNext,
                        escalationThresholdHours = paged.escalationThresholdHours
                            ?: _uiState.value.escalationThresholdHours,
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
        _uiState.value = state.copy(isLoadingMore = true)

        viewModelScope.launch {
            val res = when (state.mode) {
                EscalationListMode.ESCALATED -> superAdminRepository.getEscalations(page = nextPage, limit = PAGE_SIZE)
                EscalationListMode.OVERDUE -> superAdminRepository.getOverdue(page = nextPage, limit = PAGE_SIZE)
            }
            when (res) {
                is ApiResult.Success -> {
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
                    _uiState.value = _uiState.value.copy(isLoadingMore = false)
                }
            }
        }
    }

    companion object {
        private const val PAGE_SIZE = 15
    }
}
