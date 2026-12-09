package com.tetiana.wind_speed_monitoring.viewmodel

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.tetiana.wind_speed_monitoring.di.windApplication
import com.tetiana.wind_speed_monitoring.notifications.AppNotifier
import com.tetiana.wind_speed_monitoring.notifications.NotificationActionReceiver
import com.tetiana.wind_speed_monitoring.notifications.NotificationCategory
import com.tetiana.wind_speed_monitoring.notifications.NotificationScheduler
import com.tetiana.wind_speed_monitoring.notifications.ScheduledNotification
import com.tetiana.wind_speed_monitoring.sensors.SensorRepository
import com.tetiana.wind_speed_monitoring.sensors.SensorSettingsStore
import com.tetiana.wind_speed_monitoring.sensors.alerts.AlertRepository
import com.tetiana.wind_speed_monitoring.sensors.alerts.AlertStatus
import com.tetiana.wind_speed_monitoring.sensors.alerts.SensorAlert
import com.tetiana.wind_speed_monitoring.sensors.model.SensorKind
import com.tetiana.wind_speed_monitoring.sensors.model.SensorSample
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.util.UUID

// Варіанти таймера і нагадування
enum class ReminderOption(val label: String, val delayMs: Long, val title: String, val text: String) {
    TIMER_30S("Таймер 30 с", 30_000L, "Таймер завершено", "Минуло 30 секунд. Перевірте показання анемометра"),
    MIN_15("Через 15 хв", 15 * 60_000L, "Обхід ВЕС", "Час перевірити стан турбін і журнал вимірювань"),
    HOUR_1("Через 1 год", 60 * 60_000L, "Звіт за годину", "Час зберегти погодинні показники генерації")
}

enum class AlertFilter(val label: String) {
    ALL("Усі"),
    OPEN("Відкриті"),
    ACKNOWLEDGED("Підтверджені"),
    RESOLVED("Минулі")
}

data class NotificationsState(
    val permissionGranted: Boolean = true,
    val systemEnabled: Boolean = true,
    val enabledCategories: Set<NotificationCategory> = emptySet(),
    val alerts: List<SensorAlert> = emptyList(),
    val openAlerts: Int = 0,
    val alertFilter: AlertFilter = AlertFilter.ALL,
    val scheduled: List<ScheduledNotification> = emptyList(),
    val backgroundCheck: Boolean = false,
    val live: Map<SensorKind, SensorSample> = emptyMap()
)

//
//  ViewModel екрана сповіщень (практичне заняття 18).
//  Синхронізація з UI. Список тривог це StateFlow з AlertRepository.
//  Коли користувач натискає "Підтвердити" у шторці, NotificationActionReceiver
//  змінює той самий AlertRepository, і список на екрані оновлюється сам.
//  Кнопки на екрані роблять те саме у зворотний бік: змінюють тривогу і знімають сповіщення.
//  Підписка на sensorRepository.latest тримає гарячий потік сенсорів активним,
//  поки екран відкритий. Тому монітор порогів працює і створює нові тривоги
//
class NotificationsViewModel(
    private val settingsStore: SensorSettingsStore,
    private val alerts: AlertRepository,
    private val notifier: AppNotifier,
    private val scheduler: NotificationScheduler,
    sensorRepository: SensorRepository
) : FeatureViewModel() {

    private val permission = MutableStateFlow(notifier.hasPermission() to notifier.systemEnabled())
    private val alertFilter = MutableStateFlow(AlertFilter.ALL)

    val state: StateFlow<NotificationsState> = combine(
        combine(permission, settingsStore.settings) { p, s -> p to s },
        combine(alerts.alerts, alertFilter) { a, f -> a to f },
        scheduler.observeScheduled(),
        sensorRepository.latest
    ) { (perm, settings), (allAlerts, filter), scheduled, latest ->
        NotificationsState(
            permissionGranted = perm.first,
            systemEnabled = perm.second,
            enabledCategories = settings.enabledCategories,
            alerts = allAlerts.filter { it.matches(filter) },
            openAlerts = allAlerts.count { it.isOpen },
            alertFilter = filter,
            scheduled = scheduled,
            backgroundCheck = settings.backgroundCheck,
            live = latest
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NotificationsState())

    private fun SensorAlert.matches(filter: AlertFilter): Boolean = when (filter) {
        AlertFilter.ALL -> true
        AlertFilter.OPEN -> isOpen
        AlertFilter.ACKNOWLEDGED -> status == AlertStatus.ACKNOWLEDGED
        AlertFilter.RESOLVED -> status == AlertStatus.RESOLVED
    }

    // Екран викликає це після запиту дозволу і при поверненні з системних налаштувань
    fun refreshPermission() {
        permission.value = notifier.hasPermission() to notifier.systemEnabled()
    }

    fun setCategoryEnabled(category: NotificationCategory, enabled: Boolean) {
        settingsStore.setCategoryEnabled(category, enabled)
        if (category == NotificationCategory.LIVE && !enabled) notifier.cancelLive()
    }

    // Базовий рівень: сповіщення за натисканням кнопки
    fun sendTest(category: NotificationCategory) {
        val shown = notifier.showTest(category)
        if (!shown) {
            showMessage(
                when {
                    !notifier.hasPermission() -> "Немає дозволу на сповіщення"
                    !notifier.systemEnabled() -> "Сповіщення вимкнені в налаштуваннях Android"
                    else -> "Категорія «${category.label}» вимкнена"
                }
            )
        }
    }

    fun schedule(option: ReminderOption) {
        scheduler.scheduleReminder(option.delayMs, option.title, option.text)
        showMessage("Заплановано: ${option.label}")
    }

    fun cancelScheduled(id: UUID) = scheduler.cancel(id)

    fun setBackgroundCheck(enabled: Boolean) {
        settingsStore.setBackgroundCheck(enabled)
        scheduler.setBackgroundCheck(enabled)
    }

    fun onAlertFilterChange(filter: AlertFilter) {
        alertFilter.value = filter
    }

    fun acknowledge(alert: SensorAlert) {
        alerts.acknowledge(alert.id)
        notifier.cancelAlert(alert.id)
    }

    // Та сама дія, що й кнопка "Відкласти" у сповіщенні
    fun snooze(alert: SensorAlert) {
        val minutes = NotificationActionReceiver.SNOOZE_MINUTES
        alerts.snooze(alert.id, minutes)
        notifier.cancelAlert(alert.id)
        scheduler.scheduleSnooze(alert.id, alert.kind, alert.value, alert.threshold, minutes)
        showMessage("Тривогу «${alert.kind.shortLabel}» відкладено на $minutes хв")
    }

    fun clearResolved() = alerts.clearResolved()

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val c = windApplication().container
                NotificationsViewModel(c.sensorSettings, c.alertRepository, c.notifier, c.notificationScheduler, c.sensorRepository)
            }
        }
    }
}
