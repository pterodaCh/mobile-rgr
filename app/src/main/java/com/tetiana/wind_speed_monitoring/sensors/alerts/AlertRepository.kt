package com.tetiana.wind_speed_monitoring.sensors.alerts

import com.tetiana.wind_speed_monitoring.sensors.model.SensorKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicInteger

// Стан тривоги. Його змінюють і кнопки в застосунку, і кнопки в самому сповіщенні
enum class AlertStatus(val label: String) {
    ACTIVE("Активна"),
    ACKNOWLEDGED("Підтверджена"),
    SNOOZED("Відкладена"),
    RESOLVED("Минула")
}

// Тривога по одному сенсору. id також є id системного сповіщення
data class SensorAlert(
    val id: Int,
    val kind: SensorKind,
    val value: Double,
    val threshold: Double,
    val createdAt: Long,
    val status: AlertStatus = AlertStatus.ACTIVE,
    val updatedAt: Long = createdAt,
    val snoozedUntil: Long? = null
) {
    val isOpen: Boolean get() = status == AlertStatus.ACTIVE || status == AlertStatus.SNOOZED
}

//
//  Сховище тривог. Єдине джерело правди про стан тривог.
//  UI читає alerts як StateFlow. NotificationActionReceiver змінює стан,
//  коли користувач натиснув "Підтвердити" або "Відкласти" прямо в сповіщенні.
//  Тому список у застосунку і сповіщення завжди показують одне й те саме.
//  Тривоги живуть у пам'яті процесу. Це нормально для оперативних подій
//
class AlertRepository(private val clock: () -> Long = System::currentTimeMillis) {

    private val _alerts = MutableStateFlow<List<SensorAlert>>(emptyList())
    val alerts: StateFlow<List<SensorAlert>> = _alerts.asStateFlow()

    private val nextId = AtomicInteger(FIRST_ID)

    //
    //  Нова тривога для сенсора. Якщо по цьому сенсору вже є відкрита тривога,
    //  ми лише оновлюємо значення і не створюємо дубль
    //
    fun raise(kind: SensorKind, value: Double, threshold: Double): SensorAlert {
        val now = clock()
        val open = _alerts.value.firstOrNull { it.kind == kind && it.isOpen }
        if (open != null) {
            val updated = open.copy(value = value, updatedAt = now)
            replace(updated)
            return updated
        }
        val alert = SensorAlert(nextId.getAndIncrement(), kind, value, threshold, createdAt = now)
        _alerts.update { (listOf(alert) + it).take(MAX_ALERTS) }
        return alert
    }

    fun updateValue(kind: SensorKind, value: Double) {
        val open = _alerts.value.firstOrNull { it.kind == kind && it.isOpen } ?: return
        replace(open.copy(value = value, updatedAt = clock()))
    }

    fun find(id: Int): SensorAlert? = _alerts.value.firstOrNull { it.id == id }

    fun acknowledge(id: Int): SensorAlert? = changeStatus(id, AlertStatus.ACKNOWLEDGED)

    fun snooze(id: Int, minutes: Int): SensorAlert? {
        val alert = find(id) ?: return null
        val updated = alert.copy(
            status = AlertStatus.SNOOZED,
            snoozedUntil = clock() + minutes * 60_000L,
            updatedAt = clock()
        )
        replace(updated)
        return updated
    }

    // Час відкладення минув. Тривога знову активна, якщо її ще не закрили
    fun reactivate(id: Int): SensorAlert? {
        val alert = find(id) ?: return null
        if (alert.status != AlertStatus.SNOOZED) return null
        return changeStatus(id, AlertStatus.ACTIVE)
    }

    // Значення повернулось у норму. Закриваємо всі тривоги цього сенсора
    fun resolveKind(kind: SensorKind): List<SensorAlert> {
        val toResolve = _alerts.value.filter { it.kind == kind && it.status != AlertStatus.RESOLVED }
        toResolve.forEach { changeStatus(it.id, AlertStatus.RESOLVED) }
        return toResolve
    }

    fun clearResolved() = _alerts.update { list -> list.filter { it.status != AlertStatus.RESOLVED } }

    fun openCount(): Int = _alerts.value.count { it.isOpen }

    private fun changeStatus(id: Int, status: AlertStatus): SensorAlert? {
        val alert = find(id) ?: return null
        val updated = alert.copy(status = status, updatedAt = clock(), snoozedUntil = if (status == AlertStatus.SNOOZED) alert.snoozedUntil else null)
        replace(updated)
        return updated
    }

    private fun replace(alert: SensorAlert) =
        _alerts.update { list -> list.map { if (it.id == alert.id) alert else it } }

    private companion object {
        const val FIRST_ID = 1000
        const val MAX_ALERTS = 100
    }
}
