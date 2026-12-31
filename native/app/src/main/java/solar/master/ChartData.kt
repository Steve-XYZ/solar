package solar.master

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToLong

internal val periods = linkedMapOf(1 to "1 h", 6 to "6 h", 24 to "24 h", 168 to "7 d",
    720 to "30 d", 2160 to "90 d", 0 to "Todo")

internal fun summaryStart(at: Long, zone: ZoneId, detailed: Boolean): Long =
    if (detailed) at - 91 * DAY
    else Instant.ofEpochMilli(at).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

internal data class HourlyEnergy(val t: Long, val inWh: Double, val outWh: Double, val covered: Long)

internal data class ChartData(
    val at: Long,
    val hours: Int,
    val points: List<HistoryPoint>,
    val hourly: List<HourlyEnergy> = emptyList(),
    val sessions: List<HistoryFlow> = emptyList(),
    val lifetime: EnergyPair? = null,
) {
    val span = if (hours > 0) hours * HOUR else (at - (points.firstOrNull()?.first ?: at)).coerceAtLeast(0)
    val count = points.sumOf { it.count }
    val covered = points.sumOf { it.covered }
    val coverage = if (covered > 0 && span > 0) (100.0 * covered / span).coerceAtMost(100.0) else null
    val mean = if (count == 0L) null else points.sumOf { (it.power ?: 0.0) * it.count } / count
    val peakOut = points.mapNotNull { it.low }.minOrNull()?.let { maxOf(0.0, -it) }
    val bounds = TimeWindow(at - maxOf(HOUR, span), at)

    fun comparison(days: Int): Pair<Double?, Double?> {
        val cutoff = at - days * 24L * HOUR
        val start = at - days * 48L * HOUR
        fun discharge(range: LongRange): Double? {
            val rows = hourly.filter { it.t in range }
            return if (rows.any { it.covered > 0 }) rows.sumOf { it.outWh } else null
        }
        return discharge(cutoff..at) to discharge(start until cutoff)
    }
}

internal data class EnergyPair(val inWh: Double, val outWh: Double) {
    val cycles get() = outWh / 7680
}

// A single snapshot with no measured interval cannot establish even a zero total.
internal fun List<HistoryPoint>.energy() = if (none { it.covered > 0 }) null else
    EnergyPair(sumOf { it.inWh }, sumOf { it.outWh })

internal data class Distribution(
    val today: LocalDate,
    val daily: Map<LocalDate, EnergyPair>,
    val byHour: List<Double?>,
) {
    val peakHour = byHour.indices.maxByOrNull { byHour[it] ?: 0.0 }
        ?.takeIf { (byHour[it] ?: 0.0) > 0 }
}

internal fun ChartData.distribution(zone: ZoneId): Distribution {
    val today = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val start = today.minusDays(83).atStartOfDay(zone).toInstant().toEpochMilli()
    val days = mutableMapOf<LocalDate, EnergyPair>()
    val hours = MutableList<Double?>(24) { null }
    hourly.filter { it.t in start..at && it.covered > 0 }.forEach { h ->
        val local = Instant.ofEpochMilli(h.t).atZone(zone)
        val date = local.toLocalDate()
        val prev = days[date] ?: EnergyPair(0.0, 0.0)
        days[date] = EnergyPair(prev.inWh + h.inWh, prev.outWh + h.outWh)
        hours[local.hour] = (hours[local.hour] ?: 0.0) + h.outWh
    }
    return Distribution(today, days, hours)
}

internal data class CellTrend(val values: List<Double?>, val recurrentLow: Int?)

internal fun ChartData.trends(): List<CellTrend> {
    val averages = points.map { p ->
        p.cells.takeIf { it.size == 8 && it.all { v -> v != null && v.isFinite() } }
            ?.filterNotNull()?.average()
    }
    return List(8) { i ->
        val deviations = points.mapIndexed { j, p ->
            averages[j]?.let { (p.cells[i]!! - it) * 1000 }
        }
        val low = deviations.count { it != null && it < -15.0 }
        CellTrend(deviations.takeLast(24), low.takeIf { it >= 5 && it * 4 > points.size })
    }
}

internal data class Metric(
    val name: String, val unit: String, val decimals: Int, val read: (HistoryPoint) -> Double?,
) {
    val label get() = "$name · $unit"
}

internal val metrics = listOf(
    Metric("Potencia", "W", 0) { it.power },
    Metric("SOC", "%", 0) { it.soc },
    Metric("Tensión", "V", 2) { it.voltage },
    Metric("Capacidad restante", "Ah", 2) { it.ah },
    Metric("Temperatura máxima", "°C", 2) { it.temp },
    Metric("Diferencia máxima", "mV", 2) { it.delta },
) + List(8) { i -> Metric("Celda ${i + 1}", "V", 3) { it.cells.getOrNull(i) } }

internal val HistoryPoint.center: Long get() = first + (last - first) / 2

// Neither gaps in reception nor partially covered buckets imply continuity.
internal fun HistoryPoint.connectsTo(next: HistoryPoint): Boolean =
    next.first - last in 0..10_000L && covered >= last - first && next.covered >= next.last - next.first

internal data class TimeWindow(val start: Long, val end: Long) {
    val width = end - start
    fun contains(point: HistoryPoint) = point.last >= start && point.first <= end
    fun fraction(t: Long) = ((t - start).toFloat() / width).coerceIn(0f, 1f)
    fun timeAt(fraction: Float) = start + (width * fraction.toDouble().coerceIn(0.0, 1.0)).roundToLong()

    fun zoom(factor: Double, cursor: Long?, bounds: TimeWindow): TimeWindow {
        val span = (width / factor).roundToLong().coerceIn(bounds.width / 60, bounds.width)
        val target = cursor ?: timeAt(0.5f)
        val left = (target - span / 2).coerceIn(bounds.start, bounds.end - span)
        return TimeWindow(left, left + span)
    }

    fun pan(fraction: Double, bounds: TimeWindow): TimeWindow {
        val left = (start + (width * fraction).roundToLong()).coerceIn(bounds.start, bounds.end - width)
        return TimeWindow(left, left + width)
    }
}

internal fun List<HistoryPoint>.nearest(at: Long): Int? =
    indices.minByOrNull { abs(get(it).center - at) }
