package com.tetiana.wind_speed_monitoring.viewmodel

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.tetiana.wind_speed_monitoring.domain.model.Permission
import com.tetiana.wind_speed_monitoring.di.windApplication
import com.tetiana.wind_speed_monitoring.sensors.SensorRepository
import com.tetiana.wind_speed_monitoring.sensors.SensorSettings
import com.tetiana.wind_speed_monitoring.sensors.SensorSettingsStore
import com.tetiana.wind_speed_monitoring.sensors.model.SensorCategory
import com.tetiana.wind_speed_monitoring.sensors.model.SensorKind
import com.tetiana.wind_speed_monitoring.sensors.model.SensorSample
import com.tetiana.wind_speed_monitoring.sensors.model.SensorSource
import com.tetiana.wind_speed_monitoring.sensors.model.SensorStatus
import com.tetiana.wind_speed_monitoring.sensors.model.ThresholdEvaluator
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

// Фільтр за джерелом
enum class SourceFilter(val label: String, val source: SensorSource?) {
    ALL("Усі", null),
    PHONE("Телефон", SensorSource.PHONE),
    SIMULATED("Імітація", SensorSource.SIMULATED)
}

// Фільтр за станом
enum class StatusFilter(val label: String) {
    ALL("Усі"),
    NORMAL("У нормі"),
    ALARM("Перевищення"),
    PROBLEM("Збій або недоступні")
}

// Фільтр за діапазоном значень відносно порогу
enum class RangeFilter(val label: String, val range: ClosedFloatingPointRange<Double>?) {
    ALL("Будь-яке", null),
    LOW("до 50% порогу", 0.0..0.5),
    MEDIUM("50–100%", 0.5..1.0),
    HIGH("понад 100%", 1.0..Double.MAX_VALUE)
}

enum class SensorSortOrder(val label: String) {
    TYPE("За типом"),
    NAME("За назвою"),
    LOAD("Близькість до порогу"),
    STATUS("За станом")
}

enum class DashboardView(val label: String) {
    CARDS("Картки"),
    TABLE("Таблиця")
}

data class DashboardFilter(
    val source: SourceFilter = SourceFilter.ALL,
    val category: SensorCategory? = null,
    val status: StatusFilter = StatusFilter.ALL,
    val range: RangeFilter = RangeFilter.ALL,
    val sort: SensorSortOrder = SensorSortOrder.TYPE,
    val view: DashboardView = DashboardView.CARDS
)

// Рядок панелі. Усі обчислення зроблені у ViewModel, UI лише малює
data class SensorRow(
    val kind: SensorKind,
    val available: Boolean,
    val visible: Boolean,
    val sample: SensorSample?,
    val history: List<Double>,
    val threshold: Double?,
    val status: SensorStatus,
    val loadRatio: Double
)

data class SensorDashboardState(
    val rows: List<SensorRow> = emptyList(),
    val allRows: List<SensorRow> = emptyList(),
    val filter: DashboardFilter = DashboardFilter(),
    val alarmCount: Int = 0,
    val activeCount: Int = 0,
    val strongWind: Boolean = false
)

// Діалог зміни порогу з перевіркою введення
data class ThresholdEditState(val kind: SensorKind, val text: String, val error: String? = null)

//
//  ViewModel панелі сенсорів (практичне заняття 17).
//  Об'єднує чотири потоки через combine:
//  останні показання, історію, налаштування і фільтр.
//  sample(UI_REFRESH_MS) обмежує частоту оновлення екрана до 3 разів за секунду.
//  Сенсори дають десятки подій за секунду, а оку більше не потрібно.
//  Зміна порогу і симуляція вітру вимагають права CONFIGURE_ALERTS
//
@OptIn(FlowPreview::class)
class SensorDashboardViewModel(
    private val repository: SensorRepository,
    private val settingsStore: SensorSettingsStore
) : FeatureViewModel() {

    private val filter = MutableStateFlow(DashboardFilter())

    private val _thresholdEdit = MutableStateFlow<ThresholdEditState?>(null)
    val thresholdEdit: StateFlow<ThresholdEditState?> = _thresholdEdit.asStateFlow()

    val state: StateFlow<SensorDashboardState> =
        combine(repository.latest, repository.history, settingsStore.settings, filter) { latest, history, settings, f ->
            buildState(latest, history, settings, f)
        }
            .sample(UI_REFRESH_MS)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SensorDashboardState())

    private fun buildState(
        latest: Map<SensorKind, SensorSample>,
        history: Map<SensorKind, List<Double>>,
        settings: SensorSettings,
        f: DashboardFilter
    ): SensorDashboardState {
        val all = SensorKind.values().map { kind ->
            val sample = latest[kind]
            val threshold = settings.thresholdOf(kind)
            SensorRow(
                kind = kind,
                available = repository.isAvailable(kind),
                visible = kind in settings.visibleKinds,
                sample = sample,
                history = history[kind].orEmpty(),
                threshold = threshold,
                status = statusOf(kind, sample, threshold),
                loadRatio = sample?.takeIf { it.isValid }?.let { ThresholdEvaluator.loadRatio(kind, it.value, threshold) } ?: 0.0
            )
        }
        val shown = all
            .filter { it.visible }
            .filter { f.source.source == null || it.kind.source == f.source.source }
            .filter { f.category == null || it.kind.category == f.category }
            .filter { row ->
                when (f.status) {
                    StatusFilter.ALL -> true
                    StatusFilter.NORMAL -> row.status == SensorStatus.NORMAL
                    StatusFilter.ALARM -> row.status == SensorStatus.ALARM
                    StatusFilter.PROBLEM -> row.status == SensorStatus.INVALID || row.status == SensorStatus.UNAVAILABLE
                }
            }
            .filter { row ->
                val range = f.range.range
                range == null || (row.threshold != null && row.loadRatio in range)
            }
            .sortedWith(comparatorFor(f.sort))

        return SensorDashboardState(
            rows = shown,
            allRows = all,
            filter = f,
            alarmCount = all.count { it.status == SensorStatus.ALARM },
            activeCount = all.count { it.available },
            strongWind = settings.strongWindSimulation
        )
    }

    private fun statusOf(kind: SensorKind, sample: SensorSample?, threshold: Double?): SensorStatus = when {
        !repository.isAvailable(kind) -> SensorStatus.UNAVAILABLE
        sample == null -> SensorStatus.WAITING
        !sample.isValid -> SensorStatus.INVALID
        threshold != null && ThresholdEvaluator.isBreached(kind, sample.value, threshold, wasInAlarm = false) -> SensorStatus.ALARM
        else -> SensorStatus.NORMAL
    }

    private fun comparatorFor(sort: SensorSortOrder): Comparator<SensorRow> = when (sort) {
        SensorSortOrder.TYPE -> compareBy<SensorRow>({ it.kind.category.ordinal }, { it.kind.ordinal })
        SensorSortOrder.NAME -> compareBy<SensorRow> { it.kind.label }
        SensorSortOrder.LOAD -> compareByDescending<SensorRow> { it.loadRatio }
        SensorSortOrder.STATUS -> compareBy<SensorRow>({ statusRank(it.status) }, { -it.loadRatio })
    }

    // Найважливіше нагорі: тривога, збій, норма
    private fun statusRank(status: SensorStatus): Int = when (status) {
        SensorStatus.ALARM -> 0
        SensorStatus.INVALID -> 1
        SensorStatus.NORMAL -> 2
        SensorStatus.WAITING -> 3
        SensorStatus.UNAVAILABLE -> 4
    }

    // ---------- Фільтр і вигляд ----------

    fun onSourceChange(value: SourceFilter) = filter.update { it.copy(source = value) }
    fun onCategoryChange(value: SensorCategory?) = filter.update { it.copy(category = value) }
    fun onStatusChange(value: StatusFilter) = filter.update { it.copy(status = value) }
    fun onRangeChange(value: RangeFilter) = filter.update { it.copy(range = value) }
    fun onSortChange(value: SensorSortOrder) = filter.update { it.copy(sort = value) }
    fun onViewChange(value: DashboardView) = filter.update { it.copy(view = value) }
    fun resetFilter() = filter.update { DashboardFilter(view = it.view) }

    // Вибір сенсорів для показу доступний усім ролям, це лише вигляд
    fun setVisible(kind: SensorKind, visible: Boolean) = settingsStore.setVisible(kind, visible)

    // ---------- Пороги ----------

    fun openThresholdEditor(kind: SensorKind) {
        if (!kind.hasThreshold) return
        if (!requirePermission(Permission.CONFIGURE_ALERTS)) return
        val current = settingsStore.current.thresholdOf(kind)
        _thresholdEdit.value = ThresholdEditState(kind, current?.toString().orEmpty())
    }

    fun onThresholdTextChange(text: String) = _thresholdEdit.update { it?.copy(text = text, error = null) }

    fun dismissThresholdEditor() {
        _thresholdEdit.value = null
    }

    // Перевірка введення: число в межах фізично можливих значень сенсора
    fun saveThreshold() {
        val edit = _thresholdEdit.value ?: return
        val value = edit.text.replace(',', '.').trim().toDoubleOrNull()
        val range = edit.kind.validRange
        val error = when {
            value == null -> "Введіть число"
            value !in range -> "Допустимо від ${range.start} до ${range.endInclusive} ${edit.kind.unit}"
            else -> null
        }
        if (error != null || value == null) {
            _thresholdEdit.value = edit.copy(error = error)
            return
        }
        settingsStore.setThreshold(edit.kind, value)
        repository.onThresholdChanged(edit.kind)
        _thresholdEdit.value = null
        showMessage("Поріг «${edit.kind.shortLabel}»: $value ${edit.kind.unit}")
    }

    fun resetThreshold() {
        val edit = _thresholdEdit.value ?: return
        settingsStore.resetThreshold(edit.kind)
        repository.onThresholdChanged(edit.kind)
        _thresholdEdit.value = null
        showMessage("Поріг «${edit.kind.shortLabel}» скинуто до стандартного")
    }

    fun setStrongWind(enabled: Boolean) {
        if (!requirePermission(Permission.CONFIGURE_ALERTS)) return
        settingsStore.setStrongWind(enabled)
        showMessage(if (enabled) "Імітація сильного вітру увімкнена" else "Імітація повернута до звичайного вітру")
    }

    companion object {
        private const val UI_REFRESH_MS = 300L

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val container = windApplication().container
                SensorDashboardViewModel(container.sensorRepository, container.sensorSettings)
            }
        }
    }
}
