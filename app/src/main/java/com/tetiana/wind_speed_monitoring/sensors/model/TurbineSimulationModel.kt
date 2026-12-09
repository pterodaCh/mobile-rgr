package com.tetiana.wind_speed_monitoring.sensors.model

import com.tetiana.wind_speed_monitoring.domain.logic.PowerCalculator
import com.tetiana.wind_speed_monitoring.domain.model.MeasurementStatus
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

// Миттєвий стан турбіни, з якого беруться значення імітованих сенсорів
data class TurbineSimState(
    val windSpeed: Double,
    val powerKw: Double,
    val voltage: Double,
    val current: Double,
    val generatorTemp: Double,
    val status: MeasurementStatus
) {
    fun valueOf(kind: SensorKind): Double? = when (kind) {
        SensorKind.WIND_SPEED -> windSpeed
        SensorKind.GEN_VOLTAGE -> voltage
        SensorKind.GEN_CURRENT -> current
        SensorKind.GEN_TEMP -> generatorTemp
        else -> null
    }
}

//
//  Модель турбіни для імітації сенсорів струму, напруги і температури.
//  1. Вітер змінюється плавно. Він тягнеться до середнього значення
//     і має випадкові пориви (процес Орнштейна-Уленбека).
//  2. Потужність рахує той самий PowerCalculator, що й журнал вимірювань.
//  3. Напруга близька до 690 В і трохи росте з навантаженням.
//  4. Струм виходить з формули трифазної потужності P = √3 · U · I · cos φ.
//  5. Температура генератора повільно наближається до значення,
//     яке залежить від навантаження. Так виглядає теплова інерція.
//  Режим "сильний вітер" піднімає середній вітер, щоб перевірити пороги і сповіщення
//
class TurbineSimulationModel(private val random: Random = Random.Default) {

    private var wind = MEAN_WIND
    private var temperature = AMBIENT_TEMP + 20

    fun step(strongWind: Boolean, dtSec: Double = 1.0): TurbineSimState {
        val target = if (strongWind) STRONG_WIND else MEAN_WIND
        wind += THETA * (target - wind) * dtSec + SIGMA * gaussian() * sqrt(dtSec)
        if (random.nextDouble() < GUST_CHANCE) wind += random.nextDouble(2.0, 6.0)
        wind = wind.coerceIn(0.0, 45.0)

        val power = PowerCalculator.calculate(wind, BLADE_RADIUS, EFFICIENCY, RATED_KW)
        val load = power.powerKw / RATED_KW

        val voltage = if (power.status == MeasurementStatus.GENERATING) {
            NOMINAL_VOLTAGE * (0.99 + 0.05 * load) + gaussian() * 3
        } else 0.0
        val current = if (voltage > 0) power.powerKw * 1000 / (SQRT3 * voltage * POWER_FACTOR) else 0.0

        val targetTemp = AMBIENT_TEMP + 80 * load
        temperature += (targetTemp - temperature) * HEAT_RATE * dtSec

        return TurbineSimState(
            windSpeed = wind.round1(),
            powerKw = power.powerKw,
            voltage = voltage.round1(),
            current = current.round1(),
            generatorTemp = temperature.round1(),
            status = power.status
        )
    }

    // Нормальний розподіл через перетворення Бокса-Мюллера
    private fun gaussian(): Double {
        val u1 = random.nextDouble().coerceAtLeast(1e-9)
        val u2 = random.nextDouble()
        return sqrt(-2 * ln(u1)) * cos(2 * PI * u2)
    }

    private fun Double.round1(): Double = Math.round(this * 10) / 10.0

    companion object {
        const val MEAN_WIND = 11.0
        const val STRONG_WIND = 23.0
        private const val THETA = 0.15
        private const val SIGMA = 1.2
        private const val GUST_CHANCE = 0.04
        const val BLADE_RADIUS = 45.0
        const val EFFICIENCY = 38.0
        const val RATED_KW = 3000.0
        const val NOMINAL_VOLTAGE = 690.0
        private const val POWER_FACTOR = 0.92
        private const val AMBIENT_TEMP = 15.0
        private const val HEAT_RATE = 0.04
        private val SQRT3 = sqrt(3.0)
    }
}
