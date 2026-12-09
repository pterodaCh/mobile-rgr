package com.tetiana.wind_speed_monitoring.network.error

import com.tetiana.wind_speed_monitoring.network.ConnectivityChecker
import com.tetiana.wind_speed_monitoring.network.RetryPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

// Дані про повторну спробу, які ViewModel показує в інтерфейсі
data class RetryAttempt(
    val nextAttempt: Int,
    val maxAttempts: Int,
    val delayMs: Long,
    val error: AppError
)

// Загальний обробник помилок для всіх мережевих викликів
// Спочатку перевіряємо мережу, і без інтернету одразу повертаємо зрозумілу помилку
// Потім виконуємо запит, а якщо він падає, ErrorMapper визначає тип помилки
// Тимчасову помилку записуємо в журнал як попередження, чекаємо і пробуємо знову
// Остаточну помилку записуємо в журнал, публікуємо в потік errors
// і повертаємо у ViewModel як Result.failure
// Завдяки цьому у ViewModel немає try catch для мережі,
// а повтори і журнал живуть в одному місці
class ErrorHandler(
    private val logger: ErrorLogger,
    private val connectivity: ConnectivityChecker
) {
    // Загальний потік остаточних помилок
    private val _errors = MutableSharedFlow<AppError>(extraBufferCapacity = 16)
    val errors: SharedFlow<AppError> = _errors.asSharedFlow()

    // Обробка помилки без повторів, наприклад для локальної операції
    fun handle(throwable: Throwable, source: String, operation: String, attempt: Int = 1): AppError {
        val error = mapWithSource(throwable, source)
        logger.log(error, operation, LogLevel.ERROR, attempt)
        _errors.tryEmit(error)
        return error
    }

    suspend fun <T> execute(
        source: String,
        operation: String,
        policy: RetryPolicy = RetryPolicy.Default,
        checkConnectivity: Boolean = true,
        onRetry: suspend (RetryAttempt) -> Unit = {},
        block: suspend (attempt: Int) -> T
    ): Result<T> {
        if (checkConnectivity && !connectivity.isOnline()) {
            return Result.failure(AppException(handle(NoConnectivityException(), source, operation)))
        }

        val maxAttempts = policy.maxAttempts.coerceAtLeast(1)
        var lastError: AppError? = null
        var lastCause: Throwable? = null
        var attemptsMade = 0

        for (attempt in 1..maxAttempts) {
            attemptsMade = attempt
            try {
                return Result.success(block(attempt))
            } catch (e: CancellationException) {
                throw e  // скасування корутини при виході з екрана не вважається помилкою
            } catch (e: Exception) {
                val error = mapWithSource(e, source)
                lastError = error
                lastCause = e
                if (!error.isRetryable || attempt == maxAttempts) break

                val delayMs = policy.delayBeforeNextAttempt(attempt, error.retryAfterSeconds)
                logger.log(error, operation, LogLevel.WARN, attempt)
                onRetry(RetryAttempt(attempt + 1, maxAttempts, delayMs, error))
                delay(delayMs)
            }
        }

        val finalError = lastError ?: mapWithSource(IllegalStateException("Запит не виконано"), source)
        val described = if (attemptsMade > 1) {
            finalError.copy(message = "${finalError.message} (після $attemptsMade спроб)")
        } else finalError
        logger.log(described, operation, LogLevel.ERROR, attemptsMade)
        _errors.tryEmit(described)
        return Result.failure(AppException(described, lastCause))
    }

    private fun mapWithSource(throwable: Throwable, source: String): AppError {
        val error = ErrorMapper.map(throwable, source)
        return if (error.source.isBlank()) error.copy(source = source) else error
    }
}
