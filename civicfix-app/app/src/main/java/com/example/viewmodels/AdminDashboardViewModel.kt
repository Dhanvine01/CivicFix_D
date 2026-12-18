package com.example.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.models.AdminDashboardData
import com.example.network.ApiResult
import com.example.repositories.SuperAdminRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class AdminDashboardUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val data: AdminDashboardData? = null,
    val errorMessage: String? = null,
    val isNetworkError: Boolean = false
)

/**
 * ViewModel for Super Administrator Control Center Dashboard (V2.1).
 * Loads global municipal analytics directly from GET /api/super-admin/dashboard.
 */
class AdminDashboardViewModel(
    private val superAdminRepository: SuperAdminRepository = SuperAdminRepository()
) : ViewModel() {

    private val _uiState = MutableStateFlow(AdminDashboardUiState(isLoading = true))
    val uiState: StateFlow<AdminDashboardUiState> = _uiState.asStateFlow()

    fun loadDashboard(isPullToRefresh: Boolean = false) {
        val current = _uiState.value
        _uiState.value = current.copy(
            isLoading = !isPullToRefresh && current.data == null,
            isRefreshing = isPullToRefresh,
            errorMessage = null,
            isNetworkError = false
        )

        viewModelScope.launch {
            when (val res = superAdminRepository.getDashboard()) {
                is ApiResult.Success -> {
                    _uiState.value = AdminDashboardUiState(
                        isLoading = false,
                        isRefreshing = false,
                        data = res.data,
                        errorMessage = null,
                        isNetworkError = false
                    )
                }
                is ApiResult.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = res.message,
                        isNetworkError = res.isNetworkError
                    )
                }
            }
        }
    }
}
