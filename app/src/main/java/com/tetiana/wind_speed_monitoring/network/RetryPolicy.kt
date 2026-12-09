package com.tetiana.wind_speed_monitoring.network

import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

// Політика повторних спроб з наростаючою паузою
// Кожна наступна пауза вдвічі довша за попередню, але не довша за maxDelay
// До паузи додається невеликий випадковий розкид близько 20 відсотків,
// щоб після збою сервера клієнти не повторювали запит одночасно
// Якщо сервер у заголовку Retry-After просить зачекати, чекаємо стільки, скільки він просить
// Повторюємо лише тимчасові помилки на кшталт тайм-ауту, 408, 429, 5xx чи обриву зв'язку
// Помилки клієнта 400, 401, 403 і 404 не повторюємо, бо результат буде той самий
data class RetryPolicy(
    val maxAttempts: Int = 3,
    val initialDelayMs: Long = 1_000L,
    val multiplier: Double = 2.0,
    val maxDelayMs: Long = 8_000L,
    val jitterRatio: Double = 0.2
) {
    // attempt це номер спроби, яка щойно не вдалася
    fun delayBeforeNextAttempt(attempt: Int, retryAfterSeconds: Long? = null, random: Random = Random.Default): Long {
        if (retryAfterSeconds != null && retryAfterSeconds > 0) {
            return min(retryAfterSeconds * 1_000L, MAX_RETRY_AFTER_MS)
        }
        val exponential = initialDelayMs * multiplier.pow(attempt - 1)
        val capped = min(exponential, maxDelayMs.toDouble())
        val jitter = capped * jitterRatio * (random.nextDouble() * 2 - 1)
        return (capped + jitter).toLong().coerceAtLeast(0L)
    }

    // Короткий опис політики для показу на екрані
    fun describe(): String {
        if (maxAttempts <= 1) return "без повторів"
        val delays = (1 until maxAttempts).joinToString(", ") { n ->
            val ms = min(initialDelayMs * multiplier.pow(n - 1), maxDelayMs.toDouble())
            "${(ms / 1000).let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() }} с"
        }
        return "$maxAttempts спроби, паузи: $delays (±${(jitterRatio * 100).toInt()} %)"
    }

    companion object {
        private const val MAX_RETRY_AFTER_MS = 10_000L
        val Default = RetryPolicy()
        val NoRetry = RetryPolicy(maxAttempts = 1)
    }
}
