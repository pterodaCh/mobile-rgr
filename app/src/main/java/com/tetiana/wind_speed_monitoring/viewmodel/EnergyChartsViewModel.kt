package com.tetiana.wind_speed_monitoring.viewmodel

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.tetiana.wind_speed_monitoring.domain.model.Permission
import com.tetiana.wind_speed_monitoring.data.repository.WindDataRepository
import com.tetiana.wind_speed_monitoring.di.windApplication
import com.tetiana.wind_speed_monitoring.domain.logic.CategoryEnergy
import com.tetiana.wind_speed_monitoring.domain.logic.ChartInterval
import com.tetiana.wind_speed_monitoring.domain.logic.CompareBy
import com.tetiana.wind_speed_monitoring.domain.logic.EnergyBucket
import com.tetiana.wind_speed_monitoring.domain.logic.EnergyChartCalculator
import com.tetiana.wind_speed_monitoring.domain.logic.EnergyStats
import com.tetiana.wind_speed_monitoring.domain.model.MeasurementSource
import com.tetiana.wind_speed_monitoring.domain.model.TurbineFilter
import com.tetiana.wind_speed_monitoring.sensors.model.TurbineSimulationModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// Які графіки показувати на головному полотні
enum class ChartMode(val label: String) {
    COMBINED("Лінія + стовпці"),
    BARS("Стовпці"),
    LINE("Лінія")
}

data class ChartSelection(
    val interval: ChartInterval = ChartInterval.DAY,
    val compareBy: CompareBy = CompareBy.STATION,
    val mode: ChartMode = ChartMode.COMBINED
)

data class EnergyChartsState(
    val isLoading: Boolean = true,
    val selection: ChartSelection = ChartSelection(),
    val buckets: List<EnergyBucket> = emptyList(),
    val movingAverage: List<Double> = emptyList(),
    val stats: EnergyStats = EnergyStats(0.0, 0.0, 0.0, null, 0.0, 0.0),
    val categories: List<CategoryEnergy> = emptyList(),
    val isGenerating: Boolean = false
) {
    val isEmpty: Boolean get() = !isLoading && buckets.all { it.measurementCount == 0 }
}

//
//  ViewModel графіків енергії (практичне заняття 19).
//  Дані беруться з Room через Flow, тому графік оновлюється сам після будь-якого
//  нового вимірювання: ручного, з сенсора або з кнопки "Додати годину".
//  combine з'єднує вимірювання, список турбін і вибір користувача (інтервал, порівняння, режим).
//  Розрахунок йде у Dispatchers.Default через flowOn, щоб не гальмувати UI
//
class EnergyChartsViewModel(private val repository: WindDataRepository) : FeatureViewModel() {

    private val selection = MutableStateFlow(ChartSelection())

    val state: StateFlow<EnergyChartsState> = combine(
        repository.observeAllMeasurements(),
        repository.observeTurbineSummaries(TurbineFilter()),
        selection
    ) { measurements, turbines, sel ->
        val end = EnergyChartCalculator.windowEnd(measurements)
        val buckets = EnergyChartCalculator.buckets(measurements, sel.interval, end)
        EnergyChartsState(
            isLoading = false,
            selection = sel,
            buckets = buckets,
            movingAverage = EnergyChartCalculator.movingAverage(buckets.map { it.energyKwh }),
            stats = EnergyChartCalculator.stats(buckets),
            categories = EnergyChartCalculator.byCategory(measurements, turbines, sel.compareBy, sel.interval, end)
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EnergyChartsState())

    private val generating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = generating

    fun onIntervalChange(interval: ChartInterval) = selection.update { it.copy(interval = interval) }
    fun onCompareChange(compareBy: CompareBy) = selection.update { it.copy(compareBy = compareBy) }
    fun onModeChange(mode: ChartMode) = selection.update { it.copy(mode = mode) }

    //
    //  Додає по одному вимірюванню для кожної турбіни через годину після останнього.
    //  Вітер береться з моделі імітації. Це показує "реактивне" оновлення графіків.
    //  Потрібне право додавати вимірювання, тому спостерігач цієї кнопки не має
    //
    fun addSimulatedHour() {
        if (generating.value) return
        if (!requirePermission(Permission.EDIT_MEASUREMENTS)) return
        generating.value = true
        viewModelScope.launch {
            val turbines = repository.observeTurbineSummaries(TurbineFilter()).first()
            val last = EnergyChartCalculator.windowEnd(repository.observeAllMeasurements().first())
            val model = TurbineSimulationModel()
            repeat(30) { model.step(strongWind = false) }
            var failed = false
            turbines.forEach { turbine ->
                val wind = model.step(strongWind = false).windSpeed
                repository.addMeasurement(turbine.id, wind, MeasurementSource.SENSOR, last + HOUR_MS)
                    .onFailure { e ->
                        failed = true
                        handleError(e)
                    }
            }
            generating.value = false
            if (!failed) showMessage("Додано годину даних для ${turbines.size} турбін")
        }
    }

    companion object {
        private const val HOUR_MS = 3_600_000L

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer { EnergyChartsViewModel(windApplication().container.windRepository) }
        }
    }
}
