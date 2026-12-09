package com.tetiana.wind_speed_monitoring.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.tetiana.wind_speed_monitoring.WindApplication
import com.tetiana.wind_speed_monitoring.sensors.model.SensorKind

//
//  Обробка кнопок у сповіщенні без відкриття застосунку.
//  "Підтвердити" змінює стан тривоги на ACKNOWLEDGED і знімає сповіщення.
//  "Відкласти" змінює стан на SNOOZED і планує повтор через WorkManager.
//  "Вимкнути" у живому сповіщенні вимикає категорію LIVE.
//  Усі зміни йдуть через AlertRepository і SensorSettingsStore.
//  Це StateFlow, тому відкритий екран застосунку одразу показує новий стан
//
class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val container = (context.applicationContext as WindApplication).container
        val alertId = intent.getIntExtra(EXTRA_ALERT_ID, -1)
        Log.i(TAG, "Дія ${intent.action} для сповіщення $alertId")

        when (intent.action) {
            ACTION_ACK -> {
                container.alertRepository.acknowledge(alertId)
                container.notifier.cancelAlert(alertId)
            }
            ACTION_SNOOZE -> {
                val kind = SensorKind.values().firstOrNull { it.name == intent.getStringExtra(EXTRA_KIND) } ?: return
                container.alertRepository.snooze(alertId, SNOOZE_MINUTES)
                container.notifier.cancelAlert(alertId)
                container.notificationScheduler.scheduleSnooze(
                    alertId = alertId,
                    kind = kind,
                    value = intent.getDoubleExtra(EXTRA_VALUE, 0.0),
                    threshold = intent.getDoubleExtra(EXTRA_THRESHOLD, 0.0),
                    minutes = SNOOZE_MINUTES
                )
            }
            ACTION_LIVE_OFF -> {
                container.sensorSettings.setCategoryEnabled(NotificationCategory.LIVE, false)
                container.notifier.cancelLive()
            }
        }
    }

    companion object {
        private const val TAG = "NotificationAction"
        const val ACTION_ACK = "com.tetiana.wind_speed_monitoring.ACTION_ACK"
        const val ACTION_SNOOZE = "com.tetiana.wind_speed_monitoring.ACTION_SNOOZE"
        const val ACTION_LIVE_OFF = "com.tetiana.wind_speed_monitoring.ACTION_LIVE_OFF"
        const val EXTRA_ALERT_ID = "alert_id"
        const val EXTRA_KIND = "kind"
        const val EXTRA_VALUE = "value"
        const val EXTRA_THRESHOLD = "threshold"
        const val SNOOZE_MINUTES = 10
    }
}
