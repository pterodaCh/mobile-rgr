package com.tetiana.wind_speed_monitoring.data.repository

import com.google.gson.Gson
import com.tetiana.wind_speed_monitoring.data.cache.MemoryCache
import com.tetiana.wind_speed_monitoring.data.local.dao.FarmDao
import com.tetiana.wind_speed_monitoring.data.local.dao.TurbineDao
import com.tetiana.wind_speed_monitoring.data.local.dao.WeatherCacheDao
import com.tetiana.wind_speed_monitoring.data.local.entity.TurbineEntity
import com.tetiana.wind_speed_monitoring.data.local.entity.WeatherCacheEntity
import com.tetiana.wind_speed_monitoring.data.local.entity.WindFarmEntity
import com.tetiana.wind_speed_monitoring.data.remote.RemoteWeatherDataSource
import com.tetiana.wind_speed_monitoring.domain.model.DataOrigin
import com.tetiana.wind_speed_monitoring.domain.model.DataSourceMode
import com.tetiana.wind_speed_monitoring.domain.model.FarmWeather
import com.tetiana.wind_speed_monitoring.domain.model.WeatherResult
import com.tetiana.wind_speed_monitoring.network.RetryPolicy
import com.tetiana.wind_speed_monitoring.network.error.AppError
import com.tetiana.wind_speed_monitoring.network.error.AppException
import com.tetiana.wind_speed_monitoring.network.error.ErrorHandler
import com.tetiana.wind_speed_monitoring.network.error.ErrorKind
import com.tetiana.wind_speed_monitoring.network.error.ErrorSources
import com.tetiana.wind_speed_monitoring.network.error.RetryAttempt
import com.tetiana.wind_speed_monitoring.network.error.asAppError
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

// Репозиторій погодних даних
// Він поєднує три джерела і сам вибирає найкраще
// Свіжі дані беремо з кешу в пам'яті, який живе 10 хвилин
// Якщо їх немає, ідемо в мережу до OpenWeatherMap, а при збої до резервного Open-Meteo
// Якщо мережі немає або API повернуло помилку, показуємо останній прогноз з Room
// Кожен мережевий виклик іде через ErrorHandler, тож є перевірка мережі,
// повтори з наростаючою паузою і журнал помилок
// ViewModel отримує дані разом з тим, звідки вони, чи застарілі
// і через яку помилку замість мережі показано кеш
class WeatherRepository(
    private val remote: RemoteWeatherDataSource,
    private val cacheDao: WeatherCacheDao,
    private val farmDao: FarmDao,
    private val turbineDao: TurbineDao,
    private val errorHandler: ErrorHandler,
    private val gson: Gson,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val memoryCache = MemoryCache<Long, FarmWeather>(MEMORY_TTL_MS)

    val hasPrimaryApiKey: Boolean get() = remote.hasPrimaryKey

    // Потоки з Room зі станціями та їхніми турбінами для розрахунку прогнозу

    fun observeFarms(): Flow<List<WindFarmEntity>> = farmDao.observeAll()

    fun observeTurbines(): Flow<List<TurbineEntity>> = turbineDao.observeAll()

    suspend fun firstFarm(): WindFarmEntity? = withContext(ioDispatcher) { farmDao.getAll().firstOrNull() }

    // Головний метод, який повертає погоду станції з урахуванням режиму

    suspend fun getFarmWeather(
        farm: WindFarmEntity,
        mode: DataSourceMode,
        onRetry: suspend (RetryAttempt) -> Unit = {}
    ): Result<WeatherResult> = withContext(ioDispatcher) {
        when (mode) {
            DataSourceMode.CACHE_ONLY -> readDatabase(farm.id)
                ?.let { Result.success(WeatherResult(it, DataOrigin.DATABASE_CACHE, isStale(it))) }
                ?: Result.failure<WeatherResult>(AppException(emptyCacheError(farm)))

            DataSourceMode.NETWORK_ONLY -> fetchAndStore(farm, onRetry)
                .map { WeatherResult(it, DataOrigin.NETWORK, isStale = false) }

            DataSourceMode.AUTO -> {
                val fresh = memoryCache.get(farm.id)
                if (fresh != null) {
                    Result.success(WeatherResult(fresh, DataOrigin.MEMORY_CACHE, isStale = false))
                } else {
                    val network = fetchAndStore(farm, onRetry)
                    val weather = network.getOrNull()
                    if (weather != null) {
                        Result.success(WeatherResult(weather, DataOrigin.NETWORK, isStale = false))
                    } else {
                        // Мережа недоступна, тому замість порожнього екрана показуємо офлайн-кеш
                        val error = network.exceptionOrNull()?.asAppError()
                        val cached = readDatabase(farm.id)
                        if (cached != null) {
                            memoryCache.put(farm.id, cached)
                            Result.success(WeatherResult(cached, DataOrigin.DATABASE_CACHE, isStale(cached), warning = error))
                        } else {
                            network.map { WeatherResult(it, DataOrigin.NETWORK, false) }
                        }
                    }
                }
            }
        }
    }

    // Останній відомий прогноз станції без звернення до мережі
    // Його використовує прогнозна модель живої телеметрії
    suspend fun cachedWeather(farmId: Long): FarmWeather? = withContext(ioDispatcher) {
        memoryCache.get(farmId) ?: readDatabase(farmId)
    }

    // Очищення кешів з екрана діагностики
    suspend fun clearCaches() = withContext(ioDispatcher) {
        memoryCache.clear()
        cacheDao.clear()
    }

    suspend fun cachedFarmsCount(): Int = withContext(ioDispatcher) { cacheDao.count() }

    // Мережа з основним і резервним джерелом

    private suspend fun fetchAndStore(
        farm: WindFarmEntity,
        onRetry: suspend (RetryAttempt) -> Unit
    ): Result<FarmWeather> {
        val result = fetchFromNetwork(farm, onRetry)
        result.getOrNull()?.let { weather ->
            memoryCache.put(farm.id, weather)
            writeDatabase(weather)
        }
        return result
    }

    private suspend fun fetchFromNetwork(
        farm: WindFarmEntity,
        onRetry: suspend (RetryAttempt) -> Unit
    ): Result<FarmWeather> {
        if (!remote.hasPrimaryKey) {
            // Ключа немає, тож одразу йдемо до резервного джерела, і застосунок працює без secret.properties
            return fetchReserve(farm, onRetry, reason = "ключ OpenWeatherMap не задано")
        }

        val primary = errorHandler.execute(
            source = ErrorSources.OPEN_WEATHER,
            operation = "weather/${farm.name}",
            policy = RetryPolicy.Default,
            onRetry = onRetry
        ) { remote.fetchFromOpenWeather(farm.id, farm.latitude, farm.longitude) }
        if (primary.isSuccess) return primary

        val primaryError = primary.exceptionOrNull()?.asAppError() ?: return primary
        // Без інтернету резервне API теж недоступне, тому не витрачаємо час
        if (primaryError.kind == ErrorKind.NO_INTERNET) return primary

        val reserve = fetchReserve(farm, onRetry, reason = "OpenWeatherMap: ${primaryError.title.lowercase()}")
        if (reserve.isSuccess) return reserve

        // Обидва джерела недоступні, тож повідомляємо про обидві причини
        val reserveError = reserve.exceptionOrNull()?.asAppError() ?: return reserve
        return Result.failure(
            AppException(reserveError.copy(message = "${reserveError.message}, а основне джерело повернуло: ${primaryError.title.lowercase()}"))
        )
    }

    private suspend fun fetchReserve(
        farm: WindFarmEntity,
        onRetry: suspend (RetryAttempt) -> Unit,
        reason: String
    ): Result<FarmWeather> = errorHandler.execute(
        source = ErrorSources.OPEN_METEO,
        operation = "forecast/${farm.name}",
        policy = RetryPolicy.Default,
        onRetry = onRetry
    ) { remote.fetchFromOpenMeteo(farm.id, farm.latitude, farm.longitude).copy(fallbackReason = reason) }

    // Офлайн-кеш у Room, де Gson зберігає доменну модель як рядок JSON

    private suspend fun writeDatabase(weather: FarmWeather) {
        runCatching {
            cacheDao.upsert(
                WeatherCacheEntity(
                    farmId = weather.farmId,
                    source = weather.source.name,
                    fetchedAt = weather.fetchedAt,
                    payloadJson = gson.toJson(weather)
                )
            )
        }.onFailure { errorHandler.handle(it, ErrorSources.LOCAL_DB, "cache/write") }
    }

    private suspend fun readDatabase(farmId: Long): FarmWeather? = runCatching {
        cacheDao.get(farmId)?.let { gson.fromJson(it.payloadJson, FarmWeather::class.java) }
    }.onFailure { errorHandler.handle(it, ErrorSources.LOCAL_DB, "cache/read") }.getOrNull()

    private fun isStale(weather: FarmWeather): Boolean =
        System.currentTimeMillis() - weather.fetchedAt > STALE_AFTER_MS

    private fun emptyCacheError(farm: WindFarmEntity) = AppError(
        kind = ErrorKind.NOT_FOUND,
        title = "Офлайн-кеш порожній",
        message = "Для \"${farm.name}\" ще немає збережених даних, оберіть режим \"Авто\" або \"Лише мережа\"",
        source = ErrorSources.LOCAL_DB
    )

    companion object {
        const val MEMORY_TTL_MS = 10 * 60_000L  // скільки часу кеш у пам'яті вважається свіжим
        const val STALE_AFTER_MS = 3 * 60 * 60_000L  // через 3 години кеш вважається застарілим
    }
}
