package solar.preview

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.round
import kotlin.math.sign

/** All times are Unix milliseconds. A null metric means that the interval has no such sample. */
data class HistoryPoint(
    val t: Long,
    val first: Long,
    val last: Long,
    val power: Double?,
    val low: Double?,
    val high: Double?,
    val soc: Double?,
    val voltage: Double?,
    val temp: Double?,
    val ah: Double?,
    val delta: Double?,
    val cells: List<Double?>,
    val inWh: Double,
    val outWh: Double,
    val covered: Long,
    val count: Long
)

data class HistoryFlow(val start: Long, val end: Long, val sign: Int, val wh: Double)

internal const val HOUR = 3_600_000L
internal const val DAY = 24 * HOUR
internal val archiveWidths = listOf(60_000L, 900_000L, HOUR)

internal data class HistoryScale(val width: Long, val stride: Long) {
    companion object {
        fun select(hours: Int, span: Long): HistoryScale {
            require(hours >= 0)
            if (hours in 1..6) return HistoryScale(0, hours * 6_000L)
            val width = when (hours) {
                in 7..168 -> archiveWidths[0]
                in 169..2160 -> archiveWidths[1]
                else -> HOUR
            }
            return HistoryScale(width, max(width, span / 540 / width * width))
        }
    }
}

/** Integrate only a pair of fresh system frames within a single connection session. */
internal data class HistorySlice(val inWh: Double = 0.0, val outWh: Double = 0.0, val covered: Long = 0) {
    companion object {
        fun between(a: Double?, b: Double?, elapsed: Long): HistorySlice {
            if (a == null || b == null || !a.isFinite() || !b.isFinite() || elapsed !in 1L..10_000L)
                return HistorySlice()
            fun incoming(x: Double, y: Double): Double {
                val fraction = if (x * y < 0) max(x, y) / abs(x - y) else 1.0
                return (max(0.0, x) + max(0.0, y)) * 0.5 * fraction * elapsed / HOUR
            }
            return HistorySlice(incoming(a, b), incoming(-a, -b), elapsed)
        }
    }

    fun segments(start: Long, a: Double, b: Double): List<HistoryFlow> {
        if (covered == 0L || inWh + outWh == 0.0) return emptyList()
        val end = start + covered
        if (a * b >= 0) return listOf(HistoryFlow(start, end, (a + b).sign.toInt(), inWh + outWh))
        val crossing = start + round(covered * abs(a / (a - b))).toLong()
        return listOf(
            HistoryFlow(start, crossing, a.sign.toInt(), if (a > 0) inWh else outWh),
            HistoryFlow(crossing, end, b.sign.toInt(), if (b > 0) inWh else outWh)
        )
    }
}

internal fun chargeIndex(amps: Double?): Int = when {
    amps == null -> 0
    amps > 0.25 -> 1
    amps < -0.25 -> 2
    else -> 3
}
internal val chargeLabels = listOf("Unknown", "Charging", "Discharging", "Idle")
internal val qualityLabels = listOf("Unknown", "Partial", "Valid", "Invalid")
