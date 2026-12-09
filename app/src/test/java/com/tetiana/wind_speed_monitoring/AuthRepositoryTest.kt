package com.tetiana.wind_speed_monitoring

import com.tetiana.wind_speed_monitoring.auth.SessionManager
import com.tetiana.wind_speed_monitoring.auth.token.AuthInterceptor
import com.tetiana.wind_speed_monitoring.auth.token.TokenStore
import com.tetiana.wind_speed_monitoring.data.remote.api.BackendApi
import com.tetiana.wind_speed_monitoring.data.remote.mock.MockBackendInterceptor
import com.tetiana.wind_speed_monitoring.data.repository.AuthRepository
import com.tetiana.wind_speed_monitoring.domain.model.Permission
import com.tetiana.wind_speed_monitoring.domain.model.UserRole
import com.tetiana.wind_speed_monitoring.network.ConnectivityChecker
import com.tetiana.wind_speed_monitoring.network.NetworkModule
import com.tetiana.wind_speed_monitoring.network.error.ErrorHandler
import com.tetiana.wind_speed_monitoring.network.error.ErrorKind
import com.tetiana.wind_speed_monitoring.network.error.ErrorLogger
import com.tetiana.wind_speed_monitoring.network.error.asAppError
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files

// Сховище токена в пам'яті замість SharedPreferences
class InMemoryTokenStore : TokenStore {
    private var token: String? = null
    override fun read(): String? = token
    override fun save(token: String) { this.token = token }
    override fun clear() { token = null }
}

// Збирає той самий ланцюжок, що й AppContainer: Retrofit, OkHttp, AuthInterceptor і тестовий сервер
// Мережі тут немає, на запити відповідає MockBackendInterceptor без штучної затримки
object TestBackend {
    fun authRepository(store: TokenStore, online: Boolean = true): AuthRepository {
        val client = NetworkModule.okHttpClient(
            listOf(
                AuthInterceptor(store),
                MockBackendInterceptor(NetworkModule.gson, simulateLatency = false)
            )
        )
        val api = NetworkModule.createApi(NetworkModule.BACKEND_BASE_URL, client, BackendApi::class.java)
        val logger = ErrorLogger(Files.createTempDirectory("auth-logs").toFile())
        return AuthRepository(api, ErrorHandler(logger, ConnectivityChecker { online }))
    }
}

// Тести репозиторію автентифікації разом з SessionManager
// Перевіряємо вхід для різних ролей, помилку невірного пароля,
// доступ до захищених ресурсів за роллю і захист від підробленого токена
class AuthRepositoryTest {

    private lateinit var store: InMemoryTokenStore
    private lateinit var repository: AuthRepository

    @Before
    fun setUp() {
        store = InMemoryTokenStore()
        SessionManager.init(store)
        repository = TestBackend.authRepository(store)
    }

    @After
    fun tearDown() {
        SessionManager.logout()
    }

    @Test
    fun login_withValidCredentials_startsSessionWithRoleFromToken() = runBlocking {
        val result = repository.login("operator", "123456")

        assertTrue(result.isSuccess)
        assertEquals(UserRole.OPERATOR, result.getOrNull()?.role)
        assertTrue(SessionManager.isLoggedIn)
        assertNotNull(store.read())  // токен збережено локально
        assertTrue(SessionManager.can(Permission.EDIT_MEASUREMENTS))
        assertFalse(SessionManager.can(Permission.MANAGE_TURBINES))
    }

    @Test
    fun login_withWrongPassword_returns401AndNoSession() = runBlocking {
        val result = repository.login("admin", "wrong-password")

        assertTrue(result.isFailure)
        assertEquals(401, result.exceptionOrNull()?.asAppError()?.httpCode)
        assertFalse(SessionManager.isLoggedIn)
        assertNull(store.read())
    }

    @Test
    fun login_byEmail_isAccepted() = runBlocking {
        val result = repository.login("viewer@ves.ua", "123456")
        assertEquals(UserRole.VIEWER, result.getOrNull()?.role)
    }

    @Test
    fun profile_withToken_returnsPermissionsOfRole() = runBlocking {
        repository.login("admin", "123456")

        val profile = repository.profile().getOrNull()

        assertNotNull(profile)
        assertEquals("admin", profile!!.login)
        assertEquals(UserRole.ADMIN, profile.role)
    }

    @Test
    fun adminResource_forViewer_isForbiddenButSessionStays() = runBlocking {
        repository.login("viewer", "123456")

        val error = repository.adminUsers().exceptionOrNull()?.asAppError()

        assertEquals(ErrorKind.FORBIDDEN, error?.kind)
        assertTrue(SessionManager.isLoggedIn)  // 403 не закриває сесію
    }

    @Test
    fun requestWithoutToken_isRejectedWith401() = runBlocking {
        repository.login("operator", "123456")

        val error = repository.profileWithoutToken().exceptionOrNull()?.asAppError()

        assertEquals(401, error?.httpCode)
        assertTrue(SessionManager.isLoggedIn)  // токен навмисно не надіслано, тому сесія лишається
    }

    @Test
    fun tamperedToken_isRejectedAndSessionExpires() = runBlocking {
        repository.login("viewer", "123456")

        assertTrue(repository.tamperStoredToken())
        val result = repository.adminUsers()

        assertTrue(result.isFailure)
        assertFalse(SessionManager.isLoggedIn)  // підпис не збігся, сервер відповів 401
        assertNotNull(SessionManager.forcedLogoutReason)
    }

    @Test
    fun noInternet_loginFailsWithoutRequest() = runBlocking {
        val offline = TestBackend.authRepository(store, online = false)

        val error = offline.login("admin", "123456").exceptionOrNull()?.asAppError()

        assertEquals(ErrorKind.NO_INTERNET, error?.kind)
        assertFalse(SessionManager.isLoggedIn)
    }
}
