package com.tetiana.wind_speed_monitoring.data.remote

import android.content.Context
import android.content.pm.PackageManager
import com.tetiana.wind_speed_monitoring.BuildConfig
import com.tetiana.wind_speed_monitoring.data.remote.api.OpenMeteoApi
import com.tetiana.wind_speed_monitoring.data.remote.api.OpenWeatherApi
import com.tetiana.wind_speed_monitoring.domain.model.FarmWeather
import com.tetiana.wind_speed_monitoring.network.error.MissingApiKeyException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

// Звідки береться ключ API
// Gradle читає його з secret.properties і кладе в BuildConfig
// Запасний варіант це meta-data в маніфесті, куди Gradle підставляє той самий ключ
// У коді та репозиторії самого ключа немає
// Джерело ключа API у вигляді інтерфейсу
// Так RemoteWeatherDataSource не залежить від Context, і в unit-тестах ключ можна підставити напряму
interface ApiKeySource {
    val openWeatherKey: String
    val hasOpenWeatherKey: Boolean
}

class ApiKeyProvider(private val context: Context) : ApiKeySource {

    override val openWeatherKey: String by lazy {
        BuildConfig.OPENWEATHER_API_KEY.ifBlank { readManifestKey() }.trim()
    }

    override val hasOpenWeatherKey: Boolean
        get() = openWeatherKey.isNotBlank() && openWeatherKey != PLACEHOLDER

    // На екрані діагностики показуємо лише початок ключа
    val maskedKey: String
        get() = if (!hasOpenWeatherKey) "не задано" else openWeatherKey.take(4) + "•".repeat(8)

    @Suppress("DEPRECATION")
    private fun readManifestKey(): String = runCatching {
        context.packageManager
            .getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
            .metaData?.getString(META_DATA_KEY)
    }.getOrNull().orEmpty()

    private companion object {
        const val META_DATA_KEY = "com.tetiana.wind_speed_monitoring.OPENWEATHER_API_KEY"
        const val PLACEHOLDER = "your_openweathermap_api_key_here"
    }
}

// Віддалене джерело погодних даних
// Воно лише викликає API через Retrofit і перетворює DTO на доменну модель з перевіркою
// Про кеш, повтори та інтерфейс воно нічого не знає, це вирішує WeatherRepository
// Джерел два, і обидва повертають FarmWeather
// Основне OpenWeatherMap, де поточна погода і прогноз запитуються паралельно
// Резервне Open-Meteo працює без ключа і дає вітер на висоті 100 метрів
class RemoteWeatherDataSource(
    private val openWeatherApi: OpenWeatherApi,
    private val openMeteoApi: OpenMeteoApi,
    private val apiKeys: ApiKeySource
) {
    val hasPrimaryKey: Boolean get() = apiKeys.hasOpenWeatherKey

    suspend fun fetchFromOpenWeather(farmId: Long, lat: Double, lon: Double): FarmWeather {
        if (!apiKeys.hasOpenWeatherKey) throw MissingApiKeyException("OpenWeatherMap")
        // Обидва запити йдуть одночасно, і якщо один впаде, другий скасується,
        // а виняток потрапить в ErrorHandler і, можливо, на повторну спробу
        return coroutineScope {
            val current = async { openWeatherApi.currentWeather(lat, lon) }
            val forecast = async { openWeatherApi.forecast(lat, lon) }
            WeatherDtoMapper.fromOpenWeather(farmId, lat, lon, current.await(), forecast.await())
        }
    }

    suspend fun fetchFromOpenMeteo(farmId: Long, lat: Double, lon: Double): FarmWeather =
        WeatherDtoMapper.fromOpenMeteo(farmId, lat, lon, openMeteoApi.forecast(lat, lon))
}
