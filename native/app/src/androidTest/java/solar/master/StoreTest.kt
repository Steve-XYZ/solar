package solar.master

import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Base64
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StoreTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val databases = mutableListOf<Pair<String, Store>>()
    private val now = System.currentTimeMillis() - 60_000

    private fun store(name: String = "test-${UUID.randomUUID()}.db"): Store =
        Store(context, name).also { databases.add(name to it) }

    @After fun clean() {
        databases.forEach { it.second.close() }
        databases.map { it.first }.distinct().forEach { context.deleteDatabase(it) }
    }

    private fun sample(offset: Long = 0, watts: Double = 3600.0) = Reading(
        "LAB", now + offset, 50.0, 98.0, 26.0, watts / 26.0, watts, 150.0, null, 300.0, 12,
        listOf(3.2, 3.3), listOf(22.0, null, 24.0), now, 1, 20.0, 22.0, 100.0
    )

    private fun legacyFile(): File {
        val file = File.createTempFile("synthetic-legacy-", ".db3", context.cacheDir)
        val script = instrumentation.context.assets.open("legacy.sql").bufferedReader().use { it.readText() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            script.split(';').forEach { if (it.isNotBlank()) db.execSQL(it.trim()) }
        }
        return file
    }

    internal fun legacy311(): ByteArray {
        val encoded = instrumentation.context.assets.open("solar-311.db3.gz.b64").use { it.readBytes() }
        return GZIPInputStream(Base64.decode(encoded, Base64.DEFAULT).inputStream()).use { it.readBytes() }
    }

    private fun List<HistoryPoint>.assertEnergy(count: Long, input: Double, output: Double, ms: Long) {
        assertEquals(count, sumOf { it.count })
        assertEquals(input, sumOf { it.inWh }, 1e-10)
        assertEquals(output, sumOf { it.outWh }, 1e-10)
        assertEquals(ms, sumOf { it.covered })
    }

    internal suspend fun assertFullBackup(s: Store) {
        val old = Instant.parse("2025-09-01T10:15:00Z").toEpochMilli()
        val recent = Instant.parse("2026-12-26T22:05:00Z").toEpochMilli()
        assertEquals(setOf("LAB-A", "LAB-B"), s.devicesWithHistory().first().toSet())
        for (id in listOf("LAB-A", "LAB-B")) {
            val a = id == "LAB-A"
            val readings = s.recent(id).first()
            assertEquals(5, readings.size)
            assertTrue(readings.all { it.device == id && it.soc == (if (a) 72.0 else 46.0) })
            assertEquals(recent + (if (a) 28_000 else 35_000), readings.first().time)
            assertEquals(recent, readings.last().time)
            assertTrue(s.range(id, 1, old + 60_000).isEmpty())
            val hours = s.hours(id, 0)
            assertEquals(listOf(old, recent), hours.map { it.first })
            assertTrue(hours.all { it.covered in 1 until (it.last - it.first) })
            val oldIn = if (a) 5.0 else 1.0
            val oldOut = if (a) 3.0 else 2.0
            val oldMs = if (a) 8000L else 6000L
            val recentIn = if (a) 1.25 else 3.0
            val recentOut = if (a) 1.25 else 4.0
            val recentMs = if (a) 8000L else 15_000L
            hours.take(1).assertEnergy(4, oldIn, oldOut, oldMs)
            hours.takeLast(1).assertEnergy(5, recentIn, recentOut, recentMs)
            for (range in listOf(1, 24, 720))
                s.range(id, range, recent + 60_000).assertEnergy(5, recentIn, recentOut, recentMs)
            s.range(id, 0, recent + 60_000)
                .assertEnergy(9, oldIn + recentIn, oldOut + recentOut, oldMs + recentMs)
            val flows = s.flows(id, 0)
            assertEquals(5, flows.size)
            assertEquals(oldIn + recentIn, flows.filter { it.sign == 1 }.sumOf { it.wh }, 1e-10)
            assertEquals(oldOut + recentOut, flows.filter { it.sign == -1 }.sumOf { it.wh }, 1e-10)
            assertEquals(oldMs + recentMs, flows.sumOf { it.end - it.start })
        }
        val sql = s.db.openHelper.readableDatabase
        sql.query("""SELECT count(*),count(EndedUnixMilliseconds),
            sum(CASE WHEN DeviceId='LAB-B' AND EndReason='Restaurada' THEN 1 ELSE 0 END)
            FROM connection_sessions""").use {
            assertTrue(it.moveToFirst())
            assertEquals(listOf(4, 4, 1), (0..2).map(it::getInt))
        }
        sql.query("SELECT count(*) FROM battery_events").use {
            assertTrue(it.moveToFirst())
            assertEquals(2, it.getInt(0))
        }
        assertEquals("Prueba sintética", s.diagnostics().single().message)
    }

    @Test fun energySummariesMatchTheFullChartAcrossDevicesAndUtcCutoffs() = runBlocking {
        val s = store()
        s.restore(legacy311().inputStream())
        val old = Instant.parse("2025-09-01T10:00:00Z").toEpochMilli()
        val recent = Instant.parse("2026-12-26T22:00:00Z").toEpochMilli()
        for (id in listOf("LAB-A", "LAB-B")) {
            for (at in listOf(old - 1, old + HOUR, recent - 1, recent + HOUR)) {
                val from = at - 91 * DAY
                val reference = s.hours(id, from).filter { it.t <= at }
                    .map { HourlyEnergy(it.t, it.inWh, it.outWh, it.covered) }
                assertEquals(reference, s.hourlyEnergy(id, from, at))
                assertEquals(s.range(id, 0, at).energy(), s.lifetimeEnergy(id, at))
            }
        }
        assertEquals(EnergyPair(6.25, 4.25), s.lifetimeEnergy("LAB-A", recent + HOUR))
        assertEquals(EnergyPair(4.0, 6.0), s.lifetimeEnergy("LAB-B", recent + HOUR))
        val recentHour = s.hourlyEnergy("LAB-B", recent, recent + HOUR).single()
        assertEquals(HourlyEnergy(recent, 3.0, 4.0, 15_000L), recentHour)
        assertTrue(s.hourlyEnergy("LAB-B", recent + 1, recent + HOUR).isEmpty())
    }

    @Test fun energySummariesDistinguishMissingNoCoverageAndMeasuredZero() = runBlocking {
        val s = store()
        val t = now / HOUR * HOUR - HOUR
        assertNull(s.lifetimeEnergy("LAB", now))
        assertTrue(s.hourlyEnergy("LAB", t, now).isEmpty())
        s.begin("LAB", at = t)
        assertTrue(s.save(sample(watts = 0.0).copy(time = t, cellsTime = t)))
        assertNull(s.lifetimeEnergy("LAB", now))
        assertEquals(0L, s.hourlyEnergy("LAB", t, now).single().covered)
        assertTrue(s.save(sample(watts = 0.0).copy(time = t + 2000, cellsTime = t + 2000)))
        assertEquals(EnergyPair(0.0, 0.0), s.lifetimeEnergy("LAB", now))
        assertEquals(HourlyEnergy(t, 0.0, 0.0, 2000L), s.hourlyEnergy("LAB", t, now).single())
        assertEquals(s.range("LAB", 0, now).energy(), s.lifetimeEnergy("LAB", now))
    }

    @Test fun solar311BackupThroughDocumentSurvivesRestartAndRepeatWithoutReconnect() = runBlocking {
        assertEquals(BuildConfig.APPLICATION_ID, context.packageName)
        val name = "history-" + UUID.randomUUID()
        val backup = legacy311()
        val file = File.createTempFile("solar-311-", ".db3", context.cacheDir).apply { writeBytes(backup) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val s = store("$name.db")
            val prefs = context.getSharedPreferences(name, android.content.Context.MODE_PRIVATE)
            prefs.edit().putString("id", "PREVIOUS").putString("name", "PC-OLD")
                .putBoolean("auto", true).apply()
            val model = SolarModel(context, ReplayRadio(), s, scope, name)
            model.theme(true)
            model.retention(7)
            model.reserve(20)
            // Exercise the app's real document callback with an isolated file URI.
            model.document(Uri.fromFile(file), Document.RESTORE, "")
            withTimeout(60_000) { model.working.first { !it } }
            assertFalse(model.auto.value)
            assertFalse(model.session.auto)
            assertNull(model.saved())
            assertNull(model.selected.value)
            assertEquals(BlePhase.IDLE, model.session.state.value.phase)
            model.showHistory("LAB-A")
            assertEquals("LAB-A", model.selected.value)
            assertNull(model.saved())
            s.close()

            val reopened = store("$name.db")
            val restarted = SolarModel(context, ReplayRadio(), reopened, scope, name)
            assertTrue(restarted.dark.value)
            assertEquals(7, restarted.days.value)
            assertEquals(20, restarted.reserve.value)
            assertFalse(restarted.auto.value)
            assertFalse(restarted.session.auto)
            assertNull(restarted.saved())
            assertEquals("LAB-A", restarted.selected.value)
            restarted.showHistory("LAB-B")
            assertEquals("LAB-B", restarted.selected.value)
            restarted.session.resume(restarted.saved())
            assertNull(restarted.saved())
            assertEquals(BlePhase.IDLE, restarted.session.state.value.phase)
            assertFullBackup(reopened)
            assertEquals(0, file.inputStream().use { reopened.restore(it) })
            assertFullBackup(reopened)
            assertArrayEquals(backup, file.readBytes())
        } finally {
            scope.cancel()
            context.deleteSharedPreferences(name)
            SQLiteDatabase.deleteDatabase(file)
        }
    }

    @Test fun solar311TextExportsOnlyHaveRetainedRowsOfOneDevice() = runBlocking {
        val recent = Instant.parse("2026-12-26T22:05:00Z").toEpochMilli()
        for (extension in listOf("csv", "json")) {
            val target = store()
            // Solar 3 CSV has no device column. This test knows which synthetic device was exported.
            val n = instrumentation.context.assets.open("solar-311-lab-a.$extension").use {
                target.restore(it, "LAB-A")
            }
            assertEquals(5, n)
            assertEquals(listOf("LAB-A"), target.devicesWithHistory().first())
            assertEquals(recent, target.hours("LAB-A", 0).single().first)
            target.range("LAB-A", 0, recent + 60_000).assertEnergy(5, 1.25, 1.25, 8000)
            assertTrue(target.hours("LAB-B", 0).isEmpty())
            assertTrue(target.flows("LAB-A", 0).isEmpty())
        }
    }

    @Test fun solar311IncompleteTruncatedUnknownAndCorruptCopiesNeverChangeLocalHistory() = runBlocking {
        val original = legacy311()
        fun changed(sql: String): ByteArray {
            val file = File.createTempFile("shape-", ".db3", context.cacheDir)
            try {
                file.writeBytes(original)
                SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                    db.execSQL(sql)
                }
                return file.readBytes()
            } finally {
                SQLiteDatabase.deleteDatabase(file)
            }
        }
        val s = store()
        s.begin("LAB", at = now)
        s.save(sample())
        s.save(sample(1000))
        s.end("Fin")
        val before = s.timeline(now + 3000)
        val tables = listOf("devices", "snapshots", "connection_sessions", "archive",
            "diagnostics", "battery_events", "flows")
        fun sizes() = tables.map { table ->
            s.db.openHelper.readableDatabase.query("SELECT count(*) FROM $table").use {
                check(it.moveToFirst())
                it.getLong(0)
            }
        }
        val counts = sizes()
        suspend fun reject(label: String, bytes: ByteArray) {
            assertTrue(label, runCatching { s.restore(bytes.inputStream()) }.isFailure)
            assertEquals(label, counts, sizes())
            assertEquals(label, before, s.timeline(now + 3000))
            assertEquals(label, listOf("LAB"), s.devicesWithHistory().first())
        }
        reject("truncated page", original.copyOf(original.size - 1))
        reject("truncated header", original.copyOf(24))
        reject("missing flows", changed("DROP TABLE flows"))
        reject("missing archive", changed("DROP TABLE archive"))
        reject("unknown table", changed("CREATE TABLE unexpected (v INTEGER)"))
        reject("unknown column", changed("ALTER TABLE snapshots ADD COLUMN unexpected REAL"))
        reject("unsupported version", changed("PRAGMA user_version=4"))
        // This file passes preflight. The malformed final archive bucket fails inside the
        // transaction after sessions, raw rows and flows have already been inserted.
        reject("invalid bucket", changed("UPDATE archive SET Last=T+Width WHERE DeviceId='LAB-B' AND Width=3600000"))
    }

    @Test fun overlappingSessionAndFlowChangesAbortTheWholeImport() = runBlocking {
        val s = store()
        val original = legacy311()
        s.restore(original.inputStream())
        for (sql in listOf(
            "UPDATE connection_sessions SET EstimatedChargedWattHours=EstimatedChargedWattHours+1 WHERE DeviceId='LAB-B'",
            "UPDATE flows SET endMs=endMs+2000 WHERE DeviceId='LAB-B'",
            "UPDATE flows SET wh=wh+1 WHERE DeviceId='LAB-B'",
            "UPDATE flows SET t=t+1 WHERE Session=4 AND sign=-1",
            "UPDATE flows SET sign=1 WHERE Session=4 AND sign=-1",
            "DELETE FROM flows WHERE Session=4 AND sign=-1"
        )) {
            val file = File.createTempFile("changed-session-", ".db3", context.cacheDir)
            try {
                file.writeBytes(original)
                SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                    db.execSQL("INSERT INTO connection_sessions VALUES(0,'LAB-C',1,2,'test',0,0)")
                    db.execSQL(sql)
                }
                val failure = runCatching { file.inputStream().use { s.restore(it) } }.exceptionOrNull()
                assertTrue(sql, failure is HistoryOverlapException)
                assertFullBackup(s)
                assertEquals(0, s.restore(original.inputStream()))
            } finally {
                SQLiteDatabase.deleteDatabase(file)
            }
        }
    }

    @Test fun solar3ImportPreservesUtcLocalDateArchiveSessionsAndOtherDevices() = runBlocking {
        val s = store()
        s.begin("OTHER", at = now)
        assertTrue(s.save(sample().copy(device = "OTHER")))
        s.end("Fin")
        val file = legacyFile()
        try {
            val before = file.readBytes()
            assertEquals(3, file.inputStream().use { s.restore(it) })
            assertEquals(0, file.inputStream().use { s.restore(it) })
            assertArrayEquals(before, file.readBytes())
        } finally {
            SQLiteDatabase.deleteDatabase(file)
        }
        assertEquals(1, s.recent("OTHER").first().size)
        s.close()
        val reopened = store(databases.first().first)
        val readings = reopened.recent("LAB").first()
        assertEquals(listOf(1797397197377L, 1797397196377L, 1797397195377L), readings.map { it.time })
        assertEquals(readings.first().time, readings.first().cellsTime)
        assertNull(readings.first().sensors[1])
        val utc = Instant.ofEpochMilli(readings.first().time)
        assertEquals("2026-12-16T04:59:57.377Z", utc.toString())
        assertEquals("2026-12-15T23:59:57.377", utc.atZone(ZoneId.of("America/Bogota")).toLocalDateTime().toString())
        val history = reopened.range("LAB", 0, readings.first().time).single()
        assertEquals(3L, history.count)
        assertEquals(2000L, history.covered)
        assertEquals(.28472330717638461, history.outWh, 1e-12)
        assertEquals(history.outWh, reopened.flows("LAB", 0).single().wh, 1e-12)
    }

    @Test fun archivesAndSignSegmentsSurviveReconnectionAndPruning() = runBlocking {
        val s = store()
        assertFalse(s.save(sample()))
        s.begin("LAB", at = now)
        assertTrue(s.save(sample()))
        assertTrue(s.save(sample(1000, -3600.0)))
        assertFalse(s.save(sample(1000)))
        assertFalse(s.save(sample()))
        assertTrue(s.save(sample(2000, -3600.0)))
        s.end("Fin")
        s.begin("LAB", at = now + 4000)
        assertTrue(s.save(sample(4000)))
        for (range in listOf(1, 6, 24, 168, 720, 2160, 0)) {
            val points = s.range("LAB", range, now + 5000)
            assertEquals(4L, points.sumOf { it.count })
            assertEquals(.25, points.sumOf { it.inWh }, 1e-8)
            assertEquals(1.25, points.sumOf { it.outWh }, 1e-8)
            assertEquals(2000L, points.sumOf { it.covered })
            assertEquals(3.3, points.first().cells[1]!!, 1e-8)
        }
        val flows = s.flows("LAB", 0)
        assertEquals(listOf(-1, 1), flows.map { it.sign })
        assertEquals(listOf(1.25, .25), flows.map { it.wh })
        assertEquals(now + 500, flows.first().start)
        s.log("Prueba")
        assertTrue(s.size() > 0L)
        s.db.withTransaction { s.prune(now + DAY * 400, 2) }
        assertEquals(now + 4000, s.recent().first().single().time)
        assertEquals(4L, s.hours("LAB", 0).sumOf { it.count })
        assertTrue(s.diagnostics().isEmpty())
    }

    @Test fun nativeBackupRestoresPrunedHistoryAndClosesOpenSessions() = runBlocking {
        val s = store()
        s.begin("LAB", at = now)
        s.save(sample())
        s.save(sample(1000))
        s.db.withTransaction { s.prune(now + 4 * DAY, 2) }
        s.log("Laboratorio", 1, "00")
        val out = ByteArrayOutputStream()
        s.backup(out)
        val target = store()
        assertEquals(1, target.restore(out.toByteArray().inputStream()))
        assertEquals(0, target.restore(out.toByteArray().inputStream()))
        assertFalse(target.save(sample(2000)))
        assertEquals("Laboratorio", target.diagnostics().single().message)
        assertEquals(2L, target.range("LAB", 0).sumOf { it.count })
        assertEquals(1.0, target.flows("LAB", 0).single().wh, 1e-8)
        assertEquals(s.recent().first(), target.recent().first())
    }

    @Test fun textFormatsRoundTripWithoutInventingMissingSensors() = runBlocking {
        val s = store()
        s.begin("LAB", at = now)
        s.save(sample())
        s.save(sample(1000))
        for (csv in listOf(false, true)) {
            val out = ByteArrayOutputStream()
            s.export(out, "LAB", csv)
            if (!csv) {
                val row = JSONArray(out.toString("UTF-8")).getJSONObject(1)
                assertTrue(row.getBoolean("Reused"))
                assertEquals(1000L, row.getLong("Covered"))
            }
            val dest = store()
            assertEquals(2, dest.restore(out.toByteArray().inputStream(), "LAB"))
            assertEquals(0, dest.restore(out.toByteArray().inputStream(), "LAB"))
            val latest = dest.recent().first().first()
            assertEquals(now + 1000, latest.time)
            assertEquals(sample().sensors, latest.sensors)
            assertEquals(1.0, dest.range("LAB", 0).sumOf { it.inWh }, 1e-9)
            if (csv) assertNull(latest.cellsTime) else assertEquals(sample(1000), latest)
        }
        val out = ByteArrayOutputStream()
        s.exportRecent(out, "LAB")
        val dest = store()
        assertEquals(2, dest.restore(out.toByteArray().inputStream()))
        val latest = dest.recent().first().first()
        assertEquals(now + 1000, latest.time)
        assertTrue(latest.sensors.isEmpty())
        assertTrue(latest.cells.isEmpty())
        assertEquals(0L, dest.range("LAB", 0).sumOf { it.covered })
    }

    @Test fun rejectsActiveRestoreAndRollsBackPartialImport() = runBlocking {
        val s = store()
        s.begin("LAB", at = now)
        s.save(sample())
        val out = ByteArrayOutputStream()
        s.export(out, "LAB", csv = true)
        val input = out.toString("UTF-8")
        assertTrue(runCatching { s.restore(input.byteInputStream(), "X") }.isFailure)
        s.end("Fin")
        assertTrue(runCatching { s.restore((input + "bad,record\n").byteInputStream(), "X") }.isFailure)
        assertTrue(s.recent("X").first().isEmpty())
        assertTrue(s.range("X", 0).isEmpty())
        assertEquals(sample(), s.recent("LAB").first().single())
    }

    @Test fun futureSchemaAndInvalidLastSampleLeaveNoPartialSessionsOrReadings() = runBlocking {
        val s = store()
        val file = legacyFile()
        try {
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.version = 4 }
            assertTrue(runCatching { file.inputStream().use { s.restore(it) } }.isFailure)
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use {
                it.version = 3
                it.execSQL("UPDATE snapshots SET Sensors='broken' WHERE Id=3")
            }
            assertTrue(runCatching { file.inputStream().use { s.restore(it) } }.isFailure)
            assertTrue(s.recent().first().isEmpty())
            s.db.openHelper.readableDatabase.query("SELECT count(*) FROM connection_sessions").use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
            }
        } finally {
            SQLiteDatabase.deleteDatabase(file)
        }
    }

    @Test fun disjointIntervalsWithinOneMinuteCombineWithoutInventingAGap() = runBlocking {
        val start = now / 60_000L * 60_000L
        val s = store()
        val source = store()
        for ((target, offset) in listOf(s to 0L, source to 5000L)) {
            target.begin("LAB", at = start + offset)
            target.save(sample().copy(time = start + offset, cellsTime = start + offset))
            target.save(sample().copy(time = start + offset + 1000, cellsTime = start + offset))
            target.end("Fin", start + offset + 2000)
        }
        val out = ByteArrayOutputStream()
        source.backup(out)
        assertEquals(2, s.restore(out.toByteArray().inputStream()))
        assertEquals(0, s.restore(out.toByteArray().inputStream()))
        val point = s.range("LAB", 24, start + 10_000).single()
        assertEquals(4L, point.count)
        assertEquals(2000L, point.covered)
        assertEquals(2.0, point.inWh, 1e-9)
        assertEquals(2, s.flows("LAB", 0).size)
    }

    private suspend fun Store.timeline(at: Long) =
        listOf(6, 24, 720, 0).map { range("LAB", it, at) }

    private suspend fun Store.rejectOverlap(bytes: ByteArray) {
        val failure = runCatching { restore(bytes.inputStream(), "LAB") }.exceptionOrNull()
        assertTrue("Expected a history overlap, got $failure", failure is HistoryOverlapException)
        assertEquals(HistoryOverlapException().message, failure?.message)
    }

    @Test fun fullTextCannotDoubleCountAfterPruneOrPrunedBackup() = runBlocking {
        val s = store()
        s.begin("LAB", at = now)
        repeat(3) { s.save(sample(it * 1000L)) }
        s.end("Fin")
        val json = ByteArrayOutputStream().also { s.export(it, "LAB", false) }.toByteArray()
        val csv = ByteArrayOutputStream().also { s.export(it, "LAB", true) }.toByteArray()
        s.db.withTransaction { s.prune(now + 4 * DAY, 2) }
        val pruned = ByteArrayOutputStream().also { s.backup(it) }.toByteArray()
        val restored = store()
        assertEquals(1, restored.restore(pruned.inputStream()))
        for (target in listOf(s, restored)) {
            val before = target.timeline(now + 3000)
            assertEquals(1L, before.first().sumOf { it.count })
            assertEquals(3L, before.last().sumOf { it.count })
            assertEquals(2.0, before.last().sumOf { it.inWh }, 1e-10)
            target.rejectOverlap(json)
            target.rejectOverlap(csv)
            assertEquals(before, target.timeline(now + 3000))
            assertEquals(1, target.recent().first().size)
        }
    }

    @Test fun containedButDistinctBackupRollsBackRawAndAllArchiveWidths() = runBlocking {
        val start = (now / HOUR - 2) * HOUR
        val local = store()
        val remote = store()
        local.begin("LAB", at = start)
        local.save(sample().copy(time = start))
        local.save(sample().copy(time = start + 50 * 60_000L))
        local.end("Fin")
        val before = local.timeline(now)
        remote.begin("LAB", at = start + HOUR / 2)
        remote.save(sample().copy(time = start + HOUR / 2))
        remote.save(sample().copy(time = start + HOUR / 2 + 1000))
        remote.save(sample().copy(time = start + HOUR))
        remote.end("Fin")
        val full = ByteArrayOutputStream().also { remote.backup(it) }.toByteArray()
        local.rejectOverlap(full)
        assertEquals(before, local.timeline(now))
        // Prune the contained interval, leaving only an unrelated new raw row in the next hour.
        // The overlapping hourly aggregate must still roll back the entire transaction.
        remote.db.withTransaction { remote.prune(now + 4 * DAY, 2) }
        val pruned = ByteArrayOutputStream().also { remote.backup(it) }.toByteArray()
        local.rejectOverlap(pruned)
        assertEquals(before, local.timeline(now))
        assertEquals(2, local.recent().first().size)
        assertTrue(local.flows("LAB", 0).isEmpty())
    }

    @Test fun identicalMixedImportsAreIdempotentAndConflictsKeepExistingTotals() = runBlocking {
        val s = store()
        s.begin("LAB", at = now)
        repeat(3) { s.save(sample(it * 1000L)) }
        s.end("Fin")
        val json = ByteArrayOutputStream().also { s.export(it, "LAB", false) }.toByteArray()
        val backup = ByteArrayOutputStream().also { s.backup(it) }.toByteArray()
        val target = store()
        assertEquals(3, target.restore(json.inputStream()))
        assertEquals(0, target.restore(backup.inputStream()))
        assertEquals(0, target.restore(json.inputStream()))
        val conflict = JSONArray(String(json, Charsets.UTF_8))
        conflict.getJSONObject(1).put("InWh", 7.0)
        target.rejectOverlap(conflict.toString().toByteArray())
        val all = target.timeline(now + 3000)
        for (points in all) {
            assertEquals(3L, points.sumOf { it.count })
            assertEquals(2.0, points.sumOf { it.inWh }, 1e-10)
            assertEquals(2000L, points.sumOf { it.covered })
        }
        assertEquals(s.timeline(now + 3000), all)
    }

    @Test fun v1MigrationPreservesReadingsAndRecoversInterruptedSession() = runBlocking {
        val s = store()
        s.begin("LAB", at = now)
        s.save(sample())
        s.close()
        val name = databases.first().first
        // v1 differed only by the absence of the cross-device timestamp index.
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DROP INDEX index_snapshots_TimestampUnixMilliseconds")
            it.execSQL("DROP TABLE room_master_table")
            it.version = 1
        }
        val upgraded = store(name)
        assertEquals(sample(), upgraded.recent().first().single())
        assertFalse(upgraded.save(sample(1000)))
        val db = upgraded.db.openHelper.readableDatabase
        assertEquals(2, db.version)
        db.query("SELECT EndReason FROM connection_sessions").use {
            assertTrue(it.moveToFirst())
            assertEquals("Sesión interrumpida", it.getString(0))
        }
    }
}
