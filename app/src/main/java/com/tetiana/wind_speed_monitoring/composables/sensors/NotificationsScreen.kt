package com.tetiana.wind_speed_monitoring.composables.sensors

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tetiana.wind_speed_monitoring.components.*
import com.tetiana.wind_speed_monitoring.notifications.NotificationCategory
import com.tetiana.wind_speed_monitoring.notifications.ScheduledNotification
import com.tetiana.wind_speed_monitoring.sensors.alerts.AlertStatus
import com.tetiana.wind_speed_monitoring.sensors.alerts.SensorAlert
import com.tetiana.wind_speed_monitoring.sensors.model.SensorKind
import com.tetiana.wind_speed_monitoring.viewmodel.AlertFilter
import com.tetiana.wind_speed_monitoring.viewmodel.NotificationsState
import com.tetiana.wind_speed_monitoring.viewmodel.NotificationsViewModel
import com.tetiana.wind_speed_monitoring.viewmodel.ReminderOption

//
//  Екран сповіщень (практичне заняття 18).
//  1. Дозвіл. На Android 13+ просимо POST_NOTIFICATIONS через ActivityResult.
//     Після повернення з налаштувань статус оновлюється в ON_RESUME.
//  2. Категорії. Кожна категорія це канал з власним пріоритетом і звуком.
//     Перемикач вмикає або вимикає категорію, кнопка "Тест" показує приклад.
//  3. Таймер і нагадування плануються через WorkManager.
//  4. Тривоги. Список синхронізований зі шторкою сповіщень в обидва боки
//
@Composable
fun NotificationsScreen(
    onNavigateBack: () -> Unit,
    viewModel: NotificationsViewModel = viewModel(factory = NotificationsViewModel.Factory)
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    FeatureMessagesEffect(viewModel.events, snackbarHostState)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshPermission() }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.refreshPermission()
    }
    val requestPermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val openSystemSettings: () -> Unit = {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}"))
        }
        context.startActivity(intent)
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { innerPadding ->
        AdaptiveScreen(modifier = Modifier.padding(innerPadding)) { windowType ->
            val settingsPane: @Composable () -> Unit = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ScreenTopBar(title = "Сповіщення", subtitle = "Канали, нагадування і тривоги", onBack = onNavigateBack)
                    PermissionCard(state, requestPermission, openSystemSettings)
                    LiveCard(state)
                    CategoriesCard(state, viewModel::setCategoryEnabled, viewModel::sendTest)
                    ScheduleCard(state, viewModel::schedule, viewModel::cancelScheduled, viewModel::setBackgroundCheck)
                }
            }
            if (windowType == WindowType.Compact) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item { settingsPane() }
                    alertsSection(state, viewModel::onAlertFilterChange, viewModel::acknowledge, viewModel::snooze, viewModel::clearResolved)
                }
            } else {
                Row(Modifier.fillMaxSize()) {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        contentPadding = PaddingValues(16.dp)
                    ) { item { settingsPane() } }
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        alertsSection(state, viewModel::onAlertFilterChange, viewModel::acknowledge, viewModel::snooze, viewModel::clearResolved)
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionCard(state: NotificationsState, onRequest: () -> Unit, onOpenSettings: () -> Unit) {
    val ok = state.permissionGranted && state.systemEnabled
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!ok) {
                Icon(Icons.Filled.NotificationsOff, null, tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(8.dp))
            }
            Text(
                when {
                    !state.permissionGranted -> "Немає дозволу на сповіщення"
                    !state.systemEnabled -> "Сповіщення вимкнені в Android"
                    else -> "Сповіщення дозволені"
                },
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!state.permissionGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Button(onClick = onRequest) { Text("Дозволити") }
            }
            OutlinedButton(onClick = onOpenSettings) { Text("Канали в Android") }
        }
    }
}

// Актуальні значення сенсорів. Ті самі дані показує постійне сповіщення LIVE
@Composable
private fun LiveCard(state: NotificationsState) {
    InfoCard {
        SectionTitle("Зараз на ВЕС")
        val kinds = listOf(SensorKind.WIND_SPEED, SensorKind.GEN_VOLTAGE, SensorKind.GEN_CURRENT, SensorKind.GEN_TEMP)
        kinds.forEach { kind ->
            val sample = state.live[kind]
            InfoRow(kind.label, if (sample != null && sample.isValid) "${sample.value} ${kind.unit}" else "—")
        }
    }
}

@Composable
private fun CategoriesCard(
    state: NotificationsState,
    onToggle: (NotificationCategory, Boolean) -> Unit,
    onTest: (NotificationCategory) -> Unit
) {
    InfoCard {
        SectionTitle("Категорії")
        NotificationCategory.values().forEach { category ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(category.label, fontWeight = FontWeight.Medium)
                    Text(
                        category.description + " · " + priorityLabel(category.priority),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = { onTest(category) }) { Text("Тест") }
                Switch(checked = category in state.enabledCategories, onCheckedChange = { onToggle(category, it) })
            }
        }
    }
}

private fun priorityLabel(priority: Int) = when (priority) {
    2 -> "високий пріоритет, звук"
    1 -> "звичайний пріоритет"
    else -> "тихе"
}

@Composable
private fun ScheduleCard(
    state: NotificationsState,
    onSchedule: (ReminderOption) -> Unit,
    onCancel: (java.util.UUID) -> Unit,
    onBackgroundCheck: (Boolean) -> Unit
) {
    var option by remember { mutableStateOf(ReminderOption.TIMER_30S) }
    InfoCard {
        SectionTitle("Таймер і нагадування")
        FilterChipsRow(ReminderOption.values().toList(), option, { it.label }, { option = it })
        Text(option.text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 4.dp))
        Button(onClick = { onSchedule(option) }) { Text("Запланувати") }

        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Фонова перевірка сенсорів", fontWeight = FontWeight.Medium)
                Text(
                    "WorkManager перевіряє пороги раз на 15 хв, навіть коли застосунок закритий",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = state.backgroundCheck, onCheckedChange = onBackgroundCheck)
        }

        if (state.scheduled.isNotEmpty()) {
            SectionLabel("Заплановано (${state.scheduled.size})")
            state.scheduled.forEach { item -> ScheduledRow(item, onCancel) }
        }
    }
}

@Composable
private fun ScheduledRow(item: ScheduledNotification, onCancel: (java.util.UUID) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text("${item.kind.label}: ${item.title}", style = MaterialTheme.typography.bodyMedium)
            Text(
                (item.triggerAt?.let { "о ${it.toDateTimeText()} · " } ?: "") + item.state.name.lowercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        TextButton(onClick = { onCancel(item.id) }) { Text("Скасувати") }
    }
}

// Секція тривог для LazyColumn
private fun androidx.compose.foundation.lazy.LazyListScope.alertsSection(
    state: NotificationsState,
    onFilter: (AlertFilter) -> Unit,
    onAck: (SensorAlert) -> Unit,
    onSnooze: (SensorAlert) -> Unit,
    onClear: () -> Unit
) {
    item {
        Column {
            SectionLabel("Тривоги (відкритих ${state.openAlerts})") {
                TextButton(onClick = onClear) { Text("Прибрати минулі") }
            }
            FilterChipsRow(AlertFilter.values().toList(), state.alertFilter, { it.label }, onFilter)
        }
    }
    if (state.alerts.isEmpty()) {
        item { EmptyView("Тривог немає. Увімкніть імітацію сильного вітру на екрані «Сенсори» або знизьте поріг") }
    } else {
        items(state.alerts, key = { it.id }) { alert -> AlertRow(alert, onAck, onSnooze) }
    }
}

@Composable
private fun AlertRow(alert: SensorAlert, onAck: (SensorAlert) -> Unit, onSnooze: (SensorAlert) -> Unit) {
    val color = when (alert.status) {
        AlertStatus.ACTIVE -> MaterialTheme.colorScheme.error
        AlertStatus.SNOOZED -> MaterialTheme.colorScheme.tertiary
        AlertStatus.ACKNOWLEDGED -> MaterialTheme.colorScheme.primary
        AlertStatus.RESOLVED -> MaterialTheme.colorScheme.outline
    }
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(color)
            Spacer(Modifier.width(8.dp))
            Text(alert.kind.label, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            BadgeLabel(alert.status.label)
        }
        Text(
            "${alert.value} ${alert.kind.unit} · поріг ${alert.threshold} ${alert.kind.unit}",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            "Початок ${alert.createdAt.toDateTimeText()}" +
                (alert.snoozedUntil?.let { " · відкладено до ${it.toDateTimeText()}" } ?: ""),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (alert.status == AlertStatus.ACTIVE) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onAck(alert) }) { Text("Підтвердити") }
                TextButton(onClick = { onSnooze(alert) }) { Text("Відкласти 10 хв") }
            }
        }
    }
}
