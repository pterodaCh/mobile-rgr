package com.tetiana.wind_speed_monitoring.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import com.tetiana.wind_speed_monitoring.data.local.entity.WindFarmEntity
import com.tetiana.wind_speed_monitoring.data.local.relation.FarmWithTurbines
import kotlinx.coroutines.flow.Flow

// DAO станцій
// Методи, що повертають Flow, працюють як живі запити
// Room сам повторює їх після кожної зміни таблиць, і інтерфейс отримує нові дані автоматично
@Dao
interface FarmDao {

    @Insert
    suspend fun insert(farm: WindFarmEntity): Long

    @Query("SELECT * FROM wind_farms ORDER BY name")
    fun observeAll(): Flow<List<WindFarmEntity>>

    // @Transaction потрібен, щоб вкладені підзапити виконувались разом
    @Transaction
    @Query("SELECT * FROM wind_farms ORDER BY name")
    fun observeFarmsWithTurbines(): Flow<List<FarmWithTurbines>>

    @Query("SELECT COUNT(*) FROM wind_farms")
    suspend fun count(): Int

    @Query("SELECT * FROM wind_farms ORDER BY name")
    suspend fun getAll(): List<WindFarmEntity>

    @Query("SELECT * FROM wind_farms WHERE id = :id")
    suspend fun getById(id: Long): WindFarmEntity?
}