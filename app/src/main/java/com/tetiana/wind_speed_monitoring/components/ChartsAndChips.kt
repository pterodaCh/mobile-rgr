package com.tetiana.wind_speed_monitoring.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Ряд чипів, де можна обрати кілька значень одночасно
// Якщо нічого не обрано, фільтр не обмежує список
@Composable
fun <T> MultiSelectChipsRow(
    options: List<T>,
    selected: Set<T>,
    label: (T) -> String,
    onToggle: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(options) { option ->
            val isSelected = option in selected
            FilterChip(
                selected = isSelected,
                onClick = { onToggle(option) },
                label = { Text(label(option)) },
                leadingIcon = if (isSelected) {
                    { Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) }
                } else null
            )
        }
    }
}

// Маленький графік останніх значень, щоб було видно, як змінюється вітер
@Composable
fun Sparkline(
    values: List<Double>,
    modifier: Modifier = Modifier,
    height: Dp = 36.dp,
    color: Color = MaterialTheme.colorScheme.primary,
    guide: Double? = null,
    guideColor: Color = MaterialTheme.colorScheme.outline
) {
    Canvas(modifier = modifier.fillMaxWidth().height(height)) {
        if (values.size < 2) return@Canvas
        val all = if (guide != null) values + guide else values
        val min = all.minOrNull() ?: 0.0
        val max = all.maxOrNull() ?: 1.0
        val range = (max - min).takeIf { it > 0.01 } ?: 1.0
        fun y(v: Double) = (size.height - ((v - min) / range * size.height)).toFloat()
        val stepX = size.width / (values.size - 1)

        // Пунктирна лінія прогнозу моделі
        if (guide != null) {
            var x = 0f
            while (x < size.width) {
                drawLine(guideColor, Offset(x, y(guide)), Offset(minOf(x + 6f, size.width), y(guide)), strokeWidth = 2f)
                x += 12f
            }
        }

        val path = Path()
        values.forEachIndexed { index, v ->
            val point = Offset(index * stepX, y(v))
            if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
        }
        drawPath(path, color, style = Stroke(width = 4f, cap = StrokeCap.Round))
    }
}
