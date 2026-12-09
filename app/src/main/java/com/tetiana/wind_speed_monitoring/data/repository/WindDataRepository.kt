package com.tetiana.wind_speed_monitoring.data.repository

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.tetiana.wind_speed_monitoring.data.cache.MemoryCache
import com.tetiana.wind_speed_monitoring.data.local.WindDatabase
import com.tetiana.wind_speed_monitoring.data.local.entity.MeasurementEntity
import com.tetiana.wind_speed_monitoring.data.local.entity.TurbineEntity
import com.tetiana.wind_speed_monitoring.data.local.entity.WindFarmEntity
import com.tetiana.wind_speed_monitoring.data.local.relation.TurbineSummary
import com.tetiana.wind_speed_monitoring.data.remote.SensorDataSource
import com.tetiana.wind_speed_monitoring.domain.logic.EnergyAggregator
import com.tetiana.wind_speed_monitoring.domain.logic.PowerCalculator
import com.tetiana.wind_speed_monitoring.domain.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.random.Random

// Помилка шару даних з повідомленням, зрозумілим користувачу
class RepositoryException(message: String, cause: Throwable? = null) : Exception(message, cause)

// Результат запиту до сенсора, fromCache показує, чи дані взято з кешу
data class SensorFetchResult(val measurement: MeasurementEntity, val fromCache: Boolean)

// Репозиторій є єдиним джерелом правди для ViewModel
// Він поєднує локальну базу Room, віддалений анемометр і кеш його показань
// Дані з сенсора спершу записуються в Room, а інтерфейс читає лише з Room,
// тому екран завжди узгоджений з базою
// Читання йде через Flow, а запис через suspend-функції, які повертають Result,
// тож ViewModel не мусить сама ловити винятки
// Розрахунок потужності та звіти виконуються тут у фонових потоках, а не в інтерфейсі
class WindDataRepository(
    private val database: WindDatabase,
    private val sensorDataSource: SensorDataSource,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default
) {
    private val farmDao = database.farmDao()
    private val turbineDao = database.turbineDao()
    private val measurementDao = database.measurementDao()

    private val sensorCache = MemoryCache<Long, MeasurementEntity>(SENSOR_CACHE_TTL_MS)
    private val seedMutex = Mutex()

    // Читання даних через реактивні потоки

    fun observeFarms(): Flow<List<WindFarmEntity>> = farmDao.observeAll()

    fun observeTurbineSummaries(filter: TurbineFilter): Flow<List<TurbineSummary>> =
        turbineDao.observeSummaries(filter.farmId, filter.query.trim(), filter.sort.name)

    // Звіти по станціях будуються зі вкладеного зв'язку Room і рахуються у фоні
    fun observeFarmReports(): Flow<List<FarmReport>> =
        farmDao.observeFarmsWithTurbines()
            .map { farms -> farms.map(EnergyAggregator::buildFarmReport) }
            .flowOn(defaultDispatcher)

    fun observeTurbine(turbineId: Long): Flow<TurbineEntity?> = turbineDao.observeById(turbineId)

    // Часовий ряд усіх турбін для графіків енергії (практична робота 5)
    fun observeAllMeasurements(): Flow<List<MeasurementEntity>> = measurementDao.observeAll()

    fun observeMeasurements(turbineId: Long, filter: MeasurementFilter): Flow<List<MeasurementEntity>> =
        measurementDao.observeFiltered(turbineId, filter.status?.name, filter.minWindSpeed, filter.sort.name)

    // Робота з турбінами

    suspend fun addTurbine(
        farmId: Long, name: String, bladeRadius: Double, efficiency: Double, ratedPowerKw: Double
    ): Result<Long> = safeCall {
        turbineDao.insert(
            TurbineEntity(
                farmId = farmId, name = name.trim(), bladeRadius = bladeRadius,
                efficiency = efficiency, ratedPowerKw = ratedPowerKw
            )
        )
    }

    // Коли змінюються параметри турбіни, потужність усіх її вимірювань перераховується
    // Оновлення турбіни і вимірювань іде однією транзакцією
    // Повертає кількість перерахованих вимірювань
    suspend fun updateTurbine(
        id: Long, farmId: Long, name: String, bladeRadius: Double, efficiency: Double, ratedPowerKw: Double
    ): Result<Int> = safeCall {
        database.withTransaction {
            val current = turbineDao.getById(id) ?: throw NoSuchElementException("Турбіну не знайдено")
            val updated = current.copy(
                farmId = farmId, name = name.trim(), bladeRadius = bladeRadius,
                efficiency = efficiency, ratedPowerKw = ratedPowerKw
            )
            turbineDao.update(updated)
            val recalculated = measurementDao.getForTurbine(id).map { recalculate(it, updated) }
            measurementDao.updateAll(recalculated)
            recalculated.size
        }
    }

    suspend fun deleteTurbine(id: Long): Result<Unit> = safeCall {
        turbineDao.deleteById(id)
        sensorCache.invalidate(id)
    }

    // Робота з вимірюваннями

    suspend fun addMeasurement(
        turbineId: Long,
        windSpeed: Double,
        source: MeasurementSource = MeasurementSource.MANUAL,
        timestamp: Long = System.currentTimeMillis()
    ): Result<MeasurementEntity> = safeCall {
        insertMeasurement(turbineId, windSpeed, source, timestamp)
    }

    suspend fun updateMeasurement(measurement: MeasurementEntity, newWindSpeed: Double): Result<MeasurementEntity> =
        safeCall {
            val turbine = turbineDao.getById(measurement.turbineId)
                ?: throw NoSuchElementException("Турбіну не знайдено")
            val updated = recalculate(measurement.copy(windSpeed = newWindSpeed), turbine)
            measurementDao.update(updated)
            updated
        }

    suspend fun deleteMeasurement(measurement: MeasurementEntity): Result<Unit> = safeCall {
        measurementDao.delete(measurement)
    }

    // Отримання даних з сенсора з кешуванням
    // Якщо показання ще свіже і примусового оновлення не просили, повертаємо кеш
    // Інакше звертаємось до сенсора, зберігаємо результат у Room і оновлюємо кеш
    suspend fun fetchFromSensor(turbineId: Long, forceRefresh: Boolean = false): Result<SensorFetchResult> =
        safeCall {
            if (!forceRefresh) {
                sensorCache.get(turbineId)?.let { return@safeCall SensorFetchResult(it, fromCache = true) }
            }
            val reading = sensorDataSource.fetchReading(turbineId)
            val saved = insertMeasurement(turbineId, reading.windSpeed, MeasurementSource.SENSOR, reading.timestamp)
            sensorCache.put(turbineId, saved)
            SensorFetchResult(saved, fromCache = false)
        }

    // Поточний вітер з погодного API записується в журнал кожної турбіни станції
    // Усе робиться однією транзакцією, тож запис отримують або всі турбіни, або жодна
    // Повертає кількість створених вимірювань
    suspend fun importWeatherMeasurements(farmId: Long, hubWindSpeed: Double, timestamp: Long): Result<Int> =
        safeCall {
            database.withTransaction {
                val turbines = turbineDao.getByFarm(farmId)
                if (turbines.isEmpty()) throw NoSuchElementException("На станції немає турбін для імпорту")
                val wind = (hubWindSpeed * 10).toInt() / 10.0
                turbines.forEach { turbine ->
                    measurementDao.insert(buildMeasurement(turbine, wind, MeasurementSource.API, timestamp))
                    sensorCache.invalidate(turbine.id)
                }
                turbines.size
            }
        }

    // Початкові дані

    // Заповнюємо базу демо-даними при першому запуску
    // Усе робиться однією транзакцією, тож ініціалізація або проходить повністю, або не проходить зовсім
    suspend fun seedIfEmpty(): Result<Unit> = safeCall {
        // Заповнення викликається і при старті застосунку, і з TurbinesViewModel
        // Без блокування дві корутини могли б одночасно побачити порожню базу
        seedMutex.withLock { seedLocked() }
    }

    private suspend fun seedLocked() {
        if (farmDao.count() > 0) return
        database.withTransaction {
            // Координати потрібні для запитів до погодного API
            val botiieve = farmDao.insert(
                WindFarmEntity(name = "Ботієвська ВЕС", region = "Запорізька обл", latitude = 46.69, longitude = 35.28)
            )
            val tyligul = farmDao.insert(
                WindFarmEntity(name = "Тилігульська ВЕС", region = "Миколаївська обл", latitude = 46.93, longitude = 31.33)
            )

            val demoTurbines = listOf(
                TurbineEntity(farmId = botiieve, name = "ВТ-01", bladeRadius = 45.0, efficiency = 38.0, ratedPowerKw = 3000.0),
                TurbineEntity(farmId = botiieve, name = "ВТ-02", bladeRadius = 40.0, efficiency = 35.0, ratedPowerKw = 2500.0),
                TurbineEntity(farmId = botiieve, name = "ВТ-03", bladeRadius = 50.0, efficiency = 40.0, ratedPowerKw = 3600.0),
                TurbineEntity(farmId = tyligul, name = "ТЛ-01", bladeRadius = 52.0, efficiency = 41.0, ratedPowerKw = 4200.0),
                TurbineEntity(farmId = tyligul, name = "ТЛ-02", bladeRadius = 48.0, efficiency = 39.0, ratedPowerKw = 3600.0)
            )
            val now = System.currentTimeMillis()
            demoTurbines.forEachIndexed { index, turbine ->
                val random = Random(seed = 42 + index)
                val measurements = (0 until DEMO_HOURS).map { hour ->
                    // Кожне одинадцяте вимірювання робимо штормом, щоб у фільтрах були всі статуси
                    val wind = if ((hour + index) % 11 == 0) 26.5 else 1.5 + random.nextDouble() * 20
                    buildMeasurement(
                        turbine, (wind * 10).toInt() / 10.0, MeasurementSource.SENSOR,
                        now - (DEMO_HOURS - hour) * HOUR_MS
                    )
                }
                turbineDao.insertWithMeasurements(turbine, measurements)  // вкладена транзакція DAO
            }
        }
    }

    // Допоміжні функції

    private suspend fun insertMeasurement(
        turbineId: Long, windSpeed: Double, source: MeasurementSource, timestamp: Long
    ): MeasurementEntity {
        val turbine = turbineDao.getById(turbineId) ?: throw NoSuchElementException("Турбіну не знайдено")
        val entity = buildMeasurement(turbine, windSpeed, source, timestamp)
        return entity.copy(id = measurementDao.insert(entity))
    }

    // Потужність і статус завжди рахує бізнес-логіка, а не інтерфейс
    private fun buildMeasurement(
        turbine: TurbineEntity, windSpeed: Double, source: MeasurementSource, timestamp: Long
    ): MeasurementEntity {
        val result = PowerCalculator.calculate(windSpeed, turbine.bladeRadius, turbine.efficiency, turbine.ratedPowerKw)
        return MeasurementEntity(
            turbineId = turbine.id, windSpeed = windSpeed, powerKw = result.powerKw,
            status = result.status, source = source, timestamp = timestamp
        )
    }

    private fun recalculate(measurement: MeasurementEntity, turbine: TurbineEntity): MeasurementEntity {
        val result = PowerCalculator.calculate(
            measurement.windSpeed, turbine.bladeRadius, turbine.efficiency, turbine.ratedPowerKw
        )
        return measurement.copy(powerKw = result.powerKw, status = result.status)
    }

    // Спільна обробка помилок для бази даних
    // Запис і читання переносяться у фоновий потік, а технічні винятки
    // перетворюються на зрозумілі повідомлення
    // Скасування корутини передаємо далі, щоб воно працювало як слід
    private suspend fun <T> safeCall(block: suspend () -> T): Result<T> = try {
        Result.success(withContext(ioDispatcher) { block() })
    } catch (e: CancellationException) {
        throw e
    } catch (e: SQLiteConstraintException) {
        Result.failure(RepositoryException("Запис з такою назвою вже існує на цій станції", e))
    } catch (e: IOException) {
        Result.failure(RepositoryException("Сенсор недоступний: ${e.message}", e))
    } catch (e: NoSuchElementException) {
        Result.failure(RepositoryException(e.message ?: "Запис не знайдено", e))
    } catch (e: Exception) {
        Result.failure(RepositoryException("Помилка бази даних: ${e.message}", e))
    }

    companion object {
        const val SENSOR_CACHE_TTL_MS = 30_000L
        // Тиждень погодинних даних, щоб графіки мали інтервали 24 год, 3 дні і 7 днів
        private const val DEMO_HOURS = 168
        private const val HOUR_MS = 3_600_000L
    }
}