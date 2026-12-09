package com.tetiana.wind_speed_monitoring.auth

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tetiana.wind_speed_monitoring.auth.token.TokenStore
import com.tetiana.wind_speed_monitoring.domain.model.AuthSession
import com.tetiana.wind_speed_monitoring.domain.model.Permission
import com.tetiana.wind_speed_monitoring.domain.model.User
import com.tetiana.wind_speed_monitoring.domain.model.UserRole
import com.tetiana.wind_speed_monitoring.domain.model.UserSettings
import com.tetiana.wind_speed_monitoring.domain.model.toDisplayDate

// Поточна сесія користувача на боці клієнта
// Джерелом правди є токен у SharedPreferences, з нього сесія відновлюється при старті,
// якщо термін дії ще не сплив
// Роль і термін дії беремо прямо з токена
// Усі поля зроблені як Compose State, тому меню, кнопки та екрани
// самі перемальовуються при вході, виході чи зміні ролі
// Доступ до інтерфейсу перевіряємо через дозволи, а не порівнянням ролей
// Про прострочений токен ми дізнаємось двома способами, власним таймером
// або коли сервер відповідає 401, і в обох випадках сесія закривається
// з діалогом повторного входу
object SessionManager {

    private var tokenStore: TokenStore? = null

    var session by mutableStateOf<AuthSession?>(null)
        private set

    var currentUser by mutableStateOf<User?>(null)
        private set

    // Причина примусового виходу, за нею показується діалог про завершення сесії
    var forcedLogoutReason by mutableStateOf<String?>(null)
        private set

    // Повідомлення для екрана входу, наприклад що токен прострочено
    var authNotice by mutableStateOf<String?>(null)
        private set

    val isLoggedIn: Boolean
        get() = session != null && currentUser != null

    val role: UserRole?
        get() = session?.role

    // Токен, який зараз лежить у сховищі
    // Після демонстрації підробки він може відрізнятися від токена сесії
    val storedToken: String?
        get() = tokenStore?.read()

    fun can(permission: Permission): Boolean = session?.role?.can(permission) == true

    // Викликається один раз під час старту застосунку
    fun init(store: TokenStore) {
        tokenStore = store
        restoreFromStorage()
    }

    private fun restoreFromStorage() {
        val store = tokenStore ?: return
        val token = store.read() ?: return
        val restored = AuthSession.fromToken(token)
        when {
            restored == null -> {
                store.clear()
                authNotice = "Збережений токен пошкоджено, увійдіть знову"
            }
            restored.isExpired() -> {
                store.clear()
                authNotice = "Термін дії збереженого токена минув ${restored.expiresAtMs.toDisplayDate()}, увійдіть знову"
            }
            else -> applySession(restored)
        }
    }

    // Викликається після входу, реєстрації чи оновлення токена
    // Повертає null, якщо токен не вдалося розібрати
    fun startSession(token: String): AuthSession? {
        val newSession = AuthSession.fromToken(token) ?: return null
        tokenStore?.save(token)
        applySession(newSession)
        authNotice = null
        forcedLogoutReason = null
        return newSession
    }

    private fun applySession(newSession: AuthSession) {
        session = newSession
        // Налаштування і лічильник входів беремо з бази, а роль завжди з токена
        currentUser = UserRepository.getUser(newSession.login)?.copy(role = newSession.role)
            ?: User(
                login = newSession.login,
                email = newSession.email,
                password = "",
                role = newSession.role,
                displayName = newSession.displayName
            )
    }

    // Для демонстрації атаки кладемо в сховище підроблений токен, а сесію на клієнті не чіпаємо
    fun replaceStoredToken(token: String) {
        tokenStore?.save(token)
    }

    // Локальна перевірка терміну дії, навігація викликає її щосекунди
    fun checkExpiry(nowMs: Long = System.currentTimeMillis()) {
        val current = session ?: return
        if (current.isExpired(nowMs)) {
            expire("Термін дії токена минув о ${current.expiresAtMs.toDisplayDate()}, для продовження роботи увійдіть повторно")
        }
    }

    // Примусовий вихід, коли токен прострочений або недійсний
    fun expire(reason: String) {
        if (session == null && forcedLogoutReason != null) return
        clearSession()
        forcedLogoutReason = reason
    }

    // Користувач закрив діалог, тож причину показуємо вже на екрані входу
    fun acknowledgeForcedLogout() {
        authNotice = forcedLogoutReason
        forcedLogoutReason = null
    }

    fun logout() {
        clearSession()
        authNotice = null
        forcedLogoutReason = null
    }

    // Зберігаємо нові налаштування і одразу оновлюємо стан сесії
    fun updateSettings(settings: UserSettings) {
        val user = currentUser ?: return
        UserRepository.saveSettings(user.login, settings)
        currentUser = user.copy(settings = settings)
    }

    private fun clearSession() {
        tokenStore?.clear()
        session = null
        currentUser = null
    }
}
