package com.tetiana.wind_speed_monitoring.composables.telemetry

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tetiana.wind_speed_monitoring.auth.SessionManager
import com.tetiana.wind_speed_monitoring.components.*
import com.tetiana.wind_speed_monitoring.composables.forecast.powerText
import com.tetiana.wind_speed_monitoring.data.local.entity.WindFarmEntity
import com.tetiana.wind_speed_monitoring.data.telemetry.TelemetryLogEntry
import com.tetiana.wind_speed_monitoring.domain.logic.WindForecastCalculator
import com.tetiana.wind_speed_monitoring.domain.model.FleetTelemetry
import com.tetiana.wind_speed_monitoring.domain.model.MeasurementStatus
import com.tetiana.wind_speed_monitoring.domain.model.Permission
import com.tetiana.wind_speed_monitoring.domain.model.SensorLink
import com.tetiana.wind_speed_monitoring.domain.model.TurbineTelemetry
import com.tetiana.wind_speed_monitoring.viewmodel.LiveTelemetryUiState
import com.tetiana.wind_speed_monitoring.viewmodel.LiveTelemetryViewModel
import com.tetiana.wind_speed_monitoring.viewmodel.TelemetrySort
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Дії екрана одним об'єктом
data class TelemetryActions(
    val onBack: () -> Unit,
    val onTogglePause: () -> Unit,
    val onFarmChange: (Long?) -> Unit,
    val onOnlyProblems: (Boolean) -> Unit,
    val onSortChange: (TelemetrySort) -> Unit,
    val onShortFault: (TurbineTelemetry) -> Unit,
    val onLinkLoss: (TurbineTelemetry) -> Unit,
    val onReconnect: (TurbineTelemetry) -> Unit,
    val canControl: Boolean
)

// Екран живої телеметрії турбін
// Значення оновлюються щосекунди з гарячих потоків, а збій датчика видно як перепідключення
// з номером спроби, після чого показання повертаються самі
// На вузькому екрані все в одній колонці, на широкому журнал подій стоїть праворуч
@Composable
fun LiveTelemetryScreen(
    onNavigateBack: () -> Unit,
    viewModel: LiveTelemetryViewModel = viewModel(factory = LiveTelemetryViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    val actions = TelemetryActions(
        onBack = onNavigateBack,
        onTogglePause = viewModel::togglePause,
        onFarmChange = viewModel::onFarmFilterChange,
        onOnlyProblems = viewModel::onOnlyProblemsChange,
        onSortChange = viewModel::onSortChange,
        onShortFault = viewModel::injectShortFault,
        onLinkLoss = viewModel::injectLinkLoss,
        onReconnect = viewModel::reconnect,
        canControl = SessionManager.can(Permission.POLL_SENSORS)
    )

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { innerPadding ->
        AdaptiveScreen(modifier = Modifier.padding(innerPadding)) { windowType ->
            val padding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp)
            if (windowType == WindowType.Compact) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    telemetryHeader(state, actions)
                    turbineList(state, actions)
                    eventLog(state.log)
                }
            } else {
                Row(Modifier.fillMaxSize()) {
                    LazyColumn(Modifier.weight(1.4f).fillMaxHeight(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        telemetryHeader(state, actions)
                        turbineList(state, actions)
                    }
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        eventLog(state.log)
                    }
                }
            }
        }
    }
}

// Шапка з підсумками парку, прогнозною моделлю і фільтрами

private fun LazyListScope.telemetryHeader(state: LiveTelemetryUiState, actions: TelemetryActions) {
    val fleet = state.fleet
    item {
        ScreenTopBar(
            title = "Телеметрія наживо",
            subtitle = "Датчики турбін і прогнозна модель",
            onBack = actions.onBack
        ) {
            FilledTonalIconButton(onClick = actions.onTogglePause) {
                Icon(
                    if (fleet.isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                    if (fleet.isPaused) "Відновити збір" else "Призупинити збір"
                )
            }
        }
    }
    item { FleetSummaryCard(fleet) }
    item { ModelCard(fleet, state.farms) }
    item {
        Column {
            SectionLabel("Турбіни  ${state.visible.size}")
            FilterChipsRow(
                options = listOf<WindFarmEntity?>(null) + state.farms,
                selected = state.farms.firstOrNull { it.id == state.filter.farmId },
                label = { it?.name ?: "Усі станції" },
                onSelect = { actions.onFarmChange(it?.id) }
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = state.filter.onlyProblems,
                    onClick = { actions.onOnlyProblems(!state.filter.onlyProblems) },
                    label = { Text("Лише проблемні") }
                )
                Spacer(Modifier.weight(1f))
                SortDropdown(
                    options = TelemetrySort.entries.toList(),
                    selected = state.filter.sort,
                    label = { it.label },
                    onSelect = actions.onSortChange
                )
            }
        }
    }
}

@Composable
fun FleetSummaryCard(fleet: FleetTelemetry) {
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Потужність парку зараз", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    powerText(fleet.totalPowerKw),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    "${fleet.loadPercent.formatted(0)} % від встановлених ${powerText(fleet.installedKw)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (fleet.isPaused) BadgeLabel("Пауза") else BadgeLabel("Наживо")
        }
        Spacer(Modifier.height(12.dp))
        StatStrip(
            listOf(
                StatItem("на зв'язку", "${fleet.onlineCount} з ${fleet.turbines.size}"),
                StatItem("перепідключень", fleet.reconnects.toString()),
                StatItem("відсіяно збоїв", fleet.filteredGlitches.toString())
            )
        )
    }
}

// Що очікує прогнозна модель для кожної станції
@Composable
fun ModelCard(fleet: FleetTelemetry, farms: List<WindFarmEntity>) {
    OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("Прогнозна модель", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            if (fleet.models.isEmpty()) {
                Text("Модель запускається", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            farms.forEach { farm ->
                fleet.models[farm.id]?.let { model ->
                    InfoRow(farm.name, "${model.expectedWind.formatted(1)} м/с")
                    Text(model.source.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

// Картки турбін

private fun LazyListScope.turbineList(state: LiveTelemetryUiState, actions: TelemetryActions) {
    if (state.visible.isEmpty()) {
        item {
            EmptyView(
                if (state.fleet.turbines.isEmpty()) "Датчики підключаються" else "Немає турбін за обраними фільтрами",
                Modifier.fillMaxWidth()
            )
        }
    } else {
        items(state.visible, key = { it.turbineId }) { turbine -> TurbineTelemetryCard(turbine, actions) }
    }
}

@Composable
fun linkColor(link: SensorLink): Color = when (link) {
    SensorLink.ONLINE -> MaterialTheme.colorScheme.primary
    SensorLink.RECONNECTING -> MaterialTheme.colorScheme.tertiary
    SensorLink.OFFLINE -> MaterialTheme.colorScheme.error
}

@Composable
fun TurbineTelemetryCard(turbine: TurbineTelemetry, actions: TelemetryActions) {
    val linkText = when (turbine.link) {
        SensorLink.RECONNECTING -> "Перепідключення, спроба ${turbine.retryAttempt}"
        else -> turbine.link.label
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(linkColor(turbine.link))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(turbine.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(linkText, style = MaterialTheme.typography.bodySmall, color = linkColor(turbine.link))
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        if (turbine.hasData) "${turbine.windSpeed.formatted(1)} м/с" else "немає даних",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(powerText(turbine.powerKw), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (turbine.history.size > 1) {
                Spacer(Modifier.height(8.dp))
                Sparkline(values = turbine.history, guide = turbine.expectedWind)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                listOfNotNull(
                    "середнє ${turbine.averageWind.formatted(1)} м/с",
                    turbine.expectedWind?.let { "прогноз ${it.formatted(1)} м/с" },
                    turbine.deviation?.let { "відхилення ${if (it >= 0) "+" else ""}${it.formatted(1)}" },
                    "напрямок ${WindForecastCalculator.compassDirection(turbine.directionDeg)}",
                    statusText(turbine.status)
                ).joinToString("  "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (actions.canControl) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (turbine.link == SensorLink.OFFLINE) {
                        FilledTonalButton(onClick = { actions.onReconnect(turbine) }) { Text("Перепідключити") }
                    } else {
                        OutlinedButton(onClick = { actions.onShortFault(turbine) }) { Text("Короткий збій") }
                        OutlinedButton(onClick = { actions.onLinkLoss(turbine) }) { Text("Обрив зв'язку") }
                    }
                }
            }
        }
    }
}

private fun statusText(status: MeasurementStatus): String = status.label.lowercase()

// Журнал подій з гарячого потоку

private fun LazyListScope.eventLog(entries: List<TelemetryLogEntry>) {
    item { SectionLabel("Журнал подій") }
    if (entries.isEmpty()) {
        item { Text("Подій поки немає", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    } else {
        items(entries) { entry -> LogRow(entry) }
    }
}

@Composable
private fun LogRow(entry: TelemetryLogEntry) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        Text(
            SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(entry.timestamp)),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.width(64.dp)
        )
        Text(
            entry.text,
            style = MaterialTheme.typography.bodySmall,
            color = if (entry.isWarning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        )
    }
}
