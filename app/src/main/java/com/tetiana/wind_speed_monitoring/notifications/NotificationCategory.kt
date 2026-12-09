package com.tetiana.wind_speed_monitoring.notifications

//
//  Категорії сповіщень. Кожна категорія це окремий канал (Notification Channel).
//  Канал задає пріоритет і звук. Користувач може вимкнути категорію в застосунку
//  або змінити канал у системних налаштуваннях Android.
//  priority: 2 високий (звук і спливаюче вікно), 1 звичайний, 0 тихий
//
enum class NotificationCategory(
    val channelId: String,
    val label: String,
    val description: String,
    val priority: Int
) {
    THRESHOLD(
        "wind_threshold", "Перевищення порогів",
        "Тривога, коли значення сенсора виходить за поріг", 2
    ),
    SENSOR_STATUS(
        "wind_sensor_status", "Стан сенсорів",
        "Сенсор повернувся в норму або став недоступним", 1
    ),
    REMINDER(
        "wind_reminder", "Нагадування",
        "Заплановані нагадування і завершення таймера", 1
    ),
    LIVE(
        "wind_live", "Живі дані ВЕС",
        "Постійне сповіщення з поточними показниками", 0
    )
}
