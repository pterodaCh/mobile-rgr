package com.tetiana.wind_speed_monitoring.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.tetiana.wind_speed_monitoring.data.local.entity.WeatherCacheEntity

// DAO офлайн-кешу погоди для WeatherRepository
// Новий прогноз для станції просто замінює попередній
@Dao
interface WeatherCacheDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: WeatherCacheEntity)

    @Query("SELECT * FROM weather_cache WHERE farmId = :farmId")
    suspend fun get(farmId: Long): WeatherCacheEntity?

    @Query("SELECT COUNT(*) FROM weather_cache")
    suspend fun count(): Int

    @Query("DELETE FROM weather_cache")
    suspend fun clear()
}
