package com.tetiana.wind_speed_monitoring.sensors

import android.content.Context
import android.content.SharedPreferences
import com.tetiana.wind_speed_monitoring.notifications.NotificationCategory
import com.tetiana.wind_speed_monitoring.sensors.model.SensorKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

//
//  Налаштування моніторингу. Їх читають і UI, і фонові задачі WorkManager.
//  thresholds містить лише змінені пороги. Для інших беремо defaultThreshold.
//  visibleKinds це сенсори, які користувач обрав для показу на панелі
//
data class SensorSettings(
    val thresholds: Map<SensorKind, Double> = emptyMap(),
    val visibleKinds: Set<SensorKind> = SensorKind.values().toSet(),
    val enabledCategories: Set<NotificationCategory> = NotificationCategory.values().toSet() - NotificationCategory.LIVE,
    val backgroundCheck: Boolean = false,
    val strongWindSimulation: Boolean = false
) {
    fun thresholdOf(kind: SensorKind): Double? = thresholds[kind] ?: kind.defaultThreshold

    fun isEnabled(category: NotificationCategory): Boolean = category in enabledCategories
}

//
//  Сховище налаштувань у SharedPreferences.
//  Після кожної зміни ми оновлюємо StateFlow. Тому всі екрани і монітор порогів
//  одразу бачать нове значення без перезапуску
//
class SensorSettingsStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<SensorSettings> = _settings.asStateFlow()

    val current: SensorSettings get() = _settings.value

    fun setThreshold(kind: SensorKind, value: Double) =
        update { it.copy(thresholds = it.thresholds + (kind to value)) }

    fun resetThreshold(kind: SensorKind) =
        update { it.copy(thresholds = it.thresholds - kind) }

    fun setVisible(kind: SensorKind, visible: Boolean) =
        update { it.copy(visibleKinds = if (visible) it.visibleKinds + kind else it.visibleKinds - kind) }

    fun setCategoryEnabled(category: NotificationCategory, enabled: Boolean) =
        update {
            it.copy(enabledCategories = if (enabled) it.enabledCategories + category else it.enabledCategories - category)
        }

    fun setBackgroundCheck(enabled: Boolean) = update { it.copy(backgroundCheck = enabled) }

    fun setStrongWind(enabled: Boolean) = update { it.copy(strongWindSimulation = enabled) }

    private fun update(change: (SensorSettings) -> SensorSettings) {
        val next = change(_settings.value)
        _settings.value = next
        save(next)
    }

    private fun load(): SensorSettings {
        val thresholds = SensorKind.values()
            .filter { prefs.contains(KEY_THRESHOLD + it.name) }
            .associateWith { prefs.getFloat(KEY_THRESHOLD + it.name, 0f).toDouble() }
        val visible = prefs.getStringSet(KEY_VISIBLE, null)
            ?.mapNotNull { name -> SensorKind.values().firstOrNull { it.name == name } }
            ?.toSet()
        val categories = prefs.getStringSet(KEY_CATEGORIES, null)
            ?.mapNotNull { name -> NotificationCategory.values().firstOrNull { it.name == name } }
            ?.toSet()
        val defaults = SensorSettings()
        return SensorSettings(
            thresholds = thresholds,
            visibleKinds = visible ?: defaults.visibleKinds,
            enabledCategories = categories ?: defaults.enabledCategories,
            backgroundCheck = prefs.getBoolean(KEY_BACKGROUND, false),
            strongWindSimulation = prefs.getBoolean(KEY_STRONG_WIND, false)
        )
    }

    private fun save(settings: SensorSettings) {
        val editor = prefs.edit()
        SensorKind.values().forEach { kind ->
            val value = settings.thresholds[kind]
            if (value != null) editor.putFloat(KEY_THRESHOLD + kind.name, value.toFloat())
            else editor.remove(KEY_THRESHOLD + kind.name)
        }
        editor.putStringSet(KEY_VISIBLE, settings.visibleKinds.map { it.name }.toSet())
        editor.putStringSet(KEY_CATEGORIES, settings.enabledCategories.map { it.name }.toSet())
        editor.putBoolean(KEY_BACKGROUND, settings.backgroundCheck)
        editor.putBoolean(KEY_STRONG_WIND, settings.strongWindSimulation)
        editor.apply()
    }

    private companion object {
        const val PREFS = "sensor_settings"
        const val KEY_THRESHOLD = "threshold_"
        const val KEY_VISIBLE = "visible_kinds"
        const val KEY_CATEGORIES = "notification_categories"
        const val KEY_BACKGROUND = "background_check"
        const val KEY_STRONG_WIND = "strong_wind"
    }
}
