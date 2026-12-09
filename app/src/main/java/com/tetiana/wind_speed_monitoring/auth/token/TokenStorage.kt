package com.tetiana.wind_speed_monitoring.auth.token

import android.content.Context
import android.content.SharedPreferences
import okhttp3.Interceptor
import okhttp3.Response

// Збереження токена в локальному сховищі
// SharedPreferences у приватному режимі доступні лише цьому застосунку
// Токен переживає перезапуск, тож сесія відновлюється без повторного входу, поки він дійсний
// Інтерфейс TokenStore дозволяє в тестах підставити сховище в пам'яті
interface TokenStore {
    fun read(): String?
    fun save(token: String)
    fun clear()
}

class TokenStorage(context: Context) : TokenStore {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // Тримаємо копію в пам'яті, бо Interceptor читає токен на кожен запит
    @Volatile
    private var cached: String? = prefs.getString(KEY_TOKEN, null)

    override fun read(): String? = cached

    override fun save(token: String) {
        cached = token
        prefs.edit().putString(KEY_TOKEN, token).apply()
    }

    override fun clear() {
        cached = null
        prefs.edit().remove(KEY_TOKEN).apply()
    }

    private companion object {
        const val PREFS_NAME = "wind_auth"
        const val KEY_TOKEN = "access_token"
    }
}

// Автоматично додає токен у заголовки
// Кожен запит до нашого сервера отримує заголовок Authorization саме тут,
// а не в кожному методі Retrofit
// Запити з позначкою No-Authentication, тобто вхід, реєстрація і демонстрація без токена,
// ідуть без нього, а сама позначка прибирається перед відправкою
// Цей Interceptor стоїть лише в клієнті нашого сервера, тому токен ніколи
// не потрапить до OpenWeatherMap чи інших сторонніх API
class AuthInterceptor(private val tokenStore: TokenStore) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val builder = original.newBuilder().removeHeader(NO_AUTH_HEADER)

        val skipAuth = original.header(NO_AUTH_HEADER) != null
        val token = tokenStore.read()
        if (!skipAuth && !token.isNullOrBlank()) {
            builder.header("Authorization", "Bearer $token")
        }
        return chain.proceed(builder.build())
    }

    companion object {
        const val NO_AUTH_HEADER = "No-Authentication"
    }
}
