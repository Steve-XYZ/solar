package solar.master

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val FIELDS = 14
private fun fields(build: (Int) -> String) = (0 until FIELDS).joinToString(",", transform = build)
internal fun Cursor.doubleOrNull(index: Int) = if (isNull(index)) null else getDouble(index)

/** Accumulate the same statistics for raw chart buckets and permanent rollups. */
internal class HistoryBucket(private val t: Long) {
    private var first = Long.MAX_VALUE
    private var last = Long.MIN_VALUE
    private var added = 0.0
    private var used = 0.0
    private var covered = 0L
    private val sums = DoubleArray(FIELDS)
    private val counts = LongArray(FIELDS)
    private val lows = arrayOfNulls<Double>(FIELDS)
    private val highs = arrayOfNulls<Double>(FIELDS)

    fun add(time: Long, incoming: Double, outgoing: Double, elapsed: Long, values: List<Double?>) {
        first = minOf(first, time)
        last = maxOf(last, time)
        added += incoming
        used += outgoing
        covered += elapsed
        values.forEachIndexed { i, value ->
            if (value != null) {
                sums[i] += value
                counts[i]++
                lows[i] = minOf(lows[i] ?: value, value)
                highs[i] = maxOf(highs[i] ?: value, value)
            }
        }
    }

    fun add(row: StoredSample, cells: List<Double>) {
        val values = listOf(row.watts, row.soc, row.volts, row.peak, row.remaining,
            if (row.reused) null else row.delta) + if (row.reused) emptyList() else cells.take(8)
        add(row.time, row.inWh ?: 0.0, row.outWh ?: 0.0, row.covered ?: 0L, values)
    }

    fun load(c: Cursor) {
        first = c.getLong(3)
        last = c.getLong(4)
        added = c.getDouble(5)
        used = c.getDouble(6)
        covered = c.getLong(7)
        for (i in 0 until FIELDS) {
            val index = 8 + 4 * i
            sums[i] = c.getDouble(index)
            counts[i] = c.getLong(index + 1)
            lows[i] = c.doubleOrNull(index + 2)
            highs[i] = c.doubleOrNull(index + 3)
        }
    }

    private fun mean(i: Int) = if (counts[i] == 0L) null else sums[i] / counts[i]

    fun point() = HistoryPoint(
        t, first, last, mean(0), lows[0], highs[0], mean(1), mean(2), highs[3], mean(4),
        highs[5], List(8) { mean(it + 6) }, added, used, covered, counts[0]
    )

    fun storedFields(device: String, width: Long): Array<Any?> {
        val args = mutableListOf<Any?>(device, width, t, first, last, added, used, covered)
        for (i in 0 until FIELDS) {
            args.add(sums[i])
            args.add(counts[i])
            args.add(lows[i])
            args.add(highs[i])
        }
        return args.toTypedArray()
    }

    fun persist(db: SupportSQLiteDatabase, device: String, width: Long) {
        // API 26 SQLite predates ON CONFLICT DO UPDATE. Both statements run within Room's transaction.
        db.execSQL(create, arrayOf<Any>(device, width, t, first, last))
        db.execSQL(merge, storedFields(device, width))
    }

    companion object {
        private val create = """INSERT OR IGNORE INTO archive
            (DeviceId,Width,T,First,Last,I,O,C,${fields { "S$it,N$it" }})
            VALUES(?,?,?,?,?,0,0,0,${fields { "0,0" }})"""
        private val merge = """UPDATE archive SET First=min(First,?4),Last=max(Last,?5),
            I=I+?6,O=O+?7,C=C+?8,${fields { i ->
                val b = 9 + 4 * i
                "S$i=S$i+?$b,N$i=N$i+?${b+1}," +
                    "L$i=coalesce(min(L$i,?${b+2}),L$i,?${b+2})," +
                    "H$i=coalesce(max(H$i,?${b+3}),H$i,?${b+3})"
            }} WHERE DeviceId=?1 AND Width=?2 AND T=?3"""
    }
}

/** Bounded importer: only three active buckets per consecutive group of rows. */
internal class HistoryRollups(private val db: SupportSQLiteDatabase) {
    private data class Key(val device: String, val width: Long, val t: Long)
    private val pending = mutableMapOf<Key, HistoryBucket>()

    fun add(row: StoredSample, cells: List<Double>) {
        for (width in archiveWidths) {
            val key = Key(row.device, width, row.time / width * width)
            pending.getOrPut(key) { HistoryBucket(key.t) }.add(row, cells)
        }
        if (pending.size >= 64) flush()
    }

    fun flush() {
        pending.forEach { (key, bucket) -> bucket.persist(db, key.device, key.width) }
        pending.clear()
    }
}

// DeviceId, Width and T uniquely identify a UTC bucket. Daily totals and comparisons
// need only energy and coverage, so avoid rebuilding every sensor and cell series.
internal suspend fun SupportSQLiteDatabase.hourlyEnergy(
    device: String, from: Long, at: Long
): List<HourlyEnergy> {
    val context = currentCoroutineContext()
    return query("""SELECT T,I,O,C FROM archive
        WHERE DeviceId=? AND Width=? AND T BETWEEN ? AND ? ORDER BY T""",
        arrayOf<Any>(device, HOUR, from, at)).use { c ->
        buildList {
            while (c.moveToNext()) {
                context.ensureActive()
                add(HourlyEnergy(c.getLong(0), c.getDouble(1), c.getDouble(2), c.getLong(3)))
            }
        }
    }
}

// Keep the same grouping and addition order as the full "Todo" plot, including
// partial intervals and the distinction between a measured zero and no coverage.
internal suspend fun SupportSQLiteDatabase.lifetimeEnergy(
    device: String, first: Long, at: Long
): EnergyPair? {
    val context = currentCoroutineContext()
    val stride = HistoryScale.select(0, at - first).stride
    return query("""SELECT T/?1*?1 AS stamp,total(I),total(O),total(C) FROM archive
        WHERE DeviceId=?2 AND Width=?3 AND T BETWEEN ?4 AND ?5 GROUP BY stamp ORDER BY stamp""",
        arrayOf<Any>(stride, device, HOUR, first, at)).use { c ->
        var input = 0.0
        var output = 0.0
        var measured = false
        while (c.moveToNext()) {
            context.ensureActive()
            input += c.getDouble(1)
            output += c.getDouble(2)
            if (c.getLong(3) > 0) measured = true
        }
        if (measured) EnergyPair(input, output) else null
    }
}

private val archiveQuery = """SELECT T/?1*?1 AS stamp, min(First), max(Last), total(I), total(O),
    total(C), sum(N0), min(L0), max(H0), ${fields { i ->
        if (i == 3 || i == 5) "max(H$i)" else "total(S$i)/sum(N$i)"
    }} FROM archive WHERE DeviceId=?2 AND Width=?3 AND T BETWEEN ?4 AND ?5
    GROUP BY stamp ORDER BY stamp"""

internal suspend fun SupportSQLiteDatabase.history(
    device: String, from: Long, now: Long, scale: HistoryScale
): List<HistoryPoint> {
    val (width, stride) = scale
    val context = currentCoroutineContext()
    if (width == 0L) {
        // JSON1 is optional on older Android versions. Parse only the cell frames we need.
        val buckets = linkedMapOf<Long, HistoryBucket>()
        query("""SELECT TimestampUnixMilliseconds, InWh, OutWh, Covered, PowerWatts,
            StateOfChargePercent, PackVoltageVolts, PeakTemp, RemainingCapacityAh, Reused,
            CellDeltaMillivolts, CellVoltagesJson FROM snapshots
            WHERE DeviceId=? AND TimestampUnixMilliseconds BETWEEN ? AND ? ORDER BY TimestampUnixMilliseconds""",
            arrayOf<Any>(device, from, now)).use { c ->
            while (c.moveToNext()) {
                context.ensureActive()
                val t = c.getLong(0)
                val stamp = t / stride * stride
                val values = (4..8).map(c::doubleOrNull).toMutableList()
                if (c.getInt(9) == 0) {
                    values += c.doubleOrNull(10)
                    values += numbers(c.getString(11)).take(8)
                }
                buckets.getOrPut(stamp) { HistoryBucket(stamp) }
                    .add(t, c.getDouble(1), c.getDouble(2), c.getLong(3), values)
            }
        }
        return buckets.values.map { it.point() }
    }
    return query(archiveQuery, arrayOf<Any>(stride, device, width, from, now)).use { c ->
        buildList {
            while (c.moveToNext()) {
                context.ensureActive()
                add(HistoryPoint(c.getLong(0), c.getLong(1), c.getLong(2),
                    c.doubleOrNull(9), c.doubleOrNull(7), c.doubleOrNull(8),
                    c.doubleOrNull(10), c.doubleOrNull(11), c.doubleOrNull(12),
                    c.doubleOrNull(13), c.doubleOrNull(14), List(8) { c.doubleOrNull(it + 15) },
                    c.getDouble(3), c.getDouble(4), c.getLong(5), c.getLong(6)))
            }
        }
    }
}
