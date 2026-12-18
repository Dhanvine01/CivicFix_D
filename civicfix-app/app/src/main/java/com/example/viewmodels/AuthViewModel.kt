package com.example.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.models.FieldValidationError
import com.example.models.HealthData
import com.example.models.User
import com.example.network.ApiResult
import com.example.repositories.AuthRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed class AuthUiState {
    data object Idle : AuthUiState()
    data object Loading : AuthUiState()
    data class Authenticated(val user: User) : AuthUiState()
    data class Error(
        val message: String,
        val code: String? = null,
        val fieldErrors: List<FieldValidationError> = emptyList(),
        val isNetworkError: Boolean = false
    ) : AuthUiState()
}

sealed class SplashUiState {
    data object Checking : SplashUiState()
    data object NavigateToLogin : SplashUiState()
    data class NavigateToRoleHome(val user: User) : SplashUiState()
    data class ConnectionError(val message: String) : SplashUiState()
}

sealed class HealthCheckUiState {
    data object Idle : HealthCheckUiState()
    data object Testing : HealthCheckUiState()
    data class Healthy(val health: HealthData, val testedUrl: String) : HealthCheckUiState()
    data class Failed(val message: String, val testedUrl: String) : HealthCheckUiState()
}

class AuthViewModel(
    private val repository: AuthRepository = AuthRepository()
) : ViewModel() {

    private val _authState = MutableStateFlow<AuthUiState>(AuthUiState.Idle)
    val authState: StateFlow<AuthUiState> = _authState.asStateFlow()

    private val _splashState = MutableStateFlow<SplashUiState>(SplashUiState.Checking)
    val splashState: StateFlow<SplashUiState> = _splashState.asStateFlow()

    private val _healthState = MutableStateFlow<HealthCheckUiState>(HealthCheckUiState.Idle)
    val healthState: StateFlow<HealthCheckUiState> = _healthState.asStateFlow()

    fun getCurrentBaseUrl(): String = repository.getBaseUrl()

    fun saveBaseUrl(rawUrl: String): String = repository.saveBaseUrl(rawUrl)

    fun resetAuthState() {
        _authState.value = AuthUiState.Idle
    }

    fun verifySessionOnLaunch() {
        if (!repository.isLoggedIn()) {
            _splashState.value = SplashUiState.NavigateToLogin
            return
        }

        _splashState.value = SplashUiState.Checking
        viewModelScope.launch {
            when (val result = repository.fetchProfile()) {
                is ApiResult.Success -> {
                    _splashState.value = SplashUiState.NavigateToRoleHome(result.data)
                }
                is ApiResult.Error -> {
                    if (result.httpStatus == 401 || result.httpStatus == 403) {
                        repository.logout()
                        _splashState.value = SplashUiState.NavigateToLogin
                    } else {
                        _splashState.value = SplashUiState.ConnectionError(result.message)
                    }
                }
            }
        }
    }

    fun signOutForReauth() {
        repository.logout()
        _splashState.value = SplashUiState.NavigateToLogin
    }

    fun login(email: String, password: String) {
        if (_authState.value is AuthUiState.Loading) return
        _authState.value = AuthUiState.Loading
        viewModelScope.launch {
            when (val result = repository.login(email, password)) {
                is ApiResult.Success -> {
                    _authState.value = AuthUiState.Authenticated(result.data.user)
                }
                is ApiResult.Error -> {
                    _authState.value = AuthUiState.Error(
                        message = result.message,
                        code = result.code,
                        fieldErrors = result.fieldErrors,
                        isNetworkError = result.isNetworkError
                    )
                }
            }
        }
    }

    fun register(name: String, email: String, password: String, phone: String?) {
        if (_authState.value is AuthUiState.Loading) return
        _authState.value = AuthUiState.Loading
        viewModelScope.launch {
            when (val result = repository.register(name, email, password, phone)) {
                is ApiResult.Success -> {
                    _authState.value = AuthUiState.Authenticated(result.data.user)
                }
                is ApiResult.Error -> {
                    _authState.value = AuthUiState.Error(
                        message = result.message,
                        code = result.code,
                        fieldErrors = result.fieldErrors,
                        isNetworkError = result.isNetworkError
                    )
                }
            }
        }
    }

    fun testServerConnection(candidateUrl: String) {
        if (_healthState.value is HealthCheckUiState.Testing) return
        _healthState.value = HealthCheckUiState.Testing
        viewModelScope.launch {
            when (val result = repository.checkServerHealth(candidateUrl)) {
                is ApiResult.Success -> {
                    _healthState.value = HealthCheckUiState.Healthy(
                        health = result.data,
                        testedUrl = candidateUrl
                    )
                }
                is ApiResult.Error -> {
                    _healthState.value = HealthCheckUiState.Failed(
                        message = result.message,
                        testedUrl = candidateUrl
                    )
                }
            }
        }
    }
}
