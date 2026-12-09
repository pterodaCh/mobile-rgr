package com.tetiana.wind_speed_monitoring.data.remote.api

import com.tetiana.wind_speed_monitoring.data.remote.dto.OpenMeteoResponseDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.OwmCurrentResponseDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.OwmForecastResponseDto
import retrofit2.http.GET
import retrofit2.http.Query

// Інтерфейси Retrofit з описом запитів до погодних API
// Retrofit сам створює реалізацію, збирає адресу з параметрів, виконує запит через OkHttp,
// а GsonConverterFactory перетворює JSON на DTO
// Функції suspend не блокують головний потік, а при коді поза 2xx
// Retrofit кидає HttpException, яку потім розбирає ErrorMapper
// Ключа appid тут немає, його додає ApiKeyInterceptor

// Основне джерело OpenWeatherMap, для нього потрібен ключ із secret.properties
interface OpenWeatherApi {

    // Поточна погода з вітром на висоті 10 м, температурою і тиском
    @GET("data/2.5/weather")
    suspend fun currentWeather(
        @Query("lat") lat: Double,
        @Query("lon") lon: Double,
        @Query("units") units: String = "metric",
        @Query("lang") lang: String = "uk"
    ): OwmCurrentResponseDto

    // Прогноз на 5 діб з кроком 3 години, це до 40 точок
    @GET("data/2.5/forecast")
    suspend fun forecast(
        @Query("lat") lat: Double,
        @Query("lon") lon: Double,
        @Query("units") units: String = "metric",
        @Query("lang") lang: String = "uk"
    ): OwmForecastResponseDto
}

// Резервне джерело Open-Meteo працює без ключа і дає вітер на висоті 100 м, де якраз маточина турбіни
interface OpenMeteoApi {

    @GET("v1/forecast")
    suspend fun forecast(
        @Query("latitude") lat: Double,
        @Query("longitude") lon: Double,
        @Query("current") current: String = CURRENT_FIELDS,
        @Query("hourly") hourly: String = HOURLY_FIELDS,
        @Query("wind_speed_unit") windSpeedUnit: String = "ms",
        @Query("timeformat") timeFormat: String = "unixtime",
        @Query("forecast_days") forecastDays: Int = 5,
        @Query("timezone") timezone: String = "auto"
    ): OpenMeteoResponseDto

    companion object {
        const val CURRENT_FIELDS =
            "temperature_2m,relative_humidity_2m,surface_pressure,wind_speed_10m,wind_direction_10m,wind_gusts_10m,weather_code"
        const val HOURLY_FIELDS =
            "temperature_2m,surface_pressure,wind_speed_10m,wind_speed_100m,wind_direction_10m,wind_gusts_10m"
    }
}
