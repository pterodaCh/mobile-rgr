package com.tetiana.wind_speed_monitoring.domain.model

// Рольова модель доступу
// Роль записана в токені, але інтерфейс ніколи не порівнює роль напряму
// Він питає лише про дозвіл через SessionManager.can
// Тож щоб змінити права ролі, достатньо змінити набір permissions тут,
// а не шукати перевірки по всіх екранах
// Приховані кнопки це лише зручність, а не захист
// Справжню перевірку робить сервер за підписаним токеном і повертає 403, якщо прав не вистачає

enum class Permission(val label: String) {
    VIEW_DATA("Перегляд турбін, журналів і прогнозу"),
    EDIT_MEASUREMENTS("Додавання та редагування вимірювань"),
    POLL_SENSORS("Опитування анемометрів"),
    REFRESH_FORECAST("Примусове оновлення прогнозу з API"),
    IMPORT_FORECAST("Імпорт вітру з API у журнал турбін"),
    VIEW_DISPATCH("Диспетчерський звіт (захищений ресурс)"),
    MANAGE_TURBINES("Додавання, зміна та видалення турбін"),
    VIEW_DIAGNOSTICS("Діагностика мережі та журнал помилок"),
    CLEAR_ERROR_LOG("Очищення журналу помилок і кешів"),
    ADMIN_PANEL("Адмін-панель: користувачі системи"),
    // Практична робота 5: зміна порогів сенсорів і імітація сильного вітру
    CONFIGURE_ALERTS("Налаштування порогів і симуляції сенсорів")
}

enum class UserRole(val label: String, val description: String, val permissions: Set<Permission>) {
    ADMIN(
        "Адміністратор",
        "Повний доступ, керування турбінами та користувачами",
        Permission.entries.toSet()
    ),
    OPERATOR(
        "Оператор ВЕС",
        "Робота з вимірюваннями, сенсорами та прогнозом",
        setOf(
            Permission.VIEW_DATA, Permission.EDIT_MEASUREMENTS, Permission.POLL_SENSORS,
            Permission.REFRESH_FORECAST, Permission.IMPORT_FORECAST, Permission.VIEW_DISPATCH,
            Permission.VIEW_DIAGNOSTICS, Permission.CONFIGURE_ALERTS
        )
    ),
    VIEWER(
        "Спостерігач",
        "Лише перегляд даних без змін",
        setOf(Permission.VIEW_DATA)
    );

    fun can(permission: Permission): Boolean = permission in permissions

    companion object {
        // Невідома роль у токені дає null, і такий токен вважається недійсним без жодних прав
        fun fromClaim(value: String?): UserRole? = entries.firstOrNull { it.name == value }
    }
}
