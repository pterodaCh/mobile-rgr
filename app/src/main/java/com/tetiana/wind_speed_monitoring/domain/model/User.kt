package com.tetiana.wind_speed_monitoring.domain.model

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Користувач системи моніторингу
// Роль більше не вгадується за логіном, вона зберігається в обліковому записі на сервері,
// потрапляє в токен і звідти читається клієнтом
data class User(
    val login: String,
    val email: String = "",
    val password: String,
    val role: UserRole = UserRole.OPERATOR,
    val displayName: String = login,
    val registeredAt: Long = System.currentTimeMillis(),
    val loginCount: Int = 0,
    val lastLoginAt: Long? = null,
    val settings: UserSettings = UserSettings()
) {
    companion object {
        const val ADMIN_LOGIN = "admin"
        const val DEMO_PASSWORD = "123456"
    }
}

// Форматування часу для інтерфейсу
fun Long.toDisplayDate(): String =
    SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(this))
