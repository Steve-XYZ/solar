package solar.master

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private val tables = listOf("devices", "connection_sessions", "snapshots", "diagnostics",
    "battery_events", "archive", "flows")

private fun Cursor.fields(): Array<Any?> = Array(columnCount) { index ->
    when (getType(index)) {
        Cursor.FIELD_TYPE_NULL -> null
        Cursor.FIELD_TYPE_INTEGER -> getLong(index)
        Cursor.FIELD_TYPE_FLOAT -> getDouble(index).also { require(it.isFinite()) }
        Cursor.FIELD_TYPE_STRING -> getString(index)
        else -> error("Tipo de dato no válido")
    }
}

private fun placeholders(size: Int) = List(size) { "?" }.joinToString(",")

/** Write a standalone v3 file. No Room identity, WAL, preferences or app-private file paths. */
internal suspend fun writeBackup(db: EnergyDb, cache: File, out: OutputStream) {
    val file = File.createTempFile("solar-out-", ".db3", cache)
    try {
        SQLiteDatabase.openOrCreateDatabase(file, null).use { target ->
            db.withTransaction {
                target.beginTransaction()
                try {
                    val source = db.openHelper.readableDatabase
                    val context = currentCoroutineContext()
                    for (table in tables) {
                        // DDL comes solely from the locally generated, schema-verified Room database.
                        source.query("SELECT sql FROM sqlite_master WHERE type='table' AND name=?", arrayOf(table))
                            .use { c -> check(c.moveToFirst()); target.execSQL(c.getString(0)) }
                        source.query("SELECT * FROM $table").use { c ->
                            val insert = "INSERT INTO $table VALUES(${placeholders(c.columnCount)})"
                            while (c.moveToNext()) {
                                context.ensureActive()
                                target.execSQL(insert, c.fields())
                            }
                        }
                    }
                    target.version = 3
                    target.setTransactionSuccessful()
                } finally {
                    target.endTransaction()
                }
            }
        }
        file.inputStream().use { it.copyTo(out) }
        out.flush()
    } finally {
        SQLiteDatabase.deleteDatabase(file)
    }
}

internal suspend fun importHistory(db: EnergyDb, cache: File, input: InputStream, device: String): Int {
    val source = input.buffered()
    source.mark(16)
    val magic = ByteArray(16)
    var read = 0
    while (read < magic.size) {
        val n = source.read(magic, read, magic.size - read)
        if (n <= 0) break
        read += n
    }
    source.reset()
    fun offline() = check(db.dao().active() == null) { "Desconecta la batería antes de importar" }
    if (String(magic, Charsets.US_ASCII) != "SQLite format 3\u0000") {
        return db.withTransaction {
            offline()
            importText(db, source.bufferedReader(), device)
        }
    }

    // SAF may return a pipe. Copy to a private, disposable file for SQLite random access.
    val file = File.createTempFile("solar-in-", ".db3", cache)
    try {
        file.outputStream().use { output ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = source.read(buffer)
                if (n < 0) break
                output.write(buffer, 0, n)
            }
        }
        val flags = SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
        return SQLiteDatabase.openDatabase(file.path, null, flags).use { saved ->
            validate(saved, file.length(), db.openHelper.readableDatabase)
            db.withTransaction {
                offline()
                merge(db, saved)
            }
        }
    } finally {
        SQLiteDatabase.deleteDatabase(file)
    }
}

// Solar 3 uses varchar/float, Room uses TEXT/REAL. The diagnostic ID also moved
// within the row. Compare the named columns, their storage affinity and primary-key order.
private fun Cursor.tableShape() = use { cursor ->
    buildMap {
        while (cursor.moveToNext()) {
            val type = when (cursor.getString(2).uppercase()) {
                "VARCHAR", "TEXT" -> "TEXT"
                "FLOAT", "REAL" -> "REAL"
                "INTEGER" -> "INTEGER"
                else -> error("Tipo de columna no compatible")
            }
            put(cursor.getString(1), type to cursor.getInt(5))
        }
    }
}

private fun validate(source: SQLiteDatabase, length: Long, local: SupportSQLiteDatabase) {
    require(source.isReadOnly && source.version == 3) { "Se necesita una copia de Solar 3" }
    source.rawQuery("PRAGMA page_count", null).use { c ->
        require(c.moveToFirst() && length == c.getLong(0) * source.pageSize) { "Copia truncada" }
    }
    val present = mutableSetOf<String>()
    val metadata = setOf("android_metadata", "sqlite_sequence", "sqlite_stat1", "sqlite_stat4")
    source.rawQuery("SELECT type,name,sql FROM sqlite_master WHERE type<>'index'", null).use { c ->
        while (c.moveToNext()) {
            require(c.getString(0) == "table" && c.getString(2).startsWith("CREATE TABLE", true))
            if (c.getString(1) !in metadata) present += c.getString(1)
        }
    }
    // BackupAsync exports all seven application tables, including flows even when empty.
    require(present == tables.toSet()) { "Formato de copia incompleto o desconocido" }
    for (table in tables) {
        val sql = "PRAGMA table_info([$table])"
        require(source.rawQuery(sql, null).tableShape() == local.query(sql).tableShape()) {
            "Estructura de copia no compatible"
        }
    }
    source.rawQuery("PRAGMA integrity_check", null).use { c ->
        require(c.moveToFirst() && c.getString(0) == "ok" && !c.moveToNext()) { "Copia dañada" }
    }
}

private fun SupportSQLiteDatabase.columnsOf(table: String) =
    query("SELECT * FROM $table LIMIT 0").use { c -> c.columnNames.joinToString(",") { "[$it]" } }

/** Always bind source values. Never attach a picked database or execute SQL from its schema. */
private suspend fun merge(db: EnergyDb, saved: SQLiteDatabase): Int {
    val context = currentCoroutineContext()
    val dest = db.openHelper.writableDatabase
    val dao = db.dao()
    val sessions = mutableMapOf<Long, Pair<String, Long>>()
    val matchedFlows = mutableMapOf<Pair<String, Long>, Int>()
    val now = System.currentTimeMillis()
    val samples = ImportedSamples(dao)
    fun rows(table: String, handle: (Cursor) -> Unit) {
        val columns = dest.columnsOf(table)
        saved.rawQuery("SELECT $columns FROM $table", null).use { c ->
            while (c.moveToNext()) {
                context.ensureActive()
                handle(c)
            }
        }
    }

    rows("connection_sessions") { c ->
        val obj = c.jsonRow()
        val device = obj.getString("DeviceId")
        val start = obj.getLong("StartedUnixMilliseconds")
        val end = obj.whole("EndedUnixMilliseconds")
        val reason = if (end == null) "Restaurada" else obj.optString("EndReason", "")
        val incoming = StoredSession(device = device, start = start,
            end = end ?: maxOf(start, now), reason = reason,
            inWh = obj.getDouble("EstimatedChargedWattHours"), outWh = obj.getDouble("EstimatedDischargedWattHours"))
        val existing = dao.sessionForImport(device, start)
        // An open session is closed locally on restore. Its synthetic end varies on replay.
        if (existing != null && (existing.inWh != incoming.inWh || existing.outWh != incoming.outWh ||
                (end != null && existing.end != end) || (end == null && existing.reason != "Restaurada"))) {
            throw HistoryOverlapException()
        }
        if (existing != null) matchedFlows[device to existing.id] = 0
        val id = existing?.id ?: dao.start(incoming)
        sessions[obj.getLong("Id")] = device to id
    }

    fun localId(device: String, old: Long): Long {
        val key = requireNotNull(sessions[old])
        require(key.first == device)
        return key.second
    }
    rows("snapshots") { c ->
        val obj = c.jsonRow()
        val session = obj.whole("Session")?.let { localId(obj.getString("DeviceId"), it) }
        samples.insert(obj.sample(session))
    }
    val added = samples.verify()
    rows("flows") { c ->
        val f = c.jsonRow()
        val device = f.getString("DeviceId")
        val session = localId(device, f.getLong("Session"))
        val flow = StoredFlow(device, session, f.getLong("t"), f.getLong("endMs"), f.getInt("sign"), f.getDouble("wh"))
        val matched = matchedFlows[device to session]
        if (matched == null) dao.add(flow)
        else {
            if (flow != dao.flowForImport(device, session, flow.t, flow.sign)) throw HistoryOverlapException()
            matchedFlows[device to session] = matched + 1
        }
    }
    for ((key, count) in matchedFlows) {
        if (count != dao.flowCountForImport(key.first, key.second)) throw HistoryOverlapException()
    }

    for (table in listOf("devices", "diagnostics", "battery_events")) {
        val names = dest.query("SELECT * FROM $table LIMIT 0").use { c -> c.columnNames.filter { it != "Id" } }
        val columns = names.joinToString(",")
        val empty = dest.query("SELECT 1 FROM $table LIMIT 1").use { !it.moveToFirst() }
        val insert = if (table == "devices")
            "INSERT OR IGNORE INTO devices ($columns) VALUES(${placeholders(names.size)})"
        else if (empty)
            "INSERT INTO $table ($columns) VALUES(${placeholders(names.size)})"
        else {
            val same = names.mapIndexed { i, key -> "$key IS ?${i + 1}" }.joinToString(" AND ")
            "INSERT INTO $table ($columns) SELECT ${placeholders(names.size)} WHERE NOT EXISTS(SELECT 1 FROM $table WHERE $same)"
        }
        saved.rawQuery("SELECT $columns FROM $table", null).use { c ->
            while (c.moveToNext()) {
                context.ensureActive()
                dest.execSQL(insert, c.fields())
            }
        }
    }

    // Rolling up imported raw rows would discard older, pruned intervals and double-count totals.
    rows("archive") { c ->
        val device = c.getString(0)
        val width = c.getLong(1)
        val t = c.getLong(2)
        val first = c.getLong(3)
        val last = c.getLong(4)
        require(width in archiveWidths && t % width == 0L && first in t until t + width && last in first until t + width)
        dest.query("SELECT * FROM archive WHERE DeviceId=? AND Width=? AND T=?",
            arrayOf<Any>(device, width, t)).use { local ->
            if (!local.moveToFirst()) {
                dest.execSQL("INSERT INTO archive VALUES(${placeholders(c.columnCount)})", c.fields())
            } else if (last < local.getLong(3) || first > local.getLong(4)) {
                HistoryBucket(t).apply { load(c); persist(dest, device, width) }
            } else if (!c.fields().contentEquals(local.fields())) {
                // An earlier import may have merged two disjoint parts of this bucket. A repeated
                // subset must be reproducible from retained local samples, down to every metric.
                if (first < local.getLong(3) || last > local.getLong(4)) throw HistoryOverlapException()
                val proof = HistoryBucket(t)
                dest.query("""SELECT * FROM snapshots WHERE DeviceId=? AND Id<=?
                    AND TimestampUnixMilliseconds BETWEEN ? AND ? ORDER BY TimestampUnixMilliseconds""",
                    arrayOf<Any>(device, samples.before, first, last)).use { raw ->
                    while (raw.moveToNext()) {
                        context.ensureActive()
                        val row = raw.jsonRow().sample(null)
                        proof.add(row, row.reading().cells)
                    }
                }
                if (!proof.storedFields(device, width).contentEquals(c.fields())) throw HistoryOverlapException()
            }
        }
    }
    return added
}
