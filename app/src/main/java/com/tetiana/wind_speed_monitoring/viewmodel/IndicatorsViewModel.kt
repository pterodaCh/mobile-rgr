package com.tetiana.wind_speed_monitoring.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.tetiana.wind_speed_monitoring.components.sensors.IndicatorPalette
import com.tetiana.wind_speed_monitoring.components.sensors.IndicatorStyle
import com.tetiana.wind_speed_monitoring.di.windApplication
import com.tetiana.wind_speed_monitoring.sensors.SensorRepository
import com.tetiana.wind_speed_monitoring.sensors.SensorSettingsStore
import com.tetiana.wind_speed_monitoring.sensors.model.SensorKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

//
//  Дані для користувацьких компонентів.
//  Порожній список осей означає, що сенсора немає або дані ще не прийшли
//
data class IndicatorData(
    val accel: List<Float> = emptyList(),
    val gyro: List<Float> = emptyList(),
    val headingDeg: Double? = null,
    val vibration: Double = 0.0,
    val windSpeed: Double = 0.0,
    val generatorTemp: Double = 0.0,
    val hasAccelerometer: Boolean = false,
    val hasGyroscope: Boolean = false,
    val hasCompass: Boolean = false,
    val vibrationThreshold: Double? = null,
    val windThreshold: Double? = null,
    val tempThreshold: Double? = null
)

//
//  ViewModel екрана індикаторів (практичне заняття 20).
//  data бере останні показання з гарячого StateFlow SensorRepository.
//  style зберігає налаштування вигляду компонентів: палітру, масштаб, товщину,
//  підсилення векторів і сітку. Обидва потоки це StateFlow,
//  тому Compose перемальовує компоненти при кожній зміні
//
class IndicatorsViewModel(
    private val repository: SensorRepository,
    settingsStore: SensorSettingsStore
) : ViewModel() {

    private val _style = MutableStateFlow(IndicatorStyle())
    val style: StateFlow<IndicatorStyle> = _style.asStateFlow()

    val data: StateFlow<IndicatorData> =
        combine(repository.latest, settingsStore.settings) { latest, settings ->
            fun valid(kind: SensorKind) = latest[kind]?.takeIf { it.isValid }
            IndicatorData(
                accel = valid(SensorKind.VIBRATION)?.axes.orEmpty(),
                gyro = valid(SensorKind.ROTATION)?.axes.orEmpty(),
                headingDeg = valid(SensorKind.HEADING)?.value,
                vibration = valid(SensorKind.VIBRATION)?.value ?: 0.0,
                windSpeed = valid(SensorKind.WIND_SPEED)?.value ?: 0.0,
                generatorTemp = valid(SensorKind.GEN_TEMP)?.value ?: 0.0,
                hasAccelerometer = repository.isAvailable(SensorKind.VIBRATION),
                hasGyroscope = repository.isAvailable(SensorKind.ROTATION),
                hasCompass = repository.isAvailable(SensorKind.HEADING),
                vibrationThreshold = settings.thresholdOf(SensorKind.VIBRATION),
                windThreshold = settings.thresholdOf(SensorKind.WIND_SPEED),
                tempThreshold = settings.thresholdOf(SensorKind.GEN_TEMP)
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), IndicatorData())

    fun setPalette(palette: IndicatorPalette) = _style.update { it.copy(palette = palette) }
    fun setScale(scale: Float) = _style.update { it.copy(scale = scale.coerceIn(MIN_SCALE, MAX_SCALE)) }
    fun setStrokeWidth(width: Float) = _style.update { it.copy(strokeWidth = width.coerceIn(0.5f, 2.5f)) }
    fun setVectorGain(gain: Float) = _style.update { it.copy(vectorGain = gain.coerceIn(0.25f, 4f)) }
    fun setShowGrid(show: Boolean) = _style.update { it.copy(showGrid = show) }
    fun resetStyle() {
        _style.value = IndicatorStyle()
    }

    companion object {
        const val MIN_SCALE = 0.6f
        const val MAX_SCALE = 1.2f

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val container = windApplication().container
                IndicatorsViewModel(container.sensorRepository, container.sensorSettings)
            }
        }
    }
}
