package solar.preview

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

private val spanish = Locale.forLanguageTag("es-ES")
private val clock = DateTimeFormatter.ofPattern("dd/MM/yy · HH:mm:ss", spanish)

fun stamp(time: Long): String = clock.format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()))
fun fmt(n: Double?, decimals: Int = 0, unit: String = ""): String =
    if (n == null || !n.isFinite()) "—" else String.format(spanish, "%.${decimals}f", n) + unit

internal class Snapshot(val ble: BleState, saved: Reading?, val now: Long, val historyDevice: String? = ble.historyDevice(null)) {
    val r = ble.reading ?: saved?.takeIf { historyDevice == null || it.device == historyDevice }
    val live = ble.phase == BlePhase.CONNECTED && ble.reading?.let { now - it.time in 0L..<6000L } == true
    val currentCells = live && r?.cellsTime?.let { now - it in 0L..10000L } == true
    val maximum = (listOfNotNull(r?.maxTemp) +
        if (currentCells) r?.sensors.orEmpty().filterNotNull() else emptyList()).maxOrNull()
    val status = when {
        r == null -> ble.message
        live -> ""
        ble.reading != null -> "Sin actualizar · " + stamp(r.time)
        else -> "Lectura guardada · ${r.device} · " + stamp(r.time)
    }
    val mode = when {
        !live -> "Guardado"
        r?.amps == null -> "Sin corriente medida"
        r.amps > .25 -> "Cargando"
        r.amps < -.25 -> "Descarga"
        else -> "En reposo"
    }

    fun notices(window: List<Double>) = buildList {
        if (r == null) return@buildList
        if (r.cells.isNotEmpty() && r.cells.size != 8) add("Se esperaban 8 celdas y se recibieron ${r.cells.size}.")
        if (!live) return@buildList
        if (!currentCells && r.cells.isNotEmpty()) add("Celdas y sensores sin actualizar")
        if (currentCells && (r.delta ?: 0.0) > 30.00000001) add("Diferencia entre celdas superior a 30 mV")
        if ((maximum ?: 0.0) > 45) add("Temperatura superior a 45 °C")
        if (window.size >= 10) {
            val baseline = window.takeLast(10).take(7).average()
            if (abs(window.takeLast(3).average() - baseline) > 250)
                add("Cambio sostenido de potencia superior a 250 W")
        }
    }
}

internal data class Estimate(val usable: Double?, val hours: Double? = null, val spread: Double? = null) {
    val range: String get() = if (hours == null || spread == null) "—"
        else fmt(hours / (1 + spread), 1) + "–" + fmt(hours / (1 - spread), 1, " h")
}

internal fun estimate(r: Reading, reserve: Int, recent: List<Double>, usual: Double?): Estimate {
    val capacity = (r.full ?: 300.0) * .0256
    val soc = r.soc ?: return Estimate(null)
    val usable = (soc - reserve).coerceAtLeast(0.0) * capacity / 100
    val mean = recent.average()
    if (recent.isEmpty() || abs(mean) < 10 || (r.amps ?: 0.0) * (if (mean > 0) 1 else -1) <= .25)
        return Estimate(usable)
    val watts = if (mean < 0 && usual != null && usual > 0) -mean * .8 + .2 * usual else abs(mean)
    val spread = sqrt(recent.map { (it - mean) * (it - mean) }.average()) / watts
    val wh = 1000 * if (mean > 0) (100 - soc) * capacity / 100 else usable
    return Estimate(usable, wh / watts, spread.coerceIn(if (recent.size < 10) .35 else .1, .8))
}

internal fun List<Reading>.appendPower(r: Reading): List<Reading> {
    val previous = lastOrNull()
    if (r.watts == null) return emptyList()
    if (previous == null || previous.device != r.device || chargeIndex(previous.amps) != chargeIndex(r.amps) || r.time - previous.time !in 0L..10000L)
        return listOf(r)
    return if (previous.time == r.time) this else takeLast(29) + r
}

internal fun BleState.historyDevice(remembered: String?) = when (phase) {
    BlePhase.IDLE, BlePhase.SCANNING -> remembered
    else -> device?.id ?: remembered
}

internal fun List<Reading>.appendAlert(r: Reading): List<Reading> {
    if (r.watts == null) return emptyList()
    val prev = lastOrNull()
    if (prev == null || prev.device != r.device || r.time < prev.time) return listOf(r)
    if (prev.time == r.time) return this
    return takeLast(9).filter { r.time - it.time < 20000 } + r
}
