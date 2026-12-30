package solar.master

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.absoluteValue
import kotlin.math.roundToInt

// Match the centre of the bar drawn in each of the 24 equal-width slots.
// Prioritize the selected hour, then endpoints, then the remaining reference labels.
internal fun hourLabelPositions(plot: Int, widths: Map<Int, Int>, gap: Int): Map<Int, Int> {
    val placed = mutableMapOf<Int, Int>()
    for ((hour, width) in widths) {
        val x = (plot * (hour + .5f) / 24 - width / 2f).roundToInt().coerceIn(0, plot - width)
        if (placed.none { (other, left) -> x < left + widths.getValue(other) + gap && left < x + width + gap }) {
            placed[hour] = x
        }
    }
    return placed
}

@Composable
private fun HourAxis(selected: Int) {
    val ticks = listOf(selected, 0, 23, 12, 6, 18).distinct()
    Layout(content = {
        ticks.forEach { hour ->
            if (hour == selected) Text("$hour h", color = MaterialTheme.colorScheme.tertiary,
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
            else ChartNote("$hour h")
        }
    }, modifier = Modifier.fillMaxWidth()) { children, constraints ->
        val labels = ticks.zip(children.map { it.measure(constraints.copy(minWidth = 0)) }).toMap()
        val width = constraints.maxWidth
        val positions = hourLabelPositions(width, labels.mapValues { it.value.width }, 6.dp.roundToPx())
        layout(width, labels.values.maxOf { it.height }) {
            positions.forEach { (hour, x) -> labels.getValue(hour).place(x, 0) }
        }
    }
}

@Composable
internal fun HourAndDay(distribution: Distribution) {
    val colors = MaterialTheme.colorScheme
    val peak = distribution.peakHour
    val hours = distribution.byHour
    var selectedHour by rememberSaveable { mutableIntStateOf(peak ?: 0) }
    ChartNote("Descarga acumulada por hora local en las últimas 12 semanas.")
    val high = hours.filterNotNull().maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
    Canvas(Modifier.fillMaxWidth().height(100.dp)) {
        val slot = size.width / 24
        hours.forEachIndexed { hour, wh ->
            val height = ((wh ?: 0.0) / high).toFloat() * size.height
            val h = maxOf(height, 2.dp.toPx())
            val color = when {
                wh == null -> colors.outlineVariant
                hour == selectedHour -> colors.tertiary
                else -> colors.primary
            }
            drawRect(color, Offset(slot * (hour + .1f), size.height - h), Size(slot * .8f, h))
        }
    }
    HourAxis(selectedHour)
    val hourValue = hours[selectedHour]?.let { kWhText(it) } ?: "Sin datos"
    Slider(
        value = selectedHour.toFloat(), onValueChange = { selectedHour = it.roundToInt() },
        valueRange = 0f..23f, steps = 22,
        modifier = Modifier.semantics {
            contentDescription = "Hora local"
            stateDescription = "$selectedHour h · $hourValue"
        },
    )
    ChartLine("$selectedHour h", hourValue)
    ChartNote(when {
        peak != null -> "Mayor descarga acumulada a las $peak h."
        distribution.daily.isEmpty() -> "Sin cobertura reciente."
        else -> "Sin descarga registrada."
    })
    Text("Últimas 12 semanas", fontWeight = FontWeight.Bold)
    ChartNote("Cada fila termina el mismo día de la semana que hoy. El gris indica días sin datos.")
    val maxDay = distribution.daily.values.maxOfOrNull { it.outWh }?.coerceAtLeast(1.0) ?: 1.0
    val formatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("es-ES"))
    var daysAgo by rememberSaveable { mutableIntStateOf(0) }
    val selected = distribution.today.minusDays(daysAgo.toLong())
    val selectedValue = distribution.daily[selected]?.let { kWhText(it.outWh) } ?: "Sin datos"
    Canvas(Modifier.fillMaxWidth().height(288.dp).pointerInput(Unit) {
        detectTapGestures { p ->
            val row = (p.y * 12 / size.height).toInt().coerceIn(0, 11)
            val col = (p.x * 7 / size.width).toInt().coerceIn(0, 6)
            daysAgo = 83 - (row * 7 + col)
        }
    }) {
        val gap = 2.dp.toPx()
        val radius = CornerRadius(4.dp.toPx())
        val w = size.width / 7
        val h = size.height / 12
        val tile = Size(w - 2 * gap, h - 2 * gap)
        repeat(84) { i ->
            val ago = 83 - i
            val date = distribution.today.minusDays(ago.toLong())
            val wh = distribution.daily[date]?.outWh
            val color = if (wh == null) colors.outlineVariant else
                colors.primary.copy(alpha = .18f + .82f * (wh / maxDay).toFloat())
            val origin = Offset(i % 7 * w + gap, i / 7 * h + gap)
            drawRoundRect(color, origin, tile, radius)
            if (ago == daysAgo) drawRoundRect(colors.onSurface, origin, tile, radius, style = Stroke(gap))
        }
    }
    ChartNote("Toca un día o mueve el control para ver su descarga.")
    Slider(
        value = (83 - daysAgo).toFloat(), onValueChange = { daysAgo = 83 - it.roundToInt() },
        valueRange = 0f..83f, steps = 82,
        modifier = Modifier.semantics {
            contentDescription = "Día"
            stateDescription = "${formatter.format(selected)} · $selectedValue"
        },
    )
    ChartLine(formatter.format(selected), selectedValue)
}

@Composable
internal fun CellMatrix(data: ChartData) {
    val trends = remember(data) { data.trends() }
    if (trends.none { item -> item.values.any { it != null } }) {
        ChartNote("Sin intervalos con las ocho celdas en este periodo.")
    } else {
        ChartNote("Últimos intervalos del periodo. Azul por debajo de la media y ámbar por encima. Gris sin datos.")
        val colors = MaterialTheme.colorScheme
        val amber = amberInk()
        val length = trends.first().values.size
        var cursor by rememberSaveable { mutableIntStateOf(0) }
        val offset = cursor.coerceIn(0, length - 1)
        val time = stamp(data.points[data.points.lastIndex - offset].first)
        ChartNote(time)
        if (length > 1) Slider(
            value = (length - 1 - offset).toFloat(), onValueChange = { cursor = length - 1 - it.roundToInt() },
            valueRange = 0f..(length - 1).toFloat(), steps = length - 2,
            modifier = Modifier.semantics { contentDescription = "Intervalo"; stateDescription = time },
        )
        trends.forEachIndexed { i, trend ->
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                ChartNote("C${i + 1}")
                Canvas(Modifier.weight(1f).height(20.dp)) {
                    val slot = size.width / length
                    trend.values.forEachIndexed { index, value ->
                        val color = when {
                            value == null -> colors.outlineVariant
                            value > 0 -> amber
                            else -> colors.primary
                        }
                        val alpha = if (value == null) 1f else (.1f + value.absoluteValue.toFloat() / 25).coerceAtMost(1f)
                        drawRect(color, Offset(index * slot, 0f), Size(slot * .86f, size.height), alpha)
                    }
                    val x = (length - offset - .57f) * slot
                    drawLine(colors.onSurface, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                }
                ChartNote(fmt(trend.values[length - 1 - offset], 1, " mV"),
                    Modifier.width(76.dp * LocalDensity.current.fontScale))
            }
        }
    }
    val flags = trends.mapIndexedNotNull { i, row -> row.recurrentLow?.let { "C${i + 1} · $it intervalos" } }
    ChartNote(if (flags.isEmpty()) "Sin evidencia suficiente de desviación recurrente."
        else "Más de 15 mV por debajo en al menos 5 intervalos y más del 25 % del periodo. ${flags.joinToString()}")
}
