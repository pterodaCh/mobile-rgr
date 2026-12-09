package com.tetiana.wind_speed_monitoring.domain.logic

import com.tetiana.wind_speed_monitoring.data.local.relation.FarmWithTurbines
import com.tetiana.wind_speed_monitoring.data.local.entity.MeasurementEntity
import com.tetiana.wind_speed_monitoring.domain.model.*
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

// Розрахунок потужності вітрової турбіни
// Потужність дорівнює половині добутку густини повітря, площі кола лопатей, куба швидкості вітру та ККД
// Турбіна працює лише між швидкостями CUT_IN і CUT_OUT
// Повільніший вітер означає штиль, а сильніший аварійне гальмування через шторм
// Більше за номінальну потужність генератор не видає
object PowerCalculator {
    const val AIR_DENSITY = 1.225  // кг/м³ для стандартної атмосфери на рівні моря
    const val CUT_IN_SPEED = 3.0  // м/с
    const val CUT_OUT_SPEED = 25.0  // м/с

    // Зазвичай густина повітря стандартна,
    // а прогноз передає густину, розраховану з температури й тиску з погодного API
    fun calculate(
        windSpeed: Double,
        bladeRadius: Double,
        efficiencyPercent: Double,
        ratedPowerKw: Double,
        airDensity: Double = AIR_DENSITY
    ): PowerResult = when (val status = statusFor(windSpeed)) {
        MeasurementStatus.GENERATING -> {
            val sweptArea = PI * bladeRadius.pow(2)
            val powerKw = 0.5 * airDensity * sweptArea * windSpeed.pow(3) * (efficiencyPercent / 100) / 1000
            PowerResult(min(powerKw, ratedPowerKw).roundTo1(), status)
        }
        else -> PowerResult(0.0, status)
    }

    // Стан турбіни за швидкістю вітру, тобто штиль, генерація чи аварійна зупинка
    fun statusFor(windSpeed: Double): MeasurementStatus = when {
        windSpeed < CUT_IN_SPEED -> MeasurementStatus.CALM
        windSpeed > CUT_OUT_SPEED -> MeasurementStatus.STORM
        else -> MeasurementStatus.GENERATING
    }

    private fun Double.roundTo1(): Double = (this * 10).roundToInt() / 10.0
}

// Агрегація енергетичних даних, вона виконується у фоновому потоці репозиторію
// Вважаємо, що кожне вимірювання відповідає годині роботи,
// тому енергія в кВтгод дорівнює сумі потужностей
object EnergyAggregator {

    // Звіт по станції з вкладеного зв'язку станції, турбін і вимірювань
    fun buildFarmReport(farm: FarmWithTurbines): FarmReport {
        val allMeasurements = farm.turbines.flatMap { it.measurements }
        val bestTurbine = farm.turbines
            .filter { it.measurements.isNotEmpty() }
            .maxByOrNull { turbine -> turbine.measurements.sumOf { it.powerKw } }

        return FarmReport(
            farmId = farm.farm.id,
            farmName = farm.farm.name,
            region = farm.farm.region,
            turbineCount = farm.turbines.size,
            measurementCount = allMeasurements.size,
            energyKwh = allMeasurements.sumOf { it.powerKw },
            avgWindSpeed = allMeasurements.map { it.windSpeed }.averageOrZero(),
            bestTurbineName = bestTurbine?.turbine?.name
        )
    }

    // Загальна статистика, де середній вітер зважено за кількістю вимірювань
    fun buildFleetStatistics(reports: List<FarmReport>): FleetStatistics {
        val measurements = reports.sumOf { it.measurementCount }
        val weightedWind = if (measurements == 0) 0.0
        else reports.sumOf { it.avgWindSpeed * it.measurementCount } / measurements
        return FleetStatistics(
            turbineCount = reports.sumOf { it.turbineCount },
            measurementCount = measurements,
            totalEnergyKwh = reports.sumOf { it.energyKwh },
            avgWindSpeed = weightedWind
        )
    }

    // Статистика по відфільтрованому журналу однієї турбіни
    fun statsOf(measurements: List<MeasurementEntity>): MeasurementStats {
        val generating = measurements.count { it.status == MeasurementStatus.GENERATING }
        return MeasurementStats(
            count = measurements.size,
            avgWindSpeed = measurements.map { it.windSpeed }.averageOrZero(),
            maxPowerKw = measurements.maxOfOrNull { it.powerKw } ?: 0.0,
            energyKwh = measurements.sumOf { it.powerKw },
            generatingSharePercent = if (measurements.isEmpty()) 0.0 else generating * 100.0 / measurements.size
        )
    }

    private fun List<Double>.averageOrZero(): Double = if (isEmpty()) 0.0 else average()
}