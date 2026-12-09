package com.tetiana.wind_speed_monitoring

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.tetiana.wind_speed_monitoring.auth.AccessGuard
import com.tetiana.wind_speed_monitoring.auth.AuthScreen
import com.tetiana.wind_speed_monitoring.auth.RegisterScreen
import com.tetiana.wind_speed_monitoring.auth.SessionManager
import com.tetiana.wind_speed_monitoring.composables.MainMenuScreen
import com.tetiana.wind_speed_monitoring.composables.SettingsScreen
import com.tetiana.wind_speed_monitoring.composables.WindApp
import com.tetiana.wind_speed_monitoring.composables.diagnostics.DiagnosticsScreen
import com.tetiana.wind_speed_monitoring.composables.forecast.ForecastScreen
import com.tetiana.wind_speed_monitoring.composables.session.SessionScreen
import com.tetiana.wind_speed_monitoring.composables.map.EnergyMapScreen
import com.tetiana.wind_speed_monitoring.composables.telemetry.LiveTelemetryScreen
import com.tetiana.wind_speed_monitoring.composables.energy.MeasurementsScreen
import com.tetiana.wind_speed_monitoring.composables.energy.TurbinesScreen
import com.tetiana.wind_speed_monitoring.composables.sensors.EnergyChartsScreen
import com.tetiana.wind_speed_monitoring.composables.sensors.IndicatorsScreen
import com.tetiana.wind_speed_monitoring.composables.sensors.NotificationsScreen
import com.tetiana.wind_speed_monitoring.composables.sensors.SensorDashboardScreen
import com.tetiana.wind_speed_monitoring.domain.model.Permission
import com.tetiana.wind_speed_monitoring.ui.theme.WindspeedmonitoringTheme
import kotlinx.coroutines.delay

// Activity приймає Intent від кнопки "Деталі" у сповіщенні
// launchMode singleTop у маніфесті означає, що повторне натискання не створює нову Activity,
// а викликає onNewIntent
// Маршрут з Intent кладемо в Compose State, і навігація відкриває потрібний екран
class MainActivity : ComponentActivity() {

    private var pendingRoute by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Після повороту екрана Intent той самий, тому читаємо його лише при першому запуску
        if (savedInstanceState == null) pendingRoute = intent?.getStringExtra(EXTRA_OPEN_ROUTE)
        setContent {
            WindspeedmonitoringTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    WindAppNavigation(
                        pendingRoute = pendingRoute,
                        onPendingRouteHandled = { pendingRoute = null }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingRoute = intent.getStringExtra(EXTRA_OPEN_ROUTE)
    }

    companion object {
        const val EXTRA_OPEN_ROUTE = "open_route"
        const val ROUTE_FROM_NOTIFICATION = Routes.NOTIFICATIONS
    }
}

// Усі маршрути зібрані в одному місці
// Щоб додати екран, достатньо нової константи і ще одного composable у NavHost
object Routes {
    const val AUTH = "auth"
    const val REGISTER = "register"
    const val MENU = "menu"
    const val MONITORING = "monitoring"
    const val SETTINGS = "settings"
    const val TURBINES = "turbines"
    const val MEASUREMENTS = "turbines/{turbineId}"
    const val FORECAST = "forecast"
    const val SESSION = "session"
    const val DIAGNOSTICS = "diagnostics"
    const val TELEMETRY = "telemetry"
    const val ENERGY_MAP = "energy_map"
    const val SENSORS = "sensors"
    const val NOTIFICATIONS = "notifications"
    const val CHARTS = "charts"
    const val INDICATORS = "indicators"

    fun measurements(turbineId: Long) = "turbines/$turbineId"
}

// Граф навігації від авторизації до меню, а звідти до моніторингу, турбін і вимірювань,
// прогнозу, сесії, діагностики та налаштувань
@Composable
fun WindAppNavigation(
    pendingRoute: String? = null,
    onPendingRouteHandled: () -> Unit = {}
) {
    val navController = rememberNavController()

    // Сесія відновлюється з токена в SharedPreferences, тому з дійсним токеном
    // користувач одразу потрапляє в меню без повторного входу
    // Стартовий екран запам'ятовуємо один раз, щоб зміна сесії не перебудовувала граф
    val startDestination = remember { if (SessionManager.isLoggedIn) Routes.MENU else Routes.AUTH }

    // Щосекунди перевіряємо, чи не сплив термін дії токена, поки сесія активна
    val session = SessionManager.session
    LaunchedEffect(session?.tokenId) {
        while (session != null) {
            SessionManager.checkExpiry()
            delay(1_000)
        }
    }

    // Загальний діалог виходу, коли токен прострочений або сервер його відхилив
    SessionManager.forcedLogoutReason?.let { reason ->
        AlertDialog(
            onDismissRequest = {},
            icon = { Icon(Icons.Filled.Lock, null) },
            title = { Text("Сесію завершено") },
            text = { Text(reason) },
            confirmButton = {
                TextButton(onClick = {
                    SessionManager.acknowledgeForcedLogout()
                    navController.navigate(Routes.AUTH) {
                        popUpTo(navController.graph.id) { inclusive = true }
                    }
                }) { Text("Увійти знову") }
            }
        )
    }

    // Перехід зі сповіщення. Без входу маршрут чекає, поки користувач увійде
    val isLoggedIn = SessionManager.isLoggedIn
    LaunchedEffect(pendingRoute, isLoggedIn) {
        val route = pendingRoute ?: return@LaunchedEffect
        if (!isLoggedIn) return@LaunchedEffect
        navController.navigate(route) { launchSingleTop = true }
        onPendingRouteHandled()
    }

    NavHost(navController = navController, startDestination = startDestination) {
        composable(Routes.AUTH) {
            AuthScreen(
                onLoginSuccess = { navController.openMenuClearingAuth() },
                onNavigateToRegister = { navController.navigate(Routes.REGISTER) }
            )
        }

        composable(Routes.REGISTER) {
            RegisterScreen(
                onRegisterSuccess = { navController.openMenuClearingAuth() },
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(Routes.MENU) {
            MainMenuScreen(
                onOpenMonitoring = { navController.navigate(Routes.MONITORING) },
                onOpenTurbines = { navController.navigate(Routes.TURBINES) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                onLogoutClick = { navController.logout() },
                onOpenForecast = { navController.navigate(Routes.FORECAST) },
                onOpenSession = { navController.navigate(Routes.SESSION) },
                onOpenDiagnostics = { navController.navigate(Routes.DIAGNOSTICS) },
                onOpenTelemetry = { navController.navigate(Routes.TELEMETRY) },
                onOpenMap = { navController.navigate(Routes.ENERGY_MAP) },
                onOpenSensors = { navController.navigate(Routes.SENSORS) },
                onOpenCharts = { navController.navigate(Routes.CHARTS) },
                onOpenIndicators = { navController.navigate(Routes.INDICATORS) },
                onOpenNotifications = { navController.navigate(Routes.NOTIFICATIONS) }
            )
        }

        composable(Routes.TELEMETRY) {
            AccessGuard(Permission.VIEW_DATA, onBack = { navController.popBackStack() }) {
                LiveTelemetryScreen(onNavigateBack = { navController.popBackStack() })
            }
        }

        // З карти можна перейти до журналу турбіни або до прогнозу станції
        composable(Routes.ENERGY_MAP) {
            AccessGuard(Permission.VIEW_DATA, onBack = { navController.popBackStack() }) {
                EnergyMapScreen(
                    onNavigateBack = { navController.popBackStack() },
                    onOpenTurbine = { id -> navController.navigate(Routes.measurements(id)) },
                    onOpenForecast = { navController.navigate(Routes.FORECAST) }
                )
            }
        }

        // Практична робота 5: сенсори, графіки енергії, індикатори і сповіщення
        composable(Routes.SENSORS) {
            AccessGuard(Permission.VIEW_DATA, onBack = { navController.popBackStack() }) {
                SensorDashboardScreen(onNavigateBack = { navController.popBackStack() })
            }
        }
        composable(Routes.CHARTS) {
            AccessGuard(Permission.VIEW_DATA, onBack = { navController.popBackStack() }) {
                EnergyChartsScreen(onNavigateBack = { navController.popBackStack() })
            }
        }
        composable(Routes.INDICATORS) {
            IndicatorsScreen(onNavigateBack = { navController.popBackStack() })
        }
        composable(Routes.NOTIFICATIONS) {
            NotificationsScreen(onNavigateBack = { navController.popBackStack() })
        }

        composable(Routes.FORECAST) {
            AccessGuard(Permission.VIEW_DATA, onBack = { navController.popBackStack() }) {
                ForecastScreen(onNavigateBack = { navController.popBackStack() })
            }
        }

        composable(Routes.SESSION) {
            SessionScreen(onNavigateBack = { navController.popBackStack() })
        }

        composable(Routes.DIAGNOSTICS) {
            AccessGuard(Permission.VIEW_DIAGNOSTICS, onBack = { navController.popBackStack() }) {
                DiagnosticsScreen(onNavigateBack = { navController.popBackStack() })
            }
        }

        composable(Routes.MONITORING) {
            WindApp(
                onLogoutClick = { navController.logout() },
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(Routes.SETTINGS) {
            SettingsScreen(onNavigateBack = { navController.popBackStack() })
        }

        // База даних турбін, на планшеті список і деталі поруч
        composable(Routes.TURBINES) {
            TurbinesScreen(
                onOpenTurbine = { id -> navController.navigate(Routes.measurements(id)) },
                onNavigateBack = { navController.popBackStack() }
            )
        }

        // Журнал вимірювань окремим екраном для телефона
        composable(
            route = Routes.MEASUREMENTS,
            arguments = listOf(navArgument("turbineId") { type = NavType.LongType })
        ) { backStackEntry ->
            val turbineId = backStackEntry.arguments?.getLong("turbineId") ?: return@composable
            MeasurementsScreen(
                turbineId = turbineId,
                onNavigateBack = { navController.popBackStack() }
            )
        }
    }
}

// Переходимо в меню і прибираємо екрани входу та реєстрації з історії
private fun NavHostController.openMenuClearingAuth() {
    navigate(Routes.MENU) {
        popUpTo(Routes.AUTH) { inclusive = true }
    }
}

// Під час виходу завершуємо сесію і повністю очищаємо стек навігації
private fun NavHostController.logout() {
    SessionManager.logout()
    navigate(Routes.AUTH) {
        popUpTo(graph.id) { inclusive = true }
    }
}

@Preview(showBackground = true, name = "Wind App Preview")
@Composable
fun WindAppPreview() {
    WindspeedmonitoringTheme {
        WindApp()
    }
}