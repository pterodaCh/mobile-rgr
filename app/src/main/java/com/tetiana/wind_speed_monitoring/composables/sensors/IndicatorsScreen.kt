package com.tetiana.wind_speed_monitoring.composables.sensors

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tetiana.wind_speed_monitoring.components.*
import com.tetiana.wind_speed_monitoring.components.sensors.*
import com.tetiana.wind_speed_monitoring.sensors.model.SensorKind
import com.tetiana.wind_speed_monitoring.viewmodel.IndicatorData
import com.tetiana.wind_speed_monitoring.viewmodel.IndicatorsViewModel

//
//  Екран користувацьких компонентів (практичне заняття 20).
//  Рівень з кулькою показує нахил щогли за акселерометром.
//  Компас показує азимут магнітометра і вектори акселерометра та гіроскопа одночасно.
//  Кругові шкали показують вібрацію, вітер і температуру генератора з порогами.
//  Панель "Вигляд" змінює палітру, масштаб, товщину ліній, підсилення векторів і сітку.
//  Сітка має 1, 2 або 3 колонки залежно від ширини екрана
//
@Composable
fun IndicatorsScreen(
    onNavigateBack: () -> Unit,
    viewModel: IndicatorsViewModel = viewModel(factory = IndicatorsViewModel.Factory)
) {
    val data by viewModel.data.collectAsStateWithLifecycle()
    val style by viewModel.style.collectAsStateWithLifecycle()

    AdaptiveScreen { windowType ->
        val columns = when (windowType) {
            WindowType.Compact -> 1
            WindowType.Medium -> 2
            WindowType.Expanded -> 3
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                ScreenTopBar(title = "Індикатори", subtitle = "Власні компоненти на Canvas", onBack = onNavigateBack)
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                StyleSettings(
                    style = style,
                    onPalette = viewModel::setPalette,
                    onScale = viewModel::setScale,
                    onStroke = viewModel::setStrokeWidth,
                    onGain = viewModel::setVectorGain,
                    onGrid = viewModel::setShowGrid,
                    onReset = viewModel::resetStyle
                )
            }
            item { TiltCard(data, style) }
            item { CompassCard(data, style) }
            item {
                IndicatorCard("Вібрація гондоли", available = data.hasAccelerometer) {
                    ArcGauge(
                        value = data.vibration, minValue = 0.0, maxValue = 20.0,
                        label = "акселерометр", unit = SensorKind.VIBRATION.unit,
                        threshold = data.vibrationThreshold, style = style
                    )
                }
            }
            item {
                IndicatorCard("Швидкість вітру", available = true) {
                    ArcGauge(
                        value = data.windSpeed, minValue = 0.0, maxValue = 35.0,
                        label = "імітація анемометра", unit = SensorKind.WIND_SPEED.unit,
                        threshold = data.windThreshold, style = style
                    )
                }
            }
            item {
                IndicatorCard("Температура генератора", available = true) {
                    ArcGauge(
                        value = data.generatorTemp, minValue = 0.0, maxValue = 120.0,
                        label = "імітація датчика", unit = SensorKind.GEN_TEMP.unit,
                        threshold = data.tempThreshold, style = style
                    )
                }
            }
        }
    }
}

@Composable
private fun IndicatorCard(title: String, available: Boolean, content: @Composable () -> Unit) {
    InfoCard {
        SectionTitle(title)
        if (available) content()
        else Text("Цей телефон не має потрібного датчика", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TiltCard(data: IndicatorData, style: IndicatorStyle) {
    IndicatorCard("Нахил щогли", available = data.hasAccelerometer) {
        TiltIndicator(
            accelX = data.accel.getOrElse(0) { 0f },
            accelY = data.accel.getOrElse(1) { 0f },
            accelZ = data.accel.getOrElse(2) { 9.81f },
            style = style
        )
        Text(
            "Нахиліть телефон, і кулька зміститься. Понад 15° кулька стає червоною",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun CompassCard(data: IndicatorData, style: IndicatorStyle) {
    IndicatorCard("Компас і вектори", available = data.hasAccelerometer || data.hasCompass) {
        VectorCompass(headingDeg = data.headingDeg, accel = data.accel, gyro = data.gyro, style = style)
        Spacer(Modifier.height(8.dp))
        Text(
            data.headingDeg?.let { "Азимут ${it.toInt()}°" } ?: "Магнітометр недоступний",
            fontWeight = FontWeight.SemiBold
        )
        LegendRow(style.palette.primary, "Акселерометр (x, y)")
        LegendRow(style.palette.accent, if (data.hasGyroscope) "Гіроскоп (кутова швидкість)" else "Гіроскоп недоступний")
    }
}

@Composable
private fun LegendRow(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall)
    }
}

// Панель налаштування вигляду компонентів
@Composable
private fun StyleSettings(
    style: IndicatorStyle,
    onPalette: (IndicatorPalette) -> Unit,
    onScale: (Float) -> Unit,
    onStroke: (Float) -> Unit,
    onGain: (Float) -> Unit,
    onGrid: (Boolean) -> Unit,
    onReset: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Вигляд", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Сховати" else "Налаштувати") }
        }
        FilterChipsRow(IndicatorPalette.values().toList(), style.palette, { it.label }, onPalette)
        if (expanded) {
            SliderRow("Масштаб", style.scale, IndicatorsViewModel.MIN_SCALE..IndicatorsViewModel.MAX_SCALE, onScale)
            SliderRow("Товщина ліній", style.strokeWidth, 0.5f..2.5f, onStroke)
            SliderRow("Підсилення векторів", style.vectorGain, 0.25f..4f, onGain)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Сітка і поділки", modifier = Modifier.weight(1f))
                Switch(checked = style.showGrid, onCheckedChange = onGrid)
            }
            TextButton(onClick = onReset) { Text("Скинути вигляд") }
        }
    }
}

@Composable
private fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column {
        Text("$label: ${"%.2f".format(value)}", style = MaterialTheme.typography.bodySmall)
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}
