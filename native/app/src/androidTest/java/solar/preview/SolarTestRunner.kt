package solar.preview

import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner
import java.nio.ByteBuffer
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.flowOf
import kotlin.math.sin

/** Instrumentation only. No transport switch, special intent or fixture in the installed app. */
class SolarTestRunner : AndroidJUnitRunner() {
    override fun newApplication(cl: ClassLoader, className: String, context: Context): Application =
        super.newApplication(cl, LabApplication::class.java.name, context)
}

class LabApplication : SolarApplication() {
    val radio = ReplayRadio()
    private val id = "lab-" + UUID.randomUUID()
    override val model by lazy { SolarModel(this, radio, Store(this, "$id.db"), preferenceName = id) }
}

class ReplayRadio : BleTransport {
    @Volatile var blocked: BlePhase? = null
    override fun unavailable() = blocked
    override fun scan() = flowOf(BleDevice("PC-5C0A", "LAB", -51))
    override fun open(device: BleDevice): BleLink = object : BleLink {
        override val lost = CompletableDeferred<String>()
        private val responses = Channel<ByteArray>(Channel.UNLIMITED)
        private var sequence = 0
        override suspend fun connect() = Unit
        override suspend fun discover() = listOf(BleService(PACE_SERVICE, listOf(
            BleCharacteristic(PACE_NOTIFY, 8, listOf(CCCD)), BleCharacteristic(PACE_WRITE, 2))))
        override suspend fun mtu() = 247
        override suspend fun subscribe() = Unit
        override suspend fun fragment() = responses.receive()
        override fun close() { responses.close() }
        override suspend fun send(query: PaceQuery) {
            val system = query == PaceQuery.SYSTEM
            val length = if (system) 51 else 36
            val b = ByteBuffer.allocate(11 + length)
            b.put(query.bytes(), 0, 7).put(length.toByte()).put(1)
            if (system) {
                b.putInt(-2337 + (80 * sin(sequence++ * 1.1)).toInt())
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
