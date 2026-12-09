package com.tetiana.wind_speed_monitoring.data.remote.mock

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.tetiana.wind_speed_monitoring.auth.AuthValidator
import com.tetiana.wind_speed_monitoring.auth.UserRepository
import com.tetiana.wind_speed_monitoring.auth.token.JwtClaims
import com.tetiana.wind_speed_monitoring.auth.token.JwtVerification
import com.tetiana.wind_speed_monitoring.auth.token.MockJwt
import com.tetiana.wind_speed_monitoring.data.remote.dto.AdminUserDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.AdminUsersDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.DiagnosticResponseDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.DispatchLimitDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.DispatchReportDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.LoginRequestDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.ProfileDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.RefreshRequestDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.RegisterRequestDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.TokenResponseDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.UserDto
import com.tetiana.wind_speed_monitoring.domain.model.Permission
import com.tetiana.wind_speed_monitoring.domain.model.User
import com.tetiana.wind_speed_monitoring.domain.model.UserRole
import com.tetiana.wind_speed_monitoring.network.interceptor.jsonResponse
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

// Тестовий сервер автентифікації всередині застосунку
// Це OkHttp Interceptor, який стоїть останнім у ланцюжку і замість мережі сам формує відповідь
// Для решти коду це звичайний сервер зі справжніми HTTP-кодами, JSON і заголовками
// Він уміє входити, реєструвати і видавати новий токен,
// а також віддавати профіль, диспетчерський звіт для оператора й адміністратора
// і список користувачів лише для адміністратора
// Окремий тестовий ресурс повертає будь-який заданий HTTP-код
// Перед доступом до захищених ресурсів сервер по черзі перевіряє, чи є заголовок,
// чи збігається підпис, чи не сплив токен і чи має роль потрібний дозвіл
// Якщо щось не так, він відповідає 401 або 403 з поясненням у JSON
class MockBackendInterceptor(
    private val gson: Gson = Gson(),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val simulateLatency: Boolean = true
) : Interceptor {

    // Після п'яти невдалих спроб входу поспіль блокуємо вхід на 30 секунд, щоб не можна було перебирати паролі
    private data class FailedLogins(val count: Int, val lastAtMs: Long)
    private val failedLogins = ConcurrentHashMap<String, FailedLogins>()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (simulateLatency) Thread.sleep(Random.nextLong(250, 600))  // імітація мережевої затримки
        return try {
            route(request)
        } catch (e: JsonParseException) {
            request.error(400, "bad_request", "Некоректне JSON-тіло запиту")
        } catch (e: RuntimeException) {
            // Непередбачена помилка сервера дає 500, як зробив би справжній сервер
            request.error(500, "server_error", "Внутрішня помилка сервера: ${e::class.java.simpleName}")
        }
    }

    private fun route(request: Request): Response {
        val path = request.url.encodedPath
        val method = request.method
        return when {
            method == "POST" && path == "/api/v1/auth/login" -> login(request)
            method == "POST" && path == "/api/v1/auth/register" -> register(request)
            method == "POST" && path == "/api/v1/auth/refresh" ->
                withAuth(request) { claims, _ -> refresh(request, claims) }
            method == "GET" && path == "/api/v1/secure/profile" ->
                withAuth(request) { claims, role -> profile(request, claims, role) }
            method == "GET" && path == "/api/v1/secure/dispatch" ->
                withAuth(request, Permission.VIEW_DISPATCH) { claims, _ -> dispatch(request, claims) }
            method == "GET" && path == "/api/v1/secure/admin/users" ->
                withAuth(request, Permission.ADMIN_PANEL) { _, _ -> adminUsers(request) }
            method == "GET" && path.startsWith("/api/v1/diagnostics/status/") -> diagnostic(request, path)
            else -> request.error(404, "not_found", "Ендпоінт $method $path не існує")
        }
    }

    // Автентифікація

    private fun login(request: Request): Response {
        val body = request.parseBody(LoginRequestDto::class.java)
        val identifier = body?.login?.trim().orEmpty()
        val password = body?.password.orEmpty()
        if (identifier.isBlank() || password.isBlank()) {
            return request.error(400, "validation_error", "Логін і пароль обов'язкові")
        }

        val key = identifier.lowercase()
        val now = clockMs()
        val failures = failedLogins[key]
        if (failures != null && failures.count >= MAX_FAILED_LOGINS) {
            val secondsLeft = LOCKOUT_SECONDS - (now - failures.lastAtMs) / 1000
            if (secondsLeft > 0) {
                return request.error(
                    429, "too_many_attempts",
                    "Забагато невдалих спроб входу, спробуйте через $secondsLeft с",
                    mapOf("Retry-After" to secondsLeft.toString())
                )
            }
            failedLogins.remove(key)  // блокування вже минуло
        }

        val user = UserRepository.findByLoginOrEmail(identifier)
        if (user == null || user.password != password) {
            val count = (failedLogins[key]?.count ?: 0) + 1
            failedLogins[key] = FailedLogins(count, now)
            val left = MAX_FAILED_LOGINS - count
            val hint = if (left > 0) ", залишилось спроб: $left" else ", вхід заблоковано на $LOCKOUT_SECONDS с"
            return request.error(401, "invalid_credentials", "Невірний логін/email або пароль$hint")
        }
        failedLogins.remove(key)
        val updated = UserRepository.recordLogin(user.login) ?: user
        return request.json(200, issueToken(updated, body?.ttlSeconds))
    }

    private fun register(request: Request): Response {
        val body = request.parseBody(RegisterRequestDto::class.java)
            ?: return request.error(400, "validation_error", "Порожнє тіло запиту")
        val login = body.login?.trim().orEmpty()
        val email = body.email?.trim()?.lowercase().orEmpty()
        val password = body.password.orEmpty()

        // Сервер повторює ключові перевірки, бо даним від клієнта не можна просто довіряти
        if (login.length < AuthValidator.MIN_LOGIN_LENGTH || password.length < 6 || !email.contains('@')) {
            return request.error(400, "validation_error", "Некоректні дані реєстрації")
        }
        if (UserRepository.userExists(login)) return request.error(409, "login_taken", "Логін \"$login\" щойно зайняли, оберіть інший")
        if (UserRepository.emailExists(email)) return request.error(409, "email_taken", "Цей email щойно зареєстрували")

        UserRepository.register(login, email, password)
        val user = UserRepository.recordLogin(login) ?: return request.error(500, "server_error", "Не вдалося створити користувача")
        return request.json(201, issueToken(user, null))
    }

    private fun refresh(request: Request, claims: JwtClaims): Response {
        val ttl = request.parseBody(RefreshRequestDto::class.java)?.ttlSeconds
        val login = claims.subject.orEmpty()
        val user = UserRepository.getUser(login) ?: claimsToUser(claims)
        return request.json(200, issueToken(user, ttl))
    }

    private fun issueToken(user: User, requestedTtl: Long?): TokenResponseDto {
        // Від'ємний термін дії дозволено навмисно, щоб показати прострочений токен
        val ttl = (requestedTtl ?: DEFAULT_TTL_SECONDS).coerceIn(-3_600L, 86_400L)
        val now = clockMs() / 1000
        val claims = JwtClaims(
            subject = user.login,
            email = user.email,
            displayName = user.displayName,
            role = user.role.name,
            issuedAtSec = now,
            expiresAtSec = now + ttl,
            tokenId = UUID.randomUUID().toString(),
            issuer = MockJwt.ISSUER
        )
        return TokenResponseDto(
            accessToken = MockJwt.sign(claims, SERVER_SECRET),
            tokenType = "Bearer",
            expiresInSec = ttl,
            user = user.toDto()
        )
    }

    // Перевірка доступу

    private fun withAuth(
        request: Request,
        required: Permission? = null,
        handler: (JwtClaims, UserRole) -> Response
    ): Response {
        val header = request.header("Authorization")
        if (header.isNullOrBlank() || !header.startsWith("Bearer ")) {
            return request.error(401, "missing_token", "Запит без токена: заголовок Authorization відсутній")
        }
        val token = header.removePrefix("Bearer ").trim()
        return when (val verification = MockJwt.verify(token, SERVER_SECRET, clockMs() / 1000)) {
            JwtVerification.Malformed ->
                request.error(401, "invalid_token", "Токен пошкоджено або має неправильний формат")
            JwtVerification.BadSignature ->
                request.error(401, "invalid_token", "Підпис токена недійсний, токен змінено після видачі")
            is JwtVerification.Expired ->
                request.error(401, "token_expired", "Термін дії токена минув, увійдіть повторно")
            is JwtVerification.Valid -> {
                val role = UserRole.fromClaim(verification.claims.role)
                    ?: return request.error(401, "invalid_token", "Невідома роль у токені")
                if (required != null && !role.can(required)) {
                    request.error(
                        403, "forbidden",
                        "Роль \"${role.label}\" не має дозволу: ${required.label.lowercase()}"
                    )
                } else {
                    handler(verification.claims, role)
                }
            }
        }
    }

    // Захищені ресурси

    private fun profile(request: Request, claims: JwtClaims, role: UserRole): Response {
        val user = UserRepository.getUser(claims.subject.orEmpty()) ?: claimsToUser(claims)
        return request.json(
            200,
            ProfileDto(
                user = user.toDto(),
                permissions = role.permissions.map { it.name },
                tokenExpiresAtSec = claims.expiresAtSec,
                serverTimeSec = clockMs() / 1000
            )
        )
    }

    private fun dispatch(request: Request, claims: JwtClaims): Response {
        val frequency = 50.0 + Random.nextDouble(-0.05, 0.05)
        return request.json(
            200,
            DispatchReportDto(
                issuedBy = "Диспетчерський центр ОЕС  запит від ${claims.subject}",
                generatedAtSec = clockMs() / 1000,
                gridFrequencyHz = (frequency * 1000).toInt() / 1000.0,
                limits = listOf(
                    DispatchLimitDto("Ботієвська ВЕС", 180.0, "з 08:00 до 20:00", "Планове обмеження потужності"),
                    DispatchLimitDto("Тилігульська ВЕС", 95.0, "цілодобово", "Ремонт ПС 330 кВ"),
                    DispatchLimitDto("Резерв енергосистеми", 40.0, "з 18:00 до 22:00", "Вечірній пік навантаження")
                ),
                notes = listOf(
                    "Частота в нормі, від 49,95 до 50,05 Гц",
                    "Під час шторму з вітром від 25 м/с турбіни гальмують за регламентом"
                )
            )
        )
    }

    private fun adminUsers(request: Request): Response {
        val users = UserRepository.allUsers().map {
            AdminUserDto(it.login, it.email, it.role.name, it.loginCount, it.lastLoginAt?.div(1000))
        }
        return request.json(200, AdminUsersDto(users = users, total = users.size))
    }

    // Будь-який HTTP-код на вимогу, щоб перевірити повідомлення користувачу
    private fun diagnostic(request: Request, path: String): Response {
        val code = path.substringAfterLast('/').toIntOrNull()
            ?: return request.error(400, "bad_request", "Код має бути числом")
        if (code in 200..299) return request.json(200, DiagnosticResponseDto(200, "Сервер працює нормально"))
        val headers = if (code == 429 || code == 503) mapOf("Retry-After" to "1") else emptyMap()
        return request.error(code, "diagnostic_$code", "Тестова відповідь сервера з кодом $code", headers)
    }

    // Допоміжні функції

    private fun claimsToUser(claims: JwtClaims) = User(
        login = claims.subject.orEmpty(),
        email = claims.email.orEmpty(),
        password = "",
        role = UserRole.fromClaim(claims.role) ?: UserRole.VIEWER,
        displayName = claims.displayName ?: claims.subject.orEmpty()
    )

    private fun User.toDto() = UserDto(login, email, role.name, displayName)

    private fun <T> Request.parseBody(type: Class<T>): T? {
        val buffer = Buffer()
        body?.writeTo(buffer)
        val raw = buffer.readUtf8()
        return if (raw.isBlank()) null else gson.fromJson(raw, type)
    }

    private fun Request.json(code: Int, payload: Any): Response = jsonResponse(code, gson.toJson(payload))

    private fun Request.error(code: Int, error: String, message: String, headers: Map<String, String> = emptyMap()) =
        jsonResponse(code, gson.toJson(mapOf("error" to error, "message" to message)), headers)

    companion object {
        // Секрет підпису знає лише сервер, клієнтський код його не використовує
        private const val SERVER_SECRET = "ves-mock-server-hmac-secret-2026"
        const val DEFAULT_TTL_SECONDS = 15 * 60L
        private const val MAX_FAILED_LOGINS = 5
        private const val LOCKOUT_SECONDS = 30L
    }
}
