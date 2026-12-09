package com.tetiana.wind_speed_monitoring.domain.model

import com.tetiana.wind_speed_monitoring.network.error.AppError

// Доменні моделі погодних даних
// Вони не залежать від конкретного API, і OpenWeatherMap, і Open-Meteo перетворюються в ці класи
// Тому розрахунки та інтерфейс однаково працюють з будь-яким джерелом і з офлайн-кешем

// Звідки отримано прогноз
enum class WeatherSource(val label: String) {
    OPEN_WEATHER("OpenWeatherMap"),
    OPEN_METEO("Open-Meteo")
}

// Яким шляхом у репозиторії дані дійшли до інтерфейсу
enum class DataOrigin(val label: String) {
    NETWORK("Мережа"),
    MEMORY_CACHE("Кеш у пам'яті"),
    DATABASE_CACHE("Офлайн-кеш")
}

// Режим роботи репозиторію, тобто звідки брати дані
// У режимі AUTO береться свіжий кеш, інакше мережа, а при помилці офлайн-кеш
// NETWORK_ONLY завжди йде в мережу без запасного варіанту, це зручно для перевірки API
// CACHE_ONLY бере лише збережені дані і зовсім не робить запитів
enum class DataSourceMode(val label: String, val description: String) {
    AUTO("Авто", "Свіжий кеш, інакше мережа, а при збої офлайн-кеш"),
    NETWORK_ONLY("Лише мережа", "Завжди новий запит до API, без резервного кешу"),
    CACHE_ONLY("Лише кеш", "Тільки дані, збережені в Room, без запитів")
}

// Одна точка погоди, поточна або прогнозна
data class WeatherPoint(
    val timestamp: Long,  // мілісекунди
    val windSpeed10m: Double,  // м/с на висоті 10 м, як прийнято в метеорології
    val windSpeed100m: Double?,  // м/с на висоті 100 м, якщо API його надає
    val windGust: Double?,  // пориви в м/с
    val windDirectionDeg: Int?,
    val temperatureC: Double,
    val pressureHpa: Double,
    val humidityPercent: Int?,
    val description: String?
)

// Погода для однієї станції, саме її ми кешуємо в Room як JSON
data class FarmWeather(
    val farmId: Long,
    val latitude: Double,
    val longitude: Double,
    val placeName: String?,
    val source: WeatherSource,
    val fetchedAt: Long,
    val current: WeatherPoint,
    val forecast: List<WeatherPoint>,
    val droppedPoints: Int = 0,  // скільки точок відкинула перевірка
    val fallbackReason: String? = null  // чому використано резервне джерело
)

// Результат запиту до WeatherRepository
data class WeatherResult(
    val weather: FarmWeather,
    val origin: DataOrigin,
    val isStale: Boolean,  // дані вже старші за поріг актуальності
    val warning: AppError? = null  // помилка мережі, через яку показано кеш
)

// Горизонт прогнозу для фільтра
enum class ForecastHorizon(val label: String, val hours: Int) {
    H24("24 год", 24),
    H48("48 год", 48),
    D5("5 діб", 120)
}

// Сортування точок прогнозу
enum class ForecastSort(val label: String) {
    TIME("За часом"),
    POWER_DESC("За потужністю"),
    WIND_DESC("За вітром")
}

// Результати розрахунку прогнозу

// Аналіз однієї точки з вітром на висоті маточини, густиною повітря і потужністю станції
data class ForecastPointAnalysis(
    val point: WeatherPoint,
    val hubWindSpeed: Double,
    val hubWindMeasured: Boolean,  // true, якщо вітер на 100 м прийшов з API, і false, якщо ми його розрахували
    val airDensity: Double,
    val farmPowerKw: Double,
    val status: MeasurementStatus,
    val durationHours: Double  // скільки годин охоплює ця точка
)

// Прогноз виробітку однієї турбіни на обраний горизонт
data class TurbineForecast(
    val turbineId: Long,
    val name: String,
    val ratedPowerKw: Double,
    val energyKwh: Double,
    val peakPowerKw: Double,
    val capacityFactorPercent: Double
)

// Зведений прогноз по станції
data class FarmForecastReport(
    val farmId: Long,
    val horizon: ForecastHorizon,
    val current: ForecastPointAnalysis,
    val points: List<ForecastPointAnalysis>,
    val installedKw: Double,
    val totalEnergyKwh: Double,
    val avgHubWind: Double,
    val peakPowerKw: Double,
    val peakAt: Long?,
    val capacityFactorPercent: Double,
    val generatingHours: Double,
    val calmHours: Double,
    val stormHours: Double,
    val firstStormAt: Long?,
    val maxGust: Double?,
    val turbines: List<TurbineForecast>
) {
    val hasStormRisk: Boolean get() = stormHours > 0 || (maxGust ?: 0.0) >= 25.0
}
