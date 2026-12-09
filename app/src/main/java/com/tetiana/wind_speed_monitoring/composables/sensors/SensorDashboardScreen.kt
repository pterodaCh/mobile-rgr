package com.tetiana.wind_speed_monitoring.composables.sensors

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tetiana.wind_speed_monitoring.auth.SessionManager
import com.tetiana.wind_speed_monitoring.domain.model.Permission
import com.tetiana.wind_speed_monitoring.components.*
import com.tetiana.wind_speed_monitoring.components.sensors.Sparkline
import com.tetiana.wind_speed_monitoring.sensors.model.SensorCategory
import com.tetiana.wind_speed_monitoring.sensors.model.SensorKind
import com.tetiana.wind_speed_monitoring.sensors.model.SensorSource
import com.tetiana.wind_speed_monitoring.sensors.model.SensorStatus
import com.tetiana.wind_speed_monitoring.viewmodel.*

//
//  Панель моніторингу сенсорів (практичне заняття 17).
//  1. Вгорі зведення: скільки сенсорів працює і скільки в тривозі.
//  2. Панель фільтрів: джерело, тип, стан, діапазон значень, сортування, вигляд.
//  3. Кнопка "Сенсори" відкриває вибір, які сенсори показувати.
//  4. Вигляд "Картки" показує сітку з міні графіками. Кількість колонок залежить від ширини.
//     Вигляд "Таблиця" показує компактні рядки.
//  5. Натискання на картку відкриває зміну порогу. Це доступно ролям з правом CONFIGURE_ALERTS.
//     Спостерігач бачить пороги, але не змінює їх
//
@Composable
fun SensorDashboardScreen(
    onNavigateBack: () -> Unit,
    viewModel: SensorDashboardViewModel = viewModel(factory = SensorDashboardViewModel.Factory)
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val thresholdEdit by viewModel.thresholdEdit.collectAsStateWithLifecycle()
    val accessDenied by viewModel.accessDenied.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var showPicker by rememberSaveable { mutableStateOf(false) }
    val canConfigure = SessionManager.can(Permission.CONFIGURE_ALERTS)

    FeatureMessagesEffect(viewModel.events, snackbarHostState)

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { innerPadding ->
        AdaptiveScreen(modifier = Modifier.padding(innerPadding)) { windowType ->
            val columns = when (windowType) {
                WindowType.Compact -> 1
                WindowType.Medium -> 2
                WindowType.Expanded -> 3
            }
            val isTable = state.filter.view == DashboardView.TABLE
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (isTable) 1 else columns),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    DashboardHeader(
                        state = state,
                        canConfigure = canConfigure,
                        onBack = onNavigateBack,
                        onToggleFilters = { showFilters = !showFilters },
                        onOpenPicker = { showPicker = true },
                        onStrongWindChange = viewModel::setStrongWind
                    )
                }
                if (showFilters) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        DashboardFilters(
                            filter = state.filter,
                            onSource = viewModel::onSourceChange,
                            onCategory = viewModel::onCategoryChange,
                            onStatus = viewModel::onStatusChange,
                            onRange = viewModel::onRangeChange,
                            onSort = viewModel::onSortChange,
                            onReset = viewModel::resetFilter
                        )
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    FilterChipsRow(
                        options = DashboardView.values().toList(),
                        selected = state.filter.view,
                        label = { it.label },
                        onSelect = viewModel::onViewChange
                    )
                }
                if (state.rows.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        EmptyView("Немає сенсорів для цих умов. Змініть фільтр або виберіть сенсори")
                    }
                } else if (isTable) {
                    item(span = { GridItemSpan(maxLineSpan) }) { SensorTableHeader() }
                    items(state.rows, key = { it.kind.name }) { row ->
                        SensorTableRow(row, canConfigure, onClick = { viewModel.openThresholdEditor(row.kind) })
                    }
                } else {
                    items(state.rows, key = { it.kind.name }) { row ->
                        SensorCard(row, canConfigure, onClick = { viewModel.openThresholdEditor(row.kind) })
                    }
                }
            }
        }
    }

    if (showPicker) {
        SensorPickerDialog(rows = state.allRows, onToggle = viewModel::setVisible, onDismiss = { showPicker = false })
    }
    thresholdEdit?.let { edit ->
        ThresholdDialog(
            edit = edit,
            onTextChange = viewModel::onThresholdTextChange,
            onSave = viewModel::saveThreshold,
            onReset = viewModel::resetThreshold,
            onDismiss = viewModel::dismissThresholdEditor
        )
    }
    AccessDeniedDialog(message = accessDenied, onDismiss = viewModel::dismissAccessDenied)
}

@Composable
private fun DashboardHeader(
    state: SensorDashboardState,
    canConfigure: Boolean,
    onBack: () -> Unit,
    onToggleFilters: () -> Unit,
    onOpenPicker: () -> Unit,
    onStrongWindChange: (Boolean) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ScreenTopBar(title = "Сенсори", subtitle = "Дані в реальному часі", onBack = onBack) {
            IconButton(onClick = onOpenPicker) { Icon(Icons.Filled.Visibility, "Вибрати сенсори") }
            IconButton(onClick = onToggleFilters) { Icon(Icons.Filled.Tune, "Фільтри") }
        }
        StatStrip(
            listOf(
                StatItem("працює", state.activeCount.toString()),
                StatItem("на екрані", state.rows.size.toString()),
                StatItem("тривог", state.alarmCount.toString())
            )
        )
        // Симуляція сильного вітру допомагає перевірити пороги і сповіщення.
        // Спостерігач не має права її вмикати, тому перемикач для нього прихований
        if (canConfigure) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Імітація сильного вітру", fontWeight = FontWeight.Medium)
                    Text(
                        "Підвищує вітер, струм і температуру генератора",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = state.strongWind, onCheckedChange = onStrongWindChange)
            }
        }
    }
}

@Composable
private fun DashboardFilters(
    filter: DashboardFilter,
    onSource: (SourceFilter) -> Unit,
    onCategory: (SensorCategory?) -> Unit,
    onStatus: (StatusFilter) -> Unit,
    onRange: (RangeFilter) -> Unit,
    onSort: (SensorSortOrder) -> Unit,
    onReset: () -> Unit
) {
    InfoCard {
        SectionLabel("Джерело")
        FilterChipsRow(SourceFilter.values().toList(), filter.source, { it.label }, onSource)
        SectionLabel("Тип")
        FilterChipsRow(listOf<SensorCategory?>(null) + SensorCategory.values(), filter.category, { it?.label ?: "Усі" }, onCategory)
        SectionLabel("Стан")
        FilterChipsRow(StatusFilter.values().toList(), filter.status, { it.label }, onStatus)
        SectionLabel("Діапазон значень")
        FilterChipsRow(RangeFilter.values().toList(), filter.range, { it.label }, onRange)
        SectionLabel("Сортування")
        FilterChipsRow(SensorSortOrder.values().toList(), filter.sort, { it.label }, onSort)
        TextButton(onClick = onReset) { Text("Скинути фільтри") }
    }
}

// Колір стану сенсора
@Composable
fun statusColor(status: SensorStatus): Color = when (status) {
    SensorStatus.NORMAL -> MaterialTheme.colorScheme.primary
    SensorStatus.ALARM -> MaterialTheme.colorScheme.error
    SensorStatus.INVALID -> MaterialTheme.colorScheme.tertiary
    SensorStatus.UNAVAILABLE, SensorStatus.WAITING -> MaterialTheme.colorScheme.outline
}

fun valueText(row: SensorRow): String {
    val sample = row.sample ?: return "—"
    if (!sample.isValid) return "збій"
    return "${sample.value} ${row.kind.unit}"
}

@Composable
private fun SensorCard(row: SensorRow, canConfigure: Boolean, onClick: () -> Unit) {
    val color = statusColor(row.status)
    val clickable = canConfigure && row.kind.hasThreshold
    Card(
        modifier = Modifier.fillMaxWidth().then(if (clickable) Modifier.clickable(onClick = onClick) else Modifier),
        colors = CardDefaults.cardColors(
            containerColor = if (row.status == SensorStatus.ALARM) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f)
            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        )
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(color)
                Spacer(Modifier.width(8.dp))
                Text(row.kind.label, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                BadgeLabel(row.kind.source.label)
            }
            Spacer(Modifier.height(8.dp))
            Text(valueText(row), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = color)
            Text(
                row.status.label + (row.threshold?.let { " · поріг ${if (row.kind.alarmAbove) ">" else "<"} $it ${row.kind.unit}" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (row.available) {
                Spacer(Modifier.height(8.dp))
                Sparkline(row.history, MaterialTheme.colorScheme.primary, threshold = row.threshold, alarm = row.status == SensorStatus.ALARM)
            } else {
                Text("Цей телефон не має такого датчика", style = MaterialTheme.typography.bodySmall)
            }
            Text(row.kind.description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SensorTableHeader() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        Text("Сенсор", Modifier.weight(1.6f), style = MaterialTheme.typography.labelMedium)
        Text("Значення", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
        Text("Поріг", Modifier.weight(0.8f), style = MaterialTheme.typography.labelMedium)
        Text("Стан", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun SensorTableRow(row: SensorRow, canConfigure: Boolean, onClick: () -> Unit) {
    val color = statusColor(row.status)
    val clickable = canConfigure && row.kind.hasThreshold
    Column(Modifier.fillMaxWidth().then(if (clickable) Modifier.clickable(onClick = onClick) else Modifier)) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1.6f), verticalAlignment = Alignment.CenterVertically) {
                StatusDot(color)
                Spacer(Modifier.width(6.dp))
                Text(row.kind.shortLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(valueText(row), Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = color)
            Text(row.threshold?.toString() ?: "—", Modifier.weight(0.8f))
            Text(row.status.label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

// Вибір сенсорів для показу. Недоступні сенсори теж можна показати, щоб бачити, чого бракує
@Composable
private fun SensorPickerDialog(rows: List<SensorRow>, onToggle: (SensorKind, Boolean) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Які сенсори показувати") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SensorSource.values().forEach { source ->
                    Text(source.label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    rows.filter { it.kind.source == source }.forEach { row ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = row.visible, onCheckedChange = { onToggle(row.kind, it) })
                            Text(row.kind.label + if (!row.available) " (немає)" else "")
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Готово") } }
    )
}

@Composable
private fun ThresholdDialog(
    edit: ThresholdEditState,
    onTextChange: (String) -> Unit,
    onSave: () -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    val kind = edit.kind
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Поріг: ${kind.label}") },
        text = {
            Column {
                Text(
                    if (kind.alarmAbove) "Тривога, коли значення більше за поріг" else "Тривога, коли значення менше за поріг",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = edit.text,
                    onValueChange = onTextChange,
                    label = { Text("Поріг, ${kind.unit}") },
                    isError = edit.error != null,
                    supportingText = { Text(edit.error ?: "Стандартно ${kind.defaultThreshold} ${kind.unit}") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )
            }
        },
        confirmButton = { TextButton(onClick = onSave) { Text("Зберегти") } },
        dismissButton = {
            Row {
                TextButton(onClick = onReset) { Text("Стандартний") }
                TextButton(onClick = onDismiss) { Text("Скасувати") }
            }
        }
    )
}
