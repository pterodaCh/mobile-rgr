package com.tetiana.wind_speed_monitoring

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tetiana.wind_speed_monitoring.auth.AuthForm
import com.tetiana.wind_speed_monitoring.auth.LoginErrors
import com.tetiana.wind_speed_monitoring.auth.SessionManager
import com.tetiana.wind_speed_monitoring.auth.token.JwtClaims
import com.tetiana.wind_speed_monitoring.auth.token.MockJwt
import com.tetiana.wind_speed_monitoring.composables.MainMenuScreen
import com.tetiana.wind_speed_monitoring.composables.sensors.AccessDeniedDialog
import com.tetiana.wind_speed_monitoring.domain.model.UserRole
import com.tetiana.wind_speed_monitoring.ui.theme.WindspeedmonitoringTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// UI-тести Compose
// Екрани запускаються окремо від навігації, а стан підставляється напряму
// Перевіряємо, що меню залежить від ролі, форма входу показує помилки,
// а діалог про нестачу прав закривається кнопкою
@RunWith(AndroidJUnit4::class)
class ComposeUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() = SessionManager.logout()

    // Клієнт лише читає роль з токена, а підпис перевіряє сервер, тож тут підходить будь-який секрет
    private fun loginAs(role: UserRole) {
        val now = System.currentTimeMillis() / 1000
        val token = MockJwt.sign(
            JwtClaims(
                subject = role.name.lowercase(), email = "${role.name.lowercase()}@ves.ua", role = role.name,
                issuedAtSec = now, expiresAtSec = now + 900, tokenId = "ui-test", issuer = MockJwt.ISSUER
            ),
            "ui-test-secret"
        )
        assertNotNull(SessionManager.startSession(token))
    }

    private fun showMenu() = composeRule.setContent {
        WindspeedmonitoringTheme {
            MainMenuScreen(onOpenMonitoring = {}, onOpenTurbines = {}, onOpenSettings = {}, onLogoutClick = {})
        }
    }

    @Test
    fun mainMenu_forAdmin_showsDiagnostics() {
        loginAs(UserRole.ADMIN)
        showMenu()

        composeRule.onNodeWithText("Моніторинг ВЕС").assertExists()
        composeRule.onNodeWithText("Діагностика мережі").performScrollTo().assertExists()
    }

    @Test
    fun mainMenu_forViewer_hidesDiagnostics() {
        loginAs(UserRole.VIEWER)
        showMenu()

        composeRule.onNodeWithText("Турбіни та вимірювання").assertExists()
        composeRule.onNodeWithText("Діагностика мережі").assertDoesNotExist()
    }

    @Test
    fun authForm_showsFieldErrorAndCallsLogin() {
        var clicks = 0
        composeRule.setContent {
            WindspeedmonitoringTheme {
                AuthForm(
                    identifier = "", onIdentifierChange = {},
                    password = "", onPasswordChange = {},
                    fieldErrors = LoginErrors(identifier = "Введіть логін або email"),
                    errorMessage = null, isLoading = false,
                    onLoginClick = { clicks++ }, onRegisterClick = {}
                )
            }
        }

        composeRule.onNodeWithText("Введіть логін або email").assertExists()
        composeRule.onNodeWithText("Увійти").performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun authForm_whileLoading_blocksRegistration() {
        composeRule.setContent {
            WindspeedmonitoringTheme {
                AuthForm(
                    identifier = "admin", onIdentifierChange = {},
                    password = "123456", onPasswordChange = {},
                    fieldErrors = LoginErrors(), errorMessage = null, isLoading = true,
                    onLoginClick = {}, onRegisterClick = {}
                )
            }
        }

        composeRule.onNodeWithText("Немає акаунту? Зареєструватися").assertIsNotEnabled()
    }

    @Test
    fun accessDeniedDialog_closesOnButton() {
        var message by mutableStateOf<String?>("Роль «Спостерігач» не має дозволу: налаштування порогів")
        composeRule.setContent {
            WindspeedmonitoringTheme {
                AccessDeniedDialog(message = message, onDismiss = { message = null })
            }
        }

        composeRule.onNodeWithText("Доступ заборонено").assertExists()
        composeRule.onNodeWithText("Зрозуміло").performClick()
        composeRule.onNodeWithText("Доступ заборонено").assertDoesNotExist()
    }
}
