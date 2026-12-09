package com.tetiana.wind_speed_monitoring

import com.tetiana.wind_speed_monitoring.data.local.entity.MeasurementEntity
import com.tetiana.wind_speed_monitoring.data.local.relation.TurbineSummary
import com.tetiana.wind_speed_monitoring.domain.logic.ChartInterval
import com.tetiana.wind_speed_monitoring.domain.logic.CompareBy
import com.tetiana.wind_speed_monitoring.domain.logic.EnergyChartCalculator
import com.tetiana.wind_speed_monitoring.domain.model.MeasurementSource
import com.tetiana.wind_speed_monitoring.domain.model.MeasurementStatus
import com.tetiana.wind_speed_monitoring.notifications.NotificationCategory
import com.tetiana.wind_speed_monitoring.sensors.SensorSettings
import com.tetiana.wind_speed_monitoring.sensors.alerts.AlertNotifier
import com.tetiana.wind_speed_monitoring.sensors.alerts.AlertRepository
import com.tetiana.wind_speed_monitoring.sensors.alerts.AlertStatus
import com.tetiana.wind_speed_monitoring.sensors.alerts.SensorAlert
import com.tetiana.wind_speed_monitoring.sensors.alerts.ThresholdMonitor
import com.tetiana.wind_speed_monitoring.sensors.model.SensorKind
import com.tetiana.wind_speed_monitoring.sensors.model.SensorSample
import com.tetiana.wind_speed_monitoring.sensors.model.SensorValidator
import com.tetiana.wind_speed_monitoring.sensors.model.ThresholdEvaluator
import com.tetiana.wind_speed_monitoring.sensors.model.TurbineSimulationModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

//
//  Unit тести логіки практичної роботи 5: перевірка показань, пороги з гістерезисом,
//  тривоги і монітор порогів, модель турбіни, обчислення для графіків
//
class SensorLogicTest {

    // Фейк системи сповіщень. Лише рахує виклики
    private class FakeNotifier : AlertNotifier {
        val shown = mutableListOf<SensorAlert>()
        val cancelled = mutableListOf<Int>()
        var statusCount = 0
        override fun showThresholdAlert(alert: SensorAlert) { shown += alert }
        override fun showStatus(title: String, text: String) { statusCount++ }
        override fun cancelAlert(id: Int) { cancelled += id }
        override fun updateLive(latest: Map<SensorKind, SensorSample>) = Unit
    }

    private fun sample(kind: SensorKind, value: Double) = SensorSample(kind, value, 0L)

    @Test
    fun `некоректні показання відкидаються`() {
        assertFalse(SensorValidator.isValid(SensorKind.PRESSURE, Double.NaN))
        assertFalse(SensorValidator.isValid(SensorKind.PRESSURE, 5000.0))
        assertFalse(SensorValidator.isValid(SensorKind.GEN_TEMP, Double.POSITIVE_INFINITY))
        assertTrue(SensorValidator.isValid(SensorKind.PRESSURE, 1013.0))
    }

    @Test
    fun `гістерезис не дає тривозі мерехтіти`() {
        val kind = SensorKind.GEN_TEMP // поріг 85, тривога при перевищенні
        assertTrue(ThresholdEvaluator.isBreached(kind, 86.0, 85.0, wasInAlarm = false))
        // 84 нижче порогу, але в межах 3%, тому тривога триває
        assertTrue(ThresholdEvaluator.isBreached(kind, 84.0, 85.0, wasInAlarm = true))
        assertFalse(ThresholdEvaluator.isBreached(kind, 80.0, 85.0, wasInAlarm = true))
    }

    @Test
    fun `тиск дає тривогу при падінні`() {
        assertTrue(ThresholdEvaluator.isBreached(SensorKind.PRESSURE, 980.0, 990.0, wasInAlarm = false))
        assertFalse(ThresholdEvaluator.isBreached(SensorKind.PRESSURE, 1000.0, 990.0, wasInAlarm = false))
    }

    @Test
    fun `монітор створює одну тривогу і закриває її`() {
        val alerts = AlertRepository()
        val notifier = FakeNotifier()
        val monitor = ThresholdMonitor({ SensorSettings() }, alerts, notifier)

        monitor.process(sample(SensorKind.GEN_TEMP, 90.0))
        monitor.process(sample(SensorKind.GEN_TEMP, 95.0))
        assertEquals(1, notifier.shown.size)
        assertEquals(1, alerts.openCount())
        assertEquals(95.0, alerts.alerts.value.first().value, 0.001)

        monitor.process(sample(SensorKind.GEN_TEMP, 60.0))
        assertEquals(0, alerts.openCount())
        assertEquals(AlertStatus.RESOLVED, alerts.alerts.value.first().status)
        assertEquals(1, notifier.cancelled.size)
        assertEquals(1, notifier.statusCount)
    }

    @Test
    fun `вимкнена категорія не показує сповіщення`() {
        val alerts = AlertRepository()
        val notifier = FakeNotifier()
        val settings = SensorSettings(enabledCategories = setOf(NotificationCategory.REMINDER))
        val monitor = ThresholdMonitor({ settings }, alerts, notifier)
        monitor.process(sample(SensorKind.WIND_SPEED, 30.0))
        assertEquals(0, notifier.shown.size)
        assertEquals(1, alerts.openCount())
    }

    @Test
    fun `підтвердження і відкладення змінюють стан`() {
        var now = 1_000L
        val alerts = AlertRepository { now }
        val a = alerts.raise(SensorKind.WIND_SPEED, 30.0, 25.0)
        alerts.snooze(a.id, 10)
        assertEquals(AlertStatus.SNOOZED, alerts.find(a.id)?.status)
        assertEquals(1_000L + 600_000L, alerts.find(a.id)?.snoozedUntil)
        now = 700_000L
        assertEquals(AlertStatus.ACTIVE, alerts.reactivate(a.id)?.status)
        alerts.acknowledge(a.id)
        assertEquals(AlertStatus.ACKNOWLEDGED, alerts.find(a.id)?.status)
        assertEquals(null, alerts.reactivate(a.id))
    }

    @Test
    fun `модель турбіни дає фізично можливі значення`() {
        val model = TurbineSimulationModel(Random(7))
        repeat(500) {
            val s = model.step(strongWind = it > 250)
            listOf(SensorKind.WIND_SPEED, SensorKind.GEN_VOLTAGE, SensorKind.GEN_CURRENT, SensorKind.GEN_TEMP).forEach { kind ->
                assertTrue("$kind = ${s.valueOf(kind)}", SensorValidator.isValid(kind, s.valueOf(kind)!!))
            }
        }
    }

    @Test
    fun `сильний вітер піднімає температуру генератора`() {
        val calm = TurbineSimulationModel(Random(1))
        val strong = TurbineSimulationModel(Random(1))
        var calmTemp = 0.0
        var strongTemp = 0.0
        repeat(300) {
            calmTemp = calm.step(strongWind = false).generatorTemp
            strongTemp = strong.step(strongWind = true).generatorTemp
        }
        assertTrue("calm=$calmTemp strong=$strongTemp", strongTemp > calmTemp)
    }

    // ---------- Графіки ----------

    private val hour = 3_600_000L

    private fun m(turbineId: Long, hoursAgo: Int, power: Double, end: Long) = MeasurementEntity(
        turbineId = turbineId, windSpeed = 10.0, powerKw = power,
        status = MeasurementStatus.GENERATING, source = MeasurementSource.SENSOR,
        timestamp = end - hoursAgo * hour
    )

    private fun turbine(id: Long, name: String, farm: String) = TurbineSummary(
        id = id, farmId = 1, name = name, farmName = farm, bladeRadius = 40.0, efficiency = 35.0,
        ratedPowerKw = 3000.0, measurementCount = 0, avgWindSpeed = 0.0, maxPowerKw = 0.0,
        energyKwh = 0.0, capacityFactor = 0.0, lastMeasurementAt = null
    )

    @Test
    fun `енергія розкладається по стовпчиках`() {
        val end = 1_000 * hour
        val data = listOf(m(1, 0, 100.0, end), m(2, 0, 50.0, end), m(1, 5, 30.0, end), m(1, 30, 999.0, end))
        val buckets = EnergyChartCalculator.buckets(data, ChartInterval.DAY, end)
        assertEquals(24, buckets.size)
        assertEquals(150.0, buckets.last().energyKwh, 0.001)
        assertEquals(30.0, buckets[buckets.size - 1 - 5].energyKwh, 0.001)
        // Вимірювання 30 год тому не потрапляє в 24-годинне вікно
        assertEquals(180.0, buckets.sumOf { it.energyKwh }, 0.001)

        val stats = EnergyChartCalculator.stats(buckets)
        assertEquals(150.0, stats.peakKwh, 0.001)
        assertEquals(7.5, stats.averageKwh, 0.001)
    }

    @Test
    fun `ковзне середнє і порівняння станцій`() {
        assertEquals(listOf(3.0, 4.5, 6.0), EnergyChartCalculator.movingAverage(listOf(3.0, 6.0, 9.0)))
        val end = 100 * hour
        val data = listOf(m(1, 1, 100.0, end), m(2, 1, 300.0, end))
        val turbines = listOf(turbine(1, "ВТ-01", "Ботієвська"), turbine(2, "ТЛ-01", "Тилігульська"))
        val byStation = EnergyChartCalculator.byCategory(data, turbines, CompareBy.STATION, ChartInterval.DAY, end)
        assertEquals("Тилігульська", byStation.first().name)
        assertEquals(75.0, byStation.first().sharePercent, 0.001)
    }
}
