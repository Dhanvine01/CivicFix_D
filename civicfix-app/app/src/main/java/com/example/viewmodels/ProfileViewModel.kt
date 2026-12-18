package com.example.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.models.User
import com.example.network.ApiResult
import com.example.repositories.AuthRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed class ProfileActionState {
    data object Idle : ProfileActionState()
    data object Submitting : ProfileActionState()
    data class Success(val message: String) : ProfileActionState()
    data class Error(val message: String) : ProfileActionState()
}

data class ProfileUiState(
    val isLoading: Boolean = false,
    val user: User? = null,
    val serverUrl: String = "",
    val errorMessage: String? = null
)

/**
 * Shared Profile ViewModel for both Citizen Profile (Phase 7) and Admin Profile (Phase 9).
 * Syncs live account info via GET /api/auth/profile and updates name/phone or password via PUT /api/auth/profile.
 */
class ProfileViewModel(
    private val authRepository: AuthRepository = AuthRepository()
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        ProfileUiState(
            isLoading = false,
            user = authRepository.getCachedUser(),
            serverUrl = authRepository.getBaseUrl()
        )
    )
    val uiState: StateFlow<ProfileUiState> = _uiState.asStateFlow()

    private val _actionState = MutableStateFlow<ProfileActionState>(ProfileActionState.Idle)
    val actionState: StateFlow<ProfileActionState> = _actionState.asStateFlow()

    fun refreshProfile() {
        _uiState.value = _uiState.value.copy(
            isLoading = true,
            serverUrl = authRepository.getBaseUrl(),
            errorMessage = null
        )

        viewModelScope.launch {
            when (val res = authRepository.fetchProfile()) {
                is ApiResult.Success -> {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        user = res.data,
                        serverUrl = authRepository.getBaseUrl(),
                        errorMessage = null
                    )
                }
                is ApiResult.Error -> {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        user = _uiState.value.user ?: authRepository.getCachedUser(),
                        serverUrl = authRepository.getBaseUrl(),
                        errorMessage = res.message
                    )
                }
            }
        }
    }

    fun updateProfileDetails(name: String, phone: String?) {
        if (_actionState.value is ProfileActionState.Submitting) return
        _actionState.value = ProfileActionState.Submitting

        viewModelScope.launch {
            val cleanPhone = phone?.trim().orEmpty()
            when (val res = authRepository.updateProfile(name = name.trim(), phone = cleanPhone)) {
                is ApiResult.Success -> {
                    _uiState.value = _uiState.value.copy(user = res.data)
                    _actionState.value = ProfileActionState.Success(
                        res.message.takeIf { it.isNotBlank() } ?: "Profile updated successfully."
                    )
                }
                is ApiResult.Error -> {
                    _actionState.value = ProfileActionState.Error(res.message)
                }
            }
        }
    }

    fun changePassword(currentPassword: String, newPassword: String) {
        if (_actionState.value is ProfileActionState.Submitting) return
        _actionState.value = ProfileActionState.Submitting

        viewModelScope.launch {
            when (
                val res = authRepository.updateProfile(
                    currentPassword = currentPassword,
                    newPassword = newPassword
                )
            ) {
                is ApiResult.Success -> {
                    _uiState.value = _uiState.value.copy(user = res.data)
                    _actionState.value = ProfileActionState.Success(
                        res.message.takeIf { it.isNotBlank() } ?: "Password changed successfully."
                    )
                }
                is ApiResult.Error -> {
                    _actionState.value = ProfileActionState.Error(res.message)
                }
            }
        }
    }

    fun clearActionState() {
        _actionState.value = ProfileActionState.Idle
    }
}
