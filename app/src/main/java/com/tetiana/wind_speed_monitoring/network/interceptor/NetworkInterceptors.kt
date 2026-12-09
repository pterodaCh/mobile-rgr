package com.tetiana.wind_speed_monitoring.network.interceptor

import android.util.Log
import com.tetiana.wind_speed_monitoring.network.ConnectivityChecker
import com.tetiana.wind_speed_monitoring.network.FaultInjector
import com.tetiana.wind_speed_monitoring.network.FaultMode
import com.tetiana.wind_speed_monitoring.network.FaultTarget
import com.tetiana.wind_speed_monitoring.network.error.NoConnectivityException
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.net.SocketTimeoutException

// Interceptor-и OkHttp, через які проходить кожен запит Retrofit
// Перевірку мережі, ключ API, логування та імітацію збоїв винесено в окремі класи,
// тому інтерфейси API описують лише самі запити

private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

// Створює штучну JSON-відповідь для імітації збоїв і тестового сервера
fun Request.jsonResponse(code: Int, json: String, headers: Map<String, String> = emptyMap()): Response {
    val builder = Response.Builder()
        .request(this)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message(httpReason(code))
        .header("Content-Type", "application/json")
        .body(json.toResponseBody(JSON_MEDIA_TYPE))
    headers.forEach { (name, value) -> builder.header(name, value) }
    return builder.build()
}

fun httpReason(code: Int): String = when (code) {
    200 -> "OK"
    201 -> "Created"
    400 -> "Bad Request"
    401 -> "Unauthorized"
    403 -> "Forbidden"
    404 -> "Not Found"
    408 -> "Request Timeout"
    409 -> "Conflict"
    422 -> "Unprocessable Entity"
    429 -> "Too Many Requests"
    500 -> "Internal Server Error"
    502 -> "Bad Gateway"
    503 -> "Service Unavailable"
    504 -> "Gateway Timeout"
    else -> "HTTP $code"
}

// Перевірка мережі перед кожним запитом
// Без неї OkHttp кілька секунд чекав би DNS чи тайм-аут,
// а так користувач одразу бачить, що інтернету немає
class ConnectivityInterceptor(private val connectivity: ConnectivityChecker) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        if (!connectivity.isOnline()) throw NoConnectivityException()
        return chain.proceed(chain.request())
    }
}

// Ключ OpenWeatherMap додається до запиту тут, а не в кожному методі інтерфейсу
// Сам ключ береться з BuildConfig, куди потрапляє з secret.properties
class ApiKeyInterceptor(private val apiKeyProvider: () -> String) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val url = original.url.newBuilder()
            .addQueryParameter("appid", apiKeyProvider())
            .build()
        return chain.proceed(original.newBuilder().url(url).build())
    }
}

// Логування запитів у Logcat без витоку секретів
// Ключ API і заголовок Authorization маскуються
class SafeLoggingInterceptor(private val tag: String) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val safeUrl = request.url.toString().replace(Regex("appid=[^&]+"), "appid=***")
        val auth = if (request.header("Authorization") != null) " [Bearer ***]" else ""
        val started = System.nanoTime()
        return try {
            val response = chain.proceed(request)
            val ms = (System.nanoTime() - started) / 1_000_000
            Log.d(tag, "${request.method} $safeUrl$auth відповідь ${response.code} (${ms} мс)")
            response
        } catch (e: Exception) {
            Log.w(tag, "${request.method} $safeUrl$auth помилка ${e::class.java.simpleName}: ${e.message}")
            throw e
        }
    }
}

// Імітація збоїв для певної групи запитів, налаштування беруться з FaultInjector
class FaultInjectionInterceptor(
    private val injector: FaultInjector,
    private val group: FaultTarget
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val mode = injector.activeModeFor(group)
        return when {
            mode == FaultMode.NONE -> chain.proceed(request)
            mode == FaultMode.OFFLINE -> throw NoConnectivityException()
            mode == FaultMode.TIMEOUT -> {
                Thread.sleep(TIMEOUT_SIMULATION_MS)
                throw SocketTimeoutException("Імітований тайм-аут (${TIMEOUT_SIMULATION_MS} мс)")
            }
            mode == FaultMode.FLAKY -> {
                if (injector.consumeFlakyFailure()) {
                    request.jsonResponse(503, """{"error":"unavailable","message":"Імітований тимчасовий збій сервера"}""")
                } else {
                    chain.proceed(request)
                }
            }
            // Поле list тут рядок замість масиву, тож Gson кине JsonSyntaxException
            mode == FaultMode.MALFORMED_JSON -> request.jsonResponse(
                200, """{"cod":"200","list":"тут мав бути масив","current":"зламано","hourly":42,"access_token":{}}"""
            )
            mode.httpCode != null -> {
                val code = mode.httpCode
                val headers = if (code == 429) mapOf("Retry-After" to "2") else emptyMap()
                request.jsonResponse(
                    code,
                    """{"cod":$code,"error":"simulated_$code","message":"Імітована відповідь сервера ${httpReason(code)}"}""",
                    headers
                )
            }
            else -> chain.proceed(request)
        }
    }

    private companion object {
        const val TIMEOUT_SIMULATION_MS = 700L
    }
}
