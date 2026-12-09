package com.tetiana.wind_speed_monitoring.notifications

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.tetiana.wind_speed_monitoring.WindApplication
import com.tetiana.wind_speed_monitoring.sensors.model.SensorKind

//
//  Фонові задачі WorkManager. Кожна бере залежності з AppContainer.
//  CoroutineWorker виконує doWork у корутині поза головним потоком
//

// Нагадування або завершення таймера
class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as WindApplication).container
        container.notifier.showReminder(
            title = inputData.getString(KEY_TITLE) ?: "Нагадування",
            text = inputData.getString(KEY_TEXT).orEmpty()
        )
        return Result.success()
    }

    companion object {
        const val KEY_TITLE = "title"
        const val KEY_TEXT = "text"
    }
}

//
//  Повтор відкладеної тривоги.
//  Якщо процес застосунку перезапускався, тривоги в пам'яті вже немає.
//  Тоді створюємо її заново з даних задачі
//
class SnoozeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as WindApplication).container
        val alerts = container.alertRepository
        val id = inputData.getInt(KEY_ALERT_ID, -1)
        val kind = SensorKind.values().firstOrNull { it.name == inputData.getString(KEY_KIND) }
            ?: return Result.failure()

        val existing = alerts.find(id)
        val alert = when {
            existing == null -> alerts.raise(kind, inputData.getDouble(KEY_VALUE, 0.0), inputData.getDouble(KEY_THRESHOLD, 0.0))
            else -> alerts.reactivate(id)
        }
        // Тривогу могли підтвердити або вона минула, поки була відкладена. Тоді нічого не показуємо
        if (alert != null && alert.isOpen) container.notifier.showThresholdAlert(alert)
        return Result.success()
    }

    companion object {
        const val KEY_ALERT_ID = "alert_id"
        const val KEY_KIND = "kind"
        const val KEY_VALUE = "value"
        const val KEY_THRESHOLD = "threshold"
    }
}

//
//  Періодична фонова перевірка сенсорів.
//  Застосунок може бути закритий, тому беремо знімок імітованих сенсорів ВЕС
//  і пропускаємо його через той самий ThresholdMonitor, що й живий потік
//
class SensorCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as WindApplication).container
        container.sensorRepository.backgroundSnapshot().forEach { container.thresholdMonitor.process(it) }
        return Result.success()
    }
}
