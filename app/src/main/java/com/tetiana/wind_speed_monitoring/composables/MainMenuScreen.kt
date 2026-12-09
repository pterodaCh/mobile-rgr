package com.tetiana.wind_speed_monitoring.composables

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.tetiana.wind_speed_monitoring.auth.SessionManager
import com.tetiana.wind_speed_monitoring.components.*
import com.tetiana.wind_speed_monitoring.domain.model.Permission
import com.tetiana.wind_speed_monitoring.domain.model.User
import com.tetiana.wind_speed_monitoring.ui.theme.WindspeedmonitoringTheme

// Опис пункту меню
// Щоб додати новий розділ, достатньо додати ще один MenuEntry у список нижче
data class MenuEntry(
    val title: String,
    val description: String,
    val icon: ImageVector,
    // Пункт видно лише ролям з цим дозволом, а без дозволу він доступний усім
    val requiredPermission: Permission? = null,
    val onClick: () -> Unit
)

// Головне меню після входу
// Показує привітання, стан користувача і розділи застосунку
// Кількість колонок залежить від ширини екрана
@Composable
fun MainMenuScreen(
    onOpenMonitoring: () -> Unit,
    onOpenTurbines: () -> Unit,
    onOpenSettings: () -> Unit,
    onLogoutClick: () -> Unit,
    onOpenForecast: () -> Unit = {},
    onOpenSession: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    onOpenTelemetry: () -> Unit = {},
    onOpenMap: () -> Unit = {},
    onOpenSensors: () -> Unit = {},
    onOpenCharts: () -> Unit = {},
    onOpenIndicators: () -> Unit = {},
    onOpenNotifications: () -> Unit = {}
) {
    // Меню читає стан із SessionManager і перемальовується, коли змінюється користувач
    val user = SessionManager.currentUser

    // Меню підлаштовується під роль, і пункти без дозволу просто не показуються
    val menuEntries = listOf(
        MenuEntry("Моніторинг ВЕС", "Розрахунок генерації та стан турбіни", Icons.Filled.Air, onClick = onOpenMonitoring),
        MenuEntry(
            "Турбіни та вимірювання", "Журнали вимірювань, звіти станцій і фільтри",
            Icons.Filled.Storage, Permission.VIEW_DATA, onOpenTurbines
        ),
        MenuEntry(
            "Телеметрія наживо", "Потоки датчиків турбін і прогнозної моделі",
            Icons.Filled.Sensors, Permission.VIEW_DATA, onOpenTelemetry
        ),
        MenuEntry(
            "Карта об'єктів", "Google Maps, геолокація і синхронізований список",
            Icons.Filled.Map, Permission.VIEW_DATA, onOpenMap
        ),
        MenuEntry(
            "Прогноз вітру (REST API)", "Погода з API і прогноз генерації",
            Icons.Filled.Cloud, Permission.VIEW_DATA, onOpenForecast
        ),
        MenuEntry(
            "Сенсори", "Дані телефону і ВЕС у реальному часі, пороги",
            Icons.Filled.SettingsInputAntenna, Permission.VIEW_DATA, onOpenSensors
        ),
        MenuEntry(
            "Графіки енергії", "Лінійні та стовпчикові графіки, масштаб і підказки",
            Icons.Filled.ShowChart, Permission.VIEW_DATA, onOpenCharts
        ),
        MenuEntry("Індикатори", "Нахил, компас і шкали на Canvas", Icons.Filled.Explore, onClick = onOpenIndicators),
        MenuEntry("Сповіщення", "Канали, нагадування і тривоги", Icons.Filled.Notifications, onClick = onOpenNotifications),
        MenuEntry("Сесія та доступ", "Токен, ролі та захищені ресурси", Icons.Filled.VpnKey, onClick = onOpenSession),
        MenuEntry(
            "Діагностика мережі", "Повтори запитів, HTTP-коди і журнал помилок",
            Icons.Filled.BugReport, Permission.VIEW_DIAGNOSTICS, onOpenDiagnostics
        ),
        MenuEntry("Налаштування", "Параметри турбіни за замовчуванням", Icons.Filled.Settings, onClick = onOpenSettings)
    ).filter { entry -> entry.requiredPermission == null || SessionManager.can(entry.requiredPermission) }

    AdaptiveScreen { windowType ->
        MainMenuContent(
            user = user,
            menuEntries = menuEntries,
            windowType = windowType,
            onLogoutClick = onLogoutClick
        )
    }
}

// Вміст меню відокремлено від джерела даних, щоб його легко було показати в Preview
@Composable
fun MainMenuContent(
    user: User?,
    menuEntries: List<MenuEntry>,
    windowType: WindowType,
    onLogoutClick: () -> Unit
) {
    ScrollableColumn(
        modifier = Modifier.fillMaxSize(),
        padding = windowType.screenPadding,
        centerVertically = false
    ) {
        Column(
            modifier = Modifier.widthIn(max = 900.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            MainMenuHeader(user)
            Spacer(Modifier.height(24.dp))

            // На вузькому екрані картка стоїть над меню, а на ширших ліворуч від нього
            if (windowType == WindowType.Compact) {
                UserStatusCard(user)
                Spacer(Modifier.height(24.dp))
                MenuGrid(entries = menuEntries, columns = 1)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    UserStatusCard(user, modifier = Modifier.weight(1f))
                    Box(modifier = Modifier.weight(1f)) {
                        MenuGrid(entries = menuEntries, columns = 1)
                    }
                }
            }

            Spacer(Modifier.height(32.dp))
            SecondaryActionButton(
                text = "Вийти з акаунта",
                onClick = onLogoutClick,
                modifier = Modifier.widthIn(max = FormMaxWidth)
            )
        }
    }
}

// Привітання користувача
@Composable
fun MainMenuHeader(user: User?) {
    AppLogo(size = 64.dp)
    Spacer(Modifier.height(12.dp))
    ScreenHeader(
        title = "Головне меню",
        subtitle = if (user != null) "Вітаємо, ${user.displayName}!" else null
    )
    if (user != null) {
        Spacer(Modifier.height(8.dp))
        RoleBadge(user.role)
    }
}

// Сітка пунктів меню, яка розбиває список на рядки по columns карток
// Порожні місця в останньому рядку заповнюються Spacer, щоб картки мали однакову ширину
@Composable
fun MenuGrid(entries: List<MenuEntry>, columns: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        entries.chunked(columns).forEach { rowEntries ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                rowEntries.forEach { entry ->
                    MenuItemCard(
                        title = entry.title,
                        description = entry.description,
                        icon = entry.icon,
                        onClick = entry.onClick,
                        modifier = Modifier.weight(1f)
                    )
                }
                repeat(columns - rowEntries.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private val previewUser = User(login = "tetiana", password = "", loginCount = 3, lastLoginAt = System.currentTimeMillis())
private val previewEntries = listOf(
    MenuEntry("Моніторинг ВЕС", "Розрахунок генерації та стан турбіни", Icons.Filled.Air) {},
    MenuEntry("Налаштування", "Параметри турбіни за замовчуванням", Icons.Filled.Settings) {}
)

@Preview(name = "Меню, телефон", showBackground = true, widthDp = 360, heightDp = 900)
@Composable
fun MainMenuPhonePreview() {
    WindspeedmonitoringTheme {
        MainMenuContent(previewUser, previewEntries, WindowType.Compact, onLogoutClick = {})
    }
}

@Preview(name = "Меню, планшет", showBackground = true, widthDp = 1000, heightDp = 700)
@Composable
fun MainMenuTabletPreview() {
    WindspeedmonitoringTheme {
        MainMenuContent(previewUser, previewEntries, WindowType.Expanded, onLogoutClick = {})
    }
}
