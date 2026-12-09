package com.tetiana.wind_speed_monitoring.viewmodel

import androidx.lifecycle.ViewModel
import com.tetiana.wind_speed_monitoring.auth.SessionManager
import com.tetiana.wind_speed_monitoring.domain.model.Permission
import com.tetiana.wind_speed_monitoring.network.error.asAppError
import com.tetiana.wind_speed_monitoring.viewmodel.state.UiMessage
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

//
//  Спільна основа ViewModel практичної роботи 5 (сенсори, сповіщення, графіки).
//  events передає разові повідомлення UiMessage у Snackbar, як і на інших екранах.
//  Channel гарантує, що після повороту екрана повідомлення не з'явиться вдруге.
//  accessDenied містить текст діалогу, коли ролі не вистачає дозволу.
//  requirePermission перевіряє дозвіл ще у ViewModel. Приховані кнопки в UI
//  це лише зручність, а ця перевірка не дає виконати дію в обхід інтерфейсу
//
abstract class FeatureViewModel : ViewModel() {

    private val _events = Channel<UiMessage>(Channel.BUFFERED)
    val events: Flow<UiMessage> = _events.receiveAsFlow()

    private val _accessDenied = MutableStateFlow<String?>(null)
    val accessDenied: StateFlow<String?> = _accessDenied.asStateFlow()

    fun dismissAccessDenied() {
        _accessDenied.value = null
    }

    protected fun showMessage(text: String) {
        _events.trySend(UiMessage(text))
    }

    // Будь-яка помилка перетворюється на AppError, а далі на повідомлення в Snackbar
    protected fun handleError(error: Throwable) {
        _events.trySend(UiMessage.from(error.asAppError()))
    }

    protected fun requirePermission(permission: Permission): Boolean {
        if (SessionManager.can(permission)) return true
        val role = SessionManager.session?.role?.label ?: "без входу"
        _accessDenied.value = "Роль «$role» не має дозволу: ${permission.label.lowercase()}"
        return false
    }
}
