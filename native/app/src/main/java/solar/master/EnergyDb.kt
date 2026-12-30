package solar.master

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray

/**
 * Column names follow Solar 3 on disk and in the portable backup. Room controls the
 * working database only. A backup is never opened as a Room database.
 */
@Entity(
    tableName = "snapshots",
    indices = [
        Index("DeviceId", "TimestampUnixMilliseconds", unique = true),
        Index("Session", "TimestampUnixMilliseconds"),
        Index("TimestampUnixMilliseconds")
    ]
)
internal data class StoredSample(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "Id") val id: Long = 0,
    @ColumnInfo(name = "DeviceId") val device: String,
    @ColumnInfo(name = "TimestampUnixMilliseconds") val time: Long,
    @ColumnInfo(name = "StateOfChargePercent") val soc: Double?,
    @ColumnInfo(name = "StateOfHealthPercent") val soh: Double?,
    @ColumnInfo(name = "PackVoltageVolts") val volts: Double?,
    @ColumnInfo(name = "CurrentAmps") val amps: Double?,
    @ColumnInfo(name = "PowerWatts") val watts: Double?,
    @ColumnInfo(name = "RemainingCapacityAh") val remaining: Double?,
    @ColumnInfo(name = "FullCapacityAh") val full: Double?,
    @ColumnInfo(name = "DesignedCapacityAh") val design: Double?,
    @ColumnInfo(name = "CycleCount") val cycles: Int?,
    @ColumnInfo(name = "CellVoltagesJson") val cells: String,
    @ColumnInfo(name = "TemperaturesJson") val temperatures: String,
    @ColumnInfo(name = "CellDeltaMillivolts") val delta: Double?,
    @ColumnInfo(name = "ChargeState") val charge: Int,
    @ColumnInfo(name = "AlarmsJson") val alarms: String = "[]",
    @ColumnInfo(name = "DataQuality") val quality: Int,
    @ColumnInfo(name = "IsStale") val stale: Boolean = false,
    @ColumnInfo(name = "Session") val session: Long?,
    @ColumnInfo(name = "InWh") val inWh: Double?,
    @ColumnInfo(name = "OutWh") val outWh: Double?,
    @ColumnInfo(name = "Covered") val covered: Long?,
    @ColumnInfo(name = "PeakTemp") val peak: Double?,
    @ColumnInfo(name = "Reused") val reused: Boolean,
    @ColumnInfo(name = "CellsTime") val cellsTime: Long?,
    @ColumnInfo(name = "Sensors") val sensors: String?,
    @ColumnInfo(name = "Packs") val packs: Int?,
    @ColumnInfo(name = "MinT") val minTemp: Double?,
    @ColumnInfo(name = "MaxT") val maxTemp: Double?
) {
    fun reading() = Reading(
        device, time, soc, soh, volts, amps, watts, remaining, full, design, cycles,
        numbers(cells).map { requireNotNull(it) }, numbers(sensors ?: temperatures),
        cellsTime, packs, minTemp, maxTemp, delta
    )
}

internal fun numbers(text: String): List<Double?> {
    val array = JSONArray(text)
    require(array.length() <= 256)
    return List(array.length()) { i ->
        if (array.isNull(i)) null
        else (array.get(i) as Number).toDouble().also { require(it.isFinite()) }
    }
}

internal fun Reading.stored(session: Long?, energy: HistorySlice?, reused: Boolean): StoredSample {
    val temps = sensors.filterNotNull()
    return StoredSample(
        device = device, time = time, soc = soc, soh = soh, volts = volts, amps = amps,
        watts = watts, remaining = remaining, full = full, design = design, cycles = cycles,
        cells = JSONArray(cells).toString(), temperatures = JSONArray(temps).toString(),
        delta = delta, charge = chargeIndex(amps), quality = if (cells.isEmpty()) 1 else 2,
        session = session, inWh = energy?.inWh, outWh = energy?.outWh, covered = energy?.covered,
        peak = if (reused) maxTemp else (temps + listOfNotNull(maxTemp)).maxOrNull(),
        reused = reused, cellsTime = cellsTime, sensors = JSONArray(sensors).toString(),
        packs = packs, minTemp = minTemp, maxTemp = maxTemp
    )
}

@Entity(tableName = "connection_sessions", indices = [Index("DeviceId", "StartedUnixMilliseconds")])
internal data class StoredSession(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "Id") val id: Long = 0,
    @ColumnInfo(name = "DeviceId") val device: String,
    @ColumnInfo(name = "StartedUnixMilliseconds") val start: Long,
    @ColumnInfo(name = "EndedUnixMilliseconds") val end: Long? = null,
    @ColumnInfo(name = "EndReason") val reason: String? = null,
    @ColumnInfo(name = "EstimatedChargedWattHours") val inWh: Double = 0.0,
    @ColumnInfo(name = "EstimatedDischargedWattHours") val outWh: Double = 0.0
)

@Entity(tableName = "devices")
internal data class StoredDevice(
    @PrimaryKey @ColumnInfo(name = "DeviceId") val device: String,
    @ColumnInfo(name = "BleName") val name: String,
    @ColumnInfo(name = "Rssi") val rssi: Int,
    @ColumnInfo(name = "FirmwareVersion") val firmware: String? = null,
    @ColumnInfo(name = "HardwareVersion") val hardware: String? = null,
    @ColumnInfo(name = "CellCount") val cellCount: Int? = null,
    @ColumnInfo(name = "NominalCapacityAh") val capacity: Double? = null,
    @ColumnInfo(name = "FirstConnectedUnixMilliseconds") val first: Long,
    @ColumnInfo(name = "LastConnectedUnixMilliseconds") val last: Long
)

@Entity(tableName = "diagnostics", indices = [Index("TimestampUnixMilliseconds")])
data class StoreLog(
    @ColumnInfo(name = "TimestampUnixMilliseconds") val time: Long,
    @ColumnInfo(name = "Direction") val direction: Int,
    @ColumnInfo(name = "Message") val message: String,
    @ColumnInfo(name = "Hex") val hex: String?,
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "Id") val id: Long = 0
)

@Entity(tableName = "battery_events", indices = [Index("DeviceId", "TimestampUnixMilliseconds")])
internal data class StoredEvent(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "Id") val id: Long = 0,
    @ColumnInfo(name = "DeviceId") val device: String,
    @ColumnInfo(name = "TimestampUnixMilliseconds") val time: Long,
    @ColumnInfo(name = "Code") val code: String,
    @ColumnInfo(name = "Description") val description: String
)

@Entity(
    tableName = "flows", primaryKeys = ["DeviceId", "Session", "t", "sign"],
    indices = [Index("DeviceId", "endMs")]
)
internal data class StoredFlow(
    @ColumnInfo(name = "DeviceId") val device: String,
    @ColumnInfo(name = "Session") val session: Long,
    val t: Long, val endMs: Long, val sign: Int, val wh: Double
)

/** Field order is fixed by the Solar 3 archive. Keep sums and counts to preserve weighted means. */
@Entity(tableName = "archive", primaryKeys = ["DeviceId", "Width", "T"])
internal class StoredBucket(
    val DeviceId: String, val Width: Long, val T: Long, val First: Long, val Last: Long,
    val I: Double, val O: Double, val C: Long,
    val S0: Double, val N0: Long, val L0: Double?, val H0: Double?,
    val S1: Double, val N1: Long, val L1: Double?, val H1: Double?,
    val S2: Double, val N2: Long, val L2: Double?, val H2: Double?,
    val S3: Double, val N3: Long, val L3: Double?, val H3: Double?,
    val S4: Double, val N4: Long, val L4: Double?, val H4: Double?,
    val S5: Double, val N5: Long, val L5: Double?, val H5: Double?,
    val S6: Double, val N6: Long, val L6: Double?, val H6: Double?,
    val S7: Double, val N7: Long, val L7: Double?, val H7: Double?,
    val S8: Double, val N8: Long, val L8: Double?, val H8: Double?,
    val S9: Double, val N9: Long, val L9: Double?, val H9: Double?,
    val S10: Double, val N10: Long, val L10: Double?, val H10: Double?,
    val S11: Double, val N11: Long, val L11: Double?, val H11: Double?,
    val S12: Double, val N12: Long, val L12: Double?, val H12: Double?,
    val S13: Double, val N13: Long, val L13: Double?, val H13: Double?
)

@Dao
internal interface StoreDao {
    @Query("SELECT DeviceId FROM snapshots UNION SELECT DeviceId FROM archive ORDER BY DeviceId")
    fun devicesWithHistory(): Flow<List<String>>

    @Query("""SELECT * FROM snapshots WHERE DeviceId=coalesce(:device,
        (SELECT DeviceId FROM snapshots ORDER BY TimestampUnixMilliseconds DESC LIMIT 1))
        ORDER BY TimestampUnixMilliseconds DESC LIMIT :limit""")
    fun recent(device: String?, limit: Int): Flow<List<StoredSample>>

    @Query("SELECT * FROM snapshots WHERE DeviceId=:device ORDER BY TimestampUnixMilliseconds DESC LIMIT 100")
    suspend fun latest(device: String): List<StoredSample>

    @Query("SELECT coalesce(max(Id),0) FROM snapshots")
    fun latestId(): Long

    @Query("SELECT * FROM snapshots WHERE Id>:after ORDER BY Id LIMIT 512")
    fun addedAfter(after: Long): List<StoredSample>

    @Query("SELECT * FROM snapshots WHERE DeviceId=:device AND TimestampUnixMilliseconds=:time")
    fun existing(device: String, time: Long): StoredSample?

    @Query("""SELECT EXISTS(SELECT 1 FROM snapshots s JOIN archive a
        ON a.DeviceId=s.DeviceId AND a.Width=3600000
        AND a.T=s.TimestampUnixMilliseconds/3600000*3600000
        WHERE s.Id>:after AND s.TimestampUnixMilliseconds BETWEEN a.First AND a.Last)""")
    fun overlapsArchive(after: Long): Boolean

    @Query("SELECT * FROM snapshots WHERE Session=:session ORDER BY TimestampUnixMilliseconds DESC LIMIT 1")
    fun previous(session: Long): StoredSample?

    @Query("SELECT * FROM connection_sessions WHERE EndedUnixMilliseconds IS NULL LIMIT 1")
    fun active(): StoredSession?

    @Query("""UPDATE connection_sessions SET EndedUnixMilliseconds=max(:time,StartedUnixMilliseconds),
        EndReason=:reason WHERE EndedUnixMilliseconds IS NULL""")
    fun end(reason: String, time: Long)

    @Query("""UPDATE connection_sessions SET EstimatedChargedWattHours=EstimatedChargedWattHours+:added,
        EstimatedDischargedWattHours=EstimatedDischargedWattHours+:used WHERE Id=:session""")
    fun total(session: Long, added: Double, used: Double)

    @Query("SELECT * FROM devices WHERE DeviceId=:device")
    fun device(device: String): StoredDevice?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun put(device: StoredDevice)

    @Query("SELECT * FROM connection_sessions WHERE DeviceId=:device AND StartedUnixMilliseconds=:start LIMIT 1")
    fun sessionForImport(device: String, start: Long): StoredSession?

    @Query("SELECT * FROM flows WHERE DeviceId=:device AND Session=:session AND t=:start AND sign=:sign")
    fun flowForImport(device: String, session: Long, start: Long, sign: Int): StoredFlow?

    @Query("SELECT count(*) FROM flows WHERE DeviceId=:device AND Session=:session")
    fun flowCountForImport(device: String, session: Long): Int

    @Insert fun start(session: StoredSession): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun add(sample: StoredSample): Long

    @Insert suspend fun log(entry: StoreLog)
    @Query("SELECT * FROM diagnostics ORDER BY TimestampUnixMilliseconds DESC, Id DESC LIMIT :limit")
    suspend fun logs(limit: Int): List<StoreLog>

    @Query("""UPDATE flows SET endMs=:end, wh=wh+:wh WHERE DeviceId=:device AND Session=:session
        AND endMs=:start AND sign=:sign""")
    fun extend(device: String, session: Long, start: Long, sign: Int, end: Long, wh: Double): Int

    @Insert fun add(flow: StoredFlow)

    @Query("""SELECT t AS start, endMs AS 'end', sign, wh FROM flows
        WHERE DeviceId=:device AND endMs>=:from ORDER BY endMs DESC LIMIT 8""")
    suspend fun flows(device: String, from: Long): List<HistoryFlow>

    @Query("SELECT min(T) FROM archive WHERE DeviceId=:device AND Width=3600000")
    suspend fun earliestHour(device: String): Long?

    @Query("""DELETE FROM snapshots WHERE Session IS NOT NULL AND TimestampUnixMilliseconds<:before
        AND Id NOT IN (SELECT Id FROM snapshots GROUP BY DeviceId HAVING max(TimestampUnixMilliseconds) IS NOT NULL)""")
    fun pruneSamples(before: Long)

    @Query("DELETE FROM archive WHERE (Width=60000 AND T<:minute) OR (Width=900000 AND T<:quarter)")
    fun pruneBuckets(minute: Long, quarter: Long)

    @Query("DELETE FROM diagnostics WHERE TimestampUnixMilliseconds<:before")
    fun pruneLogs(before: Long)
}

@Database(
    entities = [StoredSample::class, StoredSession::class, StoredDevice::class, StoredEvent::class,
        StoreLog::class, StoredBucket::class, StoredFlow::class],
    version = 2, exportSchema = true
)
internal abstract class EnergyDb : RoomDatabase() {
    abstract fun dao(): StoreDao

    companion object {
        val migration1To2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS index_snapshots_TimestampUnixMilliseconds ON snapshots(TimestampUnixMilliseconds)")
            }
        }

        fun open(context: Context, name: String) = Room.databaseBuilder(context, EnergyDb::class.java, name)
            .addMigrations(migration1To2)
            .addCallback(object : Callback() {
                override fun onOpen(db: SupportSQLiteDatabase) {
                    db.execSQL("""UPDATE connection_sessions SET EndedUnixMilliseconds=max(StartedUnixMilliseconds,?),
                        EndReason='Sesión interrumpida' WHERE EndedUnixMilliseconds IS NULL""",
                        arrayOf(System.currentTimeMillis()))
                }
            }).build()
    }
}
