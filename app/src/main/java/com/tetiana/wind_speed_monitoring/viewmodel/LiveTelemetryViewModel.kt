package com.tetiana.wind_speed_monitoring.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.tetiana.wind_speed_monitoring.auth.SessionManager
import com.tetiana.wind_speed_monitoring.data.local.entity.WindFarmEntity
import com.tetiana.wind_speed_monitoring.data.repository.WindDataRepository
import com.tetiana.wind_speed_monitoring.data.telemetry.TelemetryHub
import com.tetiana.wind_speed_monitoring.data.telemetry.TelemetryLogEntry
import com.tetiana.wind_speed_monitoring.di.windApplication
import com.tetiana.wind_speed_monitoring.domain.model.FleetTelemetry
import com.tetiana.wind_speed_monitoring.domain.model.Permission
import com.tetiana.wind_speed_monitoring.domain.model.SensorLink
import com.tetiana.wind_speed_monitoring.domain.model.TurbineTelemetry
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlin.math.abs

// Сортування турбін на екрані телеметрії
enum class TelemetrySort(val label: String) {
    NAME("За назвою"),
    POWER("За потужністю"),
    WIND("За вітром"),
    DEVIATION("За відхиленням від прогнозу")
}

data class TelemetryFilter(
    val farmId: Long? = null,
    val onlyProblems: Boolean = false,
    val sort: TelemetrySort = TelemetrySort.NAME
)

data class LiveTelemetryUiState(
    val fleet: FleetTelemetry = FleetTelemetry(),
    val farms: List<WindFarmEntity> = emptyList(),
    val filter: TelemetryFilter = TelemetryFilter(),
    val visible: List<TurbineTelemetry> = emptyList(),
    val log: List<TelemetryLogEntry> = emptyList()
)

// ViewModel екрана живої телеметрії
// Сама нічого не генерує, а лише підписується на гарячі потоки TelemetryHub
// і поєднує їх зі своїми фільтрами через combine
// Журнал подій приходить з SharedFlow і накопичується оператором runningFold
class LiveTelemetryViewModel(
    private val hub: TelemetryHub,
    windRepository: WindDataRepository
) : ViewModel() {

    private val filter = MutableStateFlow(TelemetryFilter())

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    private val log: Flow<List<TelemetryLogEntry>> = hub.events
        .runningFold(emptyList()) { acc, entry -> (listOf(entry) + acc).take(LOG_ON_SCREEN) }

    val uiState: StateFlow<LiveTelemetryUiState> = combine(
        hub.fleet,
        windRepository.observeFarms(),
        filter,
        log
    ) { fleet, farms, f, entries ->
        LiveTelemetryUiState(fleet, farms, f, visibleTurbines(fleet.turbines, f), entries)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LiveTelemetryUiState())

    fun onFarmFilterChange(farmId: Long?) = filter.update { it.copy(farmId = farmId) }
    fun onOnlyProblemsChange(value: Boolean) = filter.update { it.copy(onlyProblems = value) }
    fun onSortChange(sort: TelemetrySort) = filter.update { it.copy(sort = sort) }

    fun togglePause() = hub.setPaused(!hub.isPaused.value)

    fun injectShortFault(turbine: TurbineTelemetry) {
        if (ensureCanControl()) hub.injectShortFault(turbine)
    }

    fun injectLinkLoss(turbine: TurbineTelemetry) {
        if (ensureCanControl()) hub.injectLinkLoss(turbine)
    }

    fun reconnect(turbine: TurbineTelemetry) {
        if (ensureCanControl()) hub.reconnect(turbine)
    }

    // Керувати датчиками можуть оператор і адміністратор, спостерігач лише дивиться
    private fun ensureCanControl(): Boolean {
        val allowed = SessionManager.can(Permission.POLL_SENSORS)
        if (!allowed) _messages.trySend("Керування датчиками доступне оператору та адміністратору")
        return allowed
    }

    private fun visibleTurbines(all: List<TurbineTelemetry>, f: TelemetryFilter): List<TurbineTelemetry> {
        val filtered = all
            .filter { f.farmId == null || it.farmId == f.farmId }
            .filter { !f.onlyProblems || it.link != SensorLink.ONLINE || abs(it.deviation ?: 0.0) > PROBLEM_DEVIATION }
        return when (f.sort) {
            TelemetrySort.NAME -> filtered.sortedBy { it.name }
            TelemetrySort.POWER -> filtered.sortedByDescending { it.powerKw }
            TelemetrySort.WIND -> filtered.sortedByDescending { it.windSpeed }
            TelemetrySort.DEVIATION -> filtered.sortedByDescending { abs(it.deviation ?: 0.0) }
        }
    }

    companion object {
        private const val LOG_ON_SCREEN = 12
        // Відхилення від прогнозу понад 3 м/с вважаємо проблемою
        private const val PROBLEM_DEVIATION = 3.0

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val c = windApplication().container
                LiveTelemetryViewModel(c.telemetryHub, c.windRepository)
            }
        }
    }
}
