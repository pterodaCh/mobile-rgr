package com.tetiana.wind_speed_monitoring.notifications

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import androidx.work.workDataOf
import com.tetiana.wind_speed_monitoring.sensors.model.SensorKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID
import java.util.concurrent.TimeUnit

// Запланована задача для списку на екрані сповіщень
data class ScheduledNotification(
    val id: UUID,
    val kind: ScheduledKind,
    val title: String,
    val triggerAt: Long?,
    val state: WorkInfo.State
)

enum class ScheduledKind(val label: String) {
    REMINDER("Нагадування"),
    SNOOZE("Відкладена тривога"),
    BACKGROUND("Фонова перевірка")
}

//
//  Планування сповіщень через WorkManager.
//  WorkManager виконує задачу навіть після закриття застосунку або перезавантаження.
//  1. scheduleReminder створює одноразову задачу з затримкою (таймер або нагадування).
//  2. scheduleSnooze повторює тривогу через кілька хвилин.
//  3. setBackgroundCheck вмикає періодичну перевірку сенсорів раз на 15 хвилин.
//     Це мінімальний період, який дозволяє Android.
//  Мітки (tags) зберігають тип задачі, назву і час спрацювання,
//  щоб екран міг показати список запланованих сповіщень
//
class NotificationScheduler(context: Context) {

    private val workManager = WorkManager.getInstance(context.applicationContext)

    fun scheduleReminder(delayMs: Long, title: String, text: String): UUID {
        val request = OneTimeWorkRequestBuilder<ReminderWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(ReminderWorker.KEY_TITLE to title, ReminderWorker.KEY_TEXT to text))
            .addTag(TAG_ALL)
            .addTag(TAG_REMINDER)
            .addTag(TITLE_PREFIX + title)
            .addTag(AT_PREFIX + (System.currentTimeMillis() + delayMs))
            .build()
        workManager.enqueue(request)
        return request.id
    }

    fun scheduleSnooze(alertId: Int, kind: SensorKind, value: Double, threshold: Double, minutes: Int) {
        val delayMs = minutes * 60_000L
        val request = OneTimeWorkRequestBuilder<SnoozeWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setInputData(
                workDataOf(
                    SnoozeWorker.KEY_ALERT_ID to alertId,
                    SnoozeWorker.KEY_KIND to kind.name,
                    SnoozeWorker.KEY_VALUE to value,
                    SnoozeWorker.KEY_THRESHOLD to threshold
                )
            )
            .addTag(TAG_ALL)
            .addTag(TAG_SNOOZE)
            .addTag(TITLE_PREFIX + kind.label)
            .addTag(AT_PREFIX + (System.currentTimeMillis() + delayMs))
            .build()
        // Унікальне ім'я: повторне "Відкласти" для тієї ж тривоги замінить стару задачу
        workManager.enqueueUniqueWork("snooze_$alertId", ExistingWorkPolicy.REPLACE, request)
    }

    fun setBackgroundCheck(enabled: Boolean) {
        if (!enabled) {
            workManager.cancelUniqueWork(BACKGROUND_WORK)
            return
        }
        val request = PeriodicWorkRequestBuilder<SensorCheckWorker>(15, TimeUnit.MINUTES)
            .addTag(TAG_ALL)
            .addTag(TAG_BACKGROUND)
            .addTag(TITLE_PREFIX + "Перевірка сенсорів раз на 15 хв")
            .build()
        workManager.enqueueUniquePeriodicWork(BACKGROUND_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun cancel(id: UUID) {
        workManager.cancelWorkById(id)
    }

    // Реактивний список задач. WorkManager сам оновлює Flow при зміні стану задачі
    fun observeScheduled(): Flow<List<ScheduledNotification>> =
        workManager.getWorkInfosFlow(WorkQuery.fromTags(listOf(TAG_ALL)))
            .map { infos ->
                infos
                    .filter { !it.state.isFinished }
                    .map { info ->
                        ScheduledNotification(
                            id = info.id,
                            kind = when {
                                TAG_SNOOZE in info.tags -> ScheduledKind.SNOOZE
                                TAG_BACKGROUND in info.tags -> ScheduledKind.BACKGROUND
                                else -> ScheduledKind.REMINDER
                            },
                            title = info.tags.firstOrNull { it.startsWith(TITLE_PREFIX) }?.removePrefix(TITLE_PREFIX).orEmpty(),
                            triggerAt = info.tags.firstOrNull { it.startsWith(AT_PREFIX) }?.removePrefix(AT_PREFIX)?.toLongOrNull(),
                            state = info.state
                        )
                    }
                    .sortedBy { it.triggerAt ?: Long.MAX_VALUE }
            }

    private companion object {
        const val TAG_ALL = "wind_notifications"
        const val TAG_REMINDER = "wind_reminder"
        const val TAG_SNOOZE = "wind_snooze"
        const val TAG_BACKGROUND = "wind_background"
        const val TITLE_PREFIX = "title:"
        const val AT_PREFIX = "at:"
        const val BACKGROUND_WORK = "wind_background_check"
    }
}
