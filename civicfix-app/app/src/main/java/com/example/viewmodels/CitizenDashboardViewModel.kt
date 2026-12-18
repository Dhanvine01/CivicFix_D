package com.example.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.network.ApiResult
import com.example.repositories.CitizenDashboardSummary
import com.example.repositories.IssueRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed class CitizenDashboardUiState {
    data object Loading : CitizenDashboardUiState()
    data class Success(val summary: CitizenDashboardSummary) : CitizenDashboardUiState()
    data class Error(
        val message: String,
        val isNetworkError: Boolean = false
    ) : CitizenDashboardUiState()
}

class CitizenDashboardViewModel(
    private val issueRepository: IssueRepository = IssueRepository()
) : ViewModel() {

    private val _uiState = MutableStateFlow<CitizenDashboardUiState>(CitizenDashboardUiState.Loading)
    val uiState: StateFlow<CitizenDashboardUiState> = _uiState.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    fun loadDashboard(isPullToRefresh: Boolean = false) {
        if (isPullToRefresh) {
            _isRefreshing.value = true
        } else if (_uiState.value !is CitizenDashboardUiState.Success) {
            _uiState.value = CitizenDashboardUiState.Loading
        }

        viewModelScope.launch {
            when (val result = issueRepository.getCitizenDashboardData()) {
                is ApiResult.Success -> {
                    _uiState.value = CitizenDashboardUiState.Success(result.data)
                }
                is ApiResult.Error -> {
                    _uiState.value = CitizenDashboardUiState.Error(
                        message = result.message,
                        isNetworkError = result.isNetworkError
                    )
                }
            }
            _isRefreshing.value = false
        }
    }
}
