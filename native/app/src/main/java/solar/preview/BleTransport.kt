package solar.preview

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import java.io.Closeable

data class BleDevice(val name: String, val id: String, val rssi: Int = 0, val lastSeen: Long = System.currentTimeMillis())

enum class BlePhase { IDLE, SCANNING, CONNECTING, CONNECTED, DIAGNOSTIC, RETRYING, DENIED, DISABLED, UNSUPPORTED, ERROR }

data class BleState(
    val phase: BlePhase = BlePhase.IDLE,
    val message: String = "Sin conexión",
    val devices: List<BleDevice> = emptyList(),
    val device: BleDevice? = null,
    val reading: Reading? = null,
    val metrics: String = "",
    val profile: String = ""
) {
    val canSelectHistory get() = when (phase) {
        BlePhase.IDLE, BlePhase.DENIED, BlePhase.DISABLED, BlePhase.UNSUPPORTED, BlePhase.ERROR -> true
        else -> false
    }
    val connected get() = phase == BlePhase.CONNECTED || phase == BlePhase.DIAGNOSTIC
}

interface BleTransport {
    /** Null means ready. Runtime permission requests belong to the visible activity. */
    fun unavailable(): BlePhase?
    fun scan(): Flow<BleDevice>
    fun open(device: BleDevice): BleLink
}

/** Every attempt owns a new callback, its own completion signals and one isolated stream. */
interface BleLink : Closeable {
    val lost: Deferred<String>
    suspend fun connect()
    suspend fun discover(): List<BleService>
    suspend fun mtu(): Int
    suspend fun subscribe()
    suspend fun send(query: PaceQuery)
    suspend fun fragment(): ByteArray
}

const val PACE_SERVICE = "0000fff0-0000-1000-8000-00805f9b34fb"
const val PACE_NOTIFY = "0000fff1-0000-1000-8000-00805f9b34fb"
const val PACE_WRITE = "0000fff2-0000-1000-8000-00805f9b34fb"
const val CCCD = "00002902-0000-1000-8000-00805f9b34fb"

// Capabilities use the original DiagnosticReport bit values, independent of Android flags.
data class BleCharacteristic(val uuid: String, val capabilities: Int, val descriptors: List<String> = emptyList())
data class BleService(val uuid: String, val characteristics: List<BleCharacteristic>)

internal data class BleProfile(
    val services: List<BleService>, val mtu: Int, val time: Long, val enabled: Boolean = false
) {
    // Fail closed on duplicate channels. Both must be on the *same* FFF0 instance.
    private val pace = services.singleOrNull { it.uuid == PACE_SERVICE }?.characteristics.orEmpty()
    val write = pace.singleOrNull { it.uuid == PACE_WRITE }?.takeIf { it.capabilities and 6 != 0 }
    val notify = pace.singleOrNull { it.uuid == PACE_NOTIFY }
        ?.takeIf { it.capabilities and 24 != 0 && it.descriptors.count { d -> d == CCCD } == 1 }
    val verified get() = write != null && notify != null

    fun describe() = buildString {
        append("MTU ").append(mtu)
        for (service in services) {
            append("\nServicio ").append(service.uuid)
            for (ch in service.characteristics) {
                append("\n  ").append(ch.uuid)
                if (ch === notify) append(" · NOTIFY")
                if (ch === write) append(" · CONSULTAS")
            }
        }
    }
}
