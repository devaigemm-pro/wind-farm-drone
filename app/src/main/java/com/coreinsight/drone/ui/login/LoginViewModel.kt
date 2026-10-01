package com.coreinsight.drone.ui.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.coreinsight.drone.domain.model.AuthSession
import com.coreinsight.drone.domain.repository.AuthRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val authRepository: AuthRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    private val _loginEvent = MutableSharedFlow<LoginEvent>()
    val loginEvent: SharedFlow<LoginEvent> = _loginEvent.asSharedFlow()

    init {
        checkExistingSession()
    }

    private fun checkExistingSession() {
        viewModelScope.launch {
            if (authRepository.isLoggedIn()) {
                val session = authRepository.getCurrentSession()
                if (session != null) {
                    _loginEvent.emit(destinationFor(session))
                }
            }
        }
    }

    private fun destinationFor(session: AuthSession): LoginEvent {
        // Technicians go to the repair workflow; drone operators to the mission app.
        return if (session.user.role.canRepair && !session.user.role.canOperateDrone) {
            LoginEvent.NavigateToRepair
        } else {
            LoginEvent.NavigateToMain
        }
    }

    fun login(email: String, password: String) {
        if (email.isBlank() || password.isBlank()) {
            _uiState.update { it.copy(error = "Email y contraseña son requeridos") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }

            val result = authRepository.login(email, password)

            result.fold(
                onSuccess = { session ->
                    _uiState.update { it.copy(isLoading = false, error = null) }
                    _loginEvent.emit(destinationFor(session))
                },
                onFailure = { error ->
                    val errorMessage = when {
                        error.message?.contains("role") == true ->
                            "Solo inspectores y administradores pueden acceder"
                        error.message?.contains("Invalid") == true ||
                            error.message?.contains("401") == true ->
                            "Email o contraseña incorrectos"
                        else -> error.message ?: "Error de autenticación"
                    }
                    _uiState.update { it.copy(isLoading = false, error = errorMessage) }
                }
            )
        }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }
}

data class LoginUiState(
    val isLoading: Boolean = false,
    val error: String? = null
)

sealed class LoginEvent {
    data object NavigateToMain : LoginEvent()
    data object NavigateToRepair : LoginEvent()
}
