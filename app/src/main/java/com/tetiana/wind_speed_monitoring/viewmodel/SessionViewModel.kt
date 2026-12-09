package com.tetiana.wind_speed_monitoring.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.tetiana.wind_speed_monitoring.data.repository.AuthRepository
import com.tetiana.wind_speed_monitoring.di.windApplication
import com.tetiana.wind_speed_monitoring.domain.model.AdminUserRow
import com.tetiana.wind_speed_monitoring.domain.model.DispatchReport
import com.tetiana.wind_speed_monitoring.domain.model.SecureProfile
import com.tetiana.wind_speed_monitoring.network.error.AppError
import com.tetiana.wind_speed_monitoring.network.error.ErrorKind
import com.tetiana.wind_speed_monitoring.network.error.asAppError
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// Результат останнього запиту до захищеного ресурсу
sealed interface SecureResult {
    data class Profile(val profile: SecureProfile) : SecureResult
    data class Dispatch(val report: DispatchReport) : SecureResult
    data class Users(val users: List<AdminUserRow>) : SecureResult
    data class Info(val text: String) : SecureResult
}

data class SessionUiState(
    val runningRequest: String? = null,  // який запит зараз виконується
    val lastRequest: String? = null,  // опис останнього виконаного запиту
    val result: SecureResult? = null,
    val error: AppError? = null
)

// ViewModel екрана сесії та доступу
// Виконує запити до захищених ресурсів і перевірки захисту, тобто запит без токена,
// підроблений чи прострочений токен і спробу зайти з недостатньою роллю
// Відповідь 401 обробляє AuthRepository, сесія закривається і з'являється загальний діалог
// Відповідь 403 показуємо тут діалогом, бо користувач у системі, але прав йому бракує
class SessionViewModel(private val authRepository: AuthRepository) : ViewModel() {

    private val _state = MutableStateFlow(SessionUiState())
    val state: StateFlow<SessionUiState> = _state.asStateFlow()

    private val _forbidden = MutableStateFlow<AppError?>(null)
    val forbidden: StateFlow<AppError?> = _forbidden.asStateFlow()

    fun loadProfile() = perform("GET /api/v1/secure/profile") {
        authRepository.profile().map { SecureResult.Profile(it) }
    }

    fun loadDispatch() = perform("GET /api/v1/secure/dispatch") {
        authRepository.dispatchReport().map { SecureResult.Dispatch(it) }
    }

    fun loadAdminUsers() = perform("GET /api/v1/secure/admin/users") {
        authRepository.adminUsers().map { SecureResult.Users(it) }
    }

    // Перевірки захисту

    fun requestWithoutToken() = perform("GET /secure/profile без Authorization") {
        authRepository.profileWithoutToken().map { SecureResult.Profile(it) }
    }

    fun tamperTokenAndCallAdmin() = perform("Підроблений токен з роллю ADMIN") {
        if (!authRepository.tamperStoredToken()) {
            Result.success(SecureResult.Info("Немає токена для підробки"))
        } else {
            authRepository.adminUsers().map { SecureResult.Users(it) }
        }
    }

    fun useExpiredToken() = perform("Прострочений токен, запит GET /secure/profile") {
        authRepository.simulateExpiredToken().map { SecureResult.Profile(it) }
    }

    // Видає новий токен зі звичайним або коротким терміном дії
    fun reissueToken(ttlSeconds: Long) = perform("POST /api/v1/auth/refresh (TTL $ttlSeconds с)") {
        authRepository.refresh(ttlSeconds).map { session ->
            SecureResult.Info("Новий токен видано, він діє до ${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(session.expiresAtMs))}")
        }
    }

    fun dismissForbidden() { _forbidden.value = null }

    private fun perform(label: String, block: suspend () -> Result<SecureResult>) {
        if (_state.value.runningRequest != null) return
        _state.update { it.copy(runningRequest = label) }
        viewModelScope.launch {
            val result = block()
            val error = result.exceptionOrNull()?.asAppError()
            if (error?.kind == ErrorKind.FORBIDDEN) _forbidden.value = error
            _state.update {
                it.copy(
                    runningRequest = null,
                    lastRequest = label,
                    result = result.getOrNull(),
                    error = error
                )
            }
        }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer { SessionViewModel(windApplication().container.authRepository) }
        }
    }
}
