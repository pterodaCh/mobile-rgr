package com.tetiana.wind_speed_monitoring.components.sensors

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

//
//  Користувацькі Compose компоненти для сенсорів (практичне заняття 20).
//
//  Спільний принцип.
//  1. Компонент отримує готові значення сенсора як параметри. Він не знає про SensorManager.
//     Дані приходять з ViewModel через StateFlow, тому компонент перемальовується сам.
//  2. animateFloatAsState плавно веде стрілку або кульку до нового значення.
//     Сенсор оновлюється 4 рази за секунду, а анімація заповнює проміжки.
//  3. Малювання йде на Canvas. Розміри рахуємо від size, тому компонент масштабується.
//  4. IndicatorStyle задає кольори, масштаб, товщину ліній і сітку.
//     Користувач змінює його на екрані "Індикатори"
//

// Набір кольорів компонента
enum class IndicatorPalette(val label: String, val primary: Color, val secondary: Color, val accent: Color) {
    WIND("Вітер", Color(0xFF1E88E5), Color(0xFF26A69A), Color(0xFFFFB300)),
    SUNSET("Захід", Color(0xFFF4511E), Color(0xFF8E24AA), Color(0xFFFDD835)),
    FOREST("Ліс", Color(0xFF2E7D32), Color(0xFF6D4C41), Color(0xFFC0CA33)),
    MONO("Моно", Color(0xFF455A64), Color(0xFF90A4AE), Color(0xFF263238))
}

// Налаштування вигляду. scale змінює розмір, vectorGain підсилює стрілки векторів
data class IndicatorStyle(
    val palette: IndicatorPalette = IndicatorPalette.WIND,
    val scale: Float = 1f,
    val strokeWidth: Float = 1f,
    val vectorGain: Float = 1f,
    val showGrid: Boolean = true
)

private val AlarmColor = Color(0xFFD32F2F)

// ======================= Міні графік історії =======================

//
//  Sparkline це маленький лінійний графік без осей.
//  Пунктир показує поріг. Лінія стає червоною, якщо останнє значення за порогом
//
@Composable
fun Sparkline(
    values: List<Double>,
    color: Color,
    modifier: Modifier = Modifier,
    threshold: Double? = null,
    alarm: Boolean = false
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.fillMaxWidth().height(48.dp)) {
        if (values.size < 2) return@Canvas
        val minV = min(values.min(), threshold ?: values.min())
        val maxV = maxOf(values.max(), threshold ?: values.max())
        val span = (maxV - minV).takeIf { it > 1e-9 } ?: 1.0
        fun yOf(v: Double) = (size.height - ((v - minV) / span * size.height)).toFloat()
        val stepX = size.width / (values.size - 1)

        if (threshold != null) {
            val y = yOf(threshold)
            drawLine(gridColor, Offset(0f, y), Offset(size.width, y), 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
        }
        val path = Path()
        values.forEachIndexed { i, v ->
            val p = Offset(i * stepX, yOf(v))
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        drawPath(path, if (alarm) AlarmColor else color, style = Stroke(width = 3f, cap = StrokeCap.Round))
    }
}

// ======================= Кругова шкала =======================

//
//  ArcGauge це шкала на 270 градусів зі стрілкою.
//  Зелена частина від 0 до порогу, червона після порогу.
//  spring анімація дає легке "перехльостування" стрілки, як у справжнього приладу
//
@Composable
fun ArcGauge(
    value: Double,
    minValue: Double,
    maxValue: Double,
    label: String,
    unit: String,
    modifier: Modifier = Modifier,
    threshold: Double? = null,
    alarmAbove: Boolean = true,
    style: IndicatorStyle = IndicatorStyle()
) {
    val fraction = ((value - minValue) / (maxValue - minValue)).coerceIn(0.0, 1.0).toFloat()
    val animated by animateFloatAsState(
        targetValue = fraction,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "gauge"
    )
    val thresholdFraction = threshold?.let { ((it - minValue) / (maxValue - minValue)).coerceIn(0.0, 1.0).toFloat() }
    val inAlarm = threshold != null && (if (alarmAbove) value > threshold else value < threshold)
    val textMeasurer = rememberTextMeasurer()
    val onSurface = MaterialTheme.colorScheme.onSurface
    val track = MaterialTheme.colorScheme.surfaceVariant

    Canvas(modifier.fillMaxWidth().aspectRatio(1.15f)) {
        val stroke = 14.dp.toPx() * style.strokeWidth * style.scale.coerceIn(0.6f, 1.6f)
        val diameter = min(size.width, size.height * 1.1f) * 0.82f * style.scale.coerceIn(0.5f, 1.2f)
        val topLeft = Offset((size.width - diameter) / 2, (size.height - diameter) / 2 + stroke / 2)
        val arcSize = Size(diameter, diameter)
        val center = Offset(topLeft.x + diameter / 2, topLeft.y + diameter / 2)

        drawArc(track, START_ANGLE, SWEEP, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        // Кольорові зони норми і тривоги
        if (thresholdFraction != null) {
            val normalSweep = SWEEP * thresholdFraction
            val normalColor = style.palette.secondary.copy(alpha = 0.35f)
            val alarmZone = AlarmColor.copy(alpha = 0.3f)
            if (alarmAbove) {
                drawArc(normalColor, START_ANGLE, normalSweep, false, topLeft, arcSize, style = Stroke(stroke))
                drawArc(alarmZone, START_ANGLE + normalSweep, SWEEP - normalSweep, false, topLeft, arcSize, style = Stroke(stroke))
            } else {
                drawArc(alarmZone, START_ANGLE, normalSweep, false, topLeft, arcSize, style = Stroke(stroke))
                drawArc(normalColor, START_ANGLE + normalSweep, SWEEP - normalSweep, false, topLeft, arcSize, style = Stroke(stroke))
            }
        }
        // Заповнення до поточного значення
        drawArc(
            if (inAlarm) AlarmColor else style.palette.primary,
            START_ANGLE, SWEEP * animated, false, topLeft, arcSize,
            style = Stroke(stroke * 0.45f, cap = StrokeCap.Round)
        )
        if (style.showGrid) drawTicks(center, diameter / 2 - stroke, onSurface.copy(alpha = 0.4f))

        // Стрілка
        val angle = Math.toRadians((START_ANGLE + SWEEP * animated).toDouble())
        val needleLength = diameter / 2 - stroke * 1.4f
        val tip = Offset(center.x + (cos(angle) * needleLength).toFloat(), center.y + (sin(angle) * needleLength).toFloat())
        drawLine(style.palette.accent, center, tip, strokeWidth = 4.dp.toPx() * style.strokeWidth, cap = StrokeCap.Round)
        drawCircle(style.palette.accent, radius = 7.dp.toPx(), center = center)

        // Значення під центром
        val valueLayout = textMeasurer.measure(
            "${formatValue(value)} $unit",
            TextStyle(fontSize = (18 * style.scale.coerceIn(0.7f, 1.4f)).sp, fontWeight = FontWeight.Bold, color = if (inAlarm) AlarmColor else onSurface)
        )
        drawText(valueLayout, topLeft = Offset(center.x - valueLayout.size.width / 2, center.y + diameter * 0.18f))
        val labelLayout = textMeasurer.measure(label, TextStyle(fontSize = 12.sp, color = onSurface.copy(alpha = 0.7f)))
        drawText(labelLayout, topLeft = Offset(center.x - labelLayout.size.width / 2, center.y + diameter * 0.18f + valueLayout.size.height))
    }
}

private const val START_ANGLE = 135f
private const val SWEEP = 270f

private fun DrawScope.drawTicks(center: Offset, radius: Float, color: Color) {
    for (i in 0..10) {
        val angle = Math.toRadians((START_ANGLE + SWEEP * i / 10).toDouble())
        val outer = Offset(center.x + (cos(angle) * radius).toFloat(), center.y + (sin(angle) * radius).toFloat())
        val innerRadius = radius - if (i % 5 == 0) 14f else 8f
        val inner = Offset(center.x + (cos(angle) * innerRadius).toFloat(), center.y + (sin(angle) * innerRadius).toFloat())
        drawLine(color, inner, outer, strokeWidth = 2f)
    }
}

private fun formatValue(value: Double): String =
    if (abs(value) >= 100) value.toInt().toString() else "%.1f".format(value)

// ======================= Індикатор нахилу =======================

//
//  Рівень з кулькою. Вхід це осі акселерометра x і y у м/с².
//  Коли телефон лежить рівно, кулька в центрі.
//  Нахил зсуває кульку, як бульбашку в будівельному рівні.
//  Кут нахилу рахуємо як atan від горизонтальної складової до вертикальної
//
@Composable
fun TiltIndicator(
    accelX: Float,
    accelY: Float,
    accelZ: Float,
    modifier: Modifier = Modifier,
    style: IndicatorStyle = IndicatorStyle(),
    alarmAngle: Float = 15f
) {
    val g = 9.81f
    val targetX = (-accelX / g).coerceIn(-1f, 1f)
    val targetY = (accelY / g).coerceIn(-1f, 1f)
    val x by animateFloatAsState(targetX, tween(220), label = "tiltX")
    val y by animateFloatAsState(targetY, tween(220), label = "tiltY")
    val angle = Math.toDegrees(atan2(sqrt(accelX * accelX + accelY * accelY).toDouble(), accelZ.toDouble())).toFloat()
    val inAlarm = angle > alarmAngle
    val textMeasurer = rememberTextMeasurer()
    val onSurface = MaterialTheme.colorScheme.onSurface
    val surface = MaterialTheme.colorScheme.surfaceVariant

    Canvas(modifier.fillMaxWidth().aspectRatio(1f)) {
        val radius = min(size.width, size.height) / 2 * 0.85f * style.scale.coerceIn(0.5f, 1.15f)
        val center = Offset(size.width / 2, size.height / 2)
        val line = 2.dp.toPx() * style.strokeWidth

        drawCircle(surface, radius, center)
        drawCircle(style.palette.secondary, radius, center, style = Stroke(line * 1.5f))
        if (style.showGrid) {
            listOf(0.33f, 0.66f).forEach { drawCircle(onSurface.copy(alpha = 0.25f), radius * it, center, style = Stroke(line)) }
            drawLine(onSurface.copy(alpha = 0.25f), Offset(center.x - radius, center.y), Offset(center.x + radius, center.y), line)
            drawLine(onSurface.copy(alpha = 0.25f), Offset(center.x, center.y - radius), Offset(center.x, center.y + radius), line)
        }
        val bubbleRadius = radius * 0.16f
        val maxShift = radius - bubbleRadius
        val bubble = Offset(center.x + x * maxShift, center.y + y * maxShift)
        drawCircle(if (inAlarm) AlarmColor else style.palette.primary, bubbleRadius, bubble)
        drawCircle(Color.White.copy(alpha = 0.5f), bubbleRadius * 0.35f, Offset(bubble.x - bubbleRadius * 0.3f, bubble.y - bubbleRadius * 0.3f))

        val layout = textMeasurer.measure(
            "%.1f°".format(angle),
            TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = if (inAlarm) AlarmColor else onSurface)
        )
        drawText(layout, topLeft = Offset(center.x - layout.size.width / 2, center.y + radius + 4.dp.toPx() - layout.size.height * 1.4f))
    }
}

// ======================= Компас з векторами =======================

//
//  Компас для кількох сенсорів одночасно.
//  1. Шкала зі сторонами світу обертається за азимутом магнітометра.
//     Обертання йде найкоротшим шляхом, щоб перехід 359° -> 1° не крутив шкалу на повне коло.
//  2. Стрілка primary це вектор акселерометра (x, y).
//  3. Стрілка accent це вектор гіроскопа (кутова швидкість навколо x і y).
//  vectorGain з налаштувань підсилює короткі вектори
//
@Composable
fun VectorCompass(
    headingDeg: Double?,
    accel: List<Float>,
    gyro: List<Float>,
    modifier: Modifier = Modifier,
    style: IndicatorStyle = IndicatorStyle()
) {
    val rotationTarget = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(headingDeg) {
        val heading = headingDeg?.toFloat() ?: return@LaunchedEffect
        val current = rotationTarget.floatValue
        val delta = ((heading - current) % 360 + 540) % 360 - 180
        rotationTarget.floatValue = current + delta
    }
    val rotation by animateFloatAsState(rotationTarget.floatValue, tween(300), label = "compass")
    val ax by animateFloatAsState(accel.getOrElse(0) { 0f }, tween(200), label = "ax")
    val ay by animateFloatAsState(accel.getOrElse(1) { 0f }, tween(200), label = "ay")
    val gx by animateFloatAsState(gyro.getOrElse(0) { 0f }, tween(200), label = "gx")
    val gy by animateFloatAsState(gyro.getOrElse(1) { 0f }, tween(200), label = "gy")

    val textMeasurer = rememberTextMeasurer()
    val onSurface = MaterialTheme.colorScheme.onSurface
    val surface = MaterialTheme.colorScheme.surfaceVariant

    Canvas(modifier.fillMaxWidth().aspectRatio(1f)) {
        val radius = min(size.width, size.height) / 2 * 0.88f * style.scale.coerceIn(0.5f, 1.12f)
        val center = Offset(size.width / 2, size.height / 2)
        val line = 2.dp.toPx() * style.strokeWidth

        drawCircle(surface, radius, center)
        drawCircle(style.palette.secondary, radius, center, style = Stroke(line * 1.5f))

        // Шкала обертається проти азимуту, тому північ завжди показує на справжню північ
        rotate(-rotation, center) {
            for (deg in 0 until 360 step 15) {
                val a = Math.toRadians(deg - 90.0)
                val long = deg % 90 == 0
                val inner = radius - if (long) 18.dp.toPx() else 9.dp.toPx()
                drawLine(
                    onSurface.copy(alpha = if (long) 0.8f else 0.35f),
                    Offset(center.x + (cos(a) * inner).toFloat(), center.y + (sin(a) * inner).toFloat()),
                    Offset(center.x + (cos(a) * radius).toFloat(), center.y + (sin(a) * radius).toFloat()),
                    strokeWidth = line
                )
            }
            listOf("Пн" to 0.0, "Сх" to 90.0, "Пд" to 180.0, "Зх" to 270.0).forEach { (text, deg) ->
                val layout = textMeasurer.measure(
                    text,
                    TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (deg == 0.0) AlarmColor else onSurface)
                )
                val a = Math.toRadians(deg - 90)
                val r = radius - 32.dp.toPx()
                drawText(
                    layout,
                    topLeft = Offset(
                        center.x + (cos(a) * r).toFloat() - layout.size.width / 2,
                        center.y + (sin(a) * r).toFloat() - layout.size.height / 2
                    )
                )
            }
        }

        if (style.showGrid) {
            drawCircle(onSurface.copy(alpha = 0.15f), radius * 0.5f, center, style = Stroke(line))
        }

        // Вектори. Вісь y екрана дивиться вниз, тому y беремо з мінусом
        val accelScale = radius * 0.08f * style.vectorGain
        drawArrow(center, Offset(center.x - ax * accelScale, center.y + ay * accelScale), style.palette.primary, line * 2.2f)
        val gyroScale = radius * 0.25f * style.vectorGain
        drawArrow(center, Offset(center.x + gy * gyroScale, center.y + gx * gyroScale), style.palette.accent, line * 2.2f)
        drawCircle(onSurface, 5.dp.toPx(), center)
    }
}

// Стрілка з наконечником
private fun DrawScope.drawArrow(from: Offset, to: Offset, color: Color, width: Float) {
    val dx = to.x - from.x
    val dy = to.y - from.y
    val length = sqrt(dx * dx + dy * dy)
    if (length < 2f) return
    drawLine(color, from, to, width, cap = StrokeCap.Round)
    val angle = atan2(dy, dx)
    val head = width * 4
    val left = Offset(to.x - head * cos(angle - PI.toFloat() / 7), to.y - head * sin(angle - PI.toFloat() / 7))
    val right = Offset(to.x - head * cos(angle + PI.toFloat() / 7), to.y - head * sin(angle + PI.toFloat() / 7))
    val path = Path().apply {
        moveTo(to.x, to.y)
        lineTo(left.x, left.y)
        lineTo(right.x, right.y)
        close()
    }
    drawPath(path, color)
}
