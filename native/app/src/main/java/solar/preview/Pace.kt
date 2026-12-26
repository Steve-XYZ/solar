package solar.preview

import java.nio.ByteBuffer

/** Fixed request bytes are copied for each send. No caller supplies a command or payload. */
enum class PaceQuery(private val hex: String) {
    SYSTEM("9A00000A0000000019519D"),
    CELLS("9A00000A020000020101289C9D");

    fun bytes(): ByteArray = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}

internal fun ByteArray.hex(): String = buildString(size * 2) {
    val digits = "0123456789ABCDEF"
    for (b in this@hex) {
        append(digits[(b.toInt() ushr 4) and 15])
        append(digits[b.toInt() and 15])
    }
}

internal fun paceCrc(bytes: ByteArray, length: Int): Int {
    var crc = 0xffff
    for (i in 0 until length) {
        crc = crc xor (bytes[i].toInt() and 255)
        repeat(8) { crc = (crc ushr 1) xor (if (crc and 1 != 0) 0xa001 else 0) }
    }
    return crc
}

private fun Byte.u() = toInt() and 255

/** Only complete, CRC-validated frames reach a decoder. All multibyte fields are BE except the mask. */
internal class PaceFrame private constructor(val bytes: ByteArray) {
    companion object {
        fun parse(bytes: ByteArray, error: (String) -> Unit = {}): PaceFrame? {
            val problem = when {
                bytes.size < 11 -> "Trama truncada"
                bytes.first().u() != 0x9a || bytes.last().u() != 0x9d -> "Marcadores inválidos"
                bytes.size != 11 + bytes[7].u() -> "Longitud inválida"
                paceCrc(bytes, bytes.size - 3) != (bytes[bytes.size - 3].u() * 256 + bytes[bytes.size - 2].u()) ->
                    "CRC inválido"
                else -> return PaceFrame(bytes.copyOf())
            }
            error(problem)
            return null
        }
    }

    private val payload = ByteBuffer.wrap(bytes, 8, bytes[7].u()).slice()
    private fun byte(i: Int) = payload[i].u()
    private fun u16(i: Int) = payload.getShort(i).toInt() and 0xffff
    private fun scaled(i: Int) = (payload.getInt(i).toLong() and 0xffffffffL) / 100.0
    private fun temperature(i: Int) = if (payload.limit() < i + 2) null
        else ((u16(i) - 2731) / 10.0).takeIf { it in -50.0..150.0 }

    private fun type(a: Int, b: Int) = bytes[1].u() == 0 && bytes[2].u() == 0 &&
        bytes[3].u() == a && bytes[4].u() == b && bytes[5].u() == 0 && bytes[6].u() == 0

    fun matches(query: PaceQuery) = type(10, if (query == PaceQuery.SYSTEM) 0 else 2)

    fun system(id: String, at: Long): Reading? {
        if (!type(10, 0) || payload.limit() < 27) return null
        val volts = scaled(5)
        if (byte(0) !in 1..32 || volts <= 0 || volts > 1000 || byte(21) > 100 ||
            byte(22) > 100 || payload.getInt(23) < 0) return null
        return Reading(
            device = id, time = at, packs = byte(0), amps = payload.getInt(1) / 100.0,
            volts = volts, remaining = scaled(9), full = scaled(13).takeIf { it > 0 && it <= 10000 },
            design = scaled(17), soc = byte(21).toDouble(), soh = byte(22).toDouble(),
            cycles = payload.getInt(23), maxTemp = temperature(45), minTemp = temperature(49)
        )
    }

    fun cells(at: Long): PaceCells? {
        if (!type(10, 2) || payload.limit() < 4) return null
        val count = byte(3)
        if (count !in 1..32 || payload.limit() < 4 * count + 2) return null
        val volts = List(count) { u16(4 + 4 * it) / 1000.0 }
        if (volts.any { it !in 1.0..5.0 }) return null
        return PaceCells(at, volts, List(6) { temperature(6 + 4 * it) })
    }

    // Passive captures only. None of these types can be sent by PaceQuery.
    fun pack(id: String, at: Long): Reading? {
        if (!type(10, 1) || payload.limit() < 15 || byte(11) > 100 || byte(12) > 100) return null
        return Reading(
            device = id, time = at, packs = 1, amps = payload.getShort(1) / 100.0,
            volts = u16(3) / 100.0, remaining = u16(5) / 100.0, design = u16(9) / 100.0,
            soc = byte(11).toDouble(), soh = byte(12).toDouble(), cycles = u16(13)
        )
    }

    fun balanceMask() = if (type(10, 3) && payload.limit() >= 8) byte(6) + 256 * byte(7) else null

    private fun field(i: Int): String? {
        if (i >= payload.limit() || byte(i) == 0 || i + byte(i) >= payload.limit()) return null
        return String(bytes, 9 + i, byte(i), Charsets.US_ASCII).trimEnd('\u0000', ' ')
    }

    fun serial() = if (type(0, 2)) field(0) else null
    fun firmware() = if (type(0, 1)) field(1) else null
    fun hardware() = if (type(0, 1)) field(56) else null
}

internal data class PaceCells(val at: Long, val cells: List<Double>, val sensors: List<Double?>) {
    fun attach(system: Reading) = system.copy(
        cellsTime = at, cells = cells, sensors = sensors, delta = (cells.max() - cells.min()) * 1000
    )
}

internal class PaceAssembler(private val error: (String) -> Unit = {}) {
    private var buffer = byteArrayOf()
    private var last = 0L
    val buffered get() = buffer.size

    fun append(fragment: ByteArray, now: Long): List<PaceFrame> {
        if (buffer.isNotEmpty() && now - last > 2000) {
            error("Tiempo agotado para los fragmentos")
            buffer = byteArrayOf()
        }
        last = now
        val bytes = buffer + fragment
        val result = mutableListOf<PaceFrame>()
        var i = 0
        while (i < bytes.size) {
            val previous = i
            while (i < bytes.size && bytes[i].u() != 0x9a) i++
            if (previous != i) error("Se descartaron ${i - previous} bytes sin marcador")
            if (bytes.size - i < 8) break
            val end = i + 11 + bytes[i + 7].u()
            if (end > bytes.size) break
            val frame = PaceFrame.parse(bytes.copyOfRange(i, end), error)
            if (frame != null) {
                result += frame
                i = end
            } else i++
        }
        buffer = bytes.copyOfRange(i, bytes.size)
        return result
    }
}
