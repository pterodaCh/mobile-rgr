package com.tetiana.wind_speed_monitoring.composables.diagnostics

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tetiana.wind_speed_monitoring.auth.SessionManager
import com.tetiana.wind_speed_monitoring.components.*
import com.tetiana.wind_speed_monitoring.domain.model.Permission
import com.tetiana.wind_speed_monitoring.network.FaultMode
import com.tetiana.wind_speed_monitoring.network.FaultTarget
import com.tetiana.wind_speed_monitoring.network.error.ErrorKind
import com.tetiana.wind_speed_monitoring.network.error.ErrorLogEntry
import com.tetiana.wind_speed_monitoring.network.error.LogLevel
import com.tetiana.wind_speed_monitoring.viewmodel.DiagnosticResult
import com.tetiana.wind_speed_monitoring.viewmodel.DiagnosticsUiState
import com.tetiana.wind_speed_monitoring.viewmodel.DiagnosticsViewModel

// HTTP-коди для перевірки повідомлень користувачу
private val TEST_HTTP_CODES = listOf(200, 400, 401, 403, 404, 408, 429, 500, 502, 503, 504)

data class DiagnosticsActions(
    val onBack: () -> Unit,
    val onFaultMode: (FaultMode) -> Unit,
    val onFaultTarget: (FaultTarget) -> Unit,
    val onTestWeather: () -> Unit,
    val onTestCode: (Int) -> Unit,
    val onKindFilter: (ErrorKind?) -> Unit,
    val onShareLog: () -> Unit,
    val onClearLog: () -> Unit,
    val onClearCaches: () -> Unit
)

// Екран діагностики мережі
// Обраний тут режим збою діє в усьому застосунку, тож видно, як реагують інші екрани
// Тестові запити виконуються з автоматичними повторами, і видно кожну спробу
// Журнал помилок читається з файлу, його можна фільтрувати за типом і надіслати для аналізу
// Екран доступний оператору та адміністратору, а очищати журнал може лише адміністратор
@Composable
fun DiagnosticsScreen(
    onNavigateBack: () -> Unit,
    viewModel: DiagnosticsViewModel = viewModel(factory = DiagnosticsViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val dialogError by viewModel.dialogError.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val canClear = SessionManager.can(Permission.CLEAR_ERROR_LOG)

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { snackbarHostState.showUiMessage(it, onRetry = viewModel::retryLastTest) }
    }

    val actions = DiagnosticsActions(
        onBack = onNavigateBack,
        onFaultMode = viewModel::onFaultModeChange,
        onFaultTarget = viewModel::onFaultTargetChange,
        onTestWeather = viewModel::testWeatherApi,
        onTestCode = viewModel::testHttpCode,
        onKindFilter = viewModel::onKindFilterChange,
        onShareLog = {
            // Надсилаємо журнал будь-яким застосунком, наприклад поштою, щоб розробник міг його проаналізувати
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Журнал мережевих помилок ВЕС")
                putExtra(Intent.EXTRA_TEXT, viewModel.exportLogText())
            }
            context.startActivity(Intent.createChooser(intent, "Надіслати журнал помилок"))
        },
        onClearLog = viewModel::clearLog,
        onClearCaches = viewModel::clearCaches
    )

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { innerPadding ->
        AdaptiveScreen(modifier = Modifier.padding(innerPadding)) { windowType ->
            val padding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp)
            if (windowType == WindowType.Compact) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    controls(state, viewModel, canClear, actions)
                    journal(state, canClear, actions)
                }
            } else {
                Row(Modifier.fillMaxSize()) {
                    LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        controls(state, viewModel, canClear, actions)
                    }
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        journal(state, canClear, actions)
                    }
                }
            }
        }
    }

    dialogError?.let { ErrorDialog(error = it, onDismiss = viewModel::dismissDialog) }
}

// Налаштування збоїв і тестові запити

private fun LazyListScope.controls(
    state: DiagnosticsUiState,
    viewModel: DiagnosticsViewModel,
    canClear: Boolean,
    actions: DiagnosticsActions
) {
    item { ScreenTopBar(title = "Діагностика мережі", subtitle = "Retry  HTTP-коди  журнал помилок", onBack = actions.onBack) }
    item { ConnectivityBanner(isOnline = state.isOnline) }
    item { RetryBanner(info = state.retryInfo) }

    item {
        InfoCard {
            SectionTitle("Конфігурація")
            InfoRow("Мережа", if (state.isOnline) "Підключено" else "Немає з'єднання")
            InfoRow("Ключ OpenWeatherMap", viewModel.apiKeys.maskedKey)
            InfoRow("Повтори", viewModel.retryPolicyDescription)
            Text("Файл журналу:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(viewModel.logFilePath, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
        }
    }

    item {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionLabel("Імітація збою")
            FilterChipsRow(
                options = FaultTarget.entries.toList(),
                selected = state.faultTarget,
                label = { it.label },
                onSelect = actions.onFaultTarget
            )
            FilterChipsRow(
                options = FaultMode.entries.toList(),
                selected = state.faultMode,
                label = { it.label },
                onSelect = actions.onFaultMode
            )
            if (state.faultMode != FaultMode.NONE) {
                NoticeBanner(
                    text = "Активний збій \"${state.faultMode.label}\" для групи ${state.faultTarget.label}, він діє в усьому застосунку",
                    icon = Icons.Filled.ErrorOutline,
                    tone = BannerTone.Warning
                )
            }
        }
    }

    item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel("Тестові запити")
            PrimaryActionButton(
                text = "Запит до погодного API",
                onClick = actions.onTestWeather,
                isLoading = state.runningTest != null,
                loadingText = "Виконується"
            )
            Text("Відповіді backend з різними HTTP-кодами:", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilterChipsRow(
                options = TEST_HTTP_CODES,
                selected = null,
                label = { it.toString() },
                onSelect = actions.onTestCode,
                enabled = state.runningTest == null
            )
        }
    }

    state.lastResult?.let { result -> item { DiagnosticResultCard(result) } }

    if (canClear) {
        item {
            SecondaryActionButton(text = "Очистити кеш прогнозів (пам'ять + Room)", onClick = actions.onClearCaches)
        }
    }
}

@Composable
fun DiagnosticResultCard(result: DiagnosticResult) {
    OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (result.success) Icons.Filled.CheckCircle else iconFor(result.error?.kind ?: ErrorKind.UNKNOWN),
                    null,
                    tint = if (result.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (result.success) "Успіх" else result.error?.title ?: "Помилка",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(result.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            Text(result.message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 4.dp))
            InfoRow("Спроб", result.attempts.toString())
            InfoRow("Тривалість", "${result.durationMs} мс")
            result.error?.let { e ->
                InfoRow("Тип", "${e.kind.name}  ${e.codeLabel}")
                InfoRow("Повтор доречний", if (e.isRetryable) "так" else "ні")
            }
        }
    }
}

// Журнал помилок

private fun LazyListScope.journal(state: DiagnosticsUiState, canClear: Boolean, actions: DiagnosticsActions) {
    item {
        SectionLabel("Журнал помилок  ${state.totalEntries}") {
            IconButton(onClick = actions.onShareLog) { Icon(Icons.Filled.Share, "Поділитися журналом") }
            if (canClear) {
                IconButton(onClick = actions.onClearLog) {
                    Icon(Icons.Filled.DeleteSweep, "Очистити журнал", tint = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    item {
        FilterChipsRow(
            options = listOf<ErrorKind?>(null) + ErrorKind.entries,
            selected = state.kindFilter,
            label = { it?.label ?: "Усі типи" },
            onSelect = actions.onKindFilter
        )
    }
    if (state.entries.isEmpty()) {
        item { EmptyView("Записів немає, увімкніть імітацію збою і виконайте тестовий запит", Modifier.fillMaxWidth()) }
    } else {
        items(state.entries) { entry -> LogEntryRow(entry) }
    }
}

@Composable
fun LogEntryRow(entry: ErrorLogEntry) {
    val color = if (entry.level == LogLevel.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.Top) {
            StatusDot(color, Modifier.padding(top = 6.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "${entry.level}  ${entry.httpCode?.let { "HTTP $it" } ?: entry.kind.label}  ${entry.source}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = color
                )
                Text(entry.message, style = MaterialTheme.typography.bodySmall)
                Text(
                    "${entry.timestamp.toDateTimeText()}  ${entry.operation}  спроба ${entry.attempt}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    entry.technical,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 2
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    }
}
