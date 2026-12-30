package solar.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.pow

@Composable
internal fun ChartPeriods(selected: Int, onRange: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = when {
            maxWidth >= 336.dp * maxOf(1f, LocalDensity.current.fontScale) -> 7
            maxWidth >= 202.dp * LocalDensity.current.fontScale -> 4
            else -> 3
        }
        Column {
            periods.entries.chunked(columns).forEach { group ->
                Row(Modifier.fillMaxWidth()) {
                    for ((period, label) in group) {
                        val active = selected == period
                        Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (active) colors.primary.copy(alpha = 0.12f) else Color.Transparent)
                            .selectable(active, role = Role.Tab, onClick = { onRange(period) }),
                            contentAlignment = Alignment.Center) {
                            Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                                color = if (active) colors.primary else colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun HistoryChart(data: ChartData, selectedCell: Int?, inspection: Int) {
    val default = if (selectedCell == null) 0 else 6 + selectedCell.coerceIn(0, 7)
    // Key the saved metric itself. SaveableStateProvider can restore it after this tab leaves
    // composition, at which point rememberSaveable inputs alone no longer detect a new request.
    var index by key(default, inspection) { rememberSaveable { mutableIntStateOf(default) } }
    val metric = metrics[index]
    var overlay by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { menu = true }, shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = "Serie histórica · ${metric.label}" }) {
            Text(metric.label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
            Icon(Icons.Default.KeyboardArrowDown, null)
        }
        DropdownMenu(expanded = menu && LocalTabVisible.current, onDismissRequest = { menu = false }) {
            metrics.forEachIndexed { i, option ->
                DropdownMenuItem(text = { Text(option.label) }, modifier = Modifier.semantics { selected = i == index },
                    onClick = { index = i; menu = false })
            }
        }
    }
    if (index == 0) ChartToggle("Superponer carga (%)", overlay) { overlay = it }
    key(index, data.hours, inspection) { Graph(data, metric, index == 0 && overlay) }
    val samples = if (data.count == 1L) "1 muestra" else "${data.count} muestras"
    ChartNote("$samples · cobertura ${fmt(data.coverage, 1, " %")}")
}

@Composable
private fun Graph(data: ChartData, metric: Metric, overlay: Boolean) {
    val power = metric == metrics.first()
    val bounds = data.bounds
    var left by rememberSaveable { mutableStateOf<Long?>(null) }
    var right by rememberSaveable { mutableStateOf<Long?>(null) }
    var cursor by rememberSaveable { mutableStateOf<Long?>(null) }
    val window = if (left != null && right != null && right!! - left!! < bounds.width)
        TimeWindow(left!!, right!!).pan(0.0, bounds) else bounds
    fun move(next: TimeWindow, clear: Boolean = true) {
        left = next.start.takeIf { next != bounds }
        right = next.end.takeIf { next != bounds }
        if (clear) cursor = null
    }
    val visible = remember(data, window, metric) {
        data.points.filter { window.contains(it) && metric.read(it)?.isFinite() == true }
    }
    val index = visible.nearest(cursor ?: window.end)
    if (index == null) {
        Column(Modifier.fillMaxWidth().heightIn(min = 140.dp), verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Sin mediciones en este intervalo", fontWeight = FontWeight.SemiBold)
            ChartNote("Elige otro periodo o serie.")
        }
    } else {
        val item = visible[index]
        val value = fmt(metric.read(item), metric.decimals, " " + metric.unit)
        Plot(visible, item, metric, overlay, window, bounds,
            onScrub = { cursor = it }, onPan = { move(it) })
        ChartNote(if (power) "Potencia media · + carga / − descarga" else "${metric.label} · Hora local")
        ChartLine(stamp(item.first), value)
        if (power) ChartNote("Mín. ${fmt(item.low, 0, " W")} · Máx. ${fmt(item.high, 0, " W")} · SOC ${fmt(item.soc, 1, " %")}")
    }
    if (index != null || window != bounds) {
        GraphControls(index, visible.lastIndex, window, bounds,
            onStep = { if (index != null) cursor = visible[index + it].center },
            onZoom = { move(window.zoom(it, cursor ?: index?.let { i -> visible[i].center }, bounds), false) },
            onReset = { move(bounds) },
            onPan = { move(window.pan(it, bounds)) })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GraphControls(
    index: Int?, last: Int, window: TimeWindow, bounds: TimeWindow,
    onStep: (Int) -> Unit, onZoom: (Double) -> Unit, onReset: () -> Unit, onPan: (Double) -> Unit,
) {
    @Composable fun Control(symbol: String, label: String, enabled: Boolean, action: () -> Unit) {
        TextButton(onClick = action, enabled = enabled, modifier = Modifier.width(48.dp)
            .semantics { contentDescription = label }, contentPadding = PaddingValues(0.dp)) {
            Text(symbol, style = MaterialTheme.typography.titleLarge)
        }
    }
    val zoomed = window != bounds
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val narrow = maxWidth < 192.dp + 113.dp * LocalDensity.current.fontScale
        Column {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Control("‹", "Lectura anterior", index != null && index > 0) { onStep(-1) }
                Control("−", "Alejar", zoomed) { onZoom(0.5) }
                if (!narrow) TextButton(onClick = onReset, contentPadding = PaddingValues(0.dp)) { Text("Restablecer") }
                Control("+", "Acercar", index != null && window.width > bounds.width / 60) { onZoom(2.0) }
                Control("›", "Lectura siguiente", index != null && index < last) { onStep(1) }
            }
            if (narrow) TextButton(onClick = onReset, modifier = Modifier.fillMaxWidth()) { Text("Restablecer") }
            if (zoomed) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                OutlinedButton(enabled = window.start > bounds.start, onClick = { onPan(-0.35) }) { Text("Más atrás") }
                OutlinedButton(enabled = window.end < bounds.end, onClick = { onPan(0.35) }) { Text("Más adelante") }
            }
        }
    }
}

@Composable
internal fun amberInk() = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f)
    Color(0xffffbf58) else Color(0xff965400)

@Composable
private fun Plot(
    points: List<HistoryPoint>, selected: HistoryPoint, metric: Metric, overlay: Boolean,
    window: TimeWindow, bounds: TimeWindow, onScrub: (Long) -> Unit, onPan: (TimeWindow) -> Unit,
) {
    val power = metric == metrics.first()
    val colors = MaterialTheme.colorScheme
    val amber = amberInk()
    val (low, high) = remember(points, metric) {
        val lower = points.minOf { if (power) minOf(0.0, it.low ?: it.power!!) else metric.read(it)!! }
        val upper = points.maxOf { if (power) maxOf(0.0, it.high ?: it.power!!) else metric.read(it)!! }
        val extra = if (lower == upper) 10.0.pow(-metric.decimals) else 0.0
        (lower - extra) to (upper + extra)
    }
    @Composable fun Axis(v: Double, secondary: String) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ChartNote(fmt(v, metric.decimals))
            if (overlay) Text(secondary, color = colors.tertiary, style = MaterialTheme.typography.bodyMedium)
        }
    }
    val currentWindow by rememberUpdatedState(window)
    val cursorPoint by rememberUpdatedState(selected)
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Axis(high, "100 %")
        Spacer(Modifier.fillMaxWidth().height(148.dp)
            .semantics { contentDescription = "Historial en hora local · ${metric.label}" }
            .pointerInput(bounds) {
                detectTapGestures { p -> onScrub(currentWindow.timeAt(p.x / size.width)) }
            }
            .pointerInput(bounds) {
                detectHorizontalDragGestures { change, delta ->
                    if (currentWindow == bounds) onScrub(bounds.timeAt(change.position.x / size.width))
                    else onPan(currentWindow.pan(-delta.toDouble() / size.width, bounds))
                }
            }.drawWithCache {
                val pad = 5.dp.toPx()
                fun x(p: HistoryPoint) = pad + (size.width - 2 * pad) * window.fraction(p.center)
                fun y(v: Double) = pad + (size.height - 2 * pad) * ((high - v) / (high - low)).toFloat()
                fun point(p: HistoryPoint) = Offset(x(p), y(metric.read(p)!!))
                fun paint(color: Color, width: Float, round: Boolean = false) = Paint().apply {
                    this.color = color
                    strokeWidth = width
                    if (round) strokeCap = StrokeCap.Round
                }
                // Batch independent line segments and dots. Never join gaps or
                // omit extrema, isolated samples, or optional charge markers.
                val samples = FloatArray(points.size * 2)
                val lines = FloatArray((points.size - 1) * 4)
                val extrema = if (power) FloatArray(points.size * 4) else FloatArray(0)
                val soc = if (overlay) FloatArray(samples.size) else FloatArray(0)
                var lineCount = 0
                var extremaCount = 0
                var socCount = 0
                points.forEachIndexed { i, p ->
                    val here = point(p)
                    samples[i * 2] = here.x
                    samples[i * 2 + 1] = here.y
                    if (power && p.low != null && p.high != null) {
                        extrema[extremaCount++] = here.x
                        extrema[extremaCount++] = y(p.low)
                        extrema[extremaCount++] = here.x
                        extrema[extremaCount++] = y(p.high)
                    }
                    if (i > 0 && points[i - 1].connectsTo(p)) {
                        lines[lineCount++] = samples[i * 2 - 2]
                        lines[lineCount++] = samples[i * 2 - 1]
                        lines[lineCount++] = here.x
                        lines[lineCount++] = here.y
                    }
                    if (overlay && p.soc != null && p.soc in 0.0..100.0) {
                        soc[socCount++] = here.x
                        soc[socCount++] = pad + (size.height - 2 * pad) * (1f - p.soc.toFloat() / 100f)
                    }
                }
                val rangeInk = paint(colors.primary.copy(alpha = 0.25f), 2.dp.toPx())
                val lineInk = paint(colors.primary, 1.8.dp.toPx())
                val pointInk = paint(colors.primary, 2.8.dp.toPx(), true)
                val chargeInk = paint(colors.tertiary, 2.6.dp.toPx(), true)
                onDrawBehind {
                    fun grid(v: Double, color: Color) =
                        drawLine(color, Offset(0f, y(v)), Offset(size.width, y(v)), 1.dp.toPx())
                    grid(high, colors.outlineVariant)
                    grid(low, colors.outlineVariant)
                    if (power) grid(0.0, colors.onSurfaceVariant.copy(alpha = .65f))
                    drawIntoCanvas {
                        // Compose 1.8 drawRawPoints loops over individual primitives.
                        val canvas = it.nativeCanvas
                        if (extremaCount > 0) canvas.drawLines(extrema, 0, extremaCount, rangeInk.asFrameworkPaint())
                        if (lineCount > 0) canvas.drawLines(lines, 0, lineCount, lineInk.asFrameworkPaint())
                        canvas.drawPoints(samples, pointInk.asFrameworkPaint())
                        if (socCount > 0) canvas.drawPoints(soc, 0, socCount, chargeInk.asFrameworkPaint())
                    }
                    val cursor = point(cursorPoint)
                    drawLine(amber, Offset(cursor.x, 0f), Offset(cursor.x, size.height), 1.dp.toPx())
                    drawCircle(amber, 4.dp.toPx(), cursor)
                }
            })
        Axis(low, "0 %")
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val short = maxWidth < 245.dp * LocalDensity.current.fontScale
            val pattern = if (!short) "d MMM, HH:mm" else if (window.width < DAY) "HH:mm" else "d MMM"
            val formatter = DateTimeFormatter.ofPattern(pattern, Locale.forLanguageTag("es-ES")).withZone(ZoneId.systemDefault())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                ChartNote(formatter.format(Instant.ofEpochMilli(window.start)))
                ChartNote(formatter.format(Instant.ofEpochMilli(window.end)))
            }
        }
    }
}
