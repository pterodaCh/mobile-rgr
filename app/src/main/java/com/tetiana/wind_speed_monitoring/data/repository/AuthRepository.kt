package com.tetiana.wind_speed_monitoring.data.repository

import com.tetiana.wind_speed_monitoring.auth.SessionManager
import com.tetiana.wind_speed_monitoring.auth.token.MockJwt
import com.tetiana.wind_speed_monitoring.data.remote.api.BackendApi
import com.tetiana.wind_speed_monitoring.data.remote.dto.LoginRequestDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.RefreshRequestDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.RegisterRequestDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.TokenResponseDto
import com.tetiana.wind_speed_monitoring.domain.model.AdminUserRow
import com.tetiana.wind_speed_monitoring.domain.model.AuthSession
import com.tetiana.wind_speed_monitoring.domain.model.DispatchLimit
import com.tetiana.wind_speed_monitoring.domain.model.DispatchReport
import com.tetiana.wind_speed_monitoring.domain.model.SecureProfile
import com.tetiana.wind_speed_monitoring.domain.model.UserRole
import com.tetiana.wind_speed_monitoring.network.RetryPolicy
import com.tetiana.wind_speed_monitoring.network.error.AppError
import com.tetiana.wind_speed_monitoring.network.error.AppException
import com.tetiana.wind_speed_monitoring.network.error.ErrorHandler
import com.tetiana.wind_speed_monitoring.network.error.ErrorKind
import com.tetiana.wind_speed_monitoring.network.error.ErrorSources
import com.tetiana.wind_speed_monitoring.network.error.RetryAttempt
import com.tetiana.wind_speed_monitoring.network.error.asAppError

// Репозиторій автентифікації та захищених ресурсів
// Запит іде через ErrorHandler у Retrofit, а далі OkHttp додає токен в AuthInterceptor
// і передає запит тестовому серверу MockBackendInterceptor
// Вхід і реєстрацію не повторюємо автоматично, бо такі запити не можна повторювати наосліп,
// а помилки 401 чи 429 повтор однаково не виправить
// Запити до захищених ресурсів при тимчасових збоях повторюємо
// Будь-яка відповідь 401 від захищеного ресурсу закриває сесію, і користувач бачить діалог повторного входу
// Відповідь 403 сесію не закриває, бо користувач увійшов, але його ролі бракує прав
class AuthRepository(
    private val api: BackendApi,
    private val errorHandler: ErrorHandler
) {

    suspend fun login(identifier: String, password: String, ttlSeconds: Long? = null): Result<AuthSession> =
        errorHandler.execute(ErrorSources.BACKEND, "auth/login", RetryPolicy.NoRetry) {
            api.login(LoginRequestDto(identifier.trim(), password, ttlSeconds))
        }.mapCatching { startSessionFrom(it) }

    suspend fun register(login: String, email: String, password: String): Result<AuthSession> =
        errorHandler.execute(ErrorSources.BACKEND, "auth/register", RetryPolicy.NoRetry) {
            api.register(RegisterRequestDto(login.trim(), email.trim(), password))
        }.mapCatching { startSessionFrom(it) }

    // Видає новий токен із заданим терміном дії
    // Від'ємний термін потрібен, щоб показати прострочений токен
    suspend fun refresh(ttlSeconds: Long): Result<AuthSession> =
        authorized("auth/refresh", RetryPolicy.NoRetry) { api.refresh(RefreshRequestDto(ttlSeconds)) }
            .mapCatching { startSessionFrom(it) }

    suspend fun profile(): Result<SecureProfile> =
        authorized("secure/profile") { api.profile() }.map { dto ->
            SecureProfile(
                login = dto.user?.login.orEmpty(),
                displayName = dto.user?.displayName ?: dto.user?.login.orEmpty(),
                role = UserRole.fromClaim(dto.user?.role),
                permissions = dto.permissions.orEmpty(),
                tokenExpiresAtMs = dto.tokenExpiresAtSec?.times(1000),
                serverTimeMs = dto.serverTimeSec?.times(1000)
            )
        }

    // Той самий ресурс, але без заголовка Authorization, тож сервер поверне 401
    // Сесію не закриваємо, бо токен у користувача є, ми просто навмисно його не надіслали
    suspend fun profileWithoutToken(): Result<SecureProfile> =
        authorized("secure/profile[no-token]", expireOn401 = false) { api.profileWithoutToken() }
            .map { SecureProfile(it.user?.login.orEmpty(), "", null, emptyList(), null, null) }

    suspend fun dispatchReport(): Result<DispatchReport> =
        authorized("secure/dispatch") { api.dispatchReport() }.map { dto ->
            DispatchReport(
                issuedBy = dto.issuedBy.orEmpty(),
                generatedAtMs = (dto.generatedAtSec ?: 0L) * 1000,
                gridFrequencyHz = dto.gridFrequencyHz,
                limits = dto.limits.orEmpty().map {
                    DispatchLimit(it.farm.orEmpty(), it.maxOutputMw ?: 0.0, it.window.orEmpty(), it.reason.orEmpty())
                },
                notes = dto.notes.orEmpty()
            )
        }

    suspend fun adminUsers(): Result<List<AdminUserRow>> =
        authorized("secure/admin/users") { api.adminUsers() }.map { dto ->
            dto.users.orEmpty().map {
                AdminUserRow(
                    login = it.login.orEmpty(),
                    email = it.email.orEmpty(),
                    role = UserRole.fromClaim(it.role),
                    loginCount = it.loginCount ?: 0,
                    lastLoginAtMs = it.lastLoginAtSec?.times(1000)
                )
            }
        }

    // Демонстрація захисту, коли роль у токені підміняють на ADMIN, не змінюючи підпис
    // Наступний захищений запит отримає 401, і сесія завершиться
    fun tamperStoredToken(): Boolean {
        val token = SessionManager.storedToken ?: return false
        val forged = MockJwt.tamperRole(token, UserRole.ADMIN.name) ?: return false
        SessionManager.replaceStoredToken(forged)
        return true
    }

    // Показуємо, як прострочений токен відхиляє саме сервер
    // Отримуємо правильно підписаний токен, термін дії якого вже минув, і кладемо його в сховище
    // Сесію на клієнті не чіпаємо, а просто звертаємось до захищеного ресурсу
    // Сервер відповідає 401, і authorized закриває сесію
    suspend fun simulateExpiredToken(): Result<SecureProfile> {
        val issued = errorHandler.execute(ErrorSources.BACKEND, "auth/refresh[expired]", RetryPolicy.NoRetry) {
            api.refresh(RefreshRequestDto(ttlSeconds = -60))
        }
        val token = issued.getOrNull()?.accessToken
            ?: return Result.failure(issued.exceptionOrNull() ?: AppException(invalidResponse("токен не отримано")))
        SessionManager.replaceStoredToken(token)
        return profile()
    }

    fun logout() = SessionManager.logout()

    // Запит до тестового ресурсу, який повертає потрібний HTTP-код
    // Тимчасові помилки при цьому повторюються
    suspend fun diagnosticStatus(code: Int, onRetry: suspend (RetryAttempt) -> Unit): Result<String> =
        errorHandler.execute(ErrorSources.BACKEND, "diagnostics/$code", RetryPolicy.Default, onRetry = onRetry) {
            api.diagnosticStatus(code)
        }.map { it.message ?: "OK" }

    // Допоміжні функції

    private suspend fun <T> authorized(
        operation: String,
        policy: RetryPolicy = RetryPolicy.Default,
        expireOn401: Boolean = true,
        block: suspend () -> T
    ): Result<T> {
        val result = errorHandler.execute(ErrorSources.BACKEND, operation, policy) { block() }
        val error = result.exceptionOrNull()?.asAppError()
        if (expireOn401 && error != null && SessionManager.isLoggedIn &&
            (error.kind == ErrorKind.TOKEN_EXPIRED || error.kind == ErrorKind.UNAUTHORIZED)
        ) {
            SessionManager.expire(error.message)
        }
        return result
    }

    private fun startSessionFrom(dto: TokenResponseDto): AuthSession {
        val token = dto.accessToken?.takeIf { it.isNotBlank() }
            ?: throw AppException(invalidResponse("сервер не повернув access_token"))
        return SessionManager.startSession(token)
            ?: throw AppException(invalidResponse("отримано токен, який неможливо розібрати"))
    }

    private fun invalidResponse(details: String) = AppError(
        kind = ErrorKind.INVALID_DATA,
        title = "Некоректна відповідь сервера",
        message = "Помилка автентифікації: $details",
        source = ErrorSources.BACKEND
    )
}
