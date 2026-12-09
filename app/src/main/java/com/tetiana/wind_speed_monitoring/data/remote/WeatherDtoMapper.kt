package com.tetiana.wind_speed_monitoring.data.remote

import com.tetiana.wind_speed_monitoring.domain.logic.ua
import com.tetiana.wind_speed_monitoring.data.remote.dto.OpenMeteoResponseDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.OwmCurrentResponseDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.OwmForecastItemDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.OwmForecastResponseDto
import com.tetiana.wind_speed_monitoring.domain.model.FarmWeather
import com.tetiana.wind_speed_monitoring.domain.model.WeatherPoint
import com.tetiana.wind_speed_monitoring.domain.model.WeatherSource
import com.tetiana.wind_speed_monitoring.network.error.DataValidationException
import kotlin.math.abs
import kotlin.math.roundToInt

// Перетворення DTO на доменну модель з перевіркою отриманих даних
// Даним стороннього API не можна просто довіряти
// Якщо в поточній погоді немає швидкості вітру чи температури, відхиляємо всю відповідь
// Окремі точки прогнозу з неповними або фізично неможливими значеннями відкидаємо,
// а їх кількість показуємо користувачу
// Відповідь для чужих координат теж відхиляємо
// Код не залежить від Android, тому його легко перевірити unit-тестами
object WeatherDtoMapper {

    private val WIND_RANGE = 0.0..75.0  // м/с, вітер понад 75 для станції вже означає збій датчика
    private val TEMPERATURE_RANGE = -60.0..60.0  // °C
    private val PRESSURE_RANGE = 500.0..1100.0  // гПа, приземний тиск з урахуванням висоти
    private const val MAX_COORD_DEVIATION = 0.5  // градуса
    private const val STANDARD_PRESSURE = 1013.25

    fun fromOpenWeather(
        farmId: Long,
        lat: Double,
        lon: Double,
        current: OwmCurrentResponseDto,
        forecast: OwmForecastResponseDto,
        nowMs: Long = System.currentTimeMillis()
    ): FarmWeather {
        current.coord?.let { checkCoordinates(lat, lon, it.lat, it.lon) }

        val currentPoint = WeatherPoint(
            timestamp = current.timestampSec?.times(1000) ?: nowMs,
            windSpeed10m = current.wind?.speed.validated("швидкість вітру", WIND_RANGE),
            windSpeed100m = null,  // OpenWeatherMap дає вітер лише на 10 м, тож висоту маточини рахуємо окремо
            windGust = current.wind?.gust?.takeIf { it in WIND_RANGE },
            windDirectionDeg = current.wind?.deg,
            temperatureC = current.main?.temp.validated("температура", TEMPERATURE_RANGE),
            pressureHpa = current.main?.pressure?.takeIf { it in PRESSURE_RANGE } ?: STANDARD_PRESSURE,
            humidityPercent = current.main?.humidity,
            description = current.weather?.firstOrNull()?.description?.replaceFirstChar { it.uppercase() }
        )

        val items = forecast.list
            ?: throw DataValidationException("у відповіді прогнозу відсутній масив list")
        val points = items.mapNotNull(::owmItemToPoint)
        if (points.isEmpty()) throw DataValidationException("прогноз не містить жодної коректної точки")

        return FarmWeather(
            farmId = farmId,
            latitude = lat,
            longitude = lon,
            placeName = current.placeName?.takeIf { it.isNotBlank() } ?: forecast.city?.name,
            source = WeatherSource.OPEN_WEATHER,
            fetchedAt = nowMs,
            current = currentPoint,
            forecast = points,
            droppedPoints = items.size - points.size
        )
    }

    // Повертає null, якщо точка некоректна і її треба відкинути
    private fun owmItemToPoint(item: OwmForecastItemDto): WeatherPoint? {
        val time = item.timestampSec ?: return null
        val windDto = item.wind ?: return null
        val mainDto = item.main ?: return null
        val wind = windDto.speed?.takeIf { it in WIND_RANGE } ?: return null
        val temp = mainDto.temp?.takeIf { it in TEMPERATURE_RANGE } ?: return null
        return WeatherPoint(
            timestamp = time * 1000,
            windSpeed10m = wind,
            windSpeed100m = null,
            windGust = windDto.gust?.takeIf { it in WIND_RANGE },
            windDirectionDeg = windDto.deg,
            temperatureC = temp,
            pressureHpa = mainDto.pressure?.takeIf { it in PRESSURE_RANGE } ?: STANDARD_PRESSURE,
            humidityPercent = mainDto.humidity,
            description = item.weather?.firstOrNull()?.description?.replaceFirstChar { it.uppercase() }
        )
    }

    fun fromOpenMeteo(
        farmId: Long,
        lat: Double,
        lon: Double,
        dto: OpenMeteoResponseDto,
        nowMs: Long = System.currentTimeMillis()
    ): FarmWeather {
        checkCoordinates(lat, lon, dto.latitude, dto.longitude)
        val current = dto.current ?: throw DataValidationException("відсутній блок current")
        val hourly = dto.hourly ?: throw DataValidationException("відсутній блок hourly")
        val times = hourly.timeSec ?: throw DataValidationException("відсутній масив hourly.time")

        val currentPoint = WeatherPoint(
            timestamp = current.timeSec?.times(1000) ?: nowMs,
            windSpeed10m = current.windSpeed10m.validated("швидкість вітру", WIND_RANGE),
            windSpeed100m = null,
            windGust = current.windGusts?.takeIf { it in WIND_RANGE },
            windDirectionDeg = current.windDirection?.roundToInt(),
            temperatureC = current.temperature.validated("температура", TEMPERATURE_RANGE),
            pressureHpa = current.pressure?.takeIf { it in PRESSURE_RANGE } ?: STANDARD_PRESSURE,
            humidityPercent = current.humidity?.roundToInt(),
            description = weatherCodeDescription(current.weatherCode)
        )

        // Тут кожна величина лежить окремим масивом, і точка складається з однакових позицій усіх масивів
        val points = times.indices.mapNotNull { i ->
            val wind10 = hourly.windSpeed10m.at(i)?.takeIf { it in WIND_RANGE } ?: return@mapNotNull null
            val temp = hourly.temperature.at(i)?.takeIf { it in TEMPERATURE_RANGE } ?: return@mapNotNull null
            WeatherPoint(
                timestamp = times[i] * 1000,
                windSpeed10m = wind10,
                windSpeed100m = hourly.windSpeed100m.at(i)?.takeIf { it in WIND_RANGE },
                windGust = hourly.windGusts.at(i)?.takeIf { it in WIND_RANGE },
                windDirectionDeg = hourly.windDirection.at(i)?.roundToInt(),
                temperatureC = temp,
                pressureHpa = hourly.pressure.at(i)?.takeIf { it in PRESSURE_RANGE } ?: STANDARD_PRESSURE,
                humidityPercent = null,
                description = null
            )
        }
        if (points.isEmpty()) throw DataValidationException("прогноз не містить жодної коректної точки")

        // У поточній погоді Open-Meteo немає вітру на 100 м, тому беремо найближчу годинну точку
        val nearestHub = points.minByOrNull { abs(it.timestamp - currentPoint.timestamp) }?.windSpeed100m

        return FarmWeather(
            farmId = farmId,
            latitude = lat,
            longitude = lon,
            placeName = dto.timezone,
            source = WeatherSource.OPEN_METEO,
            fetchedAt = nowMs,
            current = currentPoint.copy(windSpeed100m = nearestHub),
            forecast = points,
            droppedPoints = times.size - points.size
        )
    }

    private fun checkCoordinates(lat: Double, lon: Double, respLat: Double?, respLon: Double?) {
        if (respLat == null || respLon == null) return
        if (abs(respLat - lat) > MAX_COORD_DEVIATION || abs(respLon - lon) > MAX_COORD_DEVIATION) {
            throw DataValidationException("координати відповіді ($respLat; $respLon) не збігаються із запитом")
        }
    }

    private fun Double?.validated(field: String, range: ClosedFloatingPointRange<Double>): Double {
        val value = this ?: throw DataValidationException("відсутнє поле \"$field\"")
        if (value !in range) throw DataValidationException("значення \"$field\" ${value.ua(1)} поза допустимими межами")
        return value
    }

    private fun <T> List<T>?.at(index: Int): T? = this?.getOrNull(index)

    // Основні групи кодів погоди WMO з Open-Meteo
    private fun weatherCodeDescription(code: Int?): String? = when (code) {
        null -> null
        0 -> "Ясно"
        1, 2 -> "Мінлива хмарність"
        3 -> "Хмарно"
        45, 48 -> "Туман"
        in 51..57 -> "Мряка"
        in 61..67 -> "Дощ"
        in 71..77 -> "Сніг"
        in 80..82 -> "Злива"
        in 85..86 -> "Снігопад"
        in 95..99 -> "Гроза"
        else -> "Код погоди $code"
    }
}
