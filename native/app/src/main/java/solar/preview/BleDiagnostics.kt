package solar.preview

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import kotlin.math.ceil

data class BleEntry(val timestamp: Long, val direction: String, val message: String, val hex: String? = null)

private val directions = listOf("Event", "Tx", "RxFragment", "RxFrame", "Error")
private fun utc(time: Long) = Instant.ofEpochMilli(time).toString()
private fun Any?.jsonValue() = this ?: JSONObject.NULL

private fun BleProfile.json() = JSONObject()
    .put("DiscoveredAt", utc(time))
    .put("Mtu", mtu)
    .put("WriteCharacteristicUuid", write?.uuid.jsonValue())
    .put("NotificationCharacteristicUuid", notify?.uuid.jsonValue())
    .put("CccdUuid", (if (notify != null) CCCD else null).jsonValue())
    .put("NotificationsEnabled", enabled)
    .put("Services", JSONArray(services.map { service ->
        JSONObject().put("Uuid", service.uuid).put("Characteristics", JSONArray(service.characteristics.map { ch ->
            JSONObject()
                .put("Uuid", ch.uuid)
                .put("Capabilities", ch.capabilities)
                .put("IsSelectedWriteChannel", ch === write)
                .put("IsSelectedNotificationChannel", ch === notify)
                .put("Descriptors", JSONArray(ch.descriptors.map { JSONObject().put("Uuid", it) }))
        }))
    }))

/** JSON is built from a detached snapshot so even exporting 2,000 entries cannot hold a GATT lock. */
internal class BleDiagnostics(private val now: () -> Long, private val persist: (BleEntry) -> Unit) {
    private val log = ArrayDeque<BleEntry>()
    private val events = MutableStateFlow<List<BleEntry>>(emptyList())
    val entries = events.asStateFlow()
    @Volatile var capture = false
    @Volatile var attempts = 0
    @Volatile var timeouts = 0
    @Volatile var retries = 0
    @Volatile var profile: BleProfile? = null

    fun event(message: String) = add("Event", message)
    fun error(message: String) = add("Error", message)

    fun add(direction: String, message: String, bytes: ByteArray? = null) {
        if (bytes != null && !capture) return
        val entry = BleEntry(now(), direction, message, bytes?.hex())
        synchronized(log) {
            log.addLast(entry)
            if (log.size > 2000) repeat(250) { log.removeFirst() }
            events.value = listOf(entry) + events.value.take(499)
        }
        persist(entry)
    }

    fun report(version: String, state: BleState, profile: BleProfile?): String {
        val snapshot = synchronized(log) { log.toList() }
        val device = state.device?.let {
            JSONObject()
                .put("Name", it.name).put("DeviceId", it.id).put("Rssi", it.rssi)
                .put("LastSeenAt", utc(it.lastSeen))
                .put("ConnectionState", when {
                    state.connected -> 2
                    state.phase == BlePhase.CONNECTING -> 1
                    else -> 4
                })
        }
        return JSONObject()
            .put("AppVersion", version)
            .put("Device", device.jsonValue())
            .put("Profile", profile?.json().jsonValue())
            .put("Entries", JSONArray(snapshot.map {
                JSONObject()
                    .put("Timestamp", utc(it.timestamp)).put("Direction", directions.indexOf(it.direction))
                    .put("Message", it.message).put("Hex", it.hex.jsonValue())
            }))
            .put("ConnectionAttempts", attempts)
            .put("Timeouts", timeouts)
            .put("Reconnects", retries)
            .put("ExportedAt", utc(now()))
            .toString(2)
    }
}

internal class BleMetrics(private val start: Long, private val mtu: Int) {
    private val durations = ArrayDeque<Long>()
    private var system = 0L
    private var cells = 0L
    private var first: Long? = null
    var crc = 0
    var parse = 0
    var failed = 0

    fun record(query: PaceQuery, elapsed: Long, now: Long) {
        if (durations.size == 512) durations.removeFirst()
        durations.addLast(elapsed)
        if (query == PaceQuery.CELLS) cells++ else {
            system++
            if (first == null) first = now - start
        }
    }

    fun describe(now: Long, diagnostics: BleDiagnostics): String {
        val sorted = durations.sorted()
        fun percentile(p: Double) = sorted.getOrNull(ceil(p * sorted.size).toInt() - 1)?.toString() ?: "—"
        val seconds = (now - start) / 1000
        fun rate(n: Long) = if (seconds == 0L) "—" else "%.2f".format(n.toDouble() / seconds)
        return "Sistema ${rate(system)} Hz · Celdas ${rate(cells)} Hz · MTU $mtu\n" +
            "Primera lectura ${first ?: "—"} ms · $seconds s\n" +
            "p50 / p95 / p99 en ms: ${percentile(.5)} / ${percentile(.95)} / ${percentile(.99)}\n" +
            "${system + cells} correctas · $failed fallidas · $crc CRC · $parse inválidas\n" +
            "${diagnostics.timeouts} esperas agotadas · ${diagnostics.retries} reintentos"
    }
}
