package com.tetiana.wind_speed_monitoring.auth

import com.tetiana.wind_speed_monitoring.data.repository.AuthRepository
import com.tetiana.wind_speed_monitoring.network.error.asAppError

sealed class AuthResult {
    data object Success : AuthResult()
    data class Error(val message: String) : AuthResult()
}

// Спільна точка входу і реєстрації для екранів авторизації
// Тепер це справжній запит до сервера через AuthRepository і Retrofit
// Сервер перевіряє облікові дані і повертає токен, який зберігається в SharedPreferences,
// а SessionManager дістає з нього роль і термін дії
// Екрани від цього не змінились і, як і раніше, отримують AuthResult
object AuthService {

    private lateinit var repository: AuthRepository

    // Викликається з WindApplication під час старту
    fun init(authRepository: AuthRepository) {
        repository = authRepository
    }

    // Вхід за логіном або email
    suspend fun login(identifier: String, password: String): AuthResult =
        repository.login(identifier, password).fold(
            onSuccess = { AuthResult.Success },
            onFailure = { AuthResult.Error(it.asAppError().message) }
        )

    // Реєстрація. Сервер ще раз перевіряє унікальність і може відповісти 409,
    // бо за час запиту логін чи email міг зайняти інший користувач
    suspend fun register(login: String, email: String, password: String): AuthResult =
        repository.register(login, email, password).fold(
            onSuccess = { AuthResult.Success },
            onFailure = { AuthResult.Error(it.asAppError().message) }
        )
}
