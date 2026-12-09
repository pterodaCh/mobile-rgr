package com.tetiana.wind_speed_monitoring.auth

import com.tetiana.wind_speed_monitoring.domain.model.User
import com.tetiana.wind_speed_monitoring.domain.model.UserRole
import com.tetiana.wind_speed_monitoring.domain.model.UserSettings

// Сховище облікових записів, яке живе в пам'яті під час роботи застосунку
// Фактично це база користувачів тестового сервера
// До неї звертається MockBackendInterceptor під час входу та реєстрації,
// а AuthValidator перевіряє за нею, чи вільні логін і email
// Методи синхронізовані, бо сервер працює в потоці OkHttp, а інтерфейс у головному
// Тестові користувачі admin, operator і viewer мають пароль 123456
// і відповідно ролі адміністратора, оператора і спостерігача
object UserRepository {
    private val users = mutableMapOf(
        "admin" to User(
            login = "admin", email = "admin@ves.ua", password = User.DEMO_PASSWORD,
            role = UserRole.ADMIN, displayName = "Головний інженер ВЕС"
        ),
        "operator" to User(
            login = "operator", email = "operator@ves.ua", password = User.DEMO_PASSWORD,
            role = UserRole.OPERATOR, displayName = "Черговий оператор"
        ),
        "viewer" to User(
            login = "viewer", email = "viewer@ves.ua", password = User.DEMO_PASSWORD,
            role = UserRole.VIEWER, displayName = "Аналітик (лише перегляд)"
        )
    )

    @Synchronized
    fun checkCredentials(identifier: String, pass: String): Boolean =
        findByLoginOrEmail(identifier)?.password == pass

    @Synchronized
    fun userExists(login: String): Boolean =
        users.keys.any { it.equals(login.trim(), ignoreCase = true) }

    @Synchronized
    fun emailExists(email: String): Boolean =
        users.values.any { it.email.equals(email.trim(), ignoreCase = true) }

    // Увійти можна як за логіном, так і за email
    @Synchronized
    fun findByLoginOrEmail(identifier: String): User? {
        val id = identifier.trim()
        return users.values.firstOrNull { it.login.equals(id, ignoreCase = true) }
            ?: users.values.firstOrNull { it.email.equals(id, ignoreCase = true) }
    }

    // Нові користувачі отримують роль оператора, а підвищити її може лише адміністратор
    @Synchronized
    fun register(login: String, email: String, pass: String): User {
        val user = User(login = login, email = email.trim().lowercase(), password = pass, role = UserRole.OPERATOR)
        users[login] = user
        return user
    }

    @Synchronized
    fun getUser(login: String): User? = users[login]

    @Synchronized
    fun allUsers(): List<User> = users.values.sortedBy { it.role.ordinal }

    // Запам'ятовуємо вхід, збільшуємо лічильник і записуємо час
    @Synchronized
    fun recordLogin(login: String): User? {
        val user = users[login] ?: return null
        val updated = user.copy(loginCount = user.loginCount + 1, lastLoginAt = System.currentTimeMillis())
        users[login] = updated
        return updated
    }

    // Зберігаємо налаштування конкретного користувача
    @Synchronized
    fun saveSettings(login: String, settings: UserSettings) {
        val user = users[login] ?: return
        users[login] = user.copy(settings = settings)
    }
}
