package com.tetiana.wind_speed_monitoring.network.error

import android.util.Log
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// WARN означає невдалу спробу перед повтором, а ERROR остаточну помилку
enum class LogLevel { WARN, ERROR }

// Один запис журналу, у файлі він зберігається окремим рядком JSON
data class ErrorLogEntry(
    @SerializedName("ts") val timestamp: Long,
    @SerializedName("level") val level: LogLevel,
    @SerializedName("kind") val kind: ErrorKind,
    @SerializedName("http") val httpCode: Int?,
    @SerializedName("source") val source: String,
    @SerializedName("operation") val operation: String,
    @SerializedName("message") val message: String,
    @SerializedName("technical") val technical: String,
    @SerializedName("attempt") val attempt: Int
) {
    fun toReadableLine(): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(timestamp))
        val code = httpCode?.let { " HTTP $it" } ?: ""
        return "$time [$level] $source/$operation (спроба $attempt) ${kind.name}$code: $message | $technical"
    }
}

// Запис усіх помилок у журнал
// У Logcat вони потрапляють для розробника під час налагодження
// У файл network_errors.log для подальшого аналізу, він зберігається між запусками
// і ротується після 512 КБ
// Останні записи доступні через StateFlow, і екран діагностики показує журнал наживо
// У файл пишемо у фоновому потоці під Mutex, тому сам виклик log миттєвий
// і безпечний з будь-якого потоку
class ErrorLogger(
    logDir: File,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val gson: Gson = Gson()
) {
    private val directory = File(logDir, "logs")
    private val logFile = File(directory, FILE_NAME)
    private val mutex = Mutex()

    private val _entries = MutableStateFlow<List<ErrorLogEntry>>(emptyList())
    val entries: StateFlow<List<ErrorLogEntry>> = _entries.asStateFlow()

    val filePath: String get() = logFile.absolutePath

    init {
        // Підтягуємо журнал попередніх запусків
        scope.launch { loadFromDisk() }
    }

    fun log(error: AppError, operation: String, level: LogLevel = LogLevel.ERROR, attempt: Int = 1) {
        val entry = ErrorLogEntry(
            timestamp = System.currentTimeMillis(),
            level = level,
            kind = error.kind,
            httpCode = error.httpCode,
            source = error.source,
            operation = operation,
            message = error.message,
            technical = error.technical,
            attempt = attempt
        )
        val line = entry.toReadableLine()
        if (level == LogLevel.ERROR) Log.e(TAG, line) else Log.w(TAG, line)

        _entries.update { (listOf(entry) + it).take(MAX_IN_MEMORY) }
        scope.launch { append(entry) }
    }

    suspend fun clear() {
        mutex.withLock {
            runCatching { logFile.delete() }
            runCatching { File(directory, "$FILE_NAME.1").delete() }
        }
        _entries.value = emptyList()
    }

    // Текст журналу, щоб поділитися ним з розробником
    fun exportText(): String = _entries.value.joinToString("\n") { it.toReadableLine() }

    private suspend fun append(entry: ErrorLogEntry) = mutex.withLock {
        runCatching {
            if (!directory.exists()) directory.mkdirs()
            rotateIfNeeded()
            logFile.appendText(gson.toJson(entry) + "\n")
        }.onFailure { Log.e(TAG, "Не вдалося записати журнал помилок", it) }
    }

    // Коли файл завеликий, перейменовуємо його в .1 і починаємо новий
    private fun rotateIfNeeded() {
        if (logFile.exists() && logFile.length() > MAX_FILE_BYTES) {
            val backup = File(directory, "$FILE_NAME.1")
            if (backup.exists()) backup.delete()
            logFile.renameTo(backup)
        }
    }

    private suspend fun loadFromDisk() = mutex.withLock {
        val restored = runCatching {
            if (!logFile.exists()) return@runCatching emptyList<ErrorLogEntry>()
            logFile.readLines()
                .takeLast(MAX_IN_MEMORY)
                .mapNotNull { line -> runCatching { gson.fromJson(line, ErrorLogEntry::class.java) }.getOrNull() }
                .reversed()  // новіші записи першими
        }.getOrDefault(emptyList())
        // Записи, що з'явились під час читання файлу, лишаються зверху
        _entries.update { current -> (current + restored).take(MAX_IN_MEMORY) }
    }

    private companion object {
        const val TAG = "WindNetworkErrors"
        const val FILE_NAME = "network_errors.log"
        const val MAX_IN_MEMORY = 200
        const val MAX_FILE_BYTES = 512 * 1024L
    }
}
