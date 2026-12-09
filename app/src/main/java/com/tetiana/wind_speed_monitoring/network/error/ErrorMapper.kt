package com.tetiana.wind_speed_monitoring.network.error

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.annotations.SerializedName
import com.google.gson.stream.MalformedJsonException
import retrofit2.HttpException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

// Назви джерел для повідомлень і журналу помилок
object ErrorSources {
    const val OPEN_WEATHER = "OpenWeatherMap"
    const val OPEN_METEO = "Open-Meteo"
    const val BACKEND = "ВЕС Backend"
    const val LOCAL_DB = "Room"
}

// Тіло помилки від сервера
// Gson розбирає і формат нашого сервера з полями error і message,
// і формат OpenWeatherMap з полями cod і message
// Поле cod оголошено рядком, бо Gson сам перетворює число 401 на рядок
data class ApiErrorBody(
    @SerializedName("error") val error: String? = null,
    @SerializedName("message") val message: String? = null,
    @SerializedName("cod") val cod: String? = null
)

// Перетворює будь-який виняток на AppError
// Для кожного HTTP-коду своє повідомлення і своє рішення щодо повтору
// Помилки 4xx, крім 408 і 429, це проблеми запиту, і повтор не допоможе
// А 408, 429 і 5xx це тимчасові збої, тож автоматичний повтор доречний
// Порядок перевірок важливий, бо MalformedJsonException теж є IOException,
// тому помилки JSON перевіряємо раніше за мережеві
object ErrorMapper {

    private val gson = Gson()

    const val ERROR_TOKEN_EXPIRED = "token_expired"
    const val ERROR_INVALID_TOKEN = "invalid_token"
    const val ERROR_MISSING_TOKEN = "missing_token"

    fun map(throwable: Throwable, source: String): AppError {
        val technical = "${throwable::class.java.simpleName}: ${throwable.message.orEmpty()}"
        return when (throwable) {
            is AppException -> throwable.error

            is MissingApiKeyException -> AppError(
                ErrorKind.CONFIG, "Ключ API не задано",
                "Додайте OPENWEATHER_API_KEY у файл секретів і перезберіть застосунок",
                source = source, technical = technical
            )

            is DataValidationException -> AppError(
                ErrorKind.INVALID_DATA, "Некоректні дані від сервера",
                "Сервер повернув дані, що не пройшли перевірку: ${throwable.message}",
                source = source, technical = technical
            )

            // Gson не зміг розібрати JSON, бо структура зламана або неочікувана
            is JsonParseException, is MalformedJsonException, is NumberFormatException -> AppError(
                ErrorKind.INVALID_DATA, "Помилка формату даних",
                "Відповідь сервера має неочікуваний формат, спробуйте пізніше",
                source = source, technical = technical
            )

            is HttpException -> mapHttp(throwable, source, technical)

            is NoConnectivityException -> AppError(
                ErrorKind.NO_INTERNET, "Немає підключення до інтернету",
                "Перевірте Wi-Fi або мобільні дані, а поки показано збережені дані, якщо вони є",
                isRetryable = false, source = source, technical = technical
            )

            is SocketTimeoutException -> timeoutError(source, technical)

            is UnknownHostException, is ConnectException -> AppError(
                ErrorKind.UNREACHABLE, "Сервер недоступний",
                "Не вдалося з'єднатися з $source, можливо, проблеми з мережею або DNS",
                isRetryable = true, source = source, technical = technical
            )

            is SSLException -> AppError(
                ErrorKind.UNREACHABLE, "Помилка захищеного з'єднання",
                "Не вдалося встановити HTTPS-з'єднання з $source",
                source = source, technical = technical
            )

            // Інші переривання вводу та виводу, наприклад обрив з'єднання
            is InterruptedIOException -> timeoutError(source, technical)
            is IOException -> AppError(
                ErrorKind.UNREACHABLE, "Збій мережі",
                "З'єднання з $source перервано, спробуйте ще раз",
                isRetryable = true, source = source, technical = technical
            )

            else -> AppError(
                ErrorKind.UNKNOWN, "Неочікувана помилка",
                throwable.message ?: "Щось пішло не так",
                source = source, technical = technical
            )
        }
    }

    private fun timeoutError(source: String, technical: String) = AppError(
        ErrorKind.TIMEOUT, "Час очікування вичерпано",
        "$source не відповів вчасно, повторюємо запит",
        isRetryable = true, source = source, technical = technical
    )

    private fun mapHttp(e: HttpException, source: String, technical: String): AppError {
        val code = e.code()
        val body = parseErrorBody(e)
        val serverMessage = body?.message?.takeIf { it.isNotBlank() }
        val retryAfter = e.response()?.headers()?.get("Retry-After")?.trim()?.toLongOrNull()
        val tech = "$technical | body=${body ?: "-"}"

        fun error(kind: ErrorKind, title: String, message: String, retryable: Boolean = false) =
            AppError(kind, title, message, code, retryable, retryAfter, source, tech)

        return when (code) {
            400, 422 -> error(ErrorKind.BAD_REQUEST, "Некоректний запит", serverMessage ?: "Сервер не прийняв параметри запиту")
            401 -> when {
                // Для стороннього API 401 означає неправильний ключ, а не сесію користувача
                source == ErrorSources.OPEN_WEATHER -> error(
                    ErrorKind.CONFIG, "Невірний API-ключ",
                    "OpenWeatherMap відхилив ключ, перевірте OPENWEATHER_API_KEY у файлі секретів, бо новий ключ активується до 2 год"
                )
                body?.error == ERROR_TOKEN_EXPIRED -> error(
                    ErrorKind.TOKEN_EXPIRED, "Сесія завершилась",
                    "Термін дії токена минув, увійдіть повторно"
                )
                else -> error(
                    ErrorKind.UNAUTHORIZED, "Потрібна авторизація",
                    serverMessage ?: "Запит відхилено, бо токен відсутній або недійсний"
                )
            }
            403 -> error(ErrorKind.FORBIDDEN, "Доступ заборонено", serverMessage ?: "Вашій ролі недоступна ця дія")
            404 -> error(ErrorKind.NOT_FOUND, "Ресурс не знайдено", serverMessage ?: "Запитаний ресурс відсутній на сервері (404)")
            408 -> error(ErrorKind.TIMEOUT, "Сервер не дочекався запиту", "Тайм-аут запиту (408), повторюємо", retryable = true)
            409 -> error(ErrorKind.CONFLICT, "Конфлікт даних", serverMessage ?: "Такий запис уже існує")
            429 -> error(
                ErrorKind.RATE_LIMIT, "Забагато запитів",
                "Перевищено ліміт запитів до $source" + (retryAfter?.let { ", повтор через $it с" } ?: ", зачекайте трохи"),
                retryable = true
            )
            500 -> error(ErrorKind.SERVER, "Внутрішня помилка сервера", "На сервері сталася помилка (500), повторюємо", retryable = true)
            502 -> error(ErrorKind.SERVER, "Помилка шлюзу", "Проміжний сервер отримав некоректну відповідь (502)", retryable = true)
            503 -> error(ErrorKind.SERVER, "Сервіс тимчасово недоступний", "$source перевантажений або на обслуговуванні (503)", retryable = true)
            504 -> error(ErrorKind.TIMEOUT, "Шлюз не дочекався відповіді", "Тайм-аут шлюзу (504), повторюємо", retryable = true)
            in 500..599 -> error(ErrorKind.SERVER, "Помилка сервера", "Сервер повернув помилку $code", retryable = true)
            else -> error(ErrorKind.UNKNOWN, "Помилка HTTP $code", serverMessage ?: "Неочікувана відповідь сервера")
        }
    }

    // errorBody можна прочитати лише раз, тому читаємо обережно і ловимо винятки
    private fun parseErrorBody(e: HttpException): ApiErrorBody? = runCatching {
        val raw = e.response()?.errorBody()?.string()
        if (raw.isNullOrBlank()) null else gson.fromJson(raw, ApiErrorBody::class.java)
    }.getOrNull()
}
