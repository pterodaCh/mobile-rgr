package com.tetiana.wind_speed_monitoring.sensors.alerts

import com.tetiana.wind_speed_monitoring.notifications.NotificationCategory
import com.tetiana.wind_speed_monitoring.sensors.SensorSettings
import com.tetiana.wind_speed_monitoring.sensors.model.SensorKind
import com.tetiana.wind_speed_monitoring.sensors.model.SensorSample
import com.tetiana.wind_speed_monitoring.sensors.model.ThresholdEvaluator

//
//  Що монітор порогів може попросити в системи сповіщень.
//  Інтерфейс відокремлює логіку порогів від Android.
//  У застосунку його реалізує AppNotifier, а в тестах простий фейк
//
interface AlertNotifier {
    fun showThresholdAlert(alert: SensorAlert)
    fun showStatus(title: String, text: String)
    fun cancelAlert(id: Int)
    fun updateLive(latest: Map<SensorKind, SensorSample>)
}

//
//  Монітор порогів. Отримує кожне показання з гарячого потоку SensorRepository.
//  1. Порівнює значення з порогом з урахуванням гістерезису.
//  2. Перехід з норми в тривогу створює SensorAlert і показує сповіщення.
//  3. Поки тривога триває, лише оновлюємо значення без нових сповіщень.
//  4. Повернення в норму закриває тривогу, знімає сповіщення і повідомляє про це.
//  5. Раз на кілька секунд оновлює постійне сповіщення з живими даними.
//  Кожна дія перевіряє, чи увімкнена відповідна категорія сповіщень
//
class ThresholdMonitor(
    private val settings: () -> SensorSettings,
    private val alerts: AlertRepository,
    private val notifier: AlertNotifier,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val inAlarm = mutableSetOf<SensorKind>()
    private val latest = mutableMapOf<SensorKind, SensorSample>()
    private var lastLiveUpdate = 0L

    @Synchronized
    fun process(sample: SensorSample) {
        latest[sample.kind] = sample
        maybeUpdateLive()
        if (!sample.isValid) return

        val config = settings()
        val threshold = config.thresholdOf(sample.kind) ?: return
        val kind = sample.kind
        val wasInAlarm = kind in inAlarm
        val breached = ThresholdEvaluator.isBreached(kind, sample.value, threshold, wasInAlarm)

        when {
            breached && !wasInAlarm -> {
                inAlarm += kind
                val alert = alerts.raise(kind, sample.value, threshold)
                if (config.isEnabled(NotificationCategory.THRESHOLD) && alert.status == AlertStatus.ACTIVE) {
                    notifier.showThresholdAlert(alert)
                }
            }
            breached -> alerts.updateValue(kind, sample.value)
            wasInAlarm -> {
                inAlarm -= kind
                alerts.resolveKind(kind).forEach { notifier.cancelAlert(it.id) }
                if (config.isEnabled(NotificationCategory.SENSOR_STATUS)) {
                    notifier.showStatus("${kind.label} у нормі", "Значення ${sample.value} ${kind.unit}. Поріг $threshold ${kind.unit}")
                }
            }
        }
    }

    // Після зміни порогу стан тривоги треба перерахувати з нуля
    @Synchronized
    fun resetKind(kind: SensorKind) {
        inAlarm -= kind
    }

    fun isInAlarm(kind: SensorKind): Boolean = synchronized(this) { kind in inAlarm }

    private fun maybeUpdateLive() {
        val now = clock()
        if (now - lastLiveUpdate < LIVE_INTERVAL_MS) return
        lastLiveUpdate = now
        if (settings().isEnabled(NotificationCategory.LIVE)) notifier.updateLive(latest.toMap())
    }

    private companion object {
        const val LIVE_INTERVAL_MS = 5_000L
    }
}
