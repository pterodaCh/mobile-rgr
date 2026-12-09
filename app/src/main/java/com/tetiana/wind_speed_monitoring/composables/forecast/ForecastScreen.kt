package com.tetiana.wind_speed_monitoring.composables.forecast

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tetiana.wind_speed_monitoring.auth.SessionManager
import com.tetiana.wind_speed_monitoring.components.*
import com.tetiana.wind_speed_monitoring.composables.energy.statusColor
import com.tetiana.wind_speed_monitoring.domain.logic.WindForecastCalculator
import com.tetiana.wind_speed_monitoring.domain.model.DataOrigin
import com.tetiana.wind_speed_monitoring.domain.model.DataSourceMode
import com.tetiana.wind_speed_monitoring.domain.model.FarmForecastReport
import com.tetiana.wind_speed_monitoring.domain.model.ForecastHorizon
import com.tetiana.wind_speed_monitoring.domain.model.ForecastPointAnalysis
import com.tetiana.wind_speed_monitoring.domain.model.ForecastSort
import com.tetiana.wind_speed_monitoring.domain.model.MeasurementStatus
import com.tetiana.wind_speed_monitoring.domain.model.Permission
import com.tetiana.wind_speed_monitoring.domain.model.TurbineForecast
import com.tetiana.wind_speed_monitoring.domain.model.WeatherResult
import com.tetiana.wind_speed_monitoring.viewmodel.FarmLoadState
import com.tetiana.wind_speed_monitoring.viewmodel.FarmOverview
import com.tetiana.wind_speed_monitoring.viewmodel.ForecastUiState
import com.tetiana.wind_speed_monitoring.viewmodel.ForecastViewModel
import com.tetiana.wind_speed_monitoring.viewmodel.SelectedForecast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Усі дії екрана зібрані в один об'єкт
data class ForecastActions(
    val onBack: () -> Unit,
    val onRefresh: () -> Unit,
    val onRetry: () -> Unit,
    val onModeChange: (DataSourceMode) -> Unit,
    val onSelectFarm: (Long) -> Unit,
    val onHorizonChange: (ForecastHorizon) -> Unit,
    val onStatusChange: (MeasurementStatus?) -> Unit,
    val onSortChange: (ForecastSort) -> Unit,
    val onImport: () -> Unit
)

// Що дозволено поточній ролі
data class ForecastPermissions(val canRefresh: Boolean, val canImport: Boolean)

// Екран прогнозу вітру та генерації за даними погодного API
// Станції показані горизонтальною стрічкою карток
// Окрема картка показує поточні умови з вкладених об'єктів JSON
// Далі йдуть зведені показники і рейтинг турбін
// А внизу список точок прогнозу з фільтрами та сортуванням
// На вузькому екрані все в одній колонці, на широкому огляд ліворуч, а прогноз праворуч
@Composable
fun ForecastScreen(
    onNavigateBack: () -> Unit,
    viewModel: ForecastViewModel = viewModel(factory = ForecastViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val dialogError by viewModel.dialogError.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            snackbarHostState.showUiMessage(message, onRetry = { viewModel.refreshAll() })
        }
    }

    // Екран читає роль із SessionManager і перебудовується, коли вона змінюється
    val permissions = ForecastPermissions(
        canRefresh = SessionManager.can(Permission.REFRESH_FORECAST),
        canImport = SessionManager.can(Permission.IMPORT_FORECAST)
    )
    val actions = ForecastActions(
        onBack = onNavigateBack,
        onRefresh = viewModel::forceRefresh,
        onRetry = { viewModel.refreshAll() },
        onModeChange = viewModel::onModeChange,
        onSelectFarm = viewModel::selectFarm,
        onHorizonChange = viewModel::onHorizonChange,
        onStatusChange = viewModel::onStatusFilterChange,
        onSortChange = viewModel::onSortChange,
        onImport = viewModel::importCurrentWind
    )

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { innerPadding ->
        AdaptiveScreen(modifier = Modifier.padding(innerPadding)) { windowType ->
            when {
                state.isInitializing -> LoadingView(message = "Підготовка даних станцій")
                windowType == WindowType.Compact -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    forecastHeader(state, permissions, actions)
                    overviewSection(state, actions)
                    selectedDetails(state.selected, permissions, actions)
                    forecastPoints(state, actions)
                }
                else -> Row(Modifier.fillMaxSize()) {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        forecastHeader(state, permissions, actions)
                        overviewSection(state, actions)
                        selectedDetails(state.selected, permissions, actions)
                    }
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        forecastPoints(state, actions)
                    }
                }
            }
        }
    }

    dialogError?.let { error -> ErrorDialog(error = error, onDismiss = viewModel::dismissDialog) }
}

// Шапка із заголовком, станом мережі та вибором джерела даних

private fun LazyListScope.forecastHeader(state: ForecastUiState, permissions: ForecastPermissions, actions: ForecastActions) {
    item {
        ScreenTopBar(
            title = "Прогноз вітру",
            subtitle = "REST API  ${if (state.hasApiKey) "OpenWeatherMap + Open-Meteo" else "Open-Meteo"}",
            onBack = actions.onBack
        ) {
            if (state.isRefreshing) {
                CircularProgressIndicator(Modifier.size(24.dp).padding(end = 4.dp), strokeWidth = 2.dp)
            } else if (permissions.canRefresh) {
                IconButton(onClick = actions.onRefresh) { Icon(Icons.Filled.Refresh, "Оновити з API") }
            }
        }
    }
    item { ConnectivityBanner(isOnline = state.isOnline) }
    item { RetryBanner(info = state.retryInfo) }
    if (!state.hasApiKey) {
        item {
            NoticeBanner(
                text = "Ключ OpenWeatherMap не задано у файлі секретів, тому дані надає резервне API Open-Meteo",
                icon = Icons.Filled.Info
            )
        }
    }
    item {
        Column {
            SectionLabel("Джерело даних (Repository)")
            FilterChipsRow(
                options = DataSourceMode.entries.toList(),
                selected = state.filters.mode,
                label = { it.label },
                onSelect = actions.onModeChange
            )
            Text(
                state.filters.mode.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

// Огляд станцій

private fun LazyListScope.overviewSection(state: ForecastUiState, actions: ForecastActions) {
    item { SectionLabel("Станції  прогноз на 24 год") }
    item {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(state.overview, key = { it.farm.id }) { overview ->
                FarmOverviewCard(
                    overview = overview,
                    selected = overview.farm.id == state.selected?.farm?.id,
                    onClick = { actions.onSelectFarm(overview.farm.id) }
                )
            }
        }
    }
}

@Composable
fun FarmOverviewCard(overview: FarmOverview, selected: Boolean, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.width(230.dp),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        )
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                overview.farm.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(overview.farm.region, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            when (val s = overview.state) {
                FarmLoadState.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 12.dp))
                is FarmLoadState.Failed -> Text(
                    s.error.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
                is FarmLoadState.Loaded -> {
                    val report = overview.report24h
                    Text(
                        "${report?.current?.hubWindSpeed?.formatted(1) ?: "-"} м/с",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        "≈ ${energyText(report?.totalEnergyKwh ?: 0.0)} за 24 год",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    OriginLabel(s.result)
                }
            }
        }
    }
}

// Підпис про те, звідки взяті дані і чи вони не застаріли
@Composable
fun OriginLabel(result: WeatherResult) {
    val text = buildString {
        append(result.weather.source.label)
        append("  ")
        append(result.origin.label)
        if (result.isStale) append("  застарілі")
    }
    val color = when {
        result.isStale || result.warning != null -> MaterialTheme.colorScheme.error
        result.origin == DataOrigin.NETWORK -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(text, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 2)
}

// Деталі обраної станції

private fun LazyListScope.selectedDetails(selected: SelectedForecast?, permissions: ForecastPermissions, actions: ForecastActions) {
    if (selected == null) return
    item { SectionLabel(selected.farm.name) }
    when (val s = selected.state) {
        FarmLoadState.Loading -> item { LoadingView(Modifier.height(160.dp), message = "Запит до погодного API") }
        is FarmLoadState.Failed -> item { AppErrorView(error = s.error, onRetry = actions.onRetry) }
        is FarmLoadState.Loaded -> {
            val report = selected.report ?: return
            item { CurrentConditionsCard(s.result, report) }
            item { DataProvenance(s.result) }
            item {
                StatStrip(
                    listOf(
                        StatItem("енергія  ${report.horizon.label}", energyText(report.totalEnergyKwh)),
                        StatItem("КВВП", "${report.capacityFactorPercent.formatted(0)} %"),
                        StatItem("пік", powerText(report.peakPowerKw))
                    )
                )
            }
            if (report.hasStormRisk) item { StormAlert(report) }
            if (report.points.isEmpty()) {
                item {
                    NoticeBanner(
                        text = "Прогноз застарів, у вибраному горизонті немає точок, оновіть дані з мережі",
                        icon = Icons.Filled.History,
                        tone = BannerTone.Warning
                    )
                }
            }
            item { TurbineForecastCard(report.turbines) }
            item {
                if (permissions.canImport) {
                    SecondaryActionButton(
                        text = "Записати поточний вітер у журнали турбін",
                        onClick = actions.onImport
                    )
                } else {
                    PermissionHint("Імпорт даних API в журнали доступний оператору та адміністратору")
                }
            }
        }
    }
}

@Composable
fun CurrentConditionsCard(result: WeatherResult, report: FarmForecastReport) {
    val current = report.current
    val point = current.point
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Зараз на висоті маточини", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    "${current.hubWindSpeed.formatted(1)} м/с",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    if (current.hubWindMeasured) "виміряно на ${WindForecastCalculator.HUB_HEIGHT_M.toInt()} м"
                    else "екстраполяція з 10 м (закон зсуву вітру)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(statusColor(current.status))
                    Spacer(Modifier.width(6.dp))
                    Text(current.status.label, style = MaterialTheme.typography.titleSmall)
                }
                Text(powerText(current.farmPowerKw), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("потужність станції", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)
        point.description?.let { InfoRow("Погода", it) }
        InfoRow("Вітер на 10 м", "${point.windSpeed10m.formatted(1)} м/с")
        InfoRow("Пориви", point.windGust?.let { "${it.formatted(1)} м/с" } ?: "-")
        InfoRow("Напрямок", "${WindForecastCalculator.compassDirection(point.windDirectionDeg)} (${point.windDirectionDeg ?: "-"}°)")
        InfoRow("Температура", "${point.temperatureC.formatted(1)} °C")
        InfoRow("Тиск", "${point.pressureHpa.formatted(0)} гПа")
        InfoRow("Густина повітря", "${current.airDensity.formatted(3)} кг/м³")
        point.humidityPercent?.let { InfoRow("Вологість", "$it %") }
        InfoRow("Встановлена потужність", powerText(report.installedKw))
        InfoRow("Оновлено", result.weather.fetchedAt.toDateTimeText())
    }
}

// Звідки взяті дані, чи використано резервне джерело і скільки точок відкинула перевірка
@Composable
fun DataProvenance(result: WeatherResult) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OriginLabel(result)
        result.warning?.let { warning ->
            NoticeBanner(
                text = "${warning.title}, показано збережений прогноз",
                icon = iconFor(warning.kind),
                tone = BannerTone.Error
            )
        }
        result.weather.fallbackReason?.let { reason ->
            NoticeBanner(text = "Використано резервне джерело Open-Meteo: $reason", icon = Icons.Filled.CloudDownload, tone = BannerTone.Warning)
        }
        if (result.weather.droppedPoints > 0) {
            NoticeBanner(
                text = "Валідація відкинула ${result.weather.droppedPoints} некоректних точок прогнозу",
                icon = Icons.Filled.Info
            )
        }
    }
}

@Composable
fun StormAlert(report: FarmForecastReport) {
    val text = buildString {
        append("Штормове попередження: ")
        if (report.stormHours > 0) {
            append("${report.stormHours.formatted(0)} год з вітром > 25 м/с (аварійне гальмування)")
            report.firstStormAt?.let { append(", початок ${it.toDateTimeText()}") }
        } else {
            append("пориви до ${report.maxGust?.formatted(1)} м/с")
        }
    }
    NoticeBanner(text = text, icon = Icons.Filled.Warning, tone = BannerTone.Error)
}

// Рейтинг турбін за прогнозованим виробітком
@Composable
fun TurbineForecastCard(turbines: List<TurbineForecast>) {
    OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("Прогноз по турбінах", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            if (turbines.isEmpty()) {
                Text("На станції немає турбін", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val maxEnergy = turbines.maxOfOrNull { it.energyKwh }?.takeIf { it > 0 } ?: 1.0
            turbines.forEach { t ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(t.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(64.dp))
                    LinearProgressIndicator(
                        progress = { (t.energyKwh / maxEnergy).toFloat() },
                        modifier = Modifier.weight(1f).height(6.dp),
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(horizontalAlignment = Alignment.End, modifier = Modifier.widthIn(min = 96.dp)) {
                        Text(energyText(t.energyKwh), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        Text("КВВП ${t.capacityFactorPercent.formatted(0)} %", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

// Точки прогнозу з фільтрами

private fun LazyListScope.forecastPoints(state: ForecastUiState, actions: ForecastActions) {
    val selected = state.selected ?: return
    if (selected.state !is FarmLoadState.Loaded) return
    val f = state.filters

    item {
        Column {
            SectionLabel("Прогноз по інтервалах  ${selected.visiblePoints.size}")
            FilterChipsRow(
                options = ForecastHorizon.entries.toList(),
                selected = f.horizon,
                label = { it.label },
                onSelect = actions.onHorizonChange
            )
            CollapsibleFilters(
                activeCount = if (f.status != null) 1 else 0,
                trailing = {
                    SortDropdown(
                        options = ForecastSort.entries.toList(),
                        selected = f.sort,
                        label = { it.label },
                        onSelect = actions.onSortChange
                    )
                }
            ) {
                FilterChipsRow(
                    options = listOf<MeasurementStatus?>(null) + MeasurementStatus.entries,
                    selected = f.status,
                    label = { it?.label ?: "Усі стани" },
                    onSelect = actions.onStatusChange
                )
            }
        }
    }
    if (selected.visiblePoints.isEmpty()) {
        item { EmptyView("Немає інтервалів за обраними фільтрами", Modifier.fillMaxWidth()) }
    } else {
        items(selected.visiblePoints, key = { it.point.timestamp }) { analysis -> ForecastPointRow(analysis) }
    }
}

@Composable
fun ForecastPointRow(analysis: ForecastPointAnalysis) {
    val p = analysis.point
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusDot(statusColor(analysis.status))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "${analysis.hubWindSpeed.formatted(1)} м/с  ${powerText(analysis.farmPowerKw)}",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    "${p.timestamp.toForecastTime()}  ${analysis.status.label}  10 м: ${p.windSpeed10m.formatted(1)} м/с" +
                        (p.windGust?.let { "  пориви ${it.formatted(0)}" } ?: "") +
                        "  ${p.temperatureC.formatted(0)} °C",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    }
}

// Форматування

fun powerText(kw: Double): String =
    if (kw >= 1000) "${(kw / 1000).formatted(2)} МВт" else "${kw.formatted(0)} кВт"

private fun Long.toForecastTime(): String =
    SimpleDateFormat("EE dd.MM HH:mm", Locale.getDefault()).format(Date(this))
