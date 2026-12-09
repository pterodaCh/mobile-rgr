package com.tetiana.wind_speed_monitoring.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.tetiana.wind_speed_monitoring.MainActivity
import com.tetiana.wind_speed_monitoring.R
import com.tetiana.wind_speed_monitoring.sensors.SensorSettings
import com.tetiana.wind_speed_monitoring.sensors.alerts.AlertNotifier
import com.tetiana.wind_speed_monitoring.sensors.alerts.SensorAlert
import com.tetiana.wind_speed_monitoring.sensors.model.SensorKind
import com.tetiana.wind_speed_monitoring.sensors.model.SensorSample
import java.util.concurrent.atomic.AtomicInteger

//
//  Усі локальні сповіщення застосунку.
//
//  1. createChannels створює канали з різним пріоритетом і звуком (Android 8+).
//  2. Перед показом перевіряємо дозвіл POST_NOTIFICATIONS (Android 13+),
//     системний перемикач сповіщень і перемикач категорії в застосунку.
//  3. Сповіщення про тривогу має три дії: "Підтвердити", "Відкласти" і "Деталі".
//     Перші дві йдуть у NotificationActionReceiver і виконуються без відкриття застосунку.
//     "Деталі" відкриває екран сенсорів.
//  4. Кілька тривог показуються одночасно. Їх об'єднує група з підсумковим сповіщенням.
//  5. Постійне сповіщення LIVE показує актуальні дані сенсорів
//
class AppNotifier(
    context: Context,
    private val settings: () -> SensorSettings,
    private val openAlerts: () -> List<SensorAlert>
) : AlertNotifier {

    private val appContext = context.applicationContext
    private val manager = NotificationManagerCompat.from(appContext)
    private val statusIds = AtomicInteger(STATUS_ID_START)

    fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channels = NotificationCategory.values().map { category ->
            val importance = when (category.priority) {
                2 -> NotificationManager.IMPORTANCE_HIGH
                1 -> NotificationManager.IMPORTANCE_DEFAULT
                else -> NotificationManager.IMPORTANCE_LOW
            }
            NotificationChannel(category.channelId, category.label, importance).apply {
                description = category.description
                // Звук і вібрацію має лише канал тривог. Інші канали тихіші
                enableVibration(category == NotificationCategory.THRESHOLD)
                if (category == NotificationCategory.LIVE) setSound(null, null)
            }
        }
        val system = appContext.getSystemService(NotificationManager::class.java)
        system?.createNotificationChannels(channels)
    }

    fun hasPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun systemEnabled(): Boolean = manager.areNotificationsEnabled()

    private fun canPost(category: NotificationCategory): Boolean =
        hasPermission() && systemEnabled() && settings().isEnabled(category)

    // ---------- Тривоги ----------

    override fun showThresholdAlert(alert: SensorAlert) {
        if (!canPost(NotificationCategory.THRESHOLD)) return
        val kind = alert.kind
        val direction = if (kind.alarmAbove) "вище" else "нижче"
        val text = "${kind.label}: ${alert.value} ${kind.unit}, $direction порогу ${alert.threshold} ${kind.unit}"

        val notification = NotificationCompat.Builder(appContext, NotificationCategory.THRESHOLD.channelId)
            .setSmallIcon(R.drawable.ic_stat_wind)
            .setContentTitle("Тривога: ${kind.shortLabel}")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$text\n${kind.description}"))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(detailsIntent(alert.id))
            .setAutoCancel(true)
            .setGroup(GROUP_ALERTS)
            .setWhen(alert.createdAt)
            .addAction(0, "Підтвердити", actionIntent(NotificationActionReceiver.ACTION_ACK, alert))
            .addAction(0, "Відкласти 10 хв", actionIntent(NotificationActionReceiver.ACTION_SNOOZE, alert))
            .addAction(0, "Деталі", detailsIntent(alert.id))
            .build()
        post(alert.id, notification)
        refreshSummary()
    }

    override fun cancelAlert(id: Int) {
        manager.cancel(id)
        refreshSummary()
    }

    //
    //  Підсумкове сповіщення групи. Android показує його замість окремих,
    //  коли тривог кілька. Якщо відкритих тривог немає, підсумок знімаємо
    //
    private fun refreshSummary() {
        val open = openAlerts().filter { it.isOpen }
        if (open.isEmpty()) {
            manager.cancel(SUMMARY_ID)
            return
        }
        if (!canPost(NotificationCategory.THRESHOLD)) return
        val style = NotificationCompat.InboxStyle().setSummaryText("Відкритих тривог: ${open.size}")
        open.take(5).forEach { style.addLine("${it.kind.shortLabel}: ${it.value} ${it.kind.unit} (${it.status.label})") }
        val summary = NotificationCompat.Builder(appContext, NotificationCategory.THRESHOLD.channelId)
            .setSmallIcon(R.drawable.ic_stat_wind)
            .setContentTitle("ВЕС: тривог ${open.size}")
            .setStyle(style)
            .setGroup(GROUP_ALERTS)
            .setGroupSummary(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(detailsIntent(SUMMARY_ID))
            .build()
        post(SUMMARY_ID, summary)
    }

    // ---------- Стан, нагадування, тест ----------

    override fun showStatus(title: String, text: String) {
        if (!canPost(NotificationCategory.SENSOR_STATUS)) return
        post(nextStatusId(), simple(NotificationCategory.SENSOR_STATUS, title, text))
    }

    fun showReminder(title: String, text: String) {
        if (!canPost(NotificationCategory.REMINDER)) return
        post(nextStatusId(), simple(NotificationCategory.REMINDER, title, text))
    }

    // Базовий рівень: сповіщення з заголовком і текстом за натисканням кнопки
    fun showTest(category: NotificationCategory): Boolean {
        if (!canPost(category)) return false
        post(nextStatusId(), simple(category, "Тест: ${category.label}", category.description))
        return true
    }

    // ---------- Живі дані ----------

    override fun updateLive(latest: Map<SensorKind, SensorSample>) {
        if (!canPost(NotificationCategory.LIVE)) return
        val main = listOf(SensorKind.WIND_SPEED, SensorKind.GEN_VOLTAGE, SensorKind.GEN_CURRENT, SensorKind.GEN_TEMP)
            .mapNotNull { kind -> latest[kind]?.takeIf { it.isValid }?.let { "${it.value} ${kind.unit}" } }
            .joinToString(" · ")
        val details = latest.values
            .filter { it.isValid }
            .sortedBy { it.kind.ordinal }
            .joinToString("\n") { "${it.kind.label}: ${it.value} ${it.kind.unit}" }

        val notification = NotificationCompat.Builder(appContext, NotificationCategory.LIVE.channelId)
            .setSmallIcon(R.drawable.ic_stat_wind)
            .setContentTitle("ВЕС зараз")
            .setContentText(main.ifEmpty { "Очікування даних" })
            .setStyle(NotificationCompat.BigTextStyle().bigText(details.ifEmpty { "Очікування даних" }))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(detailsIntent(LIVE_ID))
            .addAction(0, "Вимкнути", broadcast(NotificationActionReceiver.ACTION_LIVE_OFF, LIVE_ID, Intent()))
            .build()
        post(LIVE_ID, notification)
    }

    fun cancelLive() = manager.cancel(LIVE_ID)

    // ---------- Допоміжне ----------

    private fun simple(category: NotificationCategory, title: String, text: String) =
        NotificationCompat.Builder(appContext, category.channelId)
            .setSmallIcon(R.drawable.ic_stat_wind)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(if (category.priority >= 1) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_LOW)
            .setContentIntent(detailsIntent(0))
            .setAutoCancel(true)
            .build()

    //
    //  Перевірку дозволу зроблено в canPost. SecurityException ловимо на випадок,
    //  якщо користувач відкликав дозвіл саме в цю мить
    //
    @SuppressLint("MissingPermission")
    private fun post(id: Int, notification: android.app.Notification) {
        if (!hasPermission()) return
        try {
            manager.notify(id, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Немає дозволу на сповіщення", e)
        }
    }

    private fun detailsIntent(requestCode: Int): PendingIntent {
        val intent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_ROUTE, MainActivity.ROUTE_FROM_NOTIFICATION)
        }
        return PendingIntent.getActivity(appContext, requestCode, intent, PENDING_FLAGS)
    }

    private fun actionIntent(action: String, alert: SensorAlert): PendingIntent {
        val extras = Intent()
            .putExtra(NotificationActionReceiver.EXTRA_KIND, alert.kind.name)
            .putExtra(NotificationActionReceiver.EXTRA_VALUE, alert.value)
            .putExtra(NotificationActionReceiver.EXTRA_THRESHOLD, alert.threshold)
        return broadcast(action, alert.id, extras)
    }

    private fun broadcast(action: String, id: Int, extras: Intent): PendingIntent {
        val intent = Intent(appContext, NotificationActionReceiver::class.java).apply {
            this.action = action
            putExtras(extras)
            putExtra(NotificationActionReceiver.EXTRA_ALERT_ID, id)
        }
        // requestCode різний для кожної дії, інакше Android підмінить один PendingIntent іншим
        return PendingIntent.getBroadcast(appContext, id * 10 + action.hashCode() % 10, intent, PENDING_FLAGS)
    }

    private fun nextStatusId(): Int {
        val id = statusIds.incrementAndGet()
        if (id > STATUS_ID_END) statusIds.set(STATUS_ID_START)
        return id
    }

    companion object {
        private const val TAG = "AppNotifier"
        const val SUMMARY_ID = 1
        const val LIVE_ID = 2
        private const val STATUS_ID_START = 3_000
        private const val STATUS_ID_END = 3_999
        private const val GROUP_ALERTS = "wind_alerts"
        private const val PENDING_FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    }
}
