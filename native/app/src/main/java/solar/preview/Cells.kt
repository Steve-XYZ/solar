package solar.preview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun Cells(store: Store, snapshot: Snapshot, connect: () -> Unit) {
    val reading = snapshot.r
    if (reading == null) {
        Heading("Celdas", large = true)
        Panel {
            Text("Conecta la batería para consultar los voltajes y las temperaturas de cada sensor.")
            Primary("Buscar batería", action = connect)
        }
        return
    }
    val live = snapshot.currentCells
    val age = when {
        reading.cellsTime == null && reading.cells.isEmpty() -> "Sin lectura"
        reading.cellsTime == null -> "Guardado · sin hora"
        !live -> "Guardado · ${reading.device} · ${stamp(reading.cellsTime)}"
        else -> {
            val seconds = maxOf(0L, System.currentTimeMillis() - reading.cellsTime) / 1000
            if (seconds == 0L) "Ahora" else "Hace $seconds s"
        }
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Heading("Celdas", large = true)
        Sub(age, Modifier.align(Alignment.CenterVertically))
    }
    val requester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    var chosen by rememberSaveable(reading.device) { mutableIntStateOf(0) }
    var inspection by rememberSaveable { mutableIntStateOf(0) }
    // System samples and age ticks often leave the voltage vector unchanged.
    // Reuse the equal vector so Compose can skip the entire table in that case.
    val cells = remember(reading.cells) { reading.cells }
    VoltageTable(cells, reading.delta, live) { index ->
        chosen = index
        inspection++
        scope.launch { requester.bringIntoView() }
    }
    Sub("Toca una celda para ver su historial. Cada barra indica la desviación respecto a la media " +
        "(hasta ±20 mV). Una lectura máxima o mínima aislada no indica un desequilibrio. Balanceo activo sin verificar.")
    Heading("Temperaturas")
    val system = if (snapshot.live) "Ahora" else "Última lectura ${stamp(reading.time)}"
    Sub("Sensores · $age\nSistema · $system")
    Panel { Temperatures(reading, live, snapshot.live) }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(requester), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CellHistory(store, reading, chosen, inspection)
    }
}

@Composable
private fun VoltageTable(cells: List<Double>, delta: Double?, live: Boolean, inspect: (Int) -> Unit) {
    val values = cells.filter { it.isFinite() }
    val min = values.minOrNull()
    val max = values.maxOrNull()
    val mean = values.average()
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val text = if (live) MaterialTheme.colorScheme.onSurface else quiet
    Panel {
        CompositionLocalProvider(LocalContentColor provides text) {
            Metrics("Mínima" to fmt(min, 3, " V"), "Diferencia" to fmt(delta, 0, " mV"),
                "Máxima" to fmt(max, 3, " V"))
        }
    }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface,
        contentColor = text) {
        BoxWithConstraints(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            val compact = maxWidth < 290.dp * LocalDensity.current.fontScale
            Column {
                repeat(maxOf(8, cells.size)) { i ->
                    if (i != 0) HorizontalDivider()
                    val voltage = cells.getOrNull(i)?.takeIf { it.isFinite() }
                    val mark = when {
                        min == max || voltage == null -> ""
                        voltage == min -> "mín"
                        voltage == max -> "máx"
                        else -> ""
                    }
                    VoltageRow(i, voltage, mark, mean, live, compact) { inspect(i) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoltageRow(
    index: Int, voltage: Double?, mark: String, mean: Double, live: Boolean, compact: Boolean, inspect: () -> Unit,
) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val accent = if (live) MaterialTheme.colorScheme.primary else quiet
    val track = MaterialTheme.colorScheme.outlineVariant
    val mv = voltage?.let { ((it - mean) * 1000).roundToInt() }
    val delta = when {
        mv == null -> "—"
        mv > 0 -> "+$mv mV"
        else -> "$mv mV"
    }
    val volts = fmt(voltage, 3, " V")
    val number = index + 1
    val action = if (index < 8) Modifier.clickable(
        role = Role.Button, onClickLabel = "Ver historial de la celda $number", onClick = inspect,
    ) else Modifier
    val row = Modifier.fillMaxWidth().then(action).heightIn(min = 48.dp)
        .semantics(mergeDescendants = true) {
            val rank = when (mark) { "mín" -> "mínima, "; "máx" -> "máxima, "; else -> "" }
            contentDescription = if (voltage == null) "Celda $number, sin lectura"
                else "Celda $number, $rank$volts, desviación $delta"
        }
    @Composable fun Label() {
        Text("C$number", fontWeight = FontWeight.Bold)
    }
    @Composable fun Meter(modifier: Modifier) {
        Canvas(modifier.height(20.dp)) {
            val y = center.y
            val gap = 3.dp.toPx()
            drawLine(track, Offset(gap, y), Offset(size.width - gap, y), gap * 2, StrokeCap.Round)
            if (mv != null && mv != 0) {
                val end = center.x + mv.coerceIn(-20, 20) / 20f * (center.x - gap)
                drawLine(accent, center, Offset(end, y), gap * 2, StrokeCap.Round)
            }
            drawLine(quiet, Offset(center.x, size.height * .15f), Offset(center.x, size.height * .85f), 1.dp.toPx())
        }
    }
    if (compact) {
        Column(row.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Label()
                Meter(Modifier.weight(1f))
                if (mark.isNotEmpty()) Sub(mark)
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Sub(delta, Modifier.align(Alignment.CenterVertically))
                Text(volts, fontWeight = FontWeight.Bold)
            }
        }
    } else {
        val scale = LocalDensity.current.fontScale
        Row(row, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(38.dp * scale)) { Label() }
            Meter(Modifier.weight(1f))
            Sub(mark, Modifier.width(42.dp * scale), center = true)
            Text(delta, Modifier.width(62.dp * scale), style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.End, color = quiet)
            Text(volts, Modifier.width(76.dp * scale), fontWeight = FontWeight.Bold, textAlign = TextAlign.End)
        }
    }
}

@Composable
private fun Temperatures(reading: Reading, cellsLive: Boolean, systemLive: Boolean) {
    val labels = listOf("Celda T1", "Celda T2", "Celda T3", "Celda T4", "MOSFET", "Ambiente",
        "Máx. sistema", "Mín. sistema")
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 308.dp * LocalDensity.current.fontScale) 2 else 1
        Column {
            for (group in labels.indices.chunked(columns)) {
                if (group.first() != 0) HorizontalDivider()
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    for (i in group) {
                        val value = when (i) {
                            6 -> reading.maxTemp
                            7 -> reading.minTemp
                            else -> reading.sensors.getOrNull(i)
                        }
                        val live = if (i < 6) cellsLive else systemLive
                        Row(Modifier.weight(1f).heightIn(min = 42.dp).semantics(mergeDescendants = true) {},
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(labels[i], Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(fmt(value, 1, " °C"), style = MaterialTheme.typography.bodySmall,
                                color = if (live) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
