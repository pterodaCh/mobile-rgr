package com.tetiana.wind_speed_monitoring.domain.model
// Рівень надійності пароля
// progress задає заповнення шкали від нуля до одиниці, а label підпис під нею
enum class PasswordStrength(val label: String, val progress: Float) {
    Empty("", 0f),
    Weak("Слабкий", 0.33f),
    Medium("Середній", 0.66f),
    Strong("Надійний", 1f)
}