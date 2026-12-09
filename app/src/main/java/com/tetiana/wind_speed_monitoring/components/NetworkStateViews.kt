package com.tetiana.wind_speed_monitoring.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tetiana.wind_speed_monitoring.domain.model.UserRole
import com.tetiana.wind_speed_monitoring.network.error.AppError
import com.tetiana.wind_speed_monitoring.network.error.ErrorKind
import com.tetiana.wind_speed_monitoring.viewmodel.state.UiMessage

// Показ стану мережі та помилок
// Чим серйозніша помилка, тим помітніше ми її показуємо
// Коли немає мережі, вгорі висить банер, доки зв'язок не повернеться
// Тимчасова помилка показується в Snackbar з кнопкою повтору
// Під час автоматичного повтору видно банер з номером спроби
// Критичну помилку на кшталт 401, 403 чи поганого ключа показуємо діалогом
// А якщо даних немає взагалі, на весь екран виводимо пояснення і кнопку повтору

enum class BannerTone { Info, Warning, Error }

// Іконка відповідно до типу помилки
fun iconFor(kind: ErrorKind): ImageVector = when (kind) {
    ErrorKind.NO_INTERNET -> Icons.Filled.WifiOff
    ErrorKind.TIMEOUT -> Icons.Filled.Schedule
    ErrorKind.UNREACHABLE, ErrorKind.SERVER -> Icons.Filled.CloudOff
    ErrorKind.UNAUTHORIZED, ErrorKind.TOKEN_EXPIRED -> Icons.Filled.Lock
    ErrorKind.FORBIDDEN -> Icons.Filled.Block
    ErrorKind.INVALID_DATA -> Icons.Filled.Code
    ErrorKind.CONFIG -> Icons.Filled.Settings
    ErrorKind.NOT_FOUND -> Icons.Filled.Storage
    ErrorKind.RATE_LIMIT -> Icons.Filled.Schedule
    ErrorKind.BAD_REQUEST, ErrorKind.CONFLICT -> Icons.Filled.ErrorOutline
    ErrorKind.UNKNOWN -> Icons.Filled.BugReport
}

// Кольоровий банер з повідомленням, без кнопки закриття
@Composable
fun NoticeBanner(
    text: String,
    icon: ImageVector,
    tone: BannerTone = BannerTone.Info,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    val (container, content) = when (tone) {
        BannerTone.Info -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        BannerTone.Warning -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        BannerTone.Error -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }
    Surface(color = container, contentColor = content, shape = MaterialTheme.shapes.medium, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            trailing()
        }
    }
}

// Банер про відсутність мережі сам з'являється і зникає разом зі станом ConnectivityObserver
@Composable
fun ConnectivityBanner(isOnline: Boolean, modifier: Modifier = Modifier) {
    AnimatedVisibility(visible = !isOnline, modifier = modifier) {
        NoticeBanner(
            text = "Немає підключення до інтернету, показано збережені дані, а запити до API тимчасово недоступні",
            icon = Icons.Filled.WifiOff,
            tone = BannerTone.Error
        )
    }
}

// Прогрес автоматичного повтору запиту
@Composable
fun RetryBanner(info: String?, modifier: Modifier = Modifier) {
    AnimatedVisibility(visible = info != null, modifier = modifier) {
        Column {
            NoticeBanner(text = info.orEmpty(), icon = Icons.Filled.Refresh, tone = BannerTone.Warning)
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 2.dp))
        }
    }
}

// Помилка на весь екран з поясненням, кодом і кнопкою повтору
@Composable
fun AppErrorView(error: AppError, onRetry: (() -> Unit)?, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(iconFor(error.kind), null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(12.dp))
        Text(error.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(
            error.message,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        Text(
            listOfNotNull(error.source.takeIf { it.isNotBlank() }, error.codeLabel).joinToString("  "),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline
        )
        if (onRetry != null) {
            Spacer(Modifier.height(16.dp))
            PrimaryActionButton(text = "Повторити", onClick = onRetry, modifier = Modifier.widthIn(max = 240.dp))
        }
    }
}

// Діалог для критичних помилок сесії, прав доступу чи конфігурації
@Composable
fun ErrorDialog(
    error: AppError,
    onDismiss: () -> Unit,
    confirmText: String = "Зрозуміло",
    onConfirm: () -> Unit = onDismiss
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(iconFor(error.kind), null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(error.title) },
        text = {
            Column {
                Text(error.message)
                Spacer(Modifier.height(8.dp))
                Text(
                    listOfNotNull(error.source.takeIf { it.isNotBlank() }, error.codeLabel).joinToString("  "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirmText) } }
    )
}

// Показуємо UiMessage у Snackbar, а для тимчасових помилок додаємо кнопку повтору
suspend fun SnackbarHostState.showUiMessage(message: UiMessage, onRetry: () -> Unit = {}) {
    val result = showSnackbar(
        message = message.text,
        actionLabel = if (message.retryable) "Повторити" else null,
        withDismissAction = !message.retryable,
        duration = if (message.retryable) SnackbarDuration.Long else SnackbarDuration.Short
    )
    if (result == SnackbarResult.ActionPerformed) onRetry()
}

// Мітка ролі користувача
@Composable
fun RoleBadge(role: UserRole?) {
    if (role == null) return
    val (container, content) = roleColors(role)
    BadgeLabel(text = role.label, containerColor = container, contentColor = content)
}

@Composable
private fun roleColors(role: UserRole): Pair<Color, Color> = when (role) {
    UserRole.ADMIN -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    UserRole.OPERATOR -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    UserRole.VIEWER -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
}

// Пояснення, чому дія недоступна поточній ролі
@Composable
fun PermissionHint(text: String, modifier: Modifier = Modifier) {
    NoticeBanner(text = text, icon = Icons.Filled.Lock, tone = BannerTone.Info, modifier = modifier)
}
