package solar.master

import android.content.Context
import androidx.room.withTransaction
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** One per application. All writers share Room's transaction queue, including offline imports. */
class Store(context: Context, name: String = "solar-native.db") : Closeable {
    private val cache = context.applicationContext.cacheDir
    internal val db = EnergyDb.open(context.applicationContext, name)
    private val dao = db.dao()
    private var maintenance = Long.MIN_VALUE
    val queryTime = kotlinx.coroutines.flow.MutableStateFlow<Long?>(null)

    fun devicesWithHistory() = dao.devicesWithHistory()

    fun recent(device: String? = null, limit: Int = 100): Flow<List<Reading>> {
        require(limit > 0)
        return dao.recent(device, limit).map { rows -> rows.map { it.reading() } }.flowOn(Dispatchers.IO)
    }

    suspend fun begin(device: String, name: String = device, rssi: Int = 0, at: Long = System.currentTimeMillis()) {
        require(device.isNotBlank())
        db.withTransaction {
            if (dao.active()?.device == device) return@withTransaction
            dao.end("Cambio de equipo", at)
            val row = dao.device(device) ?: StoredDevice(device, name, rssi, first = at, last = at)
            dao.put(row.copy(name = name, rssi = rssi, last = at))
            dao.start(StoredSession(device = device, start = at))
        }
    }

    suspend fun end(reason: String, at: Long = System.currentTimeMillis()) {
        db.withTransaction { dao.end(reason, at) }
    }

    /** Submit only fresh system frames. Repeated cell timestamps do not count twice in charts. */
    suspend fun save(reading: Reading, rawDays: Int = 2): Boolean = db.withTransaction {
        val active = dao.active()
        if (active == null || active.device != reading.device || reading.device == "PREVIEW" ||
            reading.time < active.start) return@withTransaction false
        val previous = dao.previous(active.id)
        if (previous != null && reading.time <= previous.time) return@withTransaction false
        val slice = previous?.let { HistorySlice.between(it.watts, reading.watts, reading.time - it.time) }
        val reused = reading.cellsTime != null && reading.cellsTime == previous?.cellsTime
        val sample = reading.stored(active.id, slice, reused)
        if (dao.add(sample) == -1L) return@withTransaction false
        if (previous != null && slice != null && slice.covered > 0) {
            dao.total(active.id, slice.inWh, slice.outWh)
            for (part in slice.segments(previous.time, previous.watts!!, reading.watts!!)) {
                if (dao.extend(active.device, active.id, part.start, part.sign, part.end, part.wh) == 0)
                    dao.add(StoredFlow(active.device, active.id, part.start, part.end, part.sign, part.wh))
            }
        }
        HistoryRollups(db.openHelper.writableDatabase).apply {
            add(sample, reading.cells)
            flush()
        }
        val now = System.currentTimeMillis()
        if (now >= maintenance) {
            prune(now, rawDays)
            maintenance = now + HOUR
        }
        true
    }

    internal fun prune(now: Long, rawDays: Int) {
        dao.pruneSamples(now - rawDays.coerceIn(2, 30) * DAY)
        dao.pruneBuckets(now - 90 * DAY, now - 365 * DAY)
        dao.pruneLogs(now - 7 * DAY)
    }

    suspend fun log(message: String, direction: Int = 0, hex: String? = null, time: Long = System.currentTimeMillis()) =
        dao.log(StoreLog(time, direction, message, hex))

    suspend fun diagnostics(limit: Int = 200): List<StoreLog> = dao.logs(limit)

    suspend fun size(): Long = withContext(Dispatchers.IO) {
        fun pragma(key: String) = db.openHelper.readableDatabase.query("PRAGMA $key").use {
            check(it.moveToFirst())
            it.getLong(0)
        }
        pragma("page_count") * pragma("page_size")
    }

    suspend fun range(device: String, hours: Int, now: Long = System.currentTimeMillis()): List<HistoryPoint> =
        withContext(Dispatchers.IO) {
            val started = android.os.SystemClock.elapsedRealtime()
            val from = if (hours == 0) dao.earliestHour(device) ?: now else now - hours * HOUR
            val scale = HistoryScale.select(hours, now - from)
            val lower = if (scale.width == 0L) from else from / scale.width * scale.width
            db.openHelper.readableDatabase.history(device, lower, now, scale).also {
                queryTime.value = android.os.SystemClock.elapsedRealtime() - started
            }
        }

    suspend fun hours(device: String, from: Long): List<HistoryPoint> = withContext(Dispatchers.IO) {
        db.openHelper.readableDatabase.history(device, from, Long.MAX_VALUE, HistoryScale(HOUR, HOUR))
    }

    internal suspend fun hourlyEnergy(device: String, from: Long, at: Long) = withContext(Dispatchers.IO) {
        db.openHelper.readableDatabase.hourlyEnergy(device, from, at)
    }

    internal suspend fun lifetimeEnergy(device: String, at: Long) = withContext(Dispatchers.IO) {
        val first = dao.earliestHour(device) ?: return@withContext null
        db.openHelper.readableDatabase.lifetimeEnergy(device, first, at)
    }

    suspend fun flows(device: String, from: Long): List<HistoryFlow> = dao.flows(device, from)

    suspend fun export(out: OutputStream, device: String, csv: Boolean) = withContext(Dispatchers.IO) {
        writeHistory(db.openHelper.readableDatabase, out, device, csv)
    }

    suspend fun exportRecent(out: OutputStream, device: String) = withContext(Dispatchers.IO) {
        writeRecent(dao.latest(device), out)
    }

    suspend fun backup(out: OutputStream) = withContext(Dispatchers.IO) {
        writeBackup(db, cache, out)
    }

    suspend fun restore(input: InputStream, device: String = "IMPORT"): Int = withContext(Dispatchers.IO) {
        importHistory(db, cache, input, device.ifBlank { "IMPORT" })
    }

    override fun close() = db.close()
}
