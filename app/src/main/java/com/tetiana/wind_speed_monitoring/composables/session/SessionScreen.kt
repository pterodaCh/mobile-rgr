package com.tetiana.wind_speed_monitoring.composables.session

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tetiana.wind_speed_monitoring.auth.SessionManager
import com.tetiana.wind_speed_monitoring.components.*
import com.tetiana.wind_speed_monitoring.composables.forecast.powerText
import com.tetiana.wind_speed_monitoring.data.remote.mock.MockBackendInterceptor
import com.tetiana.wind_speed_monitoring.domain.model.AuthSession
import com.tetiana.wind_speed_monitoring.domain.model.Permission
import com.tetiana.wind_speed_monitoring.domain.model.UserRole
import com.tetiana.wind_speed_monitoring.viewmodel.SecureResult
import com.tetiana.wind_speed_monitoring.viewmodel.SessionUiState
import com.tetiana.wind_speed_monitoring.viewmodel.SessionViewModel
import kotlinx.coroutines.delay

// Усі дії екрана зібрані в один об'єкт
data class SessionActions(
    val onBack: () -> Unit,
    val onProfile: () -> Unit,
    val onDispatch: () -> Unit,
    val onAdminUsers: () -> Unit,
    val onWithoutToken: () -> Unit,
    val onTamper: () -> Unit,
    val onExpired: () -> Unit,
    val onReissue: (Long) -> Unit
)

// Екран сесії та доступу
// Тут видно вміст токена, тобто роль, час видачі і зворотний відлік до кінця дії,
// а також дозволи поточної ролі
// Набір кнопок захищених ресурсів залежить від ролі, і адмін-розділ бачить лише адміністратор
// Окремо можна перевірити захист запитом без токена, підробкою, простроченим токеном
// чи спробою зайти з недостатньою роллю
// На вузькому екрані все в одній колонці, на широкому сесія ліворуч, а ресурси праворуч
@Composable
fun SessionScreen(
    onNavigateBack: () -> Unit,
    viewModel: SessionViewModel = viewModel(factory = SessionViewModel.Factory)
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val forbidden by viewModel.forbidden.collectAsStateWithLifecycle()
    val session = SessionManager.session  // після виходу екран оновиться сам

    val actions = SessionActions(
        onBack = onNavigateBack,
        onProfile = viewModel::loadProfile,
        onDispatch = viewModel::loadDispatch,
        onAdminUsers = viewModel::loadAdminUsers,
        onWithoutToken = viewModel::requestWithoutToken,
        onTamper = viewModel::tamperTokenAndCallAdmin,
        onExpired = viewModel::useExpiredToken,
        onReissue = viewModel::reissueToken
    )

    AdaptiveScreen { windowType ->
        val padding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp)
        if (windowType == WindowType.Compact) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                sessionInfo(session, state, actions)
                protectedResources(session, state, actions)
            }
        } else {
            Row(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    sessionInfo(session, state, actions)
                }
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    protectedResources(session, state, actions)
                }
            }
        }
    }

    forbidden?.let { error -> ErrorDialog(error = error, onDismiss = viewModel::dismissForbidden) }
}

// Ліва частина з користувачем, токеном і дозволами

private fun LazyListScope.sessionInfo(session: AuthSession?, state: SessionUiState, actions: SessionActions) {
    item {
        ScreenTopBar(title = "Сесія та доступ", subtitle = "JWT  ролі  захищені ресурси", onBack = actions.onBack)
    }
    if (session == null) {
        item { EmptyView("Сесію завершено, увійдіть повторно", Modifier.fillMaxWidth()) }
        return
    }
    item { UserRoleCard(session) }
    item { TokenCard(session, isBusy = state.runningRequest != null, onReissue = actions.onReissue) }
    item { PermissionsCard(session.role) }
}

@Composable
fun UserRoleCard(session: AuthSession) {
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.AdminPanelSettings, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(session.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("${session.login}  ${session.email.ifBlank { "-" }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            RoleBadge(session.role)
        }
        Spacer(Modifier.height(8.dp))
        Text(session.role.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// Картка токена з розібраним вмістом і зворотним відліком до кінця дії
// Таймер працює лише поки картка на екрані
@Composable
fun TokenCard(session: AuthSession, isBusy: Boolean, onReissue: (Long) -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(session.tokenId) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val remaining = session.remainingMs(now).coerceAtLeast(0)
    val fraction = (remaining.toFloat() / session.lifetimeMs).coerceIn(0f, 1f)

    OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.VpnKey, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("Токен доступу (JWT, HS256)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Bearer ${session.maskedToken}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            InfoRow("sub (логін)", session.login)
            InfoRow("role", session.role.name)
            InfoRow("iat (видано)", session.issuedAtMs.toDateTimeText())
            InfoRow("exp (спливає)", session.expiresAtMs.toDateTimeText())
            InfoRow("Сховище", "SharedPreferences (MODE_PRIVATE)")
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().height(6.dp),
                color = if (remaining < 60_000) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )
            Text(
                "Залишилось: ${formatDuration(remaining)}",
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(top = 4.dp)
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onReissue(MockBackendInterceptor.DEFAULT_TTL_SECONDS) }, enabled = !isBusy) {
                    Text("Оновити (15 хв)")
                }
                OutlinedButton(onClick = { onReissue(SHORT_TTL_SECONDS) }, enabled = !isBusy) {
                    Text("Токен на 30 с")
                }
            }
        }
    }
}

// Дозволи ролі
// Якщо дозволу немає, елементи інтерфейсу приховані, а сервер відповість 403
@Composable
fun PermissionsCard(role: UserRole) {
    InfoCard {
        SectionTitle("Дозволи ролі \"${role.label}\"")
        Permission.entries.forEach { permission ->
            val granted = role.can(permission)
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (granted) Icons.Filled.CheckCircle else Icons.Filled.Cancel,
                    contentDescription = if (granted) "Дозволено" else "Заборонено",
                    tint = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    permission.label,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (granted) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline
                )
            }
        }
    }
}

// Права частина із захищеними ресурсами та перевірками

private fun LazyListScope.protectedResources(session: AuthSession?, state: SessionUiState, actions: SessionActions) {
    if (session == null) return
    val role = session.role
    val busy = state.runningRequest != null

    item { SectionLabel("Захищені ресурси з заголовком Authorization") }
    item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryActionButton("Мій профіль  GET /secure/profile", onClick = actions.onProfile, enabled = !busy)
            // Кнопки показуються лише ролям, які мають відповідний дозвіл
            if (role.can(Permission.VIEW_DISPATCH)) {
                SecondaryActionButton("Диспетчерський звіт  /secure/dispatch", onClick = actions.onDispatch, enabled = !busy)
            } else {
                PermissionHint("Диспетчерський звіт доступний оператору та адміністратору")
            }
            if (role.can(Permission.ADMIN_PANEL)) {
                PrimaryActionButton("Адмін-панель: користувачі", onClick = actions.onAdminUsers, enabled = !busy)
            }
        }
    }

    item { SectionLabel("Перевірка захисту") }
    item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Сценарії помилок авторизації: сервер перевіряє підпис, термін дії та роль у токені",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(onClick = actions.onWithoutToken, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text("Запит без токена, очікуємо 401")
            }
            if (!role.can(Permission.ADMIN_PANEL)) {
                OutlinedButton(onClick = actions.onAdminUsers, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text("Адмін-ресурс з роллю \"${role.label}\", очікуємо 403")
                }
            }
            OutlinedButton(onClick = actions.onTamper, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text("Підробити роль у токені на ADMIN, очікуємо 401")
            }
            OutlinedButton(onClick = actions.onExpired, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text("Прострочений токен, очікуємо 401 і повторний вхід")
            }
        }
    }

    item { SecureResultPanel(state) }
}

@Composable
fun SecureResultPanel(state: SessionUiState) {
    OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Security, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("Відповідь сервера", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(8.dp))
            when {
                state.runningRequest != null -> {
                    Text(state.runningRequest, style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                }
                state.error != null -> {
                    state.lastRequest?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
                    AppErrorView(error = state.error, onRetry = null)
                }
                state.result != null -> {
                    state.lastRequest?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
                    Spacer(Modifier.height(6.dp))
                    SecureResultContent(state.result)
                }
                else -> Text(
                    "Оберіть запит вище, і тут з'явиться розібрана відповідь сервера або помилка",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SecureResultContent(result: SecureResult) {
    when (result) {
        is SecureResult.Info -> Text(result.text, style = MaterialTheme.typography.bodyMedium)
        is SecureResult.Profile -> {
            val p = result.profile
            InfoRow("Користувач", p.displayName.ifBlank { p.login })
            InfoRow("Роль (з сервера)", p.role?.label ?: "-")
            InfoRow("Дозволів", p.permissions.size.toString())
            p.tokenExpiresAtMs?.let { InfoRow("Токен дійсний до", it.toDateTimeText()) }
            p.serverTimeMs?.let { InfoRow("Час сервера", it.toDateTimeText()) }
        }
        is SecureResult.Dispatch -> {
            val r = result.report
            Text(r.issuedBy, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            r.gridFrequencyHz?.let { InfoRow("Частота мережі", "${it.formatted(3)} Гц") }
            HorizontalDivider(Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
            r.limits.forEach { limit ->
                InfoRow(limit.farm, "≤ ${powerText(limit.maxOutputMw * 1000)}  ${limit.window}")
                Text(limit.reason, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            r.notes.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
        }
        is SecureResult.Users -> {
            Text("Користувачів: ${result.users.size}", style = MaterialTheme.typography.labelMedium)
            result.users.forEach { u ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(u.login, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(
                            "${u.email}  входів: ${u.loginCount}" + (u.lastLoginAtMs?.let { "  ${it.toDateTimeText()}" } ?: ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    RoleBadge(u.role)
                }
            }
        }
    }
}

private const val SHORT_TTL_SECONDS = 30L

private fun formatDuration(ms: Long): String {
    val totalSec = ms / 1000
    val minutes = totalSec / 60
    val seconds = totalSec % 60
    return if (minutes > 0) "$minutes хв ${seconds.toString().padStart(2, '0')} с" else "$seconds с"
}
