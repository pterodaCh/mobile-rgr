package com.tetiana.wind_speed_monitoring.data.remote.dto

import com.google.gson.annotations.SerializedName

// DTO тестового сервера для автентифікації та захищених ресурсів
// Формат схожий на звичайний OAuth2, де у відповіді є токен, його тип, термін дії і користувач

data class LoginRequestDto(
    @SerializedName("login") val login: String,
    @SerializedName("password") val password: String,
    @SerializedName("ttl_seconds") val ttlSeconds: Long? = null  // щоб показати короткий термін дії токена
)

// Поля можуть бути null, бо сервер не довіряє клієнту і сам перевіряє, що їх передано
data class RegisterRequestDto(
    @SerializedName("login") val login: String?,
    @SerializedName("email") val email: String?,
    @SerializedName("password") val password: String?
)

data class RefreshRequestDto(
    @SerializedName("ttl_seconds") val ttlSeconds: Long
)

data class UserDto(
    @SerializedName("login") val login: String?,
    @SerializedName("email") val email: String?,
    @SerializedName("role") val role: String?,
    @SerializedName("display_name") val displayName: String?
)

data class TokenResponseDto(
    @SerializedName("access_token") val accessToken: String?,
    @SerializedName("token_type") val tokenType: String?,
    @SerializedName("expires_in") val expiresInSec: Long?,
    @SerializedName("user") val user: UserDto?
)

// Профіль доступний будь-якій ролі з дійсним токеном
data class ProfileDto(
    @SerializedName("user") val user: UserDto?,
    @SerializedName("permissions") val permissions: List<String>?,
    @SerializedName("token_expires_at") val tokenExpiresAtSec: Long?,
    @SerializedName("server_time") val serverTimeSec: Long?
)

// Диспетчерський звіт для оператора й адміністратора, усередині вкладені масиви об'єктів
data class DispatchReportDto(
    @SerializedName("issued_by") val issuedBy: String?,
    @SerializedName("generated_at") val generatedAtSec: Long?,
    @SerializedName("grid_frequency_hz") val gridFrequencyHz: Double?,
    @SerializedName("limits") val limits: List<DispatchLimitDto>?,
    @SerializedName("notes") val notes: List<String>?
)

data class DispatchLimitDto(
    @SerializedName("farm") val farm: String?,
    @SerializedName("max_output_mw") val maxOutputMw: Double?,
    @SerializedName("window") val window: String?,
    @SerializedName("reason") val reason: String?
)

// Список користувачів лише для адміністратора
data class AdminUsersDto(
    @SerializedName("users") val users: List<AdminUserDto>?,
    @SerializedName("total") val total: Int?
)

data class AdminUserDto(
    @SerializedName("login") val login: String?,
    @SerializedName("email") val email: String?,
    @SerializedName("role") val role: String?,
    @SerializedName("login_count") val loginCount: Int?,
    @SerializedName("last_login_at") val lastLoginAtSec: Long?
)

// Тестовий ресурс, який повертає заданий HTTP-код
data class DiagnosticResponseDto(
    @SerializedName("status") val status: Int?,
    @SerializedName("message") val message: String?
)
