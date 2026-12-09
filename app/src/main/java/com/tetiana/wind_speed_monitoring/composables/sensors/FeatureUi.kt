package com.tetiana.wind_speed_monitoring.composables.sensors

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.tetiana.wind_speed_monitoring.components.showUiMessage
import com.tetiana.wind_speed_monitoring.viewmodel.state.UiMessage
import kotlinx.coroutines.flow.Flow

//
//  Спільні частини UI для екранів практичної роботи 5.
//  Повідомлення показуються тим самим showUiMessage, що й на інших екранах застосунку
//

@Composable
fun FeatureMessagesEffect(events: Flow<UiMessage>, snackbarHostState: SnackbarHostState) {
    LaunchedEffect(events) {
        events.collect { message -> snackbarHostState.showUiMessage(message) }
    }
}

// Діалог про нестачу дозволу ролі
@Composable
fun AccessDeniedDialog(message: String?, onDismiss: () -> Unit) {
    if (message == null) return
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.Lock, null, tint = MaterialTheme.colorScheme.error) },
        title = { Text("Доступ заборонено") },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Зрозуміло") } }
    )
}
