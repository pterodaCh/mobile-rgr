package com.tetiana.wind_speed_monitoring.viewmodel

import com.tetiana.wind_speed_monitoring.domain.logic.ua
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.tetiana.wind_speed_monitoring.auth.SessionManager
import com.tetiana.wind_speed_monitoring.data.local.entity.TurbineEntity
import com.tetiana.wind_speed_monitoring.data.local.entity.WindFarmEntity
import com.tetiana.wind_speed_monitoring.data.repository.WeatherRepository
import com.tetiana.wind_speed_monitoring.data.repository.WindDataRepository
import com.tetiana.wind_speed_monitoring.di.windApplication
import com.tetiana.wind_speed_monitoring.domain.logic.WindForecastCalculator
import com.tetiana.wind_speed_monitoring.domain.model.DataSourceMode
import com.tetiana.wind_speed_monitoring.domain.model.FarmForecastReport
import com.tetiana.wind_speed_monitoring.domain.model.ForecastHorizon
import com.tetiana.wind_speed_monitoring.domain.model.ForecastPointAnalysis
import com.tetiana.wind_speed_monitoring.domain.model.ForecastSort
import com.tetiana.wind_speed_monitoring.domain.model.MeasurementStatus
import com.tetiana.wind_speed_monitoring.domain.model.Permission
import com.tetiana.wind_speed_monitoring.domain.model.WeatherResult
import com.tetiana.wind_speed_monitoring.domain.model.toDisplayDate
import com.tetiana.wind_speed_monitoring.network.ConnectivityObserver
import com.tetiana.wind_speed_monitoring.network.FaultInjector
import com.tetiana.wind_speed_monitoring.network.FaultMode
import com.tetiana.wind_speed_monitoring.network.error.AppError
import com.tetiana.wind_speed_monitoring.network.error.RetryAttempt
import com.tetiana.wind_speed_monitoring.network.error.asAppError
import com.tetiana.wind_speed_monitoring.viewmodel.state.UiMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// Стан завантаження прогнозу однієї станції
sealed interface FarmLoadState {
    data object Loading : FarmLoadState
    data class Loaded(val result: WeatherResult) : FarmLoadState
    data class Failed(val error: AppError) : FarmLoadState
}

// Картка станції в огляді зі станом і прогнозом на 24 години
data class FarmOverview(
    val farm: WindFarmEntity,
    val state: FarmLoadState,
    val report24h: FarmForecastReport?
)

// Фільтри і режим, які обрав користувач
data class ForecastFilters(
    val mode: DataSourceMode = DataSourceMode.AUTO,
    val horizon: ForecastHorizon = ForecastHorizon.H24,
    val status: MeasurementStatus? = null,
    val sort: ForecastSort = ForecastSort.TIME
)

// Деталі обраної станції
data class SelectedForecast(
    val farm: WindFarmEntity,
    val state: FarmLoadState,
    val result: WeatherResult?,
    val report: FarmForecastReport?,
    val visiblePoints: List<ForecastPointAnalysis>
)

data class ForecastUiState(
    val isInitializing: Boolean = true,
    val overview: List<FarmOverview> = emptyList(),
    val selected: SelectedForecast? = null,
    val filters: ForecastFilters = ForecastFilters(),
    val isRefreshing: Boolean = false,
    val retryInfo: String? = null,
    val isOnline: Boolean = true,
    val hasApiKey: Boolean = true
)

// ViewModel прогнозу вітру та генерації
// Усі станції завантажуються паралельно, тож чекаємо лише найдовший запит, а не суму
// Стан будується з потоків станцій і турбін із Room, результатів API,
// фільтрів і обраної станції, а розрахунок виконується у фоні
// Зміна фільтра чи горизонту не робить нового запиту, просто перераховується звіт
// Тимчасові помилки показуємо у Snackbar з повтором, а критичні діалогом
// Права перевіряються і в інтерфейсі, і тут, щоб дію не можна було викликати в обхід кнопки
class ForecastViewModel(
    private val weatherRepository: WeatherRepository,
    private val windRepository: WindDataRepository,
    connectivity: ConnectivityObserver,
    faultInjector: FaultInjector
) : ViewModel() {

    private val loads = MutableStateFlow<Map<Long, FarmLoadState>>(emptyMap())
    private val filters = MutableStateFlow(ForecastFilters())
    private val selectedFarmId = MutableStateFlow<Long?>(null)
    private val refreshing = MutableStateFlow(false)
    private val retryInfo = MutableStateFlow<String?>(null)

    // Діалог для критичних помилок на кшталт поганого ключа API, 401 чи 403
    private val _dialogError = MutableStateFlow<AppError?>(null)
    val dialogError: StateFlow<AppError?> = _dialogError.asStateFlow()

    private val _messages = Channel<UiMessage>(Channel.BUFFERED)
    val messages: Flow<UiMessage> = _messages.receiveAsFlow()

    private var refreshJob: Job? = null

    // Мережа вважається доступною, лише якщо на екрані діагностики не ввімкнено імітацію її відсутності
    private val online = combine(connectivity.onlineState, faultInjector.mode) { real, fault ->
        real && fault != FaultMode.OFFLINE
    }

    private data class Inputs(
        val farms: List<WindFarmEntity>,
        val turbines: List<TurbineEntity>,
        val loads: Map<Long, FarmLoadState>
    )

    private data class Flags(val refreshing: Boolean, val retryInfo: String?, val online: Boolean)

    val uiState: StateFlow<ForecastUiState> = combine(
        combine(weatherRepository.observeFarms(), weatherRepository.observeTurbines(), loads, ::Inputs),
        filters,
        selectedFarmId,
        combine(refreshing, retryInfo, online, ::Flags)
    ) { inputs, f, selectedId, flags -> buildState(inputs, f, selectedId, flags) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ForecastUiState())

    init {
        // Перше завантаження стартує, щойно в Room з'являться станції
        viewModelScope.launch {
            val farms = weatherRepository.observeFarms().first { it.isNotEmpty() }
            if (selectedFarmId.value == null) selectedFarmId.value = farms.first().id
            refreshAll()
        }
    }

    // Дії користувача

    fun selectFarm(id: Long) { selectedFarmId.value = id }
    fun onHorizonChange(horizon: ForecastHorizon) = filters.update { it.copy(horizon = horizon) }
    fun onStatusFilterChange(status: MeasurementStatus?) = filters.update { it.copy(status = status) }
    fun onSortChange(sort: ForecastSort) = filters.update { it.copy(sort = sort) }
    fun dismissDialog() { _dialogError.value = null }

    // Після зміни джерела даних одразу перезавантажуємо прогноз
    fun onModeChange(mode: DataSourceMode) {
        if (mode == DataSourceMode.NETWORK_ONLY && !SessionManager.can(Permission.REFRESH_FORECAST)) {
            _messages.trySend(UiMessage("Режим \"Лише мережа\" доступний оператору та адміністратору", isError = true))
            return
        }
        if (filters.value.mode == mode) return
        filters.update { it.copy(mode = mode) }
        refreshAll()
    }

    // Кнопка оновлення робить примусовий запит до API в обхід кешу
    fun forceRefresh() {
        if (!SessionManager.can(Permission.REFRESH_FORECAST)) {
            _messages.trySend(UiMessage("Примусове оновлення доступне оператору та адміністратору", isError = true))
            return
        }
        refreshAll(force = true)
    }

    fun refreshAll(force: Boolean = false) {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            refreshing.value = true
            val farms = weatherRepository.observeFarms().first()
            val mode = if (force) DataSourceMode.NETWORK_ONLY else filters.value.mode

            // Станції без даних показують спінер, а станції з даними лишаються на екрані під час оновлення
            loads.update { current ->
                current + farms.filter { current[it.id] !is FarmLoadState.Loaded }.associate { it.id to FarmLoadState.Loading }
            }

            val results = farms.map { farm ->
                async { farm to weatherRepository.getFarmWeather(farm, mode) { onRetryAttempt(it) } }
            }.awaitAll()

            val newStates = results.associate { (farm, result) ->
                farm.id to result.fold(
                    onSuccess = { FarmLoadState.Loaded(it) },
                    onFailure = { FarmLoadState.Failed(it.asAppError()) }
                )
            }
            // Якщо оновлення не вдалося, а старі дані є, залишаємо їх і повідомляємо про помилку
            loads.update { current ->
                current + newStates.mapValues { (id, state) ->
                    if (state is FarmLoadState.Failed && current[id] is FarmLoadState.Loaded) current.getValue(id) else state
                }
            }
            reportOutcome(results)
            retryInfo.value = null
            refreshing.value = false
        }
    }

    // Поточний вітер з API записується в журнали вимірювань турбін обраної станції
    fun importCurrentWind() {
        if (!SessionManager.can(Permission.IMPORT_FORECAST)) {
            _messages.trySend(UiMessage("Імпорт у журнал доступний оператору та адміністратору", isError = true))
            return
        }
        val selected = uiState.value.selected ?: return
        val report = selected.report ?: return
        val result = selected.result ?: return
        viewModelScope.launch {
            windRepository.importWeatherMeasurements(
                farmId = selected.farm.id,
                hubWindSpeed = report.current.hubWindSpeed,
                timestamp = result.weather.current.timestamp
            ).onSuccess { count ->
                _messages.trySend(
                    UiMessage("Додано $count вимірювань: ${"%.1f".format(report.current.hubWindSpeed)} м/с (${result.weather.source.label})")
                )
            }.onFailure { e -> _messages.trySend(UiMessage(e.message ?: "Не вдалося імпортувати", isError = true)) }
        }
    }

    // Внутрішня логіка

    private suspend fun onRetryAttempt(attempt: RetryAttempt) {
        val seconds = (attempt.delayMs / 100) / 10.0
        retryInfo.value = "${attempt.error.source}, ${attempt.error.codeLabel}, спроба ${attempt.nextAttempt} з ${attempt.maxAttempts} через ${seconds.ua(1)} с"
    }

    // Одне зведене повідомлення замість окремого Snackbar для кожної станції
    private fun reportOutcome(results: List<Pair<WindFarmEntity, Result<WeatherResult>>>) {
        val failures = results.mapNotNull { (farm, r) -> r.exceptionOrNull()?.let { farm to it.asAppError() } }
        val fallbacks = results.mapNotNull { (farm, r) -> r.getOrNull()?.takeIf { it.warning != null }?.let { farm to it } }

        val critical = failures.firstOrNull { it.second.isCritical }?.second
            ?: fallbacks.firstOrNull { it.second.warning?.isCritical == true }?.second?.warning
        if (critical != null) {
            _dialogError.value = critical
            return
        }
        when {
            failures.isNotEmpty() -> {
                val (farm, error) = failures.first()
                val suffix = if (failures.size > 1) " і ще станцій: ${failures.size - 1}" else ""
                _messages.trySend(UiMessage("${farm.name}: ${error.title}$suffix", retryable = true, isError = true))
            }
            fallbacks.isNotEmpty() -> {
                val (_, result) = fallbacks.first()
                val warning = result.warning ?: return
                _messages.trySend(
                    UiMessage(
                        "${warning.title}, показано офлайн-кеш від ${result.weather.fetchedAt.toDisplayDate()}",
                        retryable = true, isError = true
                    )
                )
            }
        }
    }

    private fun buildState(inputs: Inputs, f: ForecastFilters, selectedId: Long?, flags: Flags): ForecastUiState {
        val turbinesByFarm = inputs.turbines.groupBy { it.farmId }

        fun reportFor(farmId: Long, state: FarmLoadState?, horizon: ForecastHorizon): FarmForecastReport? =
            (state as? FarmLoadState.Loaded)?.let {
                WindForecastCalculator.buildReport(it.result.weather, turbinesByFarm[farmId].orEmpty(), horizon)
            }

        val overview = inputs.farms.map { farm ->
            val state = inputs.loads[farm.id] ?: FarmLoadState.Loading
            FarmOverview(farm, state, reportFor(farm.id, state, ForecastHorizon.H24))
        }

        val selectedFarm = inputs.farms.firstOrNull { it.id == selectedId } ?: inputs.farms.firstOrNull()
        val selected = selectedFarm?.let { farm ->
            val state = inputs.loads[farm.id] ?: FarmLoadState.Loading
            val report = reportFor(farm.id, state, f.horizon)
            val points = report?.points.orEmpty()
                .filter { f.status == null || it.status == f.status }
                .let { list ->
                    when (f.sort) {
                        ForecastSort.TIME -> list.sortedBy { it.point.timestamp }
                        ForecastSort.POWER_DESC -> list.sortedByDescending { it.farmPowerKw }
                        ForecastSort.WIND_DESC -> list.sortedByDescending { it.hubWindSpeed }
                    }
                }
            SelectedForecast(farm, state, (state as? FarmLoadState.Loaded)?.result, report, points)
        }

        return ForecastUiState(
            isInitializing = inputs.farms.isEmpty(),
            overview = overview,
            selected = selected,
            filters = f,
            isRefreshing = flags.refreshing,
            retryInfo = flags.retryInfo,
            isOnline = flags.online,
            hasApiKey = weatherRepository.hasPrimaryApiKey
        )
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val container = windApplication().container
                ForecastViewModel(
                    weatherRepository = container.weatherRepository,
                    windRepository = container.windRepository,
                    connectivity = container.connectivityObserver,
                    faultInjector = container.faultInjector
                )
            }
        }
    }
}
