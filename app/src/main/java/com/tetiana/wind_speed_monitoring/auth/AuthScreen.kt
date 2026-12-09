package com.tetiana.wind_speed_monitoring.auth

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.tetiana.wind_speed_monitoring.components.*
import com.tetiana.wind_speed_monitoring.ui.theme.WindspeedmonitoringTheme
import kotlinx.coroutines.launch

// Екран авторизації
// Стан полів, помилок і завантаження зберігається через remember і rememberSaveable
// Після натискання кнопки входу AuthValidator спершу перевіряє порожні поля
// Якщо все гаразд, AuthService надсилає запит на сервер через Retrofit і отримує токен
// При успіху переходимо в меню, а при помилці показуємо повідомлення під формою
// На вузькому екрані все в одній колонці, на широкому логотип і форма стоять поруч
@Composable
fun AuthScreen(onLoginSuccess: () -> Unit, onNavigateToRegister: () -> Unit) {
    // rememberSaveable працює як remember, але текст не губиться при повороті екрана
    var identifier by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }

    var fieldErrors by remember { mutableStateOf(LoginErrors()) }  // помилки під полями
    var errorMessage by remember { mutableStateOf<String?>(null) }  // загальна помилка
    var isLoading by remember { mutableStateOf(false) }  // стан завантаження

    val scope = rememberCoroutineScope()

    val onLoginClick: () -> Unit = {
        val validation = AuthValidator.validateLoginForm(identifier, password)
        fieldErrors = validation
        errorMessage = null
        if (!validation.hasErrors) {
            isLoading = true
            scope.launch {
                when (val result = AuthService.login(identifier, password)) {
                    is AuthResult.Success -> onLoginSuccess()
                    is AuthResult.Error -> {
                        errorMessage = result.message
                        isLoading = false
                    }
                }
            }
        }
    }

    AdaptiveScreen { windowType ->
        AdaptiveTwoPane(
            windowType = windowType,
            startPane = { AuthHeader(windowType) },
            endPane = {
                AuthForm(
                    identifier = identifier,
                    onIdentifierChange = {
                        identifier = it
                        fieldErrors = fieldErrors.copy(identifier = null)  // під час введення помилку поля скидаємо
                        errorMessage = null
                    },
                    password = password,
                    onPasswordChange = {
                        password = it
                        fieldErrors = fieldErrors.copy(password = null)
                        errorMessage = null
                    },
                    fieldErrors = fieldErrors,
                    errorMessage = errorMessage,
                    isLoading = isLoading,
                    onLoginClick = onLoginClick,
                    onRegisterClick = onNavigateToRegister
                )
            }
        )
    }
}

// Заголовок з логотипом і назвою, на широких екранах логотип більший
@Composable
fun AuthHeader(windowType: WindowType = WindowType.Compact) {
    AppLogo(size = if (windowType == WindowType.Compact) 72.dp else 140.dp)
    Spacer(modifier = Modifier.height(16.dp))
    ScreenHeader(
        title = "Авторизація",
        subtitle = "Увійдіть для доступу до моніторингу ВЕС"
    )
}

// Форма з полями, повідомленням, кнопками та підказкою
// Ширина обмежена, щоб на планшеті форма не розтягувалась на весь екран
@Composable
fun AuthForm(
    identifier: String,
    onIdentifierChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    fieldErrors: LoginErrors,
    errorMessage: String?,
    isLoading: Boolean,
    onLoginClick: () -> Unit,
    onRegisterClick: () -> Unit
) {
    Column(
        modifier = Modifier.widthIn(max = FormMaxWidth).fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AuthInputFields(
            identifier = identifier,
            onIdentifierChange = onIdentifierChange,
            password = password,
            onPasswordChange = onPasswordChange,
            fieldErrors = fieldErrors,
            enabled = !isLoading,
            onDone = onLoginClick  // кнопка Готово на клавіатурі теж виконує вхід
        )

        // Загальна помилка, наприклад невірні облікові дані
        MessageText(message = errorMessage)

        AuthButtons(
            isLoading = isLoading,
            onLoginClick = onLoginClick,
            onRegisterClick = onRegisterClick
        )

        AuthHint()
    }
}

// Поля введення
// Помилка показується під конкретним полем, а під час завантаження поля блокуються
@Composable
fun AuthInputFields(
    identifier: String,
    onIdentifierChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    fieldErrors: LoginErrors,
    enabled: Boolean,
    onDone: () -> Unit = {}
) {
    AppTextField(
        value = identifier,
        onValueChange = onIdentifierChange,
        label = "Логін або email",
        keyboardType = KeyboardType.Email,
        errorText = fieldErrors.identifier,
        enabled = enabled
    )

    Spacer(modifier = Modifier.height(8.dp))

    AppTextField(
        value = password,
        onValueChange = onPasswordChange,
        label = "Пароль",
        isPassword = true,  // ховає символи і додає іконку показу пароля
        errorText = fieldErrors.password,
        enabled = enabled,
        imeAction = ImeAction.Done,
        onImeAction = onDone
    )
}

// Кнопки керування
// Під час завантаження кнопка входу показує спінер, а перехід до реєстрації вимкнено
@Composable
fun AuthButtons(
    isLoading: Boolean,
    onLoginClick: () -> Unit,
    onRegisterClick: () -> Unit
) {
    PrimaryActionButton(
        text = "Увійти",
        onClick = onLoginClick,
        isLoading = isLoading,
        loadingText = "Перевірка даних"
    )

    Spacer(modifier = Modifier.height(16.dp))

    LinkTextButton(
        text = "Немає акаунту? Зареєструватися",
        onClick = onRegisterClick,
        enabled = !isLoading
    )
}

// Підказка з тестовими акаунтами різних ролей
// і повідомлення про завершену сесію, наприклад через прострочений токен
@Composable
fun AuthHint() {
    SessionManager.authNotice?.let { notice ->
        MessageText(message = notice, type = MessageType.Error)
    }
    MessageText(
        message = "Тестові акаунти з паролем 123456\nadmin адміністратор  operator оператор  viewer спостерігач",
        type = MessageType.Info
    )
}

@Preview(name = "Авторизація, телефон", showBackground = true, widthDp = 360, heightDp = 740)
@Preview(name = "Авторизація, планшет", showBackground = true, widthDp = 1000, heightDp = 640)
@Composable
fun AuthScreenPreview() {
    WindspeedmonitoringTheme {
        AuthScreen(onLoginSuccess = {}, onNavigateToRegister = {})
    }
}