package solar.preview

import java.nio.ByteBuffer
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.flowOf
import kotlin.math.sin

/** Only the test application supplies synthetic BLE. No app or transport sources are patched. */
open class RenderApplication : SolarApplication() {
    val radio = RenderRadio()
    private val id = "qa-" + UUID.randomUUID()
    val job = SupervisorJob()
    override val model by lazy { SolarModel(this, radio, Store(this, "$id.db"),
        CoroutineScope(job + Dispatchers.IO), preferenceName = id) }
    override fun onCreate() {
        super.onCreate()
        if (resources.configuration.screenWidthDp <= 320) org.robolectric.RuntimeEnvironment.setFontScale(1.5f)
    }
}

class RenderRadio : BleTransport {
    @Volatile var blocked: BlePhase? = null
    @Volatile var diagnostic = false
    @Volatile var pause = false
    @Volatile var charging = false
    @Volatile var connectionGate: CompletableDeferred<Unit>? = null
    val connections = java.util.concurrent.atomic.AtomicInteger()
    override fun unavailable() = blocked
    override fun scan() = flowOf(BleDevice("PC-5C0A", "LAB", -51))
    override fun open(device: BleDevice): BleLink = object : BleLink {
        override val lost = CompletableDeferred<String>()
        private val responses = Channel<ByteArray>(Channel.UNLIMITED)
        private var sequence = 0
        override suspend fun connect() {
            connections.incrementAndGet()
            connectionGate?.await()
        }
        override suspend fun discover() = if (diagnostic) emptyList() else listOf(BleService(PACE_SERVICE, listOf(
            BleCharacteristic(PACE_NOTIFY, 8, listOf(CCCD)), BleCharacteristic(PACE_WRITE, 2))))
        override suspend fun mtu() = 247
        override suspend fun subscribe() = Unit
        override suspend fun fragment() = responses.receive()
        override fun close() { responses.close() }
        override suspend fun send(query: PaceQuery) {
            if (pause) delay(7500)
            val system = query == PaceQuery.SYSTEM
            val length = if (system) 51 else 36
            val b = ByteBuffer.allocate(11 + length)
            b.put(query.bytes(), 0, 7).put(length.toByte()).put(1)
            if (system) {
                b.putInt((if (charging) 2337 else -2337) + (80 * sin(sequence++ * 1.1)).toInt())
                    .putInt(2657).putInt(23400).putInt(30000).putInt(30000).put(78).put(99).putInt(127)
                b.putShort(53, 3046).putShort(57, 2982)
            } else {
                b.putShort(2657).put(8)
                val sensors = listOf(2993, 0, 3001, 2999, 3046, 2982, 0, 0)
                listOf(3320,3319,3323,3316,3325,3319,3321,3322).forEachIndexed { i, mv ->
                    b.putShort(mv.toShort()).putShort(sensors[i].toShort())
                }
            }
            b.putShort(8 + length, paceCrc(b.array(), 8 + length).toShort())
            b.put(10 + length, 0x9d.toByte())
            responses.send(b.array())
        }
    }
}

class InterruptedApplication : RenderApplication() {
    override fun onCreate() {
        super.onCreate()
        check(getSharedPreferences("launch", MODE_PRIVATE).edit().putBoolean("pending", true).commit())
    }
}
