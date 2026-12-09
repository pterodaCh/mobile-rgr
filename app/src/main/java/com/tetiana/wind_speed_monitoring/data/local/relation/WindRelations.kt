package com.tetiana.wind_speed_monitoring.data.local.relation

import androidx.room.Embedded
import androidx.room.Relation
import com.tetiana.wind_speed_monitoring.data.local.entity.MeasurementEntity
import com.tetiana.wind_speed_monitoring.data.local.entity.TurbineEntity
import com.tetiana.wind_speed_monitoring.data.local.entity.WindFarmEntity

// Класи зв'язків Room
// Room сам виконує додаткові запити і збирає вкладену структуру
// Методи DAO з такими класами позначаються @Transaction, щоб усі підзапити бачили узгоджені дані

// Турбіна разом з усіма її вимірюваннями
data class TurbineWithMeasurements(
    @Embedded val turbine: TurbineEntity,
    @Relation(parentColumn = "id", entityColumn = "turbineId")
    val measurements: List<MeasurementEntity>
)

// Вкладений зв'язок, де станція містить турбіни, а турбіни свої вимірювання
data class FarmWithTurbines(
    @Embedded val farm: WindFarmEntity,
    @Relation(
        entity = TurbineEntity::class,
        parentColumn = "id",
        entityColumn = "farmId"
    )
    val turbines: List<TurbineWithMeasurements>
)

// Результат агрегатного SQL-запиту, а не таблиця
// Середній вітер, енергію, КВВП та інші значення рахує сам SQLite,
// тож вистачає одного запиту замість завантаження тисяч рядків у пам'ять
data class TurbineSummary(
    val id: Long,
    val farmId: Long,
    val name: String,
    val farmName: String,
    val bladeRadius: Double,
    val efficiency: Double,
    val ratedPowerKw: Double,
    val measurementCount: Int,
    val avgWindSpeed: Double,
    val maxPowerKw: Double,
    val energyKwh: Double,
    val capacityFactor: Double,  // КВВП у відсотках, тобто коефіцієнт використання встановленої потужності
    val lastMeasurementAt: Long?
)