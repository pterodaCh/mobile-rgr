package com.tetiana.wind_speed_monitoring.composables.sensors

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddChart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tetiana.wind_speed_monitoring.auth.SessionManager
import com.tetiana.wind_speed_monitoring.domain.model.Permission
import com.tetiana.wind_speed_monitoring.components.*
import com.tetiana.wind_speed_monitoring.components.charts.CategoryBarChart
import com.tetiana.wind_speed_monitoring.components.charts.EnergyTimeChart
import com.tetiana.wind_speed_monitoring.domain.logic.ChartInterval
import com.tetiana.wind_speed_monitoring.domain.logic.CompareBy
import com.tetiana.wind_speed_monitoring.domain.logic.EnergyBucket
import com.tetiana.wind_speed_monitoring.viewmodel.ChartMode
import com.tetiana.wind_speed_monitoring.viewmodel.EnergyChartsState
import com.tetiana.wind_speed_monitoring.viewmodel.EnergyChartsViewModel

//
//  Екран графіків енергії (практичне заняття 19).
//  1. Перемикачі інтервалу (24 год, 3 дні, 7 днів) і режиму (лінія, стовпці, обидва).
//  2. Головний графік показує стовпчики і лінію одного набору даних з масштабуванням.
//  3. Під графіком додаткові показники: усього, середнє, пік, мінімум.
//  4. Другий графік порівнює станції або турбіни.
//  Обраний стовпчик показується і в підказці на графіку, і в картці під ним.
//  На широкому екрані графіки стоять поруч
//
@Composable
fun EnergyChartsScreen(
    onNavigateBack: () -> Unit,
    viewModel: EnergyChartsViewModel = viewModel(factory = EnergyChartsViewModel.Factory)
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val generating by viewModel.isGenerating.collectAsStateWithLifecycle()
    val accessDenied by viewModel.accessDenied.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var selected by remember { mutableStateOf<EnergyBucket?>(null) }
    val canAdd = SessionManager.can(Permission.EDIT_MEASUREMENTS)

    FeatureMessagesEffect(viewModel.events, snackbarHostState)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            // Кнопка додавання даних видна лише ролям з дозволом EDIT_MEASUREMENTS
            if (canAdd) {
                ExtendedFloatingActionButton(
                    onClick = viewModel::addSimulatedHour,
                    icon = { Icon(Icons.Filled.AddChart, null) },
                    text = { Text(if (generating) "Додаємо..." else "Додати годину") }
                )
            }
        }
    ) { innerPadding ->
        AdaptiveScreen(modifier = Modifier.padding(innerPadding)) { windowType ->
            val timeChart: @Composable () -> Unit = {
                TimeChartCard(state, selected, onSelect = { selected = it })
            }
            val compareChart: @Composable () -> Unit = {
                CompareCard(state, viewModel::onCompareChange)
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ScreenTopBar(title = "Графіки енергії", subtitle = "Генерація всіх турбін", onBack = onNavigateBack)
                        FilterChipsRow(ChartInterval.values().toList(), state.selection.interval, { it.label }, viewModel::onIntervalChange)
                        FilterChipsRow(ChartMode.values().toList(), state.selection.mode, { it.label }, viewModel::onModeChange)
                        StatStrip(
                            listOf(
                                StatItem("усього, кВт·год", state.stats.totalKwh.toInt().toString()),
                                StatItem("середнє", state.stats.averageKwh.toString()),
                                StatItem("пік", state.stats.peakKwh.toString()),
                                StatItem("мінімум", state.stats.minKwh.toString())
                            )
                        )
                    }
                }
                when {
                    state.isLoading -> item { LoadingView(Modifier.height(200.dp)) }
                    state.isEmpty -> item { EmptyView("Немає вимірювань за цей інтервал. Додайте дані") }
                    windowType == WindowType.Compact -> {
                        item { timeChart() }
                        item { compareChart() }
                    }
                    else -> item {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.weight(1.4f)) { timeChart() }
                            Box(Modifier.weight(1f)) { compareChart() }
                        }
                    }
                }
            }
        }
    }
    AccessDeniedDialog(message = accessDenied, onDismiss = viewModel::dismissAccessDenied)
}

@Composable
private fun TimeChartCard(state: EnergyChartsState, selected: EnergyBucket?, onSelect: (EnergyBucket?) -> Unit) {
    InfoCard {
        SectionTitle("Генерація за ${state.selection.interval.label}")
        Text(
            "Стовпчик це ${state.selection.interval.bucketHours} год. Щипок або подвійний дотик змінює масштаб",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        EnergyTimeChart(
            buckets = state.buckets,
            movingAverage = state.movingAverage,
            stats = state.stats,
            showBars = state.selection.mode != ChartMode.LINE,
            showLine = state.selection.mode != ChartMode.BARS,
            onSelect = onSelect
        )
        state.stats.peakTime?.let {
            Text("Пік генерації: ${it.toDateTimeText()}", style = MaterialTheme.typography.bodySmall)
        }
        Text("Середній вітер: ${state.stats.avgWind} м/с", style = MaterialTheme.typography.bodySmall)
        selected?.let { b ->
            Spacer(Modifier.height(8.dp))
            Text("Обрано: ${b.startTime.toDateTimeText()}", fontWeight = FontWeight.SemiBold)
            InfoRow("Енергія", "${b.energyKwh} кВт·год")
            InfoRow("Середній вітер", "${b.avgWind} м/с")
            InfoRow("Вимірювань", b.measurementCount.toString())
        }
    }
}

@Composable
private fun CompareCard(state: EnergyChartsState, onCompare: (CompareBy) -> Unit) {
    InfoCard {
        SectionTitle("Порівняння")
        FilterChipsRow(CompareBy.values().toList(), state.selection.compareBy, { it.label }, onCompare)
        Spacer(Modifier.height(8.dp))
        CategoryBarChart(state.categories)
        state.categories.forEach { c ->
            InfoRow(c.name, "${c.energyKwh} кВт·год · ${c.sharePercent}%")
        }
    }
}
