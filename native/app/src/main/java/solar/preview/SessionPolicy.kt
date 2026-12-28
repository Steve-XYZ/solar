package solar.preview

import kotlin.math.max
import kotlin.math.min

/** All scheduling is relative to a monotonic clock. UTC is reserved for readings and exports. */
internal class SessionCadence {
    private var latency = 0.0
    private var nextSystem = 0L
    private var nextCells = 0L
    private val failures = IntArray(2)

    fun waitMs(now: Long) = max(0, min(nextSystem, nextCells) - now)

    fun due(now: Long) = if (now >= nextCells && nextSystem != 0L &&
        (now < nextSystem || nextCells < nextSystem)) PaceQuery.CELLS else PaceQuery.SYSTEM

    fun record(query: PaceQuery, start: Long, end: Long, ok: Boolean) {
        latency = 0.75 * latency + 0.25 * max(0, end - start)
        val i = query.ordinal
        failures[i] = if (ok) 0 else min(4, failures[i] + 1)
        if (!ok) {
            nextSystem = max(nextSystem, end + 500)
            nextCells = max(nextCells, end + 500)
        }
        val interval = (max(1000.0, latency * 1.6) * (1 shl failures[i])).toLong().coerceIn(1000, 16000)
        if (query == PaceQuery.CELLS) nextCells = max(end + 50, start + 3 * interval)
        else nextSystem = max(end + 50, start + interval)
    }
}

internal class SessionBudget {
    private var failures = 0
    private var since: Long? = null

    fun observe(now: Long) {
        if (since == null) since = now
        if (now - checkNotNull(since) >= 60000) failures = 0
    }

    fun afterLoss(): Long? {
        since = null
        return if (failures >= 3) null else 3000L shl failures++
    }
}
