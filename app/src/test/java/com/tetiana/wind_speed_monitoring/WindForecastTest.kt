package com.tetiana.wind_speed_monitoring

import com.google.gson.Gson
import com.tetiana.wind_speed_monitoring.data.local.entity.TurbineEntity
import com.tetiana.wind_speed_monitoring.data.remote.WeatherDtoMapper
import com.tetiana.wind_speed_monitoring.data.remote.dto.OpenMeteoResponseDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.OwmCurrentResponseDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.OwmForecastResponseDto
import com.tetiana.wind_speed_monitoring.domain.logic.WindForecastCalculator
import com.tetiana.wind_speed_monitoring.domain.model.FarmWeather
import com.tetiana.wind_speed_monitoring.domain.model.ForecastHorizon
import com.tetiana.wind_speed_monitoring.domain.model.MeasurementStatus
import com.tetiana.wind_speed_monitoring.domain.model.WeatherPoint
import com.tetiana.wind_speed_monitoring.domain.model.WeatherSource
import com.tetiana.wind_speed_monitoring.network.error.DataValidationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

// Перевіряємо розбір JSON через Gson, перевірку даних API і розрахунок прогнозу генерації
class WindForecastTest {

    private val gson = Gson()
    private val hour = 3_600_000L
    private val now = 1_800_000_000_000L

    private val owmCurrentJson = """
        {"coord":{"lon":35.28,"lat":46.69},"weather":[{"id":800,"main":"Clear","description":"ясно","icon":"01d"}],
         "main":{"temp":12.5,"feels_like":11.0,"pressure":1015,"humidity":60},
         "wind":{"speed":7.2,"deg":225,"gust":11.4},"clouds":{"all":0},"dt":1800000000,"name":"Prymorsk","cod":200}
    """.trimIndent()

    // Друга точка некоректна, бо вітер 300 м/с, а в третій немає блоку main
    private val owmForecastJson = """
        {"cod":"200","cnt":3,"list":[
          {"dt":1800000000,"main":{"temp":12.0,"pressure":1014,"humidity":61},"weather":[{"description":"хмарно"}],"wind":{"speed":6.0,"deg":200,"gust":9.0}},
          {"dt":1800010800,"main":{"temp":11.0,"pressure":1014},"wind":{"speed":300.0,"deg":200}},
          {"dt":1800021600,"wind":{"speed":8.0}}
        ],"city":{"name":"Prymorsk","coord":{"lat":46.69,"lon":35.28}}}
    """.trimIndent()

    @Test
    fun openWeatherJson_isParsedAndValidated() {
        val current = gson.fromJson(owmCurrentJson, OwmCurrentResponseDto::class.java)
        val forecast = gson.fromJson(owmForecastJson, OwmForecastResponseDto::class.java)
        val weather = WeatherDtoMapper.fromOpenWeather(1, 46.69, 35.28, current, forecast, nowMs = now)
        assertEquals(WeatherSource.OPEN_WEATHER, weather.source)
        assertEquals(7.2, weather.current.windSpeed10m, 0.001)
        assertEquals("Ясно", weather.current.description)
        assertEquals(1, weather.forecast.size)  // дві некоректні точки відкинуто
        assertEquals(2, weather.droppedPoints)
    }

    @Test
    fun currentWithoutWind_failsValidation() {
        val current = gson.fromJson("""{"main":{"temp":10.0},"coord":{"lat":46.69,"lon":35.28}}""", OwmCurrentResponseDto::class.java)
        val forecast = gson.fromJson(owmForecastJson, OwmForecastResponseDto::class.java)
        try {
            WeatherDtoMapper.fromOpenWeather(1, 46.69, 35.28, current, forecast)
            fail("Очікувалась DataValidationException")
        } catch (e: DataValidationException) {
            assertTrue(e.message!!.contains("швидкість вітру"))
        }
    }

    @Test
    fun openMeteoColumnarJson_usesWindAt100m() {
        val json = """
            {"latitude":46.7,"longitude":35.3,"timezone":"Europe/Kyiv",
             "current":{"time":1800000000,"temperature_2m":5.0,"surface_pressure":1010.0,"wind_speed_10m":6.0,"wind_direction_10m":90,"weather_code":3},
             "hourly":{"time":[1800000000,1800003600],"temperature_2m":[5.0,null],"surface_pressure":[1010.0,1010.0],
                       "wind_speed_10m":[6.0,7.0],"wind_speed_100m":[9.5,10.5],"wind_direction_10m":[90,95],"wind_gusts_10m":[12.0,13.0]}}
        """.trimIndent()
        val weather = WeatherDtoMapper.fromOpenMeteo(1, 46.69, 35.28, gson.fromJson(json, OpenMeteoResponseDto::class.java), nowMs = now)
        assertEquals(1, weather.forecast.size)  // другу точку без температури відкинуто
        assertEquals(9.5, weather.current.windSpeed100m!!, 0.001)
        assertEquals("Хмарно", weather.current.description)
    }

    @Test
    fun physics_hubWindAndAirDensity() {
        // Вітер 5 м/с на висоті 10 м дає приблизно 6.9 м/с на висоті 100 м
        assertEquals(6.9, WindForecastCalculator.hubWindSpeed(5.0), 0.05)
        assertEquals(9.5, WindForecastCalculator.hubWindSpeed(5.0, measuredAtHub = 9.5), 0.001)
        // За стандартної атмосфери 15 °C і 1013.25 гПа густина повітря близько 1.225 кг/м³
        assertEquals(1.225, WindForecastCalculator.airDensity(15.0, 1013.25), 0.001)
        // Холодне повітря щільніше
        assertTrue(WindForecastCalculator.airDensity(-10.0, 1013.25) > 1.3)
        assertEquals("Пд", WindForecastCalculator.compassDirection(180))
        assertEquals("ПнЗх", WindForecastCalculator.compassDirection(-45))
    }

    @Test
    fun report_aggregatesEnergyAndDetectsStorm() {
        val turbine = TurbineEntity(id = 1, farmId = 1, name = "ВТ-01", bladeRadius = 45.0, efficiency = 38.0, ratedPowerKw = 3000.0)
        fun point(offsetH: Long, wind100: Double) = WeatherPoint(
            timestamp = now + offsetH * hour, windSpeed10m = wind100 / 1.4, windSpeed100m = wind100,
            windGust = null, windDirectionDeg = 180, temperatureC = 15.0, pressureHpa = 1013.25,
            humidityPercent = null, description = null
        )
        val weather = FarmWeather(
            farmId = 1, latitude = 0.0, longitude = 0.0, placeName = null, source = WeatherSource.OPEN_METEO,
            fetchedAt = now, current = point(0, 10.0),
            forecast = listOf(point(0, 10.0), point(1, 2.0), point(2, 30.0), point(3, 30.0))
        )
        val report = WindForecastCalculator.buildReport(weather, listOf(turbine), ForecastHorizon.H24, nowMs = now)

        // При вітрі 10 м/с турбіна дає близько 1480.7 кВт за годину, у штиль і шторм нуль
        assertEquals(1480.7, report.totalEnergyKwh, 0.5)
        assertEquals(1.0, report.calmHours, 0.001)
        assertEquals(2.0, report.stormHours, 0.001)
        assertTrue(report.hasStormRisk)
        assertEquals(MeasurementStatus.GENERATING, report.current.status)
        assertEquals(1, report.turbines.size)
    }
}
