package com.tetiana.wind_speed_monitoring

import com.google.gson.JsonSyntaxException
import com.tetiana.wind_speed_monitoring.network.ConnectivityChecker
import com.tetiana.wind_speed_monitoring.network.RetryPolicy
import com.tetiana.wind_speed_monitoring.network.error.AppException
import com.tetiana.wind_speed_monitoring.network.error.ErrorHandler
import com.tetiana.wind_speed_monitoring.network.error.ErrorKind
import com.tetiana.wind_speed_monitoring.network.error.ErrorLogger
import com.tetiana.wind_speed_monitoring.network.error.ErrorMapper
import com.tetiana.wind_speed_monitoring.network.error.ErrorSources
import com.tetiana.wind_speed_monitoring.network.error.LogLevel
import com.tetiana.wind_speed_monitoring.network.error.NoConnectivityException
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.net.SocketTimeoutException
import java.nio.file.Files

// Перевіряємо класифікацію помилок, політику повторів і загальний обробник
class RetryAndErrorHandlingTest {

    private fun http(code: Int, body: String = "{}") =
        HttpException(Response.error<Any>(code, body.toResponseBody("application/json".toMediaType())))

    private val fastPolicy = RetryPolicy(maxAttempts = 3, initialDelayMs = 1, maxDelayMs = 2, jitterRatio = 0.0)

    private fun handler(online: Boolean = true): Pair<ErrorHandler, ErrorLogger> {
        val logger = ErrorLogger(Files.createTempDirectory("logs").toFile())
        return ErrorHandler(logger, ConnectivityChecker { online }) to logger
    }

    @Test
    fun exponentialBackoff_withoutJitter() {
        val policy = RetryPolicy(initialDelayMs = 1000, multiplier = 2.0, maxDelayMs = 3000, jitterRatio = 0.0)
        assertEquals(1000L, policy.delayBeforeNextAttempt(1))
        assertEquals(2000L, policy.delayBeforeNextAttempt(2))
        assertEquals(3000L, policy.delayBeforeNextAttempt(3))  // тут спрацьовує обмеження maxDelay
        assertEquals(2000L, policy.delayBeforeNextAttempt(1, retryAfterSeconds = 2))  // сервер сам попросив зачекати через Retry-After
    }

    @Test
    fun httpCodes_haveDifferentKindsAndRetryDecision() {
        assertEquals(ErrorKind.BAD_REQUEST, ErrorMapper.map(http(400), ErrorSources.BACKEND).kind)
        assertEquals(ErrorKind.FORBIDDEN, ErrorMapper.map(http(403), ErrorSources.BACKEND).kind)
        assertEquals(ErrorKind.NOT_FOUND, ErrorMapper.map(http(404), ErrorSources.BACKEND).kind)
        assertFalse(ErrorMapper.map(http(404), ErrorSources.BACKEND).isRetryable)
        assertTrue(ErrorMapper.map(http(429), ErrorSources.BACKEND).isRetryable)
        assertTrue(ErrorMapper.map(http(503), ErrorSources.BACKEND).isRetryable)
        assertEquals(503, ErrorMapper.map(http(503), ErrorSources.BACKEND).httpCode)
    }

    @Test
    fun unauthorized_dependsOnSourceAndBody() {
        // Для OpenWeatherMap код 401 означає неправильний ключ API
        assertEquals(ErrorKind.CONFIG, ErrorMapper.map(http(401), ErrorSources.OPEN_WEATHER).kind)
        // Для нашого сервера код 401 означає, що токен прострочений або недійсний
        val expired = http(401, """{"error":"token_expired","message":"..."}""")
        assertEquals(ErrorKind.TOKEN_EXPIRED, ErrorMapper.map(expired, ErrorSources.BACKEND).kind)
        assertEquals(ErrorKind.UNAUTHORIZED, ErrorMapper.map(http(401, """{"error":"invalid_token"}"""), ErrorSources.BACKEND).kind)
    }

    @Test
    fun networkAndJsonErrors_areClassified() {
        assertEquals(ErrorKind.NO_INTERNET, ErrorMapper.map(NoConnectivityException(), "x").kind)
        assertEquals(ErrorKind.TIMEOUT, ErrorMapper.map(SocketTimeoutException(), "x").kind)
        assertEquals(ErrorKind.INVALID_DATA, ErrorMapper.map(JsonSyntaxException("bad"), "x").kind)
    }

    @Test
    fun transientError_isRetriedUntilSuccess() = runBlocking {
        val (handler, logger) = handler()
        var calls = 0
        val result = handler.execute("Test", "flaky", fastPolicy) {
            calls++
            if (calls < 3) throw http(503) else "ok"
        }
        assertEquals("ok", result.getOrNull())
        assertEquals(3, calls)
        assertEquals(2, logger.entries.value.count { it.level == LogLevel.WARN })
    }

    @Test
    fun clientError_isNotRetried() = runBlocking {
        val (handler, logger) = handler()
        var calls = 0
        val result = handler.execute("Test", "missing", fastPolicy) { calls++; throw http(404) }
        assertEquals(1, calls)
        val error = (result.exceptionOrNull() as AppException).error
        assertEquals(ErrorKind.NOT_FOUND, error.kind)
        assertEquals(LogLevel.ERROR, logger.entries.value.first().level)
    }

    @Test
    fun offline_failsFastWithoutCallingNetwork() = runBlocking {
        val (handler, _) = handler(online = false)
        var calls = 0
        val result = handler.execute("Test", "offline", fastPolicy) { calls++; "never" }
        assertEquals(0, calls)
        assertEquals(ErrorKind.NO_INTERNET, (result.exceptionOrNull() as AppException).error.kind)
    }
}
