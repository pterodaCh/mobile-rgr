package com.tetiana.wind_speed_monitoring.network.error

import java.io.IOException

// Єдина модель помилки в застосунку
// Будь-який технічний виняток один раз перетворюється в ErrorMapper на AppError
// Далі між шарами передається тільки AppError, тому інтерфейс нічого не знає
// про Retrofit чи OkHttp і просто показує заголовок і повідомлення,
// а чи варто повторювати запит, вирішує поле isRetryable

// Тип помилки визначає текст, іконку, спосіб показу і чи варто повторювати
enum class ErrorKind(val label: String) {
    NO_INTERNET("Немає мережі"),
    TIMEOUT("Тайм-аут"),
    UNREACHABLE("Сервер недоступний"),
    BAD_REQUEST("Некоректний запит"),
    UNAUTHORIZED("Не авторизовано"),
    TOKEN_EXPIRED("Токен прострочено"),
    FORBIDDEN("Доступ заборонено"),
    NOT_FOUND("Не знайдено"),
    CONFLICT("Конфлікт даних"),
    RATE_LIMIT("Забагато запитів"),
    SERVER("Помилка сервера"),
    INVALID_DATA("Некоректні дані"),
    CONFIG("Помилка конфігурації"),
    UNKNOWN("Невідома помилка")
}

data class AppError(
    val kind: ErrorKind,
    val title: String,  // короткий заголовок для Snackbar або діалогу
    val message: String,  // зрозуміле пояснення і що робити далі
    val httpCode: Int? = null,  // код відповіді, якщо помилку повернув сервер
    val isRetryable: Boolean = false,  // чи має сенс автоматичний повтор
    val retryAfterSeconds: Long? = null,  // скільки секунд чекати за проханням сервера
    val source: String = "",  // яке джерело даних повернуло помилку
    val technical: String = ""  // технічні деталі тільки для журналу
) {
    // Критичні помилки показуються діалогом, усі інші через Snackbar
    val isCritical: Boolean
        get() = kind in setOf(ErrorKind.UNAUTHORIZED, ErrorKind.TOKEN_EXPIRED, ErrorKind.FORBIDDEN, ErrorKind.CONFIG)

    val codeLabel: String
        get() = httpCode?.let { "HTTP $it" } ?: kind.label
}

// Обгортка, щоб передати AppError через Result.failure
class AppException(val error: AppError, cause: Throwable? = null) : Exception(error.message, cause)

// Дістає AppError з будь-якого винятку, що пройшов через ErrorHandler
fun Throwable.asAppError(): AppError =
    (this as? AppException)?.error ?: ErrorMapper.map(this, source = "")

// Власні винятки мережевого шару

// ConnectivityInterceptor кидає його ще до відправки запиту
// Це IOException, щоб OkHttp коректно завершив виклик
class NoConnectivityException : IOException("Відсутнє підключення до інтернету")

// Ключ API не задано в secret.properties
class MissingApiKeyException(provider: String) : IllegalStateException("Не задано API-ключ для $provider")

// Відповідь прийшла, але дані порожні або фізично неможливі
class DataValidationException(message: String) : IllegalStateException(message)
