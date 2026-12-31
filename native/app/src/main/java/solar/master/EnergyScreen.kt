package solar.master

import androidx.compose.foundation.clickable
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.time.ZoneId

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EnergyScreen(
    store: Store, reading: Reading?, reserve: Int, onReserveChange: (Int) -> Unit, staleText: String,
    powerInspection: Int = 0, historyDevice: String? = reading?.device,
) {
    // Bind the sheet to the scenario at opening. The first BLE reading must not reset edits.
    var scenarioKey by rememberSaveable { mutableStateOf<String?>(null) }
    fun openCalculator() { scenarioKey = reading?.device ?: "offline" }
    val saved = rememberSaveableStateHolder()
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("Energía", Modifier.align(Alignment.CenterVertically).semantics { heading() },
            fontWeight = FontWeight.Bold, style = MaterialTheme.typography.headlineMedium)
        TextButton(onClick = ::openCalculator) {
            Text("Calculadora")
            Icon(Icons.Default.KeyboardArrowDown, null, Modifier.rotate(-90f))
        }
    }
    if (reading == null && historyDevice == null) {
        Panel { Text("Cuando conectes la batería, aquí verás cuánta energía entra y sale. Ya puedes probar la calculadora.") }
    } else {
        if (staleText.isNotBlank()) Panel {
            ChartNote("$staleText. Solo se suman los intervalos registrados.")
        }
        History(store, historyDevice ?: requireNotNull(reading).device, inspection = powerInspection)
    }
    TextButton(onClick = ::openCalculator, modifier = Modifier.fillMaxWidth()) {
        Text("Calcular autonomía", Modifier.weight(1f))
        Icon(Icons.Default.KeyboardArrowDown, null)
    }
    if (LocalTabVisible.current) scenarioKey?.let { key ->
        saved.SaveableStateProvider(key) {
            Calculator(reading?.takeIf { it.device == key }, reserve, onReserveChange) { scenarioKey = null }
        }
    }
}

@Composable
fun CellHistory(store: Store, reading: Reading?, selectedCellIndex: Int, inspection: Int = 0) {
    if (reading == null) return
    Text("Historial por celda", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold)
    History(store, reading.device, selectedCellIndex, inspection)
}

private data class Load(
    val data: ChartData? = null,
    val distribution: Distribution? = null,
    val zone: ZoneId? = null,
    val retry: Int = 0,
    val failed: Boolean = false,
    val detailed: Boolean = false,
)

// A result may arrive in the same frame as a tab change, before the outgoing
// lifecycle is stopped. Keep its last committed content while hidden. On return
// read the producer directly, including a result delivered during that frame.
@Composable
internal fun <T> State<T>.visibleChartValue(): T {
    var displayed by remember(this) { mutableStateOf(value) }
    if (!LocalTabVisible.current) return displayed
    val current = value
    SideEffect { displayed = current }
    return current
}

@Composable
private fun History(store: Store, device: String, selectedCell: Int? = null, inspection: Int = 0) = key(device) {
    var range by rememberSaveable { mutableIntStateOf(24) }
    var retries by remember { mutableIntStateOf(0) }
    // Keep the first visit bounded to the plot and today's cards. Once a detail
    // is requested, refresh all sections together on the same chart deadline.
    var detailsRequested by rememberSaveable { mutableStateOf(false) }
    val detailed = detailsRequested
    val owner = LocalLifecycleOwner.current
    val energy = selectedCell == null
    val zone = ZoneId.systemDefault()
    val resultState = produceState(Load(), range, retries, owner, zone, detailed) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (currentCoroutineContext().isActive) {
                var untilRefresh = 30_000L
                try {
                    val requested = range
                    val now = System.currentTimeMillis()
                    // A tab returning inside the normal chart refresh interval can
                    // reuse its current period. Do not reset the deadline on each tap.
                    val last = value
                    val prior = last.data?.takeIf {
                        it.hours == requested && last.zone == zone && !last.failed && last.retry == retries &&
                            now - it.at in 0L until 30_000L &&
                            (!energy || last.distribution?.today == java.time.LocalDate.now(zone))
                    }
                    if (prior != null && last.detailed == detailed) {
                        delay(30_000L - (now - prior.at))
                        continue
                    }
                    // Opening a detail must not move the right edge of a zoomed plot,
                    // query its points again or restart the refresh interval.
                    val at = prior?.at ?: now
                    if (last.failed) value = last.copy(failed = false)
                    val attempt = retries
                    // Room and Store dispatch their queries to IO. Prepare all view data
                    // off the UI thread before handing back one complete result.
                    value = withContext(Dispatchers.Default) {
                        val points = prior?.points ?: store.range(device, requested, at)
                        val result = if (energy) ChartData(
                            at, requested, points,
                            store.hourlyEnergy(device, summaryStart(at, zone, detailed), at),
                            if (detailed) store.flows(device, if (requested == 0) 0L else at - requested * HOUR)
                            else emptyList(),
                            when {
                                !detailed -> null
                                requested == 0 -> points.energy()
                                else -> store.lifetimeEnergy(device, at)
                            },
                        ) else ChartData(at, requested, points)
                        val totals = if (energy) result.distribution(zone) else null
                        Load(result, totals, zone, attempt, detailed = detailed)
                    }
                    if (prior != null) {
                        untilRefresh = (30_000L - (System.currentTimeMillis() - at)).coerceIn(0L, 30_000L)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    value = value.copy(failed = true)
                }
                delay(untilRefresh)
            }
        }
    }
    val load = resultState.visibleChartValue()
    val data = load.data
    val distribution = load.distribution?.takeIf {
        load.zone == zone && it.today == java.time.LocalDate.now(zone)
    }
    if (distribution != null) DayTotals(distribution.daily[distribution.today])
    Panel {
        ChartPeriods(range) { if (it == range) retries++ else range = it }
        when {
            load.failed -> {
                val previous = data?.let { " Se muestra el periodo ${periods[it.hours]} del ${stamp(it.at)}." }.orEmpty()
                ChartNote("No se pudo actualizar el historial.$previous")
                OutlinedButton(onClick = { retries++ }) { Text("Reintentar consulta") }
            }
            data?.hours != range -> {
                val previous = data?.let { " Se muestra el periodo ${periods[it.hours]}." }.orEmpty()
                ChartNote("Consultando historial…$previous", Modifier.progressSemantics().semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
        if (data != null) {
            HistoryChart(data, selectedCell, inspection)
        }
    }
    if (data != null) {
        if (distribution != null) {
            @Composable fun EnergyDetail(title: String, body: @Composable () -> Unit) {
                Detail(title, onExpand = { detailsRequested = true }) {
                    when {
                        load.detailed -> body()
                        load.failed -> TextButton({ retries++ }) { Text("Reintentar detalle") }
                        else -> ChartNote("Consultando historial…", Modifier.progressSemantics().semantics { liveRegion = LiveRegionMode.Polite })
                    }
                }
            }
            EnergyDetail("Comparar periodos") { Comparisons(data) }
            EnergyDetail("Descarga por hora y día") { HourAndDay(distribution) }
            EnergyDetail("Sesiones de carga y descarga") { Sessions(data.sessions) }
        } else if (!energy) {
            Detail("Desviación frente a la media") { CellMatrix(data) }
        }
    }
}

@Composable
private fun Detail(title: String, onExpand: () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().semantics { stateDescription = if (open) "Expandido" else "Contraído" }
        .clickable(role = Role.Button, onClickLabel = if (open) "Contraer" else "Expandir") {
            open = !open
            if (open) onExpand()
        }
        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        Icon(Icons.Default.KeyboardArrowDown, null, Modifier.rotate(if (open) 180f else 0f))
    }
    if (open) Panel(content = content)
}

@Composable
internal fun ChartNote(text: String, modifier: Modifier = Modifier) =
    Sub(text, modifier)

internal fun kWhText(wh: Double?) = fmt(wh?.div(1000), 2, " kWh")

@Composable
private fun DayTotals(totals: EnergyPair?) {
    Panel {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stacked = maxWidth < 260.dp * LocalDensity.current.fontScale
            @Composable fun Total(label: String, wh: Double?, input: Boolean, modifier: Modifier) {
                Column(modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
                    ChartNote(label)
                    Text(kWhText(wh), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                        color = if (input) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary)
                }
            }
            if (stacked) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Total("Carga de hoy", totals?.inWh, true, Modifier.fillMaxWidth())
                Total("Descarga de hoy", totals?.outWh, false, Modifier.fillMaxWidth())
            } else Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                Total("Carga de hoy", totals?.inWh, true, Modifier.weight(1f))
                VerticalDivider()
                Total("Descarga de hoy", totals?.outWh, false, Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChartLine(name: String, value: String) {
    FlowRow(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.SpaceBetween) {
        ChartNote(name, Modifier.padding(end = 8.dp).align(Alignment.CenterVertically))
        Text(value, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Comparisons(data: ChartData) {
    val selected = data.points.energy()
    val total = data.lifetime
    fun pair(value: EnergyPair?) = value?.let { kWhText(it.inWh) + " / " + kWhText(it.outWh) } ?: "—"
    ChartLine("Entrada / salida · ${periods[data.hours]}", pair(selected))
    ChartLine("Media neta / pico de salida", fmt(data.mean, 0, " W") + " / " + fmt(data.peakOut, 0, " W"))
    for (days in listOf(7, 30)) {
        val (now, previous) = data.comparison(days)
        ChartLine("Salida $days d / anteriores", kWhText(now) + " / " + kWhText(previous))
    }
    HorizontalDivider()
    ChartLine("Total entrada / salida", pair(total))
    ChartLine("Ciclos equivalentes · salida / 7,68 kWh", fmt(total?.cycles, 2))
    ChartNote("Solo se suman los intervalos registrados.")
}

@Composable
private fun Sessions(sessions: List<HistoryFlow>) {
    ChartNote("Hasta ocho sesiones del periodo. La descarga de la batería por sí sola no confirma un corte de luz.")
    if (sessions.isEmpty()) ChartNote("Sin tramos medidos")
    for (session in sessions.take(8)) {
        val type = if (session.sign == 1) "Carga" else "Descarga"
        val minutes = (session.end - session.start) / 60_000.0
        val duration = if (minutes < 1) "< 1 min" else fmt(minutes, 0, " min")
        ChartLine("$type ${stamp(session.start)}", "$duration · ${kWhText(session.wh)}")
    }
}
