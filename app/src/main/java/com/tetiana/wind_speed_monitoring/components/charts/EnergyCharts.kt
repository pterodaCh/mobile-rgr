package com.tetiana.wind_speed_monitoring.components.charts

import android.annotation.SuppressLint
import android.content.Context
import android.widget.TextView
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.github.mikephil.charting.charts.BarChart
import com.github.mikephil.charting.charts.BarLineChartBase
import com.github.mikephil.charting.charts.CombinedChart
import com.github.mikephil.charting.components.LimitLine
import com.github.mikephil.charting.components.MarkerView
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.data.BarData
import com.github.mikephil.charting.data.BarDataSet
import com.github.mikephil.charting.data.BarEntry
import com.github.mikephil.charting.data.CombinedData
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.data.LineData
import com.github.mikephil.charting.data.LineDataSet
import com.github.mikephil.charting.formatter.IndexAxisValueFormatter
import com.github.mikephil.charting.formatter.ValueFormatter
import com.github.mikephil.charting.highlight.Highlight
import com.github.mikephil.charting.listener.OnChartValueSelectedListener
import com.github.mikephil.charting.utils.MPPointF
import com.tetiana.wind_speed_monitoring.R
import com.tetiana.wind_speed_monitoring.domain.logic.CategoryEnergy
import com.tetiana.wind_speed_monitoring.domain.logic.EnergyBucket
import com.tetiana.wind_speed_monitoring.domain.logic.EnergyStats
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

//
//  Графіки на бібліотеці MPAndroidChart (практичне заняття 19).
//
//  MPAndroidChart це звичайні Android View, тому в Compose ми вбудовуємо їх через AndroidView.
//  factory створює графік один раз і налаштовує жести.
//  update викликається при кожній зміні даних зі StateFlow і перебудовує набори даних.
//  Масштаб: щипок двома пальцями, подвійний дотик або кнопки "+", "−", "Скинути".
//  Підказка: натискання на стовпчик або точку показує MarkerView з деталями
//

// Кольори з теми Compose, перетворені в ARGB для View
data class ChartColors(
    val bar: Int,
    val line: Int,
    val average: Int,
    val peak: Int,
    val text: Int,
    val grid: Int
)

@Composable
fun rememberChartColors(): ChartColors {
    val scheme = MaterialTheme.colorScheme
    return ChartColors(
        bar = scheme.primary.copy(alpha = 0.75f).toArgb(),
        line = scheme.tertiary.toArgb(),
        average = scheme.secondary.toArgb(),
        peak = scheme.error.toArgb(),
        text = scheme.onSurface.toArgb(),
        grid = scheme.outlineVariant.toArgb()
    )
}

// Підказка, яка з'являється над вибраною точкою
@SuppressLint("ViewConstructor")
class TextMarkerView(context: Context, private val textFor: (Entry) -> String) :
    MarkerView(context, R.layout.chart_marker) {

    private val label: TextView = findViewById(R.id.markerText)

    override fun refreshContent(e: Entry?, highlight: Highlight?) {
        label.text = e?.let(textFor).orEmpty()
        super.refreshContent(e, highlight)
    }

    // Підказка стоїть над точкою по центру
    override fun getOffset(): MPPointF = MPPointF(-(width / 2f), -height.toFloat() - 12f)
}

// Спільні налаштування осей і жестів
private fun BarLineChartBase<*>.applyCommonStyle(colors: ChartColors) {
    description.isEnabled = false
    setNoDataText("Немає даних")
    setNoDataTextColor(colors.text)
    setPinchZoom(true)
    setScaleEnabled(true)
    isDoubleTapToZoomEnabled = true
    isDragEnabled = true
    legend.textColor = colors.text
    axisRight.isEnabled = false
    axisLeft.textColor = colors.text
    axisLeft.gridColor = colors.grid
    axisLeft.axisMinimum = 0f
    xAxis.position = XAxis.XAxisPosition.BOTTOM
    xAxis.textColor = colors.text
    xAxis.setDrawGridLines(false)
    xAxis.granularity = 1f
}

//
//  Головний графік: стовпчики енергії за проміжок і лінія ковзного середнього
//  для того самого набору даних. Пунктирні лінії показують середнє і пік
//
@Composable
fun EnergyTimeChart(
    buckets: List<EnergyBucket>,
    movingAverage: List<Double>,
    stats: EnergyStats,
    showBars: Boolean,
    showLine: Boolean,
    onSelect: (EnergyBucket?) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = rememberChartColors()
    var chartRef by remember { mutableStateOf<CombinedChart?>(null) }
    val timeFormat = remember { SimpleDateFormat("dd.MM HH:mm", Locale("uk")) }

    AndroidView(
        modifier = modifier.fillMaxWidth().height(300.dp),
        factory = { context ->
            CombinedChart(context).apply {
                applyCommonStyle(palette)
                setDrawOrder(arrayOf(CombinedChart.DrawOrder.BAR, CombinedChart.DrawOrder.LINE))
                xAxis.labelRotationAngle = -35f
                chartRef = this
            }
        },
        update = { chart ->
            val currentBuckets = buckets
            val bucketAt: (Float) -> EnergyBucket? = { x -> currentBuckets.getOrNull(x.toInt()) }

            chart.xAxis.valueFormatter = object : ValueFormatter() {
                override fun getFormattedValue(value: Float): String =
                    bucketAt(value)?.let { timeFormat.format(Date(it.startTime)) }.orEmpty()
            }
            chart.xAxis.axisMinimum = -0.5f
            chart.xAxis.axisMaximum = currentBuckets.size - 0.5f

            val marker = TextMarkerView(chart.context) { entry ->
                val b = bucketAt(entry.x)
                if (b == null) "" else
                    "${timeFormat.format(Date(b.startTime))}\nЕнергія: ${b.energyKwh} кВт·год\n" +
                        "Середнє (3): ${movingAverage.getOrNull(b.index) ?: 0.0}\nВітер: ${b.avgWind} м/с\nЗаписів: ${b.measurementCount}"
            }
            marker.chartView = chart
            chart.marker = marker

            val data = CombinedData()
            if (showBars) {
                val barSet = BarDataSet(currentBuckets.map { BarEntry(it.index.toFloat(), it.energyKwh.toFloat()) }, "Енергія, кВт·год").apply {
                    color = palette.bar
                    setDrawValues(false)
                    highLightAlpha = 90
                }
                data.setData(BarData(barSet).apply { barWidth = 0.7f })
            }
            if (showLine) {
                val sets = mutableListOf<LineDataSet>()
                // У режимі "лише лінія" показуємо і сирі значення, і середнє
                if (!showBars) {
                    sets += LineDataSet(currentBuckets.map { Entry(it.index.toFloat(), it.energyKwh.toFloat()) }, "Енергія, кВт·год").apply {
                        color = palette.bar
                        lineWidth = 2f
                        setDrawCircles(false)
                        setDrawValues(false)
                    }
                }
                sets += LineDataSet(movingAverage.mapIndexed { i, v -> Entry(i.toFloat(), v.toFloat()) }, "Ковзне середнє").apply {
                    color = palette.line
                    lineWidth = 2.5f
                    mode = LineDataSet.Mode.CUBIC_BEZIER
                    setDrawCircles(false)
                    setDrawValues(false)
                }
                data.setData(LineData(sets.toList()))
            }
            chart.data = data

            // Додаткові показники прямо на графіку
            chart.axisLeft.removeAllLimitLines()
            if (stats.averageKwh > 0) {
                chart.axisLeft.addLimitLine(limitLine(stats.averageKwh.toFloat(), "Середнє ${stats.averageKwh}", palette.average, palette.text))
                chart.axisLeft.addLimitLine(limitLine(stats.peakKwh.toFloat(), "Пік ${stats.peakKwh}", palette.peak, palette.text))
            }

            chart.setOnChartValueSelectedListener(object : OnChartValueSelectedListener {
                override fun onValueSelected(e: Entry?, h: Highlight?) {
                    onSelect(e?.let { bucketAt(it.x) })
                }

                override fun onNothingSelected() = onSelect(null)
            })
            chart.notifyDataSetChanged()
            chart.invalidate()
        }
    )
    ZoomControls(chartRef)
}

private fun limitLine(value: Float, label: String, color: Int, textColor: Int) = LimitLine(value, label).apply {
    lineColor = color
    lineWidth = 1.5f
    enableDashedLine(12f, 8f, 0f)
    this.textColor = textColor
    textSize = 10f
    labelPosition = LimitLine.LimitLabelPosition.RIGHT_TOP
}

// Кнопки масштабу для тих, кому незручно щипати екран
@Composable
fun ZoomControls(chart: BarLineChartBase<*>?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { chart?.zoomIn() }) { Text("+") }
        OutlinedButton(onClick = { chart?.zoomOut() }) { Text("−") }
        OutlinedButton(onClick = { chart?.fitScreen() }) { Text("Скинути масштаб") }
    }
}

//
//  Стовпчиковий графік порівняння категорій (станцій або турбін).
//  Підказка показує енергію, частку від загальної і середній вітер
//
@Composable
fun CategoryBarChart(categories: List<CategoryEnergy>, modifier: Modifier = Modifier) {
    val palette = rememberChartColors()
    var chartRef by remember { mutableStateOf<BarChart?>(null) }
    AndroidView(
        modifier = modifier.fillMaxWidth().height(260.dp),
        factory = { context ->
            BarChart(context).apply {
                applyCommonStyle(palette)
                setFitBars(true)
                legend.isEnabled = false
                chartRef = this
            }
        },
        update = { chart ->
            val current = categories
            chart.xAxis.valueFormatter = IndexAxisValueFormatter(current.map { it.name })
            chart.xAxis.labelRotationAngle = if (current.size > 3) -30f else 0f
            chart.xAxis.labelCount = current.size

            val marker = TextMarkerView(chart.context) { entry ->
                current.getOrNull(entry.x.toInt())?.let {
                    "${it.name}\nЕнергія: ${it.energyKwh} кВт·год\nЧастка: ${it.sharePercent}%\nВітер: ${it.avgWind} м/с"
                }.orEmpty()
            }
            marker.chartView = chart
            chart.marker = marker

            val set = BarDataSet(current.mapIndexed { i, c -> BarEntry(i.toFloat(), c.energyKwh.toFloat()) }, "Енергія").apply {
                setColors(categoryColors(palette, current.size))
                setDrawValues(true)
                valueTextColor = palette.text
            }
            chart.data = BarData(set).apply { barWidth = 0.6f }
            chart.notifyDataSetChanged()
            chart.invalidate()
        }
    )
    ZoomControls(chartRef)
}

// Різні кольори для сусідніх стовпчиків, щоб категорії легко розрізняти
private fun categoryColors(palette: ChartColors, count: Int): List<Int> {
    val base = listOf(palette.bar, palette.line, palette.average, palette.peak)
    return List(count.coerceAtLeast(1)) { base[it % base.size] }
}
