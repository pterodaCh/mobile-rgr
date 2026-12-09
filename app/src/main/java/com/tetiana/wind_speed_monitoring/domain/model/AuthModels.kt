package com.tetiana.wind_speed_monitoring.domain.model

import com.tetiana.wind_speed_monitoring.auth.token.MockJwt

// Доменні моделі автентифікації та захищених ресурсів

// Активна сесія це розкодований токен, і саме з нього клієнт дізнається роль
data class AuthSession(
    val token: String,
    val login: String,
    val email: String,
    val displayName: String,
    val role: UserRole,
    val issuedAtMs: Long,
    val expiresAtMs: Long,
    val tokenId: String
) {
    fun remainingMs(nowMs: Long = System.currentTimeMillis()): Long = expiresAtMs - nowMs
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs >= expiresAtMs
    val lifetimeMs: Long get() = (expiresAtMs - issuedAtMs).coerceAtLeast(1)

    // Скорочений вигляд токена для інтерфейсу з першими й останніми символами
    val maskedToken: String
        get() = if (token.length <= 24) token else "${token.take(16)}***${token.takeLast(8)}"

    companion object {
        // Повертає null, якщо токен не розбирається або містить невідому роль
        fun fromToken(token: String): AuthSession? {
            val claims = MockJwt.decode(token) ?: return null
            val role = UserRole.fromClaim(claims.role) ?: return null
            val login = claims.subject?.takeIf { it.isNotBlank() } ?: return null
            val exp = claims.expiresAtSec ?: return null
            return AuthSession(
                token = token,
                login = login,
                email = claims.email.orEmpty(),
                displayName = claims.displayName ?: login,
                role = role,
                issuedAtMs = (claims.issuedAtSec ?: 0L) * 1000,
                expiresAtMs = exp * 1000,
                tokenId = claims.tokenId.orEmpty()
            )
        }
    }
}

// Профіль користувача із захищеного ресурсу
data class SecureProfile(
    val login: String,
    val displayName: String,
    val role: UserRole?,
    val permissions: List<String>,
    val tokenExpiresAtMs: Long?,
    val serverTimeMs: Long?
)

// Диспетчерський звіт
data class DispatchLimit(val farm: String, val maxOutputMw: Double, val window: String, val reason: String)

data class DispatchReport(
    val issuedBy: String,
    val generatedAtMs: Long,
    val gridFrequencyHz: Double?,
    val limits: List<DispatchLimit>,
    val notes: List<String>
)

// Рядок зі списку користувачів для адміністратора
data class AdminUserRow(
    val login: String,
    val email: String,
    val role: UserRole?,
    val loginCount: Int,
    val lastLoginAtMs: Long?
)
