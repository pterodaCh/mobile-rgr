package com.tetiana.wind_speed_monitoring

import com.tetiana.wind_speed_monitoring.auth.SessionManager
import com.tetiana.wind_speed_monitoring.data.repository.AuthRepository
import com.tetiana.wind_speed_monitoring.network.error.ErrorKind
import com.tetiana.wind_speed_monitoring.viewmodel.SecureResult
import com.tetiana.wind_speed_monitoring.viewmodel.SessionUiState
import com.tetiana.wind_speed_monitoring.viewmodel.SessionViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

// Інтеграційний тест ViewModel і Repository
// SessionViewModel працює зі справжнім AuthRepository, Retrofit і тестовим сервером
// Dispatchers.Main підміняємо тестовим диспетчером, бо viewModelScope працює на Main
@OptIn(ExperimentalCoroutinesApi::class)
class SessionViewModelTest {

    private lateinit var repository: AuthRepository
    private lateinit var viewModel: SessionViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val store = InMemoryTokenStore()
        SessionManager.init(store)
        repository = TestBackend.authRepository(store)
        viewModel = SessionViewModel(repository)
    }

    @After
    fun tearDown() {
        SessionManager.logout()
        Dispatchers.resetMain()
    }

    // Чекаємо, поки ViewModel завершить запит, бо відповідь приходить з потоку OkHttp
    private fun awaitFinished(): SessionUiState = runBlocking {
        withTimeout(5_000) {
            viewModel.state.first { it.runningRequest == null && it.lastRequest != null }
        }
    }

    @Test
    fun loadProfile_putsProfileIntoState() {
        runBlocking { repository.login("operator", "123456") }

        viewModel.loadProfile()
        val state = awaitFinished()

        assertNull(state.error)
        val profile = (state.result as SecureResult.Profile).profile
        assertEquals("operator", profile.login)
    }

    @Test
    fun adminUsers_forOperator_showsForbiddenDialog() {
        runBlocking { repository.login("operator", "123456") }

        viewModel.loadAdminUsers()
        val state = awaitFinished()

        assertEquals(ErrorKind.FORBIDDEN, state.error?.kind)
        assertNotNull(viewModel.forbidden.value)  // діалог про нестачу прав
        assertTrue(SessionManager.isLoggedIn)

        viewModel.dismissForbidden()
        assertNull(viewModel.forbidden.value)
    }

    @Test
    fun adminUsers_forAdmin_returnsUserList() {
        runBlocking { repository.login("admin", "123456") }

        viewModel.loadAdminUsers()
        val state = awaitFinished()

        val users = (state.result as SecureResult.Users).users
        assertTrue(users.any { it.login == "admin" })
    }

    @Test
    fun expiredToken_closesSession() {
        runBlocking { repository.login("viewer", "123456") }

        viewModel.useExpiredToken()
        val state = awaitFinished()

        assertNotNull(state.error)
        assertTrue(!SessionManager.isLoggedIn)
        assertNotNull(SessionManager.forcedLogoutReason)
    }
}
