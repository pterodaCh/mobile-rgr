package com.tetiana.wind_speed_monitoring.data.local.dao

import androidx.room.*
import com.tetiana.wind_speed_monitoring.data.local.entity.MeasurementEntity
import com.tetiana.wind_speed_monitoring.data.local.entity.TurbineEntity
import com.tetiana.wind_speed_monitoring.data.local.relation.TurbineSummary
import kotlinx.coroutines.flow.Flow

// DAO турбін зроблено абстрактним класом, а не інтерфейсом,
// щоб мати власний метод з @Transaction, який викликає кілька інших
@Dao
abstract class TurbineDao {

    // Якщо на станції вже є турбіна з такою назвою, буде SQLiteConstraintException,
    // і репозиторій перетворить її на зрозуміле повідомлення
    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insert(turbine: TurbineEntity): Long

    @Update
    abstract suspend fun update(turbine: TurbineEntity)

    // Вимірювання видаляться разом з турбіною каскадно
    @Query("DELETE FROM turbines WHERE id = :id")
    abstract suspend fun deleteById(id: Long): Int

    @Query("SELECT * FROM turbines WHERE id = :id")
    abstract suspend fun getById(id: Long): TurbineEntity?

    @Query("SELECT * FROM turbines WHERE id = :id")
    abstract fun observeById(id: Long): Flow<TurbineEntity?>

    // Усі турбіни, щоб порахувати прогноз генерації для кожної станції
    @Query("SELECT * FROM turbines ORDER BY name")
    abstract fun observeAll(): Flow<List<TurbineEntity>>

    @Query("SELECT * FROM turbines WHERE farmId = :farmId ORDER BY name")
    abstract suspend fun getByFarm(farmId: Long): List<TurbineEntity>

    @Insert
    abstract suspend fun insertMeasurements(measurements: List<MeasurementEntity>)

    // Оптимізований агрегатний запит
    // LEFT JOIN потрібен, щоб у список потрапили й турбіни без вимірювань
    // Середні, суми і максимуми рахує сам SQLite, а фільтрація і сортування теж відбуваються в SQL
    // Room не дозволяє підставити параметр прямо в ORDER BY, тому використано ORDER BY CASE,
    // де спрацьовує лише гілка для обраного сортування
    @Query(
        """
        SELECT t.id, t.farmId, t.name, f.name AS farmName,
               t.bladeRadius, t.efficiency, t.ratedPowerKw,
               COUNT(m.id) AS measurementCount,
               COALESCE(AVG(m.windSpeed), 0) AS avgWindSpeed,
               COALESCE(MAX(m.powerKw), 0) AS maxPowerKw,
               COALESCE(SUM(m.powerKw), 0) AS energyKwh,
               COALESCE(AVG(m.powerKw), 0) * 100.0 / t.ratedPowerKw AS capacityFactor,
               MAX(m.timestamp) AS lastMeasurementAt
        FROM turbines t
        INNER JOIN wind_farms f ON f.id = t.farmId
        LEFT JOIN measurements m ON m.turbineId = t.id
        WHERE (:farmId IS NULL OR t.farmId = :farmId)
          AND t.name LIKE '%' || :query || '%'
        GROUP BY t.id
        ORDER BY
            CASE WHEN :sort = 'NAME' THEN t.name END COLLATE NOCASE ASC,
            CASE WHEN :sort = 'ENERGY' THEN SUM(m.powerKw) END DESC,
            CASE WHEN :sort = 'WIND' THEN AVG(m.windSpeed) END DESC,
            CASE WHEN :sort = 'CAPACITY' THEN AVG(m.powerKw) * 100.0 / t.ratedPowerKw END DESC,
            t.name ASC
        """
    )
    abstract fun observeSummaries(farmId: Long?, query: String, sort: String): Flow<List<TurbineSummary>>

    // Турбіна і її вимірювання записуються однією транзакцією
    // Якщо вставка вимірювань впаде, турбіна теж не збережеться
    @Transaction
    open suspend fun insertWithMeasurements(
        turbine: TurbineEntity,
        measurements: List<MeasurementEntity>
    ): Long {
        val turbineId = insert(turbine)
        insertMeasurements(measurements.map { it.copy(turbineId = turbineId) })
        return turbineId
    }
}