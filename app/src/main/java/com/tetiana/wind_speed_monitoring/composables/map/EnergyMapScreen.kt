package com.tetiana.wind_speed_monitoring.composables.map

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.rememberCameraPositionState
import com.tetiana.wind_speed_monitoring.BuildConfig
import com.tetiana.wind_speed_monitoring.components.*
import com.tetiana.wind_speed_monitoring.composables.forecast.powerText
import com.tetiana.wind_speed_monitoring.data.local.entity.WindFarmEntity
import com.tetiana.wind_speed_monitoring.domain.model.EnergyObject
import com.tetiana.wind_speed_monitoring.domain.model.ObjectSort
import com.tetiana.wind_speed_monitoring.domain.model.ObjectStatus
import com.tetiana.wind_speed_monitoring.domain.model.ObjectType
import com.tetiana.wind_speed_monitoring.domain.model.PowerThreshold
import com.tetiana.wind_speed_monitoring.viewmodel.EnergyMapUiState
import com.tetiana.wind_speed_monitoring.viewmodel.EnergyMapViewModel
import com.tetiana.wind_speed_monitoring.viewmodel.SelectionSource

// Дії екрана одним об'єктом
data class MapActions(
    val onBack: () -> Unit,
    val onQueryChange: (String) -> Unit,
    val onToggleType: (ObjectType) -> Unit,
    val onToggleStatus: (ObjectStatus) -> Unit,
    val onPowerChange: (PowerThreshold) -> Unit,
    val onFarmChange: (Long?) -> Unit,
    val onSortChange: (ObjectSort) -> Unit,
    val onToggleDirection: () -> Unit,
    val onResetFilters: () -> Unit,
    val onCardClick: (EnergyObject) -> Unit,
    val onMarkerClick: (EnergyObject) -> Unit,
    val onRequestLocation: () -> Unit,
    val onNearest: () -> Unit,
    val onOpenTurbine: (Long) -> Unit,
    val onOpenForecast: () -> Unit
)

// Центр України, з якого карта починає до першого підлаштування під об'єкти
private val UKRAINE_CENTER = LatLng(48.4, 31.5)

// Екран карти енергетичних об'єктів
// Карта і список працюють як одне ціле в обидва боки
// Вибір картки в списку плавно переводить камеру на об'єкт і відкриває вікно маркера
// Натискання на маркер виділяє картку і прокручує до неї список
// Фільтри, пошук і сортування одночасно змінюють і маркери, і картки
// На телефоні карта зверху, а список під нею, на планшеті вони стоять поруч
@SuppressLint("MissingPermission")
@Composable
fun EnergyMapScreen(
    onNavigateBack: () -> Unit,
    onOpenTurbine: (Long) -> Unit,
    onOpenForecast: () -> Unit,
    viewModel: EnergyMapViewModel = viewModel(factory = EnergyMapViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val listState = rememberLazyListState()

    // Запит дозволу на геолокацію
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        viewModel.onLocationPermission(granted)
    }
    val requestLocation = {
        permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    // При відкритті екрана перевіряємо, чи дозвіл уже надано
    LaunchedEffect(Unit) { viewModel.onLocationPermission(hasLocationPermission(context)) }

    // Коли дозвіл є, один раз визначаємо поточні координати
    LaunchedEffect(state.location.hasPermission) {
        if (state.location.hasPermission) requestCurrentLocation(context, viewModel::onLocation)
    }

    val actions = MapActions(
        onBack = onNavigateBack,
        onQueryChange = viewModel::onQueryChange,
        onToggleType = viewModel::toggleType,
        onToggleStatus = viewModel::toggleStatus,
        onPowerChange = viewModel::onPowerChange,
        onFarmChange = viewModel::onFarmChange,
        onSortChange = viewModel::onSortChange,
        onToggleDirection = viewModel::toggleSortDirection,
        onResetFilters = viewModel::resetFilters,
        onCardClick = { viewModel.selectFromList(it.id) },
        onMarkerClick = { viewModel.selectFromMap(it.id) },
        onRequestLocation = requestLocation,
        onNearest = viewModel::selectNearest,
        onOpenTurbine = onOpenTurbine,
        onOpenForecast = onOpenForecast
    )

    // Вибір маркера на карті прокручує список до відповідної картки
    LaunchedEffect(state.selection.token) {
        if (state.selection.source != SelectionSource.MAP) return@LaunchedEffect
        val index = state.visible.indexOfFirst { it.id == state.selection.id }
        if (index >= 0) listState.animateScrollToItem(index)
    }

    AdaptiveScreen { windowType ->
        if (windowType == WindowType.Compact) {
            Column(Modifier.fillMaxSize()) {
                MapHeader(state, actions)
                ObjectMap(state, actions, Modifier.fillMaxWidth().weight(0.42f))
                ObjectListPanel(state, query, actions, listState, Modifier.fillMaxWidth().weight(0.58f))
            }
        } else {
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1.2f).fillMaxHeight()) {
                    MapHeader(state, actions)
                    ObjectMap(state, actions, Modifier.fillMaxSize())
                }
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ObjectListPanel(state, query, actions, listState, Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

// Поточні координати через Fused Location Provider, а якщо їх ще немає, остання відома позиція
// Викликається лише після перевірки дозволу
@SuppressLint("MissingPermission")
private fun requestCurrentLocation(context: Context, onLocation: (Double, Double) -> Unit) {
    if (!hasLocationPermission(context)) return
    val client = LocationServices.getFusedLocationProviderClient(context)
    client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, CancellationTokenSource().token)
        .addOnSuccessListener { location ->
            if (location != null) {
                onLocation(location.latitude, location.longitude)
            } else {
                client.lastLocation.addOnSuccessListener { last ->
                    if (last != null) onLocation(last.latitude, last.longitude)
                }
            }
        }
}

private fun hasLocationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

// Шапка екрана з поверненням і станом геолокації
@Composable
private fun MapHeader(state: EnergyMapUiState, actions: MapActions) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = actions.onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") }
            Column(Modifier.weight(1f)) {
                Text("Карта об'єктів", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text(
                    "${state.visible.size} з ${state.totalCount} об'єктів  зараз ${powerText(state.summary.currentKw)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (state.location.point != null) {
                FilledTonalIconButton(onClick = actions.onNearest) { Icon(Icons.Filled.MyLocation, "Найближчий об'єкт") }
            }
        }
        if (BuildConfig.MAPS_API_KEY.isBlank()) {
            NoticeBanner(
                text = "Ключ Google Maps не задано у файлі секретів, тому карта порожня, але список працює",
                icon = Icons.Filled.Map,
                tone = BannerTone.Warning
            )
        }
        if (!state.location.hasPermission) {
            NoticeBanner(
                text = "Дозвольте геолокацію, щоб бачити себе на карті і сортувати об'єкти за відстанню",
                icon = Icons.Filled.MyLocation,
                trailing = { TextButton(onClick = actions.onRequestLocation) { Text("Дозволити") } }
            )
        }
    }
}

// Карта з маркерами відфільтрованих об'єктів
@SuppressLint("MissingPermission")
@Composable
private fun ObjectMap(state: EnergyMapUiState, actions: MapActions, modifier: Modifier) {
    val cameraState = rememberCameraPositionState { position = CameraPosition.fromLatLngZoom(UKRAINE_CENTER, 5.3f) }
    var mapLoaded by remember { mutableStateOf(false) }
    var boundsFitted by rememberSaveable { mutableStateOf(false) }

    // Стани маркерів зберігаються за id, щоб програмно відкривати їх вікна
    // Ключ це множина id, тож зміна порядку сортування не перестворює маркери
    val ids = state.visible.map { it.id }.toSet()
    val markerStates = remember(ids) {
        state.visible.associate { it.id to MarkerState(position = LatLng(it.latitude, it.longitude)) }
    }

    // Після завантаження карти один раз показуємо всі об'єкти
    LaunchedEffect(mapLoaded, state.visible.isNotEmpty()) {
        if (!mapLoaded || boundsFitted || state.visible.isEmpty()) return@LaunchedEffect
        val builder = LatLngBounds.builder()
        state.visible.forEach { builder.include(LatLng(it.latitude, it.longitude)) }
        runCatching { cameraState.animate(CameraUpdateFactory.newLatLngBounds(builder.build(), 80), 800) }
        boundsFitted = true
    }

    // Вибір картки у списку плавно переводить камеру на об'єкт і відкриває вікно маркера
    LaunchedEffect(state.selection.token, mapLoaded) {
        val selected = state.selected ?: return@LaunchedEffect
        if (!mapLoaded) return@LaunchedEffect
        if (state.selection.source == SelectionSource.LIST) {
            runCatching {
                cameraState.animate(
                    CameraUpdateFactory.newLatLngZoom(LatLng(selected.latitude, selected.longitude), zoomFor(selected.type)),
                    700
                )
            }
        }
        markerStates[selected.id]?.showInfoWindow()
    }

    Box(modifier) {
        GoogleMap(
            modifier = Modifier.fillMaxSize(),
            cameraPositionState = cameraState,
            properties = MapProperties(isMyLocationEnabled = state.location.hasPermission),
            uiSettings = MapUiSettings(
                zoomControlsEnabled = true,
                myLocationButtonEnabled = state.location.hasPermission,
                mapToolbarEnabled = false
            ),
            onMapLoaded = { mapLoaded = true }
        ) {
            state.visible.sortedBy { it.id }.forEach { obj ->
                val markerState = markerStates[obj.id]
                if (markerState != null) key(obj.id) {
                    val isSelected = obj.id == state.selected?.id
                    Marker(
                        state = markerState,
                        title = obj.name,
                        snippet = markerSnippet(obj),
                        icon = BitmapDescriptorFactory.defaultMarker(if (isSelected) BitmapDescriptorFactory.HUE_YELLOW else hueFor(obj.status)),
                        alpha = if (state.selected == null || isSelected) 1f else 0.75f,
                        zIndex = if (isSelected) 2f else if (obj.type == ObjectType.TURBINE) 0f else 1f,
                        onClick = {
                            actions.onMarkerClick(obj)
                            false // повертаємо false, щоб карта сама відкрила вікно маркера
                        }
                    )
                }
            }
        }
        StatusLegend(Modifier.align(Alignment.BottomStart).padding(8.dp))
    }
}

// Короткий підпис у вікні маркера
private fun markerSnippet(obj: EnergyObject): String = listOfNotNull(
    obj.type.label,
    obj.status.label,
    obj.currentKw.takeIf { it > 0 }?.let { powerText(it) },
    obj.windSpeed?.let { "вітер ${it.formatted(1)} м/с" }
).joinToString("  ")

private fun zoomFor(type: ObjectType): Float = when (type) {
    ObjectType.TURBINE -> 14f
    ObjectType.WIND_FARM -> 11f
    else -> 12f
}

// Колір маркера відповідає статусу об'єкта
private fun hueFor(status: ObjectStatus): Float = when (status) {
    ObjectStatus.GENERATING -> BitmapDescriptorFactory.HUE_GREEN
    ObjectStatus.CALM -> BitmapDescriptorFactory.HUE_AZURE
    ObjectStatus.STORM -> BitmapDescriptorFactory.HUE_RED
    ObjectStatus.MAINTENANCE -> BitmapDescriptorFactory.HUE_ORANGE
    ObjectStatus.NO_LINK -> BitmapDescriptorFactory.HUE_VIOLET
    ObjectStatus.OPERATING -> BitmapDescriptorFactory.HUE_BLUE
}

// Колір статусу для інтерфейсу, близький до кольору маркера
fun statusUiColor(status: ObjectStatus): Color = when (status) {
    ObjectStatus.GENERATING -> Color(0xFF2E9E4F)
    ObjectStatus.CALM -> Color(0xFF2B8FD6)
    ObjectStatus.STORM -> Color(0xFFD93A3A)
    ObjectStatus.MAINTENANCE -> Color(0xFFE38B1C)
    ObjectStatus.NO_LINK -> Color(0xFF8E5BD0)
    ObjectStatus.OPERATING -> Color(0xFF3A5BD9)
}

// Легенда кольорів маркерів поверх карти
@Composable
private fun StatusLegend(modifier: Modifier) {
    Surface(modifier = modifier, shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            listOf(ObjectStatus.GENERATING, ObjectStatus.CALM, ObjectStatus.STORM, ObjectStatus.NO_LINK).forEach { status ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(statusUiColor(status), Modifier.size(8.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(status.label, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

// Список з пошуком, фільтрами і сортуванням

@Composable
private fun ObjectListPanel(
    state: EnergyMapUiState,
    query: String,
    actions: MapActions,
    listState: LazyListState,
    modifier: Modifier
) {
    Column(modifier) {
        FilterPanel(state, query, actions)
        if (state.visible.isEmpty() && !state.isLoading) {
            Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                EmptyView("Немає об'єктів за обраними фільтрами", Modifier.fillMaxWidth())
                TextButton(onClick = actions.onResetFilters) { Text("Скинути фільтри") }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(state.visible, key = { it.id }) { obj ->
                    EnergyObjectCard(
                        obj = obj,
                        selected = obj.id == state.selected?.id,
                        actions = actions
                    )
                }
            }
        }
    }
}

// Пошук видно завжди, а рівні фільтрів сховані в панель, що розгортається
@Composable
private fun FilterPanel(state: EnergyMapUiState, query: String, actions: MapActions) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        AppTextField(
            value = query,
            onValueChange = actions.onQueryChange,
            label = "Пошук за назвою, регіоном чи станцією",
            imeAction = ImeAction.Done
        )
        CollapsibleFilters(
            activeCount = state.filter.activeCount,
            trailing = {
                SortDropdown(
                    options = ObjectSort.entries.toList(),
                    selected = state.sort.field,
                    label = { it.label },
                    onSelect = actions.onSortChange
                )
                IconButton(onClick = actions.onToggleDirection) {
                    Icon(
                        if (state.sort.descending) Icons.Filled.ArrowDownward else Icons.Filled.ArrowUpward,
                        if (state.sort.descending) "За спаданням" else "За зростанням"
                    )
                }
            }
        ) {
            Text("Тип об'єкта", style = MaterialTheme.typography.labelMedium)
            MultiSelectChipsRow(
                options = ObjectType.entries.toList(),
                selected = state.filter.types,
                label = { it.label },
                onToggle = actions.onToggleType
            )
            Text("Статус", style = MaterialTheme.typography.labelMedium)
            MultiSelectChipsRow(
                options = ObjectStatus.entries.toList(),
                selected = state.filter.statuses,
                label = { it.label },
                onToggle = actions.onToggleStatus
            )
            Text("Поточна потужність", style = MaterialTheme.typography.labelMedium)
            FilterChipsRow(
                options = PowerThreshold.entries.toList(),
                selected = state.filter.power,
                label = { it.label },
                onSelect = actions.onPowerChange
            )
            Text("Станція", style = MaterialTheme.typography.labelMedium)
            FilterChipsRow(
                options = listOf<WindFarmEntity?>(null) + state.farms,
                selected = state.farms.firstOrNull { it.id == state.filter.farmId },
                label = { it?.name ?: "Усі" },
                onSelect = { actions.onFarmChange(it?.id) }
            )
            if (state.filter.activeCount > 0 || query.isNotBlank()) {
                TextButton(onClick = actions.onResetFilters) { Text("Скинути всі фільтри") }
            }
        }
        if (state.sort.field == ObjectSort.DISTANCE && state.location.point == null) {
            Text(
                "Для сортування за відстанню потрібна геолокація",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}

// Картка об'єкта
// Звичайна картка показує головні параметри, а вибрана розгортається з деталями і діями
@Composable
private fun EnergyObjectCard(obj: EnergyObject, selected: Boolean, actions: MapActions) {
    val statusColor = statusUiColor(obj.status)
    Card(
        onClick = { actions.onCardClick(obj) },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        )
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(statusColor)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(obj.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(obj.type.label, obj.parentName ?: obj.region).joinToString("  "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        if (obj.type == ObjectType.MET_MAST) obj.windSpeed?.let { "${it.formatted(1)} м/с" } ?: "-"
                        else powerText(obj.currentKw),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(obj.status.label, style = MaterialTheme.typography.labelMedium, color = statusColor)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                listOfNotNull(
                    obj.windSpeed?.takeIf { obj.type != ObjectType.MET_MAST }?.let { "вітер ${it.formatted(1)} м/с" },
                    obj.ratedKw.takeIf { it > 0 }?.let { "встановлено ${powerText(it)}" },
                    obj.ratedKw.takeIf { it > 0 && obj.type != ObjectType.SUBSTATION }?.let { "навантаження ${obj.loadPercent.formatted(0)} %" },
                    obj.distanceKm?.let { "${it.formatted(0)} км від вас" }
                ).joinToString("  "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (selected) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Text(obj.description, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(4.dp))
                obj.expectedWind?.let { InfoRow("Прогноз вітру", "${it.formatted(1)} м/с") }
                InfoRow("Координати", "${obj.latitude.formatted(4)}, ${obj.longitude.formatted(4)}")
                InfoRow("Регіон", obj.region)
                if (obj.updatedAt > 0) InfoRow("Оновлено", obj.updatedAt.toDateTimeText())
                if (obj.isDemo) {
                    Text("Демо-об'єкт для показу різних типів і статусів", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    val turbineId = obj.turbineId
                    if (turbineId != null) {
                        FilledTonalButton(onClick = { actions.onOpenTurbine(turbineId) }) { Text("Журнал турбіни") }
                    }
                    if (obj.type == ObjectType.WIND_FARM && !obj.isDemo) {
                        FilledTonalButton(onClick = actions.onOpenForecast) { Text("Прогноз станції") }
                    }
                }
            }
        }
    }
}
