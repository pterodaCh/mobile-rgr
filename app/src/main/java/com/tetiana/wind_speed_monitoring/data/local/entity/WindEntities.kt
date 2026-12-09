package com.tetiana.wind_speed_monitoring.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.tetiana.wind_speed_monitoring.domain.model.MeasurementSource
import com.tetiana.wind_speed_monitoring.domain.model.MeasurementStatus

// Схема бази з трьох таблиць, де одна станція має багато турбін,
// а одна турбіна багато вимірювань
// Зовнішні ключі з каскадним видаленням гарантують, що разом зі станцією зникнуть її турбіни,
// а разом з турбіною всі її вимірювання
// Індекси на зовнішніх ключах і часі пришвидшують об'єднання, фільтрацію та сортування

// Вітрова електростанція
@Entity(
    tableName = "wind_farms",
    indices = [Index(value = ["name"], unique = true)]
)
data class WindFarmEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val region: String,
    // Координати станції потрібні для запиту до погодного API
    val latitude: Double = 0.0,
    val longitude: Double = 0.0
)

// Турбіна, назва якої має бути унікальною в межах однієї станції
@Entity(
    tableName = "turbines",
    foreignKeys = [
        ForeignKey(
            entity = WindFarmEntity::class,
            parentColumns = ["id"],
            childColumns = ["farmId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("farmId"), Index(value = ["farmId", "name"], unique = true)]
)
data class TurbineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val farmId: Long,
    val name: String,
    val bladeRadius: Double,  // м
    val efficiency: Double,  // %
    val ratedPowerKw: Double,  // номінальна потужність у кВт
    val createdAt: Long = System.currentTimeMillis()
)

// Вимірювання
// Потужність і статус користувач не вводить, їх рахує PowerCalculator у репозиторії перед записом
@Entity(
    tableName = "measurements",
    foreignKeys = [
        ForeignKey(
            entity = TurbineEntity::class,
            parentColumns = ["id"],
            childColumns = ["turbineId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("turbineId"), Index("timestamp")]
)
data class MeasurementEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val turbineId: Long,
    val windSpeed: Double,  // м/с
    val powerKw: Double,  // обчислюється
    val status: MeasurementStatus,  // обчислюється
    val source: MeasurementSource,
    val timestamp: Long
)
// Офлайн-кеш відповіді погодного API, по одному рядку на станцію
// У payloadJson лежить FarmWeather, перетворений Gson на рядок
// Так кеш не залежить від формату конкретного API і переживає перезапуск,
// тож без мережі прогноз все одно доступний
@Entity(
    tableName = "weather_cache",
    foreignKeys = [
        ForeignKey(
            entity = WindFarmEntity::class,
            parentColumns = ["id"],
            childColumns = ["farmId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class WeatherCacheEntity(
    @PrimaryKey val farmId: Long,
    val source: String,
    val fetchedAt: Long,
    val payloadJson: String
)
