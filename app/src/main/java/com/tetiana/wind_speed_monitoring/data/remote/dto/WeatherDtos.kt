package com.tetiana.wind_speed_monitoring.data.remote.dto

import com.google.gson.annotations.SerializedName

// DTO повторюють структуру JSON-відповідей API
// @SerializedName відв'язує назви полів у Kotlin від назв у JSON,
// тож перейменування в коді не зламає розбір
// Усі поля можуть бути null, бо Gson створює об'єкти в обхід конструктора
// і не знає про null-safety Kotlin
// Відсутнє поле просто стане null, а перевірку робить WeatherDtoMapper
// У ViewModel та інтерфейс DTO не потрапляють, туди йдуть лише доменні моделі

// OpenWeatherMap, поточна погода
// У відповіді вкладені об'єкти coord, main, wind і clouds та масив weather

data class OwmCurrentResponseDto(
    @SerializedName("coord") val coord: OwmCoordDto?,
    @SerializedName("weather") val weather: List<OwmConditionDto>?,
    @SerializedName("main") val main: OwmMainDto?,
    @SerializedName("wind") val wind: OwmWindDto?,
    @SerializedName("clouds") val clouds: OwmCloudsDto?,
    @SerializedName("visibility") val visibility: Int?,
    @SerializedName("dt") val timestampSec: Long?,
    @SerializedName("name") val placeName: String?,
    @SerializedName("cod") val cod: String?
)

data class OwmCoordDto(
    @SerializedName("lat") val lat: Double?,
    @SerializedName("lon") val lon: Double?
)

data class OwmConditionDto(
    @SerializedName("id") val id: Int?,
    @SerializedName("main") val main: String?,
    @SerializedName("description") val description: String?,
    @SerializedName("icon") val icon: String?
)

data class OwmMainDto(
    @SerializedName("temp") val temp: Double?,
    @SerializedName("feels_like") val feelsLike: Double?,
    @SerializedName("pressure") val pressure: Double?,
    @SerializedName("humidity") val humidity: Int?
)

data class OwmWindDto(
    @SerializedName("speed") val speed: Double?,  // м/с на висоті 10 м
    @SerializedName("deg") val deg: Int?,
    @SerializedName("gust") val gust: Double?
)

data class OwmCloudsDto(
    @SerializedName("all") val all: Int?
)

// Прогноз OpenWeatherMap на 5 діб з кроком 3 години
// Масив list з вкладеними main, wind і weather, а також окремий об'єкт city
data class OwmForecastResponseDto(
    @SerializedName("cod") val cod: String?,
    @SerializedName("cnt") val count: Int?,
    @SerializedName("list") val list: List<OwmForecastItemDto>?,
    @SerializedName("city") val city: OwmCityDto?
)

data class OwmForecastItemDto(
    @SerializedName("dt") val timestampSec: Long?,
    @SerializedName("main") val main: OwmMainDto?,
    @SerializedName("weather") val weather: List<OwmConditionDto>?,
    @SerializedName("wind") val wind: OwmWindDto?,
    @SerializedName("pop") val precipitationProbability: Double?,
    @SerializedName("dt_txt") val dateText: String?
)

data class OwmCityDto(
    @SerializedName("name") val name: String?,
    @SerializedName("coord") val coord: OwmCoordDto?,
    @SerializedName("timezone") val timezoneOffsetSec: Int?
)

// Open-Meteo як резервне джерело без ключа
// Блок hourly має колонковий формат, де кожна величина це окремий масив однакової довжини
// Деякі значення можуть бути null, тому тип List<Double?>

data class OpenMeteoResponseDto(
    @SerializedName("latitude") val latitude: Double?,
    @SerializedName("longitude") val longitude: Double?,
    @SerializedName("timezone") val timezone: String?,
    @SerializedName("current") val current: OpenMeteoCurrentDto?,
    @SerializedName("hourly") val hourly: OpenMeteoHourlyDto?
)

data class OpenMeteoCurrentDto(
    @SerializedName("time") val timeSec: Long?,
    @SerializedName("temperature_2m") val temperature: Double?,
    @SerializedName("relative_humidity_2m") val humidity: Double?,
    @SerializedName("surface_pressure") val pressure: Double?,
    @SerializedName("wind_speed_10m") val windSpeed10m: Double?,
    @SerializedName("wind_direction_10m") val windDirection: Double?,
    @SerializedName("wind_gusts_10m") val windGusts: Double?,
    @SerializedName("weather_code") val weatherCode: Int?
)

data class OpenMeteoHourlyDto(
    @SerializedName("time") val timeSec: List<Long>?,
    @SerializedName("temperature_2m") val temperature: List<Double?>?,
    @SerializedName("surface_pressure") val pressure: List<Double?>?,
    @SerializedName("wind_speed_10m") val windSpeed10m: List<Double?>?,
    @SerializedName("wind_speed_100m") val windSpeed100m: List<Double?>?,
    @SerializedName("wind_direction_10m") val windDirection: List<Double?>?,
    @SerializedName("wind_gusts_10m") val windGusts: List<Double?>?
)
