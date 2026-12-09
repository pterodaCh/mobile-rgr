package com.tetiana.wind_speed_monitoring.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.tetiana.wind_speed_monitoring.data.local.entity.WindFarmEntity
import com.tetiana.wind_speed_monitoring.data.repository.WeatherRepository
import com.tetiana.wind_speed_monitoring.data.telemetry.TelemetryHub
import com.tetiana.wind_speed_monitoring.di.windApplication
import com.tetiana.wind_speed_monitoring.domain.logic.EnergyObjectCatalog
import com.tetiana.wind_speed_monitoring.domain.model.EnergyObject
import com.tetiana.wind_speed_monitoring.domain.model.GeoPoint
import com.tetiana.wind_speed_monitoring.domain.model.ObjectFilter
import com.tetiana.wind_speed_monitoring.domain.model.ObjectSort
import com.tetiana.wind_speed_monitoring.domain.model.ObjectSortSpec
import com.tetiana.wind_speed_monitoring.domain.model.ObjectStatus
import com.tetiana.wind_speed_monitoring.domain.model.ObjectType
import com.tetiana.wind_speed_monitoring.domain.model.PowerThreshold
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Dispatchers

// Звідки прийшов вибір об'єкта, від цього залежить реакція екрана
// Вибір у списку рухає камеру карти, а вибір маркера прокручує список до картки
enum class SelectionSource { LIST, MAP }

// token змінюється при кожному виборі, щоб повторний вибір того самого об'єкта теж спрацьовував
data class ObjectSelection(val id: String? = null, val source: SelectionSource = SelectionSource.LIST, val token: Int = 0)

data class LocationState(val hasPermission: Boolean = false, val point: GeoPoint? = null)

data class MapSummary(val currentKw: Double = 0.0, val ratedKw: Double = 0.0, val generating: Int = 0, val problems: Int = 0)

data class EnergyMapUiState(
    val isLoading: Boolean = true,
    val visible: List<EnergyObject> = emptyList(),
    val totalCount: Int = 0,
    val filter: ObjectFilter = ObjectFilter(),
    val sort: ObjectSortSpec = ObjectSortSpec(),
    val farms: List<WindFarmEntity> = emptyList(),
    val selection: ObjectSelection = ObjectSelection(),
    val selected: EnergyObject? = null,
    val location: LocationState = LocationState(),
    val summary: MapSummary = MapSummary()
)

// ViewModel карти енергетичних об'єктів
// Список об'єктів будується з трьох потоків, станцій і турбін з Room та живої телеметрії,
// тому статуси й потужність на картках і маркерах оновлюються щосекунди
// Потім до нього застосовуються фільтри, сортування і відстань до користувача
// Пошук іде через debounce, щоб список не перераховувався на кожну літеру
// Карта і список читають один і той самий стан, тому завжди показують однакові об'єкти
@OptIn(FlowPreview::class)
class EnergyMapViewModel(
    weatherRepository: WeatherRepository,
    hub: TelemetryHub
) : ViewModel() {

    private val queryInput = MutableStateFlow("")
    val query: StateFlow<String> = queryInput.asStateFlow()

    private val filter = MutableStateFlow(ObjectFilter())
    private val sort = MutableStateFlow(ObjectSortSpec())
    private val selection = MutableStateFlow(ObjectSelection())
    private val location = MutableStateFlow(LocationState())

    private val allObjects = combine(
        weatherRepository.observeFarms(),
        weatherRepository.observeTurbines(),
        hub.fleet
    ) { farms, turbines, fleet -> farms to EnergyObjectCatalog.build(farms, turbines, fleet) }
        .flowOn(Dispatchers.Default)

    // Фільтр разом із пошуком, який застосовується через 300 мс після останньої літери
    private val effectiveFilter = combine(filter, queryInput.debounce(QUERY_DEBOUNCE_MS)) { f, q -> f.copy(query = q) }

    val uiState: StateFlow<EnergyMapUiState> = combine(
        allObjects, effectiveFilter, sort, selection, location
    ) { (farms, objects), f, s, sel, loc ->
        val visible = EnergyObjectCatalog.process(objects, f, s, loc.point)
        // Якщо вибраний об'єкт сховав фільтр, вибір просто не показується
        val selected = visible.firstOrNull { it.id == sel.id }
        EnergyMapUiState(
            isLoading = false,
            visible = visible,
            totalCount = objects.size,
            filter = f,
            sort = s,
            farms = farms,
            selection = sel,
            selected = selected,
            location = loc,
            summary = MapSummary(
                currentKw = visible.filter { it.type == ObjectType.TURBINE || it.isDemo && it.type == ObjectType.WIND_FARM }
                    .sumOf { it.currentKw },
                ratedKw = visible.filter { it.type == ObjectType.TURBINE || it.isDemo && it.type == ObjectType.WIND_FARM }
                    .sumOf { it.ratedKw },
                generating = visible.count { it.status == ObjectStatus.GENERATING },
                problems = visible.count { it.status.severity <= ObjectStatus.MAINTENANCE.severity }
            )
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EnergyMapUiState())

    // Пошук і фільтри

    fun onQueryChange(value: String) { queryInput.value = value }
    fun toggleType(type: ObjectType) = filter.update { it.copy(types = it.types.toggle(type)) }
    fun toggleStatus(status: ObjectStatus) = filter.update { it.copy(statuses = it.statuses.toggle(status)) }
    fun onPowerChange(power: PowerThreshold) = filter.update { it.copy(power = power) }
    fun onFarmChange(farmId: Long?) = filter.update { it.copy(farmId = farmId) }

    fun resetFilters() {
        filter.value = ObjectFilter()
        queryInput.value = ""
    }

    // Повторний вибір того самого поля змінює напрямок сортування
    fun onSortChange(field: ObjectSort) = sort.update {
        if (it.field == field) it.copy(descending = !it.descending) else ObjectSortSpec(field, defaultDescending(field))
    }

    fun toggleSortDirection() = sort.update { it.copy(descending = !it.descending) }

    // Вибір об'єкта
    // Повторне натискання на вже вибрану картку знімає вибір
    fun selectFromList(id: String) = selection.update {
        if (it.id == id && it.source == SelectionSource.LIST) ObjectSelection(null, SelectionSource.LIST, it.token + 1)
        else ObjectSelection(id, SelectionSource.LIST, it.token + 1)
    }

    fun selectFromMap(id: String) = selection.update { ObjectSelection(id, SelectionSource.MAP, it.token + 1) }

    fun clearSelection() = selection.update { ObjectSelection(null, it.source, it.token + 1) }

    // Геолокація

    fun onLocationPermission(granted: Boolean) = location.update { it.copy(hasPermission = granted) }

    fun onLocation(latitude: Double, longitude: Double) =
        location.update { it.copy(point = GeoPoint(latitude, longitude)) }

    // Вибирає найближчий до користувача об'єкт серед видимих
    fun selectNearest() {
        val nearest = uiState.value.visible.filter { it.distanceKm != null }.minByOrNull { it.distanceKm ?: Double.MAX_VALUE }
        if (nearest != null) selection.update { ObjectSelection(nearest.id, SelectionSource.LIST, it.token + 1) }
    }

    private fun <T> Set<T>.toggle(value: T): Set<T> = if (value in this) this - value else this + value

    private fun defaultDescending(field: ObjectSort): Boolean =
        field == ObjectSort.CURRENT_POWER || field == ObjectSort.RATED_POWER || field == ObjectSort.WIND

    companion object {
        private const val QUERY_DEBOUNCE_MS = 300L

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val c = windApplication().container
                EnergyMapViewModel(c.weatherRepository, c.telemetryHub)
            }
        }
    }
}
