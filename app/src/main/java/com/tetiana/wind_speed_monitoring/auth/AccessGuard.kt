package com.tetiana.wind_speed_monitoring.auth

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tetiana.wind_speed_monitoring.components.SecondaryActionButton
import com.tetiana.wind_speed_monitoring.domain.model.Permission

// Захист маршрутів навігації за дозволом ролі
// Навіть якщо потрапити на екран в обхід меню, без потрібного дозволу
// замість вмісту користувач побачить повідомлення про заборону доступу
@Composable
fun AccessGuard(
    permission: Permission,
    onBack: () -> Unit,
    content: @Composable () -> Unit
) {
    if (SessionManager.can(permission)) {
        content()
    } else {
        Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(Icons.Filled.Block, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(12.dp))
            Text("Доступ заборонено", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            Text(
                "Роль \"${SessionManager.role?.label ?: "гість"}\" не має дозволу: ${permission.label.lowercase()}",
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(24.dp))
            SecondaryActionButton(text = "Назад", onClick = onBack, modifier = Modifier.widthIn(max = 280.dp))
        }
    }
}
