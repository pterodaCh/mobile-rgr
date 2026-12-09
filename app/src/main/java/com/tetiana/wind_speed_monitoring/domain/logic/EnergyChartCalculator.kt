package com.tetiana.wind_speed_monitoring.domain.logic

import com.tetiana.wind_speed_monitoring.data.local.entity.MeasurementEntity
import com.tetiana.wind_speed_monitoring.data.local.relation.TurbineSummary

// Часовий інтервал графіка. bucketHours це розмір одного стовпчика
enum class ChartInterval(val label: String, val hours: Int, val bucketHours: Int) {
    DAY("24 год", 24, 1),
    THREE_DAYS("3 дні", 72, 3),
    WEEK("7 днів", 168, 6)
}

// За чим порівнювати на стовпчиковому графіку
enum class CompareBy(val label: String) {
    STATION("Станції"),
    TURBINE("Турбіни")
}

// Один стовпчик часового графіка
data class EnergyBucket(
    val index: Int,
    val startTime: Long,
    val energyKwh: Double,
    val avgWind: Double,
    val measurementCount: Int
)

// Енергія однієї категорії (станції або турбіни)
data class CategoryEnergy(
    val name: String,
    val energyKwh: Double,
    val avgWind: Double,
    val sharePercent: Double
)

// Додаткові показники під графіком
data class EnergyStats(
    val totalKwh: Double,
    val averageKwh: Double,
    val peakKwh: Double,
    val peakTime: Long?,
    val minKwh: Double,
    val avgWind: Double
)

//
//  Обчислення для графіків енергії. Чистий Kotlin, тому покритий unit тестами.
//  Припущення те саме, що в EnergyAggregator: одне вимірювання це 1 година роботи,
//  тому енергія за проміжок (кВт·год) дорівнює сумі потужностей (кВт).
//
//  Вікно графіка закінчується на останньому вимірюванні, а не на поточному часі.
//  Тоді графік не порожній, навіть якщо демо-дані створені кілька днів тому
//
object EnergyChartCalculator {

    private const val HOUR_MS = 3_600_000L

    fun windowEnd(measurements: List<MeasurementEntity>): Long =
        measurements.maxOfOrNull { it.timestamp } ?: System.currentTimeMillis()

    // Розбиття вимірювань на рівні проміжки часу
    fun buckets(measurements: List<MeasurementEntity>, interval: ChartInterval, end: Long = windowEnd(measurements)): List<EnergyBucket> {
        val bucketMs = interval.bucketHours * HOUR_MS
        val count = interval.hours / interval.bucketHours
        val start = end - count * bucketMs + 1
        val grouped = measurements
            .filter { it.timestamp in start..end }
            .groupBy { ((it.timestamp - start) / bucketMs).toInt().coerceIn(0, count - 1) }
        return (0 until count).map { i ->
            val items = grouped[i].orEmpty()
            EnergyBucket(
                index = i,
                startTime = start + i * bucketMs,
                energyKwh = items.sumOf { it.powerKw }.round1(),
                avgWind = if (items.isEmpty()) 0.0 else items.map { it.windSpeed }.average().round1(),
                measurementCount = items.size
            )
        }
    }

    // Ковзне середнє. Згладжує лінію поверх стовпчиків того самого набору даних
    fun movingAverage(values: List<Double>, window: Int = 3): List<Double> =
        values.indices.map { i ->
            val from = (i - window + 1).coerceAtLeast(0)
            values.subList(from, i + 1).average().round1()
        }

    fun stats(buckets: List<EnergyBucket>): EnergyStats {
        if (buckets.isEmpty()) return EnergyStats(0.0, 0.0, 0.0, null, 0.0, 0.0)
        val peak = buckets.maxBy { it.energyKwh }
        val withData = buckets.filter { it.measurementCount > 0 }
        return EnergyStats(
            totalKwh = buckets.sumOf { it.energyKwh }.round1(),
            averageKwh = buckets.map { it.energyKwh }.average().round1(),
            peakKwh = peak.energyKwh,
            peakTime = peak.startTime.takeIf { peak.energyKwh > 0 },
            minKwh = buckets.minOf { it.energyKwh },
            avgWind = if (withData.isEmpty()) 0.0 else withData.map { it.avgWind }.average().round1()
        )
    }

    // Порівняння категорій за той самий інтервал
    fun byCategory(
        measurements: List<MeasurementEntity>,
        turbines: List<TurbineSummary>,
        compareBy: CompareBy,
        interval: ChartInterval,
        end: Long = windowEnd(measurements)
    ): List<CategoryEnergy> {
        val start = end - interval.hours * HOUR_MS + 1
        val turbineById = turbines.associateBy { it.id }
        val inWindow = measurements.filter { it.timestamp in start..end && it.turbineId in turbineById }
        val groups = inWindow.groupBy { m ->
            val turbine = turbineById.getValue(m.turbineId)
            if (compareBy == CompareBy.STATION) turbine.farmName else turbine.name
        }
        val total = inWindow.sumOf { it.powerKw }
        return groups.map { (name, items) ->
            val energy = items.sumOf { it.powerKw }
            CategoryEnergy(
                name = name,
                energyKwh = energy.round1(),
                avgWind = items.map { it.windSpeed }.average().round1(),
                sharePercent = if (total > 0) (energy / total * 100).round1() else 0.0
            )
        }.sortedByDescending { it.energyKwh }
    }

    private fun Double.round1(): Double = Math.round(this * 10) / 10.0
}
