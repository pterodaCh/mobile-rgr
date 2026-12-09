package com.tetiana.wind_speed_monitoring

import com.google.gson.Gson
import com.tetiana.wind_speed_monitoring.data.local.dao.FarmDao
import com.tetiana.wind_speed_monitoring.data.local.dao.TurbineDao
import com.tetiana.wind_speed_monitoring.data.local.dao.WeatherCacheDao
import com.tetiana.wind_speed_monitoring.data.local.entity.MeasurementEntity
import com.tetiana.wind_speed_monitoring.data.local.entity.TurbineEntity
import com.tetiana.wind_speed_monitoring.data.local.entity.WeatherCacheEntity
import com.tetiana.wind_speed_monitoring.data.local.entity.WindFarmEntity
import com.tetiana.wind_speed_monitoring.data.local.relation.FarmWithTurbines
import com.tetiana.wind_speed_monitoring.data.local.relation.TurbineSummary
import com.tetiana.wind_speed_monitoring.data.remote.ApiKeySource
import com.tetiana.wind_speed_monitoring.data.remote.RemoteWeatherDataSource
import com.tetiana.wind_speed_monitoring.data.remote.api.OpenMeteoApi
import com.tetiana.wind_speed_monitoring.data.remote.api.OpenWeatherApi
import com.tetiana.wind_speed_monitoring.data.remote.dto.OpenMeteoResponseDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.OwmCurrentResponseDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.OwmForecastResponseDto
import com.tetiana.wind_speed_monitoring.data.repository.WeatherRepository
import com.tetiana.wind_speed_monitoring.domain.model.DataOrigin
import com.tetiana.wind_speed_monitoring.domain.model.DataSourceMode
import com.tetiana.wind_speed_monitoring.domain.model.WeatherSource
import com.tetiana.wind_speed_monitoring.network.ConnectivityChecker
import com.tetiana.wind_speed_monitoring.network.error.ErrorHandler
import com.tetiana.wind_speed_monitoring.network.error.ErrorKind
import com.tetiana.wind_speed_monitoring.network.error.ErrorLogger
import com.tetiana.wind_speed_monitoring.network.error.asAppError
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.file.Files

// Тести репозиторію погоди без мережі та без Android
// Замість Retrofit підставляємо власні реалізації інтерфейсів API, а замість Room кеш у пам'яті
// Перевіряємо порядок джерел: кеш у пам'яті, мережа, резервне API і офлайн-кеш у Room
@OptIn(ExperimentalCoroutinesApi::class)
class WeatherRepositoryTest {

    private val gson = Gson()
    private val farm = WindFarmEntity(id = 1, name = "Приморська ВЕС", region = "Запорізька", latitude = 46.69, longitude = 35.28)

    private val openMeteoJson = """
        {"latitude":46.7,"longitude":35.3,
         "current":{"time":1800000000,"temperature_2m":5.0,"surface_pressure":1010.0,"wind_speed_10m":6.0,"wind_direction_10m":90,"weather_code":3},
         "hourly":{"time":[1800000000,1800003600],"temperature_2m":[5.0,6.0],"surface_pressure":[1010.0,1010.0],
                   "wind_speed_10m":[6.0,7.0],"wind_speed_100m":[9.5,10.5],"wind_direction_10m":[90,95],"wind_gusts_10m":[12.0,13.0]}}
    """.trimIndent()

    // Резервне API, яке може працювати або падати з IOException
    private inner class FakeOpenMeteo : OpenMeteoApi {
        var calls = 0
        var failing = false
        override suspend fun forecast(
            lat: Double, lon: Double, current: String, hourly: String,
            windSpeedUnit: String, timeFormat: String, forecastDays: Int, timezone: String
        ): OpenMeteoResponseDto {
            calls++
            if (failing) throw IOException("Connection reset")
            return gson.fromJson(openMeteoJson, OpenMeteoResponseDto::class.java)
        }
    }

    // Основне API тут не викликається, бо ключа немає
    private object UnusedOpenWeather : OpenWeatherApi {
        override suspend fun currentWeather(lat: Double, lon: Double, units: String, lang: String): OwmCurrentResponseDto =
            error("OpenWeatherMap не має викликатися без ключа")
        override suspend fun forecast(lat: Double, lon: Double, units: String, lang: String): OwmForecastResponseDto =
            error("OpenWeatherMap не має викликатися без ключа")
    }

    private object NoKey : ApiKeySource {
        override val openWeatherKey: String = ""
        override val hasOpenWeatherKey: Boolean = false
    }

    // Офлайн-кеш, який у застосунку зберігає Room
    private class InMemoryWeatherCache : WeatherCacheDao {
        val rows = mutableMapOf<Long, WeatherCacheEntity>()
        override suspend fun upsert(entry: WeatherCacheEntity) { rows[entry.farmId] = entry }
        override suspend fun get(farmId: Long): WeatherCacheEntity? = rows[farmId]
        override suspend fun count(): Int = rows.size
        override suspend fun clear() = rows.clear()
    }

    private class EmptyFarmDao : FarmDao {
        override suspend fun insert(farm: WindFarmEntity): Long = 0
        override fun observeAll(): Flow<List<WindFarmEntity>> = flowOf(emptyList())
        override fun observeFarmsWithTurbines(): Flow<List<FarmWithTurbines>> = flowOf(emptyList())
        override suspend fun count(): Int = 0
        override suspend fun getAll(): List<WindFarmEntity> = emptyList()
        override suspend fun getById(id: Long): WindFarmEntity? = null
    }

    private class EmptyTurbineDao : TurbineDao() {
        override suspend fun insert(turbine: TurbineEntity): Long = 0
        override suspend fun update(turbine: TurbineEntity) = Unit
        override suspend fun deleteById(id: Long): Int = 0
        override suspend fun getById(id: Long): TurbineEntity? = null
        override fun observeById(id: Long): Flow<TurbineEntity?> = flowOf(null)
        override fun observeAll(): Flow<List<TurbineEntity>> = flowOf(emptyList())
        override suspend fun getByFarm(farmId: Long): List<TurbineEntity> = emptyList()
        override suspend fun insertMeasurements(measurements: List<MeasurementEntity>) = Unit
        override fun observeSummaries(farmId: Long?, query: String, sort: String): Flow<List<TurbineSummary>> = flowOf(emptyList())
    }

    private val openMeteo = FakeOpenMeteo()
    private val cache = InMemoryWeatherCache()
    private var online = true

    // Новий репозиторій має порожній кеш у пам'яті, а Room-кеш спільний, як після перезапуску застосунку
    private fun TestScope.newRepository() = WeatherRepository(
        remote = RemoteWeatherDataSource(UnusedOpenWeather, openMeteo, NoKey),
        cacheDao = cache,
        farmDao = EmptyFarmDao(),
        turbineDao = EmptyTurbineDao(),
        errorHandler = ErrorHandler(
            ErrorLogger(Files.createTempDirectory("weather-logs").toFile()),
            ConnectivityChecker { online }
        ),
        gson = gson,
        ioDispatcher = StandardTestDispatcher(testScheduler)  // паузи між повторами йдуть у віртуальному часі
    )

    @Test
    fun withoutApiKey_reserveSourceIsUsedAndSavedToCache() = runTest {
        val result = newRepository().getFarmWeather(farm, DataSourceMode.AUTO).getOrThrow()

        assertEquals(DataOrigin.NETWORK, result.origin)
        assertEquals(WeatherSource.OPEN_METEO, result.weather.source)
        assertNotNull(result.weather.fallbackReason)
        assertEquals(1, cache.count())  // прогноз записано в офлайн-кеш
    }

    @Test
    fun secondRequest_isServedFromMemoryCache() = runTest {
        val repository = newRepository()
        repository.getFarmWeather(farm, DataSourceMode.AUTO)

        val second = repository.getFarmWeather(farm, DataSourceMode.AUTO).getOrThrow()

        assertEquals(DataOrigin.MEMORY_CACHE, second.origin)
        assertEquals(1, openMeteo.calls)  // повторного запиту не було
    }

    @Test
    fun apiFailure_afterRetries_fallsBackToDatabaseCache() = runTest {
        newRepository().getFarmWeather(farm, DataSourceMode.AUTO)  // заповнюємо Room
        openMeteo.failing = true
        openMeteo.calls = 0
        val retries = mutableListOf<Int>()

        val result = newRepository()
            .getFarmWeather(farm, DataSourceMode.AUTO) { retries += it.nextAttempt }
            .getOrThrow()

        assertEquals(DataOrigin.DATABASE_CACHE, result.origin)
        assertNotNull(result.warning)  // користувач бачить, чому показано кеш
        assertTrue(openMeteo.calls > 1)  // тимчасову помилку повторювали
        assertTrue(retries.isNotEmpty())
    }

    @Test
    fun offline_withoutCache_returnsNoInternetError() = runTest {
        online = false

        val error = newRepository().getFarmWeather(farm, DataSourceMode.AUTO).exceptionOrNull()?.asAppError()

        assertEquals(ErrorKind.NO_INTERNET, error?.kind)
        assertEquals(0, openMeteo.calls)  // без мережі запит навіть не надсилали
    }

    @Test
    fun cacheOnly_withEmptyCache_returnsNotFound() = runTest {
        val error = newRepository().getFarmWeather(farm, DataSourceMode.CACHE_ONLY).exceptionOrNull()?.asAppError()
        assertEquals(ErrorKind.NOT_FOUND, error?.kind)
    }

    @Test
    fun networkOnly_doesNotUseCacheOnFailure() = runTest {
        newRepository().getFarmWeather(farm, DataSourceMode.AUTO)
        openMeteo.failing = true

        val result = newRepository().getFarmWeather(farm, DataSourceMode.NETWORK_ONLY)

        assertTrue(result.isFailure)
    }
}
