package solar.preview

import android.database.Cursor
import android.util.JsonReader
import android.util.JsonToken
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.BufferedReader
import java.io.OutputStream
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

private const val CSV = "utc_ms,soc,volts,amps,watts,ah,max_c,delta_mv,in_wh,out_wh,coverage_ms,cells,sensors"
private const val RECENT = "timestamp,device_id,soc_percent,voltage_v,current_a,power_w,remaining_ah,temperature_c,cell_delta_mv,charge_state,data_quality"
private val roundTrip = DateTimeFormatterBuilder().appendInstant(7).toFormatter(Locale.ROOT)
private fun String.quoted() = "\"" + replace("\"", "\"\"") + "\""

internal fun writeRecent(rows: List<StoredSample>, out: OutputStream) {
    val decimal = DecimalFormat("0.###", DecimalFormatSymbols(Locale.ROOT))
    val writer = out.bufferedWriter()
    writer.append('\uFEFF').appendLine(RECENT)
    for (row in rows) {
        val temps = numbers(row.temperatures).filterNotNull()
        val timestamp = roundTrip.format(Instant.ofEpochMilli(row.time)).replace("Z", "+00:00")
        val values = listOf(row.soc, row.volts, row.amps, row.watts, row.remaining,
            temps.takeIf { it.isNotEmpty() }?.average(), row.delta)
        writer.append(timestamp.quoted()).append(',').append(row.device.quoted()).append(',')
            .append(values.joinToString(",") { it?.let(decimal::format).orEmpty() })
            .append(',').append(chargeLabels[row.charge]).append(',').appendLine(qualityLabels[row.quality])
    }
    writer.flush()
}

internal fun Cursor.jsonRow(): JSONObject {
    val obj = JSONObject()
    for (index in 0 until columnCount) {
        val key = getColumnName(index)
        val value = when (getType(index)) {
            Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
            Cursor.FIELD_TYPE_INTEGER -> if (key == "Reused" || key == "IsStale") getInt(index) != 0 else getLong(index)
            Cursor.FIELD_TYPE_FLOAT -> getDouble(index)
            Cursor.FIELD_TYPE_STRING -> getString(index)
            else -> error("Tipo de dato no válido")
        }
        obj.put(key, value)
    }
    return obj
}

internal suspend fun writeHistory(db: SupportSQLiteDatabase, out: OutputStream, device: String, csv: Boolean) {
    val writer = out.bufferedWriter()
    if (csv) writer.appendLine(CSV) else writer.append('[')
    // Pin the upper ID, not the transaction queue. Polling may continue during a slow share.
    val end = db.query("SELECT max(Id) FROM snapshots WHERE DeviceId=?", arrayOf(device)).use {
        it.moveToFirst()
        it.getLong(0)
    }
    var id = 0L
    val context = currentCoroutineContext()
    val values = listOf("TimestampUnixMilliseconds", "StateOfChargePercent", "PackVoltageVolts",
        "CurrentAmps", "PowerWatts", "RemainingCapacityAh", "PeakTemp", "CellDeltaMillivolts",
        "InWh", "OutWh", "Covered")
    while (id < end) {
        val start = id
        db.query("SELECT * FROM snapshots WHERE DeviceId=? AND Id>? AND Id<=? ORDER BY Id LIMIT 512",
            arrayOf<Any>(device, id, end)).use { c ->
            while (c.moveToNext()) {
                context.ensureActive()
                if (csv) {
                    fun field(name: String): String? {
                        val index = c.getColumnIndexOrThrow(name)
                        return if (c.getType(index) == Cursor.FIELD_TYPE_FLOAT) c.getDouble(index).toString()
                        else c.getString(index)
                    }
                    writer.append(values.joinToString(",") { field(it).orEmpty() }).append(',')
                        .append(field("CellVoltagesJson")!!.quoted()).append(',')
                        .appendLine((field("Sensors") ?: field("TemperaturesJson"))!!.quoted())
                } else {
                    if (id > 0L) writer.append(',')
                    writer.append(c.jsonRow().toString())
                }
                id = c.getLong(c.getColumnIndexOrThrow("Id"))
            }
        }
        if (start == id) break
    }
    if (!csv) writer.append(']')
    writer.flush()
}

internal fun JSONObject.real(key: String) = if (isNull(key)) null else
    (get(key) as Number).toDouble().also { require(it.isFinite()) }
internal fun JSONObject.whole(key: String): Long? {
    if (isNull(key)) return null
    val n = get(key) as Number
    return n.toLong().also { require(it.toDouble() == n.toDouble()) }
}

internal fun JSONObject.sample(session: Long?): StoredSample {
    require(get("DeviceId") is String)
    val cells = getString("CellVoltagesJson")
    val temps = getString("TemperaturesJson")
    val sensors = if (isNull("Sensors")) null else getString("Sensors")
    val alarms = getString("AlarmsJson")
    JSONArray(alarms)
    numbers(temps)
    return StoredSample(
        device = getString("DeviceId"), time = requireNotNull(whole("TimestampUnixMilliseconds")),
        soc = real("StateOfChargePercent"), soh = real("StateOfHealthPercent"),
        volts = real("PackVoltageVolts"), amps = real("CurrentAmps"), watts = real("PowerWatts"),
        remaining = real("RemainingCapacityAh"), full = real("FullCapacityAh"),
        design = real("DesignedCapacityAh"), cycles = whole("CycleCount")?.let(Math::toIntExact),
        cells = cells, temperatures = temps, delta = real("CellDeltaMillivolts"),
        charge = Math.toIntExact(requireNotNull(whole("ChargeState"))), alarms = alarms,
        quality = Math.toIntExact(requireNotNull(whole("DataQuality"))),
        stale = getBoolean("IsStale"), session = session,
        inWh = real("InWh"), outWh = real("OutWh"), covered = whole("Covered"),
        peak = real("PeakTemp"), reused = optBoolean("Reused"), cellsTime = whole("CellsTime"),
        sensors = sensors, packs = whole("Packs")?.let(Math::toIntExact), minTemp = real("MinT"),
        maxTemp = real("MaxT")
    )
}

internal fun StoredSample.validate(): Reading {
    require(device.isNotBlank() && device.length <= 512 && time in 0..253402300799999L)
    require(charge in chargeLabels.indices && quality in qualityLabels.indices)
    require((covered ?: 0L) in 0..10_000L && (inWh ?: 0.0) >= 0.0 && (outWh ?: 0.0) >= 0.0)
    return reading()
}

/** Parses quoted JSON arrays and escaped device IDs. Incomplete and extra fields abort the import. */
internal fun splitCsv(line: String): List<String> {
    val parts = mutableListOf<String>()
    var i = 0
    while (true) {
        if (line.getOrNull(i) == '"') {
            i++
            val value = StringBuilder()
            while (true) {
                require(i < line.length)
                val c = line[i++]
                if (c != '"') value.append(c)
                else if (line.getOrNull(i) == '"') { value.append('"'); i++ }
                else break
            }
            parts.add(value.toString())
        } else {
            val start = i
            while (i < line.length && line[i] != ',') i++
            parts.add(line.substring(start, i))
        }
        if (i == line.length) return parts
        require(line[i++] == ',' && parts.size < 13)
    }
}

private fun csvSample(line: String, recent: Boolean, device: String): StoredSample {
    val v = splitCsv(line)
    require(v.size == (if (recent) 11 else 13))
    fun number(i: Int) = v[i].ifBlank { null }?.toDouble()?.also { require(it.isFinite()) }
    if (recent) {
        val time = OffsetDateTime.parse(v[0]).toInstant().toEpochMilli()
        val sample = Reading(v[1], time, soc = number(2), volts = number(3), amps = number(4),
            watts = number(5), remaining = number(6), delta = number(8)).stored(null, null, false)
        // A CSV average is not a probe reading. Preserve it only for subsequent recent CSV exports.
        return sample.copy(temperatures = JSONArray(listOfNotNull(number(7))).toString(),
            charge = chargeLabels.indexOf(v[9]), quality = qualityLabels.indexOf(v[10]))
    }
    val cells = numbers(v[11]).map { requireNotNull(it) }
    val reading = Reading(device, v[0].toLong(), soc = number(1), volts = number(2), amps = number(3),
        watts = number(4), remaining = number(5), cells = cells, sensors = numbers(v[12]), delta = number(7))
    // Full CSV has peak temperature and interval energy but no quality, session or cell timestamp.
    return reading.stored(null, null, false).copy(peak = number(6), inWh = number(8), outWh = number(9),
        covered = v[10].ifBlank { null }?.toLong(), quality = 0)
}

class HistoryOverlapException : IllegalArgumentException(
    "Las lecturas se solapan con el historial guardado. Elige otro período. No se ha importado nada."
)

/**
 * Only use inside the import transaction. AUTOINCREMENT separates the incoming samples from
 * the existing ones. Check against the original archive before updating any bucket, even for
 * large or out-of-order files. The hourly archive survives pruning of raw rows and finer buckets.
 */
internal class ImportedSamples(private val dao: StoreDao) {
    val before = dao.latestId()
    private var added = 0

    fun insert(row: StoredSample) {
        val reading = row.validate()
        if (dao.add(row) != -1L) {
            added++
        } else {
            val old = dao.existing(row.device, row.time)
            if (old == null || old.reading() != reading || old.reused != row.reused ||
                old.peak != row.peak || old.inWh != row.inWh || old.outWh != row.outWh ||
                old.covered != row.covered) throw HistoryOverlapException()
        }
    }

    fun verify(): Int {
        if (added > 0 && dao.overlapsArchive(before)) throw HistoryOverlapException()
        return added
    }
}

internal suspend fun importText(db: EnergyDb, reader: BufferedReader, device: String): Int {
    val context = currentCoroutineContext()
    val dao = db.dao()
    val samples = ImportedSamples(dao)
    fun add(row: StoredSample) {
        context.ensureActive()
        samples.insert(row)
    }
    while (true) {
        reader.mark(1)
        val code = reader.read()
        require(code >= 0)
        if (code != 0xFEFF && !code.toChar().isWhitespace()) {
            reader.reset()
            if (code == '['.code) {
                val json = JsonReader(reader)
                json.beginArray()
                while (json.hasNext()) {
                    val obj = JSONObject()
                    json.beginObject()
                    while (json.hasNext()) {
                        val name = json.nextName()
                        val value = when (json.peek()) {
                            JsonToken.BOOLEAN -> json.nextBoolean()
                            JsonToken.STRING -> json.nextString()
                            JsonToken.NUMBER -> json.nextString().let { it.toLongOrNull() ?: it.toDouble() }
                            JsonToken.NULL -> { json.nextNull(); JSONObject.NULL }
                            else -> error("Campo no válido")
                        }
                        obj.put(name, value)
                    }
                    json.endObject()
                    add(obj.sample(null))
                }
                json.endArray()
                require(json.peek() == JsonToken.END_DOCUMENT)
            } else {
                val header = reader.readLine()
                require(header == CSV || header == RECENT) { "Formato de histórico no compatible" }
                reader.forEachLine { if (it.isNotBlank()) add(csvSample(it, header == RECENT, device)) }
            }
            break
        }
    }
    val count = samples.verify()
    val rollups = HistoryRollups(db.openHelper.writableDatabase)
    var after = samples.before
    while (true) {
        context.ensureActive()
        val batch = dao.addedAfter(after)
        if (batch.isEmpty()) break
        for (row in batch) rollups.add(row, row.reading().cells)
        after = batch.last().id
    }
    rollups.flush()
    return count
}
