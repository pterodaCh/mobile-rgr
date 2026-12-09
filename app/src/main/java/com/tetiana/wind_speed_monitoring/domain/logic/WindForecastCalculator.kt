package com.tetiana.wind_speed_monitoring.domain.logic

import com.tetiana.wind_speed_monitoring.data.local.entity.TurbineEntity
import com.tetiana.wind_speed_monitoring.domain.model.FarmForecastReport
import com.tetiana.wind_speed_monitoring.domain.model.FarmWeather
import com.tetiana.wind_speed_monitoring.domain.model.ForecastHorizon
import com.tetiana.wind_speed_monitoring.domain.model.ForecastPointAnalysis
import com.tetiana.wind_speed_monitoring.domain.model.MeasurementStatus
import com.tetiana.wind_speed_monitoring.domain.model.TurbineForecast
import com.tetiana.wind_speed_monitoring.domain.model.WeatherPoint
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

// Прогноз генерації вітрової станції за даними погодного API
// API дають швидкість вітру на висоті 10 м, а маточина турбіни стоїть приблизно на 100 м, де вітер сильніший
// Тому перераховуємо швидкість за степеневим законом зсуву вітру з показником близько однієї сьомої
// Якщо API вже дає вітер на 100 м, беремо виміряне значення
// Густину повітря рахуємо з тиску і температури за рівнянням стану ідеального газу
// Холодне повітря щільніше, тому взимку турбіна дає більше енергії при тому ж вітрі
// Потужність кожної турбіни рахує PowerCalculator з цією густиною,
// а енергія це сума потужностей, помножених на тривалість кожної точки прогнозу
// На виході маємо енергію станції, КВВП, пік, години штилю і шторму та рейтинг турбін
object WindForecastCalculator {

    const val HUB_HEIGHT_M = 100.0
    const val REFERENCE_HEIGHT_M = 10.0
    const val WIND_SHEAR_EXPONENT = 1.0 / 7.0
    private const val GAS_CONSTANT_DRY_AIR = 287.05
    private const val HOUR_MS = 3_600_000.0
    private const val DEFAULT_STEP_HOURS = 1.0

    fun hubWindSpeed(windSpeed10m: Double, measuredAtHub: Double? = null): Double =
        (measuredAtHub ?: (windSpeed10m * (HUB_HEIGHT_M / REFERENCE_HEIGHT_M).pow(WIND_SHEAR_EXPONENT))).round1()

    fun airDensity(temperatureC: Double, pressureHpa: Double): Double {
        val kelvin = temperatureC + 273.15
        if (kelvin <= 0 || pressureHpa <= 0) return PowerCalculator.AIR_DENSITY
        return (pressureHpa * 100.0 / (GAS_CONSTANT_DRY_AIR * kelvin)).round3()
    }

    // Аналіз однієї точки для всіх турбін станції
    fun analyzePoint(point: WeatherPoint, turbines: List<TurbineEntity>, durationHours: Double): ForecastPointAnalysis {
        val hub = hubWindSpeed(point.windSpeed10m, point.windSpeed100m)
        val rho = airDensity(point.temperatureC, point.pressureHpa)
        val farmPower = turbines.sumOf { turbinePower(it, hub, rho) }
        return ForecastPointAnalysis(
            point = point,
            hubWindSpeed = hub,
            hubWindMeasured = point.windSpeed100m != null,
            airDensity = rho,
            farmPowerKw = farmPower.round1(),
            status = PowerCalculator.statusFor(hub),
            durationHours = durationHours
        )
    }

    fun buildReport(
        weather: FarmWeather,
        turbines: List<TurbineEntity>,
        horizon: ForecastHorizon,
        nowMs: Long = System.currentTimeMillis()
    ): FarmForecastReport {
        val horizonEnd = nowMs + horizon.hours * HOUR_MS.toLong()
        val sorted = weather.forecast.sortedBy { it.timestamp }
        val durations = stepDurations(sorted)

        // Беремо точки, які потрапляють у проміжок від зараз до кінця горизонту
        val analyzed = sorted.indices
            .filter { i ->
                val start = sorted[i].timestamp
                val end = start + (durations[i] * HOUR_MS).toLong()
                end > nowMs && start < horizonEnd
            }
            .map { i -> analyzePoint(sorted[i], turbines, durations[i]) }

        val coveredHours = analyzed.sumOf { it.durationHours }
        val installedKw = turbines.sumOf { it.ratedPowerKw }

        val turbineForecasts = turbines.map { turbine ->
            var energy = 0.0
            var peak = 0.0
            analyzed.forEach { a ->
                val p = turbinePower(turbine, a.hubWindSpeed, a.airDensity)
                energy += p * a.durationHours
                peak = max(peak, p)
            }
            TurbineForecast(
                turbineId = turbine.id,
                name = turbine.name,
                ratedPowerKw = turbine.ratedPowerKw,
                energyKwh = energy.round1(),
                peakPowerKw = peak.round1(),
                capacityFactorPercent = capacityFactor(energy, turbine.ratedPowerKw, coveredHours)
            )
        }.sortedByDescending { it.energyKwh }

        val totalEnergy = analyzed.sumOf { it.farmPowerKw * it.durationHours }
        val peakPoint = analyzed.maxByOrNull { it.farmPowerKw }
        fun hoursWith(status: MeasurementStatus) = analyzed.filter { it.status == status }.sumOf { it.durationHours }

        val currentDuration = durations.firstOrNull() ?: DEFAULT_STEP_HOURS
        return FarmForecastReport(
            farmId = weather.farmId,
            horizon = horizon,
            current = analyzePoint(weather.current, turbines, currentDuration),
            points = analyzed,
            installedKw = installedKw,
            totalEnergyKwh = totalEnergy.round1(),
            avgHubWind = if (coveredHours > 0) (analyzed.sumOf { it.hubWindSpeed * it.durationHours } / coveredHours).round1() else 0.0,
            peakPowerKw = peakPoint?.farmPowerKw ?: 0.0,
            peakAt = peakPoint?.point?.timestamp,
            capacityFactorPercent = capacityFactor(totalEnergy, installedKw, coveredHours),
            generatingHours = hoursWith(MeasurementStatus.GENERATING),
            calmHours = hoursWith(MeasurementStatus.CALM),
            stormHours = hoursWith(MeasurementStatus.STORM),
            firstStormAt = analyzed.firstOrNull { it.status == MeasurementStatus.STORM }?.point?.timestamp,
            maxGust = analyzed.mapNotNull { it.point.windGust }.maxOrNull(),
            turbines = turbineForecasts
        )
    }

    // Тривалість точки дорівнює відстані до наступної, для OpenWeatherMap це 3 години, для Open-Meteo одна
    fun stepDurations(points: List<WeatherPoint>): List<Double> {
        if (points.isEmpty()) return emptyList()
        val steps = points.zipWithNext { a, b -> ((b.timestamp - a.timestamp) / HOUR_MS).coerceIn(0.25, 6.0) }
        val last = steps.lastOrNull() ?: DEFAULT_STEP_HOURS
        return steps + last
    }

    // Напрямок вітру словами за вісьмома румбами
    fun compassDirection(degrees: Int?): String {
        if (degrees == null) return "-"
        val names = listOf("Пн", "ПнСх", "Сх", "ПдСх", "Пд", "ПдЗх", "Зх", "ПнЗх")
        val index = (((degrees % 360) + 360) % 360 / 45.0).roundToInt() % 8
        return names[index]
    }

    private fun turbinePower(turbine: TurbineEntity, hubWind: Double, rho: Double): Double =
        PowerCalculator.calculate(hubWind, turbine.bladeRadius, turbine.efficiency, turbine.ratedPowerKw, rho).powerKw

    // КВВП це фактична енергія, поділена на номінальну потужність і кількість годин, у відсотках
    private fun capacityFactor(energyKwh: Double, ratedKw: Double, hours: Double): Double =
        if (ratedKw <= 0 || hours <= 0) 0.0 else min(100.0, energyKwh / (ratedKw * hours) * 100).round1()

    private fun Double.round1(): Double = (this * 10).roundToInt() / 10.0
    private fun Double.round3(): Double = (this * 1000).roundToInt() / 1000.0
}
