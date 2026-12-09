package com.tetiana.wind_speed_monitoring.network

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

// Створення мережевих компонентів Retrofit, OkHttp і Gson
// ViewModel викликає репозиторій, а той інтерфейс Retrofit
// Retrofit збирає HTTP-запит з анотацій, OkHttp пропускає його через Interceptor-и і виконує,
// Gson перетворює відповідь на DTO, репозиторій робить з них доменну модель,
// а ViewModel передає її в інтерфейс через StateFlow
// Для кожного сервера є свій OkHttpClient із власним набором Interceptor-ів,
// тому ключ API йде лише до OpenWeatherMap, а токен лише до нашого сервера
object NetworkModule {

    const val OPEN_WEATHER_BASE_URL = "https://api.openweathermap.org/"
    const val OPEN_METEO_BASE_URL = "https://api.open-meteo.com/"
    // Такого домену немає, на ці запити відповідає MockBackendInterceptor і до мережі вони не доходять
    const val BACKEND_BASE_URL = "https://api.ves-monitoring.mock/"

    // Один потокобезпечний екземпляр Gson на весь застосунок
    val gson: Gson = GsonBuilder().create()

    fun okHttpClient(interceptors: List<Interceptor>): OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)  // загальний ліміт часу на один виклик
            .apply { interceptors.forEach { addInterceptor(it) } }
            .build()

    fun <T> createApi(baseUrl: String, client: OkHttpClient, service: Class<T>): T =
        Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
            .create(service)
}
