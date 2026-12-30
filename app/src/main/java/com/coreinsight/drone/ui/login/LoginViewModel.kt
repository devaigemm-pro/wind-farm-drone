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
    private val authRepository: AuthRepository,
    private val networkMonitor: com.coreinsight.drone.sync.NetworkMonitor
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
            // Token válido → auto-login normal.
            if (authRepository.isLoggedIn()) {
                authRepository.getCurrentSession()?.let { _loginEvent.emit(destinationFor(it)) }
                return@launch
            }
            // Sin sesión guardada → pantalla de login.
            if (authRepository.getOfflineSession() == null) return@launch
            // Token vencido (dura 1 h) con señal → renovarlo en vez de pedir login.
            // Si falla por red/servidor la sesión se conserva y se entra igual; solo si el
            // servidor RECHAZA el refresh token (400/401/403) se borra y queda en el login.
            if (networkMonitor.isOnlineNow()) authRepository.refreshToken()
            authRepository.getOfflineSession()?.let { _loginEvent.emit(destinationFor(it)) }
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

            // Sin red: validar contra la credencial del último login online en este equipo.
            if (!networkMonitor.isOnlineNow()) {
                loginOfflineOrFail(email, password)
                return@launch
            }

            val result = authRepository.login(email, password)

            result.fold(
                onSuccess = { session ->
                    _uiState.update { it.copy(isLoading = false, error = null) }
                    _loginEvent.emit(destinationFor(session))
                },
                onFailure = { error ->
                    // Señal débil (red "conectada" pero sin respuesta): si es el mismo usuario
                    // que ya entró antes, usar la sesión guardada en vez de bloquearlo.
                    if (error is java.io.IOException) {
                        loginOfflineOrFail(email, password)
                        return@fold
                    }
                    val errorMessage = when {
                        error.message?.contains("role") == true ->
                            "Solo inspectores y administradores pueden acceder"
                        error.message?.contains("Invalid") == true ||
                            error.message?.contains("401") == true ->
                            "Email o contraseña incorrectos"
                        error is java.net.UnknownHostException ||
                            error is java.net.ConnectException ||
                            error is java.net.SocketTimeoutException ||
                            error.message?.contains("Unable to resolve host", ignoreCase = true) == true ->
                            "Sin conexión. Verifica tu red o inicia sesión offline si ya has entrado antes."
                        else -> error.message ?: "Error de autenticación"
                    }
                    _uiState.update { it.copy(isLoading = false, error = errorMessage) }
                }
            )
        }
    }

    private suspend fun loginOfflineOrFail(email: String, password: String) {
        val offline = authRepository.loginOffline(email, password)
        if (offline != null) {
            _uiState.update { it.copy(isLoading = false, error = null) }
            _loginEvent.emit(destinationFor(offline))
        } else {
            _uiState.update {
                it.copy(
                    isLoading = false,
                    error = "Sin conexión. Para entrar sin red debes haber iniciado sesión con " +
                        "internet al menos una vez en este equipo con este email y contraseña."
                )
            }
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
