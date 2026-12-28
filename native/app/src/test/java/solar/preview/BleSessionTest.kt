@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package solar.preview

import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

private val battery = BleDevice("PC-Test", "AA:BB:CC:00:11:22", -65, 1)
private val rx = BleCharacteristic(PACE_NOTIFY, 8, listOf(CCCD))
private val tx = BleCharacteristic(PACE_WRITE, 2)
private val pace = BleService(PACE_SERVICE, listOf(rx, tx))

private class FakeTransport : BleTransport {
    var blocked: BlePhase? = null
    var scans = 0
    var scanning = false
    var devices = listOf(battery)
    var scanError = false
    var configure: FakeLink.() -> Unit = {}
    val links = mutableListOf<FakeLink>()
    override fun unavailable() = blocked
    override fun scan(): Flow<BleDevice> = flow {
        scans++
        scanning = true
        try {
            if (scanError) throw IOException("Error de búsqueda")
            for (d in devices) emit(d)
            awaitCancellation()
        } finally { scanning = false }
    }
    override fun open(device: BleDevice): BleLink {
        check(!scanning && links.all { it.closed })
        return FakeLink().apply(configure).also { links += it }
    }
}

private class FakeLink : BleLink {
    override val lost = CompletableDeferred<String>()
    var closed = false
    var services = listOf(pace)
    var subscribed = false
    var timeout = ""
    var error = ""
    var corruptFirst = false
    var malformedFirst = false
    var respond = true
    val queries = mutableListOf<PaceQuery>()
    private val packets = Channel<ByteArray>(Channel.UNLIMITED)

    private suspend fun step(name: String) {
        check(!closed)
        if (name == error) throw IOException("Fallo en $name")
        if (name == timeout) awaitCancellation()
    }

    override suspend fun connect() = step("connect")
    override suspend fun discover(): List<BleService> { step("discover"); return services }
    override suspend fun mtu(): Int { step("mtu"); return 247 }
    override suspend fun subscribe() { step("subscribe"); subscribed = true }

    override suspend fun send(query: PaceQuery) {
        check(subscribed)
        queries += query
        step("send")
        if (!respond) return
        val sample = if (query == PaceQuery.SYSTEM) systemFrame else cellsFrame
        val index = queries.count { it == query }
        // Every reply changes a value. A cell reply never advances the system timestamp.
        if (query == PaceQuery.SYSTEM) sample[12] = index.toByte() else sample[13] = index.toByte()
        if (queries.size == 1 && malformedFirst) sample[8] = 0
        sample.checksummed()
        if (queries.size == 1 && corruptFirst) {
            packets.send(sample.copyOf().apply { this[8] = 0 })
            packets.send(cellsFrame)
        }
        packets.send(sample.copyOf(9))
        packets.send(sample.copyOfRange(9, sample.size))
    }

    override suspend fun fragment(): ByteArray { step("fragment"); return packets.receive() }
    override fun close() {
        check(!closed)
        closed = true
        packets.close()
    }
}

private fun TestScope.session(
    transport: FakeTransport, begin: suspend (BleDevice) -> Unit = {},
    read: suspend (Reading) -> Unit = {}, end: suspend (BleDevice, String) -> Unit = { _, _ -> }
) = BleSession(backgroundScope, transport, begin, read, end,
    now = { 1_770_000_000_000L + currentTime }, elapsed = { currentTime })

private fun TestScope.tick(ms: Long) { advanceTimeBy(ms); runCurrent() }

class BleSessionTest {
    @Test fun exportJsonDuringSetupThenThreeDifferentCellAndSystemUpdates() = runTest {
        val fake = FakeTransport()
        val gate = CompletableDeferred<Unit>()
        val values = mutableListOf<Reading>()
        val session = session(fake, begin = { gate.await() }, read = { values += it })
        session.capture = true
        session.connect(battery)
        runCurrent()
        assertEquals(BlePhase.CONNECTING, session.state.value.phase)
        assertTrue(fake.links.single().queries.isEmpty())
        val json = JSONObject(session.reportJson("preview"))
        assertEquals(battery.id, json.getJSONObject("Device").getString("DeviceId"))
        assertTrue(json.getJSONObject("Profile").getBoolean("NotificationsEnabled"))
        assertEquals(PACE_WRITE, json.getJSONObject("Profile").getString("WriteCharacteristicUuid"))
        assertEquals(1, json.getInt("ConnectionAttempts"))
        assertFalse(session.state.value.connected)
        gate.complete(Unit)
        runCurrent()
        assertEquals(BlePhase.CONNECTED, session.state.value.phase)
        assertEquals(listOf(PaceQuery.SYSTEM, PaceQuery.CELLS), fake.links.single().queries)
        tick(3200)
        assertTrue(JSONObject(session.reportJson("preview")).getJSONArray("Entries").length() > 5)
        tick(3500)
        val cellUpdates = values.zipWithNext().filter { (before, after) -> before.cellsTime != after.cellsTime }
        assertEquals(3, cellUpdates.size)
        assertEquals(3, cellUpdates.map { it.second.cells.first() }.distinct().size)
        assertEquals(3, cellUpdates.map { it.second.watts }.distinct().size)
        for ((system, cells) in cellUpdates) {
            assertEquals(system.time, cells.time)
            assertEquals(system.watts, cells.watts)
        }
        assertEquals(7, values.map { it.time }.distinct().size)
        assertTrue(session.state.value.connected)
        assertTrue(session.entries.value.any { it.direction == "RxFrame" && it.hex != null })
    }

    @Test fun manualCancelDuringSetupClosesBeforeReplacement() = runTest {
        val fake = FakeTransport()
        val gate = CompletableDeferred<Unit>()
        var endings = 0
        val session = session(fake, begin = { gate.await() }, end = { _, _ -> endings++ })
        session.auto = true
        session.connect(battery)
        runCurrent()
        session.disconnect()
        gate.complete(Unit)
        session.resume(battery)
        tick(30000)
        assertEquals(1, endings)
        assertFalse(session.state.value.connected)
        assertTrue(fake.links.single().closed)
        assertTrue(fake.links.single().queries.isEmpty())
        session.connect(battery)
        runCurrent()
        assertTrue(session.state.value.connected)
        assertEquals(2, fake.links.size)
    }

    @Test fun lossDuringSetupCannotPublishSuccess() = runTest {
        val fake = FakeTransport()
        var endings = 0
        val session = session(fake, begin = { awaitCancellation() }, end = { _, _ -> endings++ })
        session.connect(battery)
        runCurrent()
        fake.links.single().lost.complete("Sin señal")
        runCurrent()
        assertEquals(1, endings)
        assertEquals(BlePhase.ERROR, session.state.value.phase)
        assertTrue(fake.links.single().closed)
        assertTrue(fake.links.single().queries.isEmpty())
    }

    @Test fun permissionDenialThenScanAndConnect() = runTest {
        val fake = FakeTransport().apply {
            blocked = BlePhase.DENIED
            devices = listOf(battery.copy(name = "Other"), battery, battery.copy(rssi = -59))
        }
        val session = session(fake)
        session.scan()
        runCurrent()
        assertEquals(BlePhase.DENIED, session.state.value.phase)
        assertEquals(0, fake.scans)
        fake.blocked = null
        session.scan()
        runCurrent()
        assertEquals(-59, session.state.value.devices.single().rssi)
        session.connect(session.state.value.devices.single())
        runCurrent()
        assertFalse(fake.scanning)
        assertTrue(session.state.value.connected)
        assertNotNull(session.state.value.reading)
        fake.blocked = BlePhase.DENIED
        tick(1100)
        assertEquals(BlePhase.DENIED, session.state.value.phase)
        assertTrue(fake.links.single().closed)
    }

    @Test fun selectingOfflineHistoryAfterFailureNeverStartsOrCancelsABluetoothLink() = runTest {
        for (reason in listOf(BlePhase.UNSUPPORTED, BlePhase.DISABLED, BlePhase.DENIED, BlePhase.ERROR)) {
            val fake = FakeTransport().apply {
                if (reason == BlePhase.ERROR) scanError = true else blocked = reason
            }
            val session = session(fake)
            session.scan()
            assertFalse(session.selectOfflineHistory())
            tick(60000)
            assertEquals(reason, session.state.value.phase)
            assertTrue(session.selectOfflineHistory())
            assertEquals(BlePhase.IDLE, session.state.value.phase)
            assertEquals("LAB-B", session.state.value.historyDevice("LAB-B"))
            assertTrue(fake.links.isEmpty())
        }
        val session = session(FakeTransport())
        session.connect(battery)
        assertFalse(session.selectOfflineHistory())
        tick(2000)
        assertEquals(BlePhase.CONNECTED, session.state.value.phase)
        assertFalse(session.selectOfflineHistory())
        assertTrue(session.state.value.connected)
        session.disconnect()
    }

    @Test fun unsupportedAndDisabledNeverScanOrPoll() = runTest {
        for (reason in listOf(BlePhase.UNSUPPORTED, BlePhase.DISABLED, BlePhase.DENIED)) {
            val fake = FakeTransport().apply { blocked = reason }
            val session = session(fake)
            session.scan()
            tick(60000)
            assertEquals(reason, session.state.value.phase)
            session.connect(battery)
            tick(60000)
            assertEquals(reason, session.state.value.phase)
            assertEquals(0, fake.scans)
            assertTrue(fake.links.isEmpty())
        }
    }

    @Test fun cancelBeforeOrDuringScanDoesNotRetry() = runTest {
        val fake = FakeTransport()
        val session = session(fake)
        session.scan()
        session.cancelScan()
        runCurrent()
        assertEquals(0, fake.scans)
        session.scan()
        runCurrent()
        session.cancelScan()
        tick(60000)
        assertEquals(1, fake.scans)
        assertTrue(session.state.value.devices.isEmpty())
        assertFalse(fake.scanning)
        assertEquals(BlePhase.IDLE, session.state.value.phase)
    }

    @Test fun emptyScanAndTransientFailureHaveDistinctThreeAttemptLimits() = runTest {
        val fake = FakeTransport().apply { devices = emptyList() }
        val session = session(fake)
        session.scan()
        tick(13999)
        assertEquals(1, fake.scans)
        tick(1)
        assertEquals(2, fake.scans)
        tick(28000)
        assertEquals(3, fake.scans)
        assertTrue(session.state.value.message.contains("3 intentos"))
        fake.scanError = true
        session.scan()
        tick(6000)
        assertEquals(6, fake.scans)
        assertEquals(BlePhase.ERROR, session.state.value.phase)
        assertTrue(session.state.value.message.contains("completar"))
    }

    @Test fun incompleteOrDuplicateProfileNeverSubscribesOrSends() = runTest {
        val bad = listOf(
            emptyList(), listOf(pace.copy(uuid = "other")), listOf(pace, pace),
            listOf(pace.copy(characteristics = listOf(tx, rx.copy(descriptors = emptyList())))),
            listOf(pace.copy(characteristics = listOf(rx, tx.copy(capabilities = 1)))),
            listOf(pace.copy(characteristics = listOf(rx.copy(capabilities = 1), tx))),
            listOf(pace.copy(characteristics = listOf(rx, rx, tx)))
        )
        for (services in bad) {
            val fake = FakeTransport().apply { configure = { this.services = services } }
            val session = session(fake)
            session.connect(battery)
            runCurrent()
            session.refresh()
            tick(15000)
            assertEquals(BlePhase.DIAGNOSTIC, session.state.value.phase)
            assertTrue(session.state.value.connected)
            assertFalse(fake.links.single().subscribed)
            assertTrue(fake.links.single().queries.isEmpty())
            fake.links.single().lost.complete("Conexión perdida")
            runCurrent()
            assertEquals(BlePhase.ERROR, session.state.value.phase)
        }
    }

    @Test fun indicationAndWriteWithoutResponsePermitOnlyTheTwoReads() = runTest {
        val fake = FakeTransport().apply {
            configure = { services = listOf(pace.copy(characteristics =
                listOf(rx.copy(capabilities = 16), tx.copy(capabilities = 4)))) }
        }
        val session = session(fake)
        session.connect(battery)
        tick(4100)
        assertEquals(setOf(PaceQuery.SYSTEM, PaceQuery.CELLS), fake.links.single().queries.toSet())
        assertFalse(session.reportJson("v").contains("9A00000A"))
        assertTrue(session.entries.value.isNotEmpty())
        assertTrue(session.entries.value.all { it.hex == null })
    }

    @Test fun setupTimeoutRetryAndCooldown() = runTest {
        for ((stage, timeout) in listOf("connect" to 12000L, "discover" to 8000L, "subscribe" to 8000L)) {
            val fake = FakeTransport().apply { configure = { this.timeout = stage } }
            val session = session(fake)
            session.connect(battery)
            tick(timeout * 3 + 3000)
            assertEquals(BlePhase.ERROR, session.state.value.phase)
            assertEquals(3, fake.links.size)
            assertTrue(fake.links.all { it.closed && it.queries.isEmpty() })
            assertEquals(3, JSONObject(session.reportJson("v")).getInt("Timeouts"))
            session.connect(battery)
            tick(15000)
            assertEquals(3, fake.links.size)
            fake.configure = {}
            session.connect(battery)
            runCurrent()
            assertTrue(session.state.value.connected)
            session.disconnect()
        }
    }

    @Test fun mtuIsBestEffort() = runTest {
        val fake = FakeTransport().apply { configure = { timeout = "mtu" } }
        val session = session(fake)
        session.connect(battery)
        tick(3000)
        assertTrue(session.state.value.connected)
        assertTrue(session.state.value.profile.contains("MTU 23"))
    }

    @Test fun writeAndResponseTimeoutCloseTransport() = runTest {
        for ((stage, timeout) in listOf("send" to 8000L, "fragment" to 5000L)) {
            val fake = FakeTransport().apply { configure = { this.timeout = stage } }
            val session = session(fake)
            session.connect(battery)
            tick(timeout - 1)
            assertTrue(session.state.value.connected)
            tick(1)
            assertEquals(BlePhase.ERROR, session.state.value.phase)
            assertTrue(fake.links.single().closed)
            assertEquals(1, JSONObject(session.reportJson("v")).getInt("Timeouts"))
        }
    }

    @Test fun malformedTelemetryBacksOffAndRecoversWhileUnrelatedFramesAreIgnored() = runTest {
        val fake = FakeTransport().apply { configure = { malformedFirst = true } }
        val session = session(fake)
        session.connect(battery)
        tick(499)
        assertEquals(1, fake.links.single().queries.size)
        assertNull(session.state.value.reading)
        tick(1501)
        assertNotNull(session.state.value.reading)
        assertTrue(session.state.value.metrics.contains("1 inválidas"))
        session.disconnect()
        fake.configure = { corruptFirst = true }
        session.connect(battery)
        runCurrent()
        assertTrue(session.state.value.metrics.contains("1 CRC"))
        assertNotNull(session.state.value.reading?.cellsTime)
    }

    @Test fun reconnectDelayBudgetAndCancellation() = runTest {
        val fake = FakeTransport()
        val session = session(fake)
        session.auto = true
        session.connect(battery)
        runCurrent()
        for (wait in listOf(3000L, 6000L, 12000L)) {
            fake.links.last().lost.complete("Sin señal")
            tick(wait - 1)
            assertEquals(BlePhase.RETRYING, session.state.value.phase)
            assertTrue(fake.links.last().closed)
            tick(1)
            assertTrue(session.state.value.connected)
        }
        fake.links.last().lost.complete("Sin señal")
        tick(30000)
        assertEquals(BlePhase.ERROR, session.state.value.phase)
        assertEquals(4, fake.links.size)
        session.connect(battery)
        runCurrent()
        fake.links.last().lost.complete("Sin señal")
        runCurrent()
        session.auto = false
        tick(60000)
        assertEquals(5, fake.links.size)
        assertFalse(session.state.value.connected)
    }

    @Test fun stableReadingsResetReconnectBudget() {
        val budget = SessionBudget()
        assertEquals(3000L, budget.afterLoss())
        budget.observe(0)
        budget.observe(59999)
        assertEquals(6000L, budget.afterLoss())
        budget.observe(100000)
        budget.observe(160000)
        assertEquals(3000L, budget.afterLoss())
    }

    @Test fun stopResumeAndExplicitForegroundOptIn() = runTest {
        val fake = FakeTransport()
        val session = session(fake)
        session.auto = true
        session.resume(battery)
        runCurrent()
        session.stop()
        tick(10000)
        assertTrue(fake.links.single().closed)
        session.resume(battery)
        runCurrent()
        assertEquals(2, fake.links.size)
        session.stop(true)
        tick(4200)
        assertTrue(fake.links.last().queries.size > 4)
        session.serviceStopped()
        tick(10000)
        assertTrue(fake.links.last().closed)
        assertFalse(session.state.value.connected)
    }

    @Test fun foregroundServiceCannotReconnectUnattendedAfterLoss() = runTest {
        val fake = FakeTransport()
        val session = session(fake)
        session.auto = true
        session.connect(battery)
        runCurrent()
        session.stop(true)
        fake.links.single().lost.complete("Sin señal")
        tick(60000)
        assertTrue(fake.links.single().closed)
        assertFalse(session.state.value.connected)
    }

    @Test fun storageFailureDoesNotStopLiveMonitoring() = runTest {
        val fake = FakeTransport()
        val session = session(fake, begin = { throw IOException("Sin espacio") },
            read = { throw IOException("Sin espacio") })
        session.connect(battery)
        tick(5000)
        assertTrue(session.state.value.connected)
        assertTrue(fake.links.single().queries.size >= 7)
        assertTrue(session.state.value.message.contains("guardar"))
    }

    @Test fun refreshIsConflatedAndCannotStartParallelQueries() = runTest {
        val fake = FakeTransport().apply { configure = { respond = false } }
        val session = session(fake)
        session.connect(battery)
        runCurrent()
        repeat(100) { session.refresh() }
        tick(4000)
        assertEquals(1, fake.links.single().queries.size)
        session.disconnect()
        runCurrent()
        assertTrue(fake.links.single().closed)
    }

    @Test fun linkClosesBeforeSlowHistoryEndAndNextConnectionWaits() = runTest {
        val fake = FakeTransport()
        val gate = CompletableDeferred<Unit>()
        val session = session(fake, end = { _, _ -> gate.await() })
        session.connect(battery)
        runCurrent()
        val old = fake.links.single()
        old.lost.complete("Señal perdida")
        runCurrent()
        assertTrue(old.closed)
        assertFalse(session.state.value.connected)
        assertFalse(JSONObject(session.reportJson("v")).getJSONObject("Profile").getBoolean("NotificationsEnabled"))
        session.connect(battery.copy(id = "other"))
        tick(2000)
        assertEquals(1, fake.links.size)
        gate.complete(Unit)
        runCurrent()
        assertEquals(2, fake.links.size)
        assertEquals("other", session.state.value.reading?.device)
    }

    @Test fun oldCallbackCannotAffectNewSession() = runTest {
        val fake = FakeTransport()
        val session = session(fake)
        session.connect(battery)
        runCurrent()
        val old = fake.links.single()
        session.disconnect()
        session.connect(battery.copy(id = "other"))
        runCurrent()
        old.lost.complete("Desconexión tardía")
        tick(4000)
        assertEquals("other", session.state.value.reading?.device)
        assertTrue(session.state.value.connected)
        assertTrue(fake.links.last().queries.size > 4)
    }

    @Test fun cccdFailureRetriesOnNewLinksAndSetupCancelCannotReturn() = runTest {
        val fake = FakeTransport().apply { configure = { error = "subscribe" } }
        val session = session(fake)
        session.connect(battery)
        tick(999)
        assertTrue(fake.links.single().closed)
        assertTrue(fake.links.single().queries.isEmpty())
        fake.configure = {}
        tick(1)
        assertTrue(session.state.value.connected)
        assertEquals(2, fake.links.size)
        session.disconnect()
        fake.configure = { error = "discover" }
        session.connect(battery)
        tick(500)
        session.disconnect()
        tick(15000)
        assertEquals(3, fake.links.size)
        assertTrue(fake.links.all { it.closed })
    }

    @Test fun cadenceUsesLatencyBackoffAndSeparateGroupIntervals() {
        val cadence = SessionCadence()
        assertEquals(PaceQuery.SYSTEM, cadence.due(0))
        cadence.record(PaceQuery.SYSTEM, 0, 50, true)
        assertEquals(PaceQuery.CELLS, cadence.due(50))
        cadence.record(PaceQuery.CELLS, 50, 75, true)
        assertEquals(925L, cadence.waitMs(75))
        cadence.record(PaceQuery.SYSTEM, 1000, 1020, false)
        assertEquals(1980L, cadence.waitMs(1020))
        cadence.record(PaceQuery.SYSTEM, 3000, 3500, false)
        assertEquals(500L, cadence.waitMs(3500))
        assertEquals(PaceQuery.CELLS, cadence.due(4000))
        cadence.record(PaceQuery.CELLS, 4000, 4100, true)
        assertEquals(2900L, cadence.waitMs(4100))
        val slow = SessionCadence()
        slow.record(PaceQuery.SYSTEM, 0, 3000, true)
        slow.record(PaceQuery.CELLS, 3000, 3001, true)
        assertEquals(49L, slow.waitMs(3001))
    }
}
