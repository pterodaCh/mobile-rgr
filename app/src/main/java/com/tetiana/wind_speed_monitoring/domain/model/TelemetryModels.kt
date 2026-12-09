package com.tetiana.wind_speed_monitoring.domain.model

// Стан зв'язку з датчиками турбіни
enum class SensorLink(val label: String) {
    ONLINE("На зв'язку"),
    RECONNECTING("Перепідключення"),
    OFFLINE("Немає зв'язку")
}

// Звідки прогнозна модель бере очікувану швидкість вітру
enum class ModelSource(val label: String) {
    FORECAST_CACHE("Прогноз з погодного API"),
    SYNTHETIC("Вбудована модель вітру")
}

// Подія з датчиків однієї турбіни
// Показання надходять парами від анемометра і флюгера, а при збої потік повідомляє про перепідключення
sealed interface SensorEvent {
    data class Reading(val windSpeed: Double, val directionDeg: Int, val timestamp: Long) : SensorEvent
    data class Reconnecting(val attempt: Int, val reason: String) : SensorEvent
    data class Lost(val reason: String) : SensorEvent
}

// Очікуваний вітер для станції від прогнозної моделі
data class ModelPoint(
    val farmId: Long,
    val expectedWind: Double,
    val source: ModelSource,
    val timestamp: Long
)

// Поточний стан однієї турбіни, зібраний з потоку подій
data class TurbineTelemetry(
    val turbineId: Long,
    val farmId: Long,
    val name: String,
    val ratedPowerKw: Double,
    val windSpeed: Double = 0.0,
    val averageWind: Double = 0.0,
    val directionDeg: Int = 0,
    val powerKw: Double = 0.0,
    val status: MeasurementStatus = MeasurementStatus.CALM,
    val link: SensorLink = SensorLink.RECONNECTING,
    val retryAttempt: Int = 0,
    val history: List<Double> = emptyList(),
    val expectedWind: Double? = null,
    val updatedAt: Long = 0L,
    val hasData: Boolean = false
) {
    // Наскільки фактичний вітер відрізняється від прогнозу моделі
    val deviation: Double? get() = expectedWind?.let { windSpeed - it }
}

// Стан усього парку турбін у конкретний момент
data class FleetTelemetry(
    val turbines: List<TurbineTelemetry> = emptyList(),
    val models: Map<Long, ModelPoint> = emptyMap(),
    val isPaused: Boolean = false,
    val filteredGlitches: Int = 0,
    val reconnects: Int = 0,
    val updatedAt: Long = 0L
) {
    val totalPowerKw: Double get() = turbines.filter { it.link != SensorLink.OFFLINE }.sumOf { it.powerKw }
    val installedKw: Double get() = turbines.sumOf { it.ratedPowerKw }
    val onlineCount: Int get() = turbines.count { it.link == SensorLink.ONLINE }
    val loadPercent: Double get() = if (installedKw <= 0) 0.0 else totalPowerKw / installedKw * 100
    fun byTurbine(): Map<Long, TurbineTelemetry> = turbines.associateBy { it.turbineId }
}
