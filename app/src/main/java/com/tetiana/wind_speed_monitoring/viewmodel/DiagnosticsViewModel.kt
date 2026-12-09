package com.tetiana.wind_speed_monitoring.viewmodel

import com.tetiana.wind_speed_monitoring.domain.logic.ua
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.tetiana.wind_speed_monitoring.auth.SessionManager
import com.tetiana.wind_speed_monitoring.data.remote.ApiKeyProvider
import com.tetiana.wind_speed_monitoring.data.repository.AuthRepository
import com.tetiana.wind_speed_monitoring.data.repository.WeatherRepository
import com.tetiana.wind_speed_monitoring.di.windApplication
import com.tetiana.wind_speed_monitoring.domain.model.DataSourceMode
import com.tetiana.wind_speed_monitoring.domain.model.Permission
import com.tetiana.wind_speed_monitoring.network.ConnectivityObserver
import com.tetiana.wind_speed_monitoring.network.FaultInjector
import com.tetiana.wind_speed_monitoring.network.FaultMode
import com.tetiana.wind_speed_monitoring.network.FaultTarget
import com.tetiana.wind_speed_monitoring.network.RetryPolicy
import com.tetiana.wind_speed_monitoring.network.error.AppError
import com.tetiana.wind_speed_monitoring.network.error.ErrorKind
import com.tetiana.wind_speed_monitoring.network.error.ErrorLogEntry
import com.tetiana.wind_speed_monitoring.network.error.ErrorLogger
import com.tetiana.wind_speed_monitoring.network.error.RetryAttempt
import com.tetiana.wind_speed_monitoring.network.error.asAppError
import com.tetiana.wind_speed_monitoring.viewmodel.state.UiMessage
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// Результат тестового запиту
data class DiagnosticResult(
    val label: String,
    val success: Boolean,
    val message: String,
    val attempts: Int,
    val durationMs: Long,
    val error: AppError? = null
)

data class DiagnosticsUiState(
    val isOnline: Boolean = true,
    val faultMode: FaultMode = FaultMode.NONE,
    val faultTarget: FaultTarget = FaultTarget.WEATHER,
    val runningTest: String? = null,
    val retryInfo: String? = null,
    val lastResult: DiagnosticResult? = null,
    val kindFilter: ErrorKind? = null,
    val entries: List<ErrorLogEntry> = emptyList(),
    val totalEntries: Int = 0
)

// ViewModel екрана діагностики мережі
// Тут можна відтворити кожен тип помилки і побачити всю обробку,
// від імітованого збою і класифікації через повтори з попередженнями в журналі
// до остаточної помилки, яку показуємо у Snackbar, діалозі чи панелі результату
class DiagnosticsViewModel(
    private val weatherRepository: WeatherRepository,
    private val authRepository: AuthRepository,
    private val faultInjector: FaultInjector,
    private val errorLogger: ErrorLogger,
    connectivity: ConnectivityObserver,
    val apiKeys: ApiKeyProvider
) : ViewModel() {

    private val runningTest = MutableStateFlow<String?>(null)
    private val retryInfo = MutableStateFlow<String?>(null)
    private val lastResult = MutableStateFlow<DiagnosticResult?>(null)
    private val kindFilter = MutableStateFlow<ErrorKind?>(null)

    private val _dialogError = MutableStateFlow<AppError?>(null)
    val dialogError: StateFlow<AppError?> = _dialogError.asStateFlow()

    private val _messages = Channel<UiMessage>(Channel.BUFFERED)
    val messages: Flow<UiMessage> = _messages.receiveAsFlow()

    // Останній тест, щоб кнопка повтору в Snackbar могла запустити його знову
    private var lastTest: (() -> Unit)? = null

    val retryPolicyDescription: String = RetryPolicy.Default.describe()
    val logFilePath: String get() = errorLogger.filePath

    private data class Progress(val running: String?, val retry: String?, val result: DiagnosticResult?)

    val uiState: StateFlow<DiagnosticsUiState> = combine(
        combine(connectivity.onlineState, faultInjector.mode, faultInjector.target) { online, mode, target -> Triple(online, mode, target) },
        combine(runningTest, retryInfo, lastResult, ::Progress),
        errorLogger.entries,
        kindFilter
    ) { (online, mode, target), progress, entries, filter ->
        DiagnosticsUiState(
            isOnline = online && mode != FaultMode.OFFLINE,
            faultMode = mode,
            faultTarget = target,
            runningTest = progress.running,
            retryInfo = progress.retry,
            lastResult = progress.result,
            kindFilter = filter,
            entries = if (filter == null) entries else entries.filter { it.kind == filter },
            totalEntries = entries.size
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DiagnosticsUiState())

    // Імітація збоїв

    fun onFaultModeChange(mode: FaultMode) = faultInjector.setMode(mode)
    fun onFaultTargetChange(target: FaultTarget) = faultInjector.setTarget(target)
    fun onKindFilterChange(kind: ErrorKind?) { kindFilter.value = kind }
    fun dismissDialog() { _dialogError.value = null }
    fun retryLastTest() { lastTest?.invoke() }

    // Тестові запити

    // Справжній запит до погодного API без кешу і без запасного варіанту з кешу
    fun testWeatherApi() {
        lastTest = { testWeatherApi() }
        runTest("Погодне API: прогноз першої станції") { onRetry ->
            val farm = weatherRepository.firstFarm()
                ?: return@runTest Result.failure(IllegalStateException("У базі немає станцій"))
            weatherRepository.getFarmWeather(farm, DataSourceMode.NETWORK_ONLY, onRetry).map { result ->
                val w = result.weather
                "${w.source.label}: ${w.forecast.size} точок прогнозу, вітер зараз ${w.current.windSpeed10m.ua(1)} м/с" +
                    (w.fallbackReason?.let { " (резерв: $it)" } ?: "")
            }
        }
    }

    // Тестовий ресурс сервера, який повертає заданий HTTP-код
    fun testHttpCode(code: Int) {
        lastTest = { testHttpCode(code) }
        runTest("Backend: GET /diagnostics/status/$code") { onRetry ->
            authRepository.diagnosticStatus(code, onRetry)
        }
    }

    // Журнал і кеші

    fun clearLog() {
        if (!SessionManager.can(Permission.CLEAR_ERROR_LOG)) {
            _messages.trySend(UiMessage("Очищення журналу доступне лише адміністратору", isError = true))
            return
        }
        viewModelScope.launch {
            errorLogger.clear()
            _messages.trySend(UiMessage("Журнал помилок очищено"))
        }
    }

    fun clearCaches() {
        if (!SessionManager.can(Permission.CLEAR_ERROR_LOG)) {
            _messages.trySend(UiMessage("Очищення кешів доступне лише адміністратору", isError = true))
            return
        }
        viewModelScope.launch {
            weatherRepository.clearCaches()
            _messages.trySend(UiMessage("Кеш прогнозів (пам'ять + Room) очищено"))
        }
    }

    fun exportLogText(): String = errorLogger.exportText().ifBlank { "Журнал помилок порожній" }

    // Допоміжні функції

    private fun runTest(label: String, block: suspend (suspend (RetryAttempt) -> Unit) -> Result<String>) {
        if (runningTest.value != null) return
        runningTest.value = label
        lastResult.value = null
        viewModelScope.launch {
            var attempts = 1
            val started = System.currentTimeMillis()
            val result = block { attempt ->
                attempts = attempt.nextAttempt
                retryInfo.value = "${attempt.error.codeLabel}, ${attempt.error.title.lowercase()}, спроба ${attempt.nextAttempt} з ${attempt.maxAttempts} через ${attempt.delayMs} мс"
            }
            val duration = System.currentTimeMillis() - started
            val error = result.exceptionOrNull()?.asAppError()
            lastResult.value = DiagnosticResult(
                label = label,
                success = result.isSuccess,
                message = result.getOrNull() ?: error?.message.orEmpty(),
                attempts = attempts,
                durationMs = duration,
                error = error
            )
            retryInfo.value = null
            runningTest.value = null

            when {
                error == null -> _messages.trySend(UiMessage("Успіх за $attempts спроб(и), $duration мс"))
                error.isCritical -> _dialogError.value = error
                else -> _messages.trySend(UiMessage.from(error))
            }
        }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val c = windApplication().container
                DiagnosticsViewModel(
                    weatherRepository = c.weatherRepository,
                    authRepository = c.authRepository,
                    faultInjector = c.faultInjector,
                    errorLogger = c.errorLogger,
                    connectivity = c.connectivityObserver,
                    apiKeys = c.apiKeyProvider
                )
            }
        }
    }
}
