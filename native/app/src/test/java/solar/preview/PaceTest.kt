package solar.preview

import org.junit.Assert.*
import org.junit.Test

// Anonymized vectors used by PaceExProtocolTests.cs, aiobmsble 76da167 (Apache 2.0).
internal fun String.bytes() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
internal val systemFrame get() =
    "9A00000A0000003301FFFFFE59000014B500001CE800002710000027104A64000000EF000000000000000001080CEF01100CEC01030B8E01010B8999169D".bytes()
internal val cellsFrame get() =
    "9A00000A020000440214B6100CEE0B890CEC0B8B0CEE0B8E0CEF0B8B0CEF00000CEE00000CEF00000CEF00000CEF00000CF000000CEF00000CEE00000CEE00000CEF00000CEE00000CEC000032A19D".bytes()

internal fun ByteArray.checksummed() = apply {
    val value = paceCrc(this, size - 3)
    this[size - 3] = (value ushr 8).toByte()
    this[size - 2] = value.toByte()
}

class PaceTest {
    @Test fun onlyTwoExactImmutableRequests() {
        assertEquals(2, PaceQuery.entries.size)
        for ((q, hex) in mapOf(PaceQuery.SYSTEM to "9A00000A0000000019519D",
            PaceQuery.CELLS to "9A00000A020000020101289C9D")) {
            q.bytes().fill(0)
            assertEquals(hex, q.bytes().hex())
            assertTrue(PaceFrame.parse(q.bytes())!!.matches(q))
        }
    }

    @Test fun markersLengthAndCrc() {
        for (i in listOf(0, 7, 12, systemFrame.size - 2, systemFrame.lastIndex)) {
            val corrupt = systemFrame.apply { this[i] = (this[i].toInt() xor 1).toByte() }
            assertNull(PaceFrame.parse(corrupt))
        }
        for (n in systemFrame.indices) assertNull(PaceFrame.parse(systemFrame.copyOf(n)))
    }

    @Test fun everySplitAndConcatenation() {
        for (i in 1 until systemFrame.size) {
            val assembler = PaceAssembler()
            assertTrue(assembler.append(byteArrayOf(0, 1, 2) + systemFrame.copyOf(i), 1).isEmpty())
            val pair = assembler.append(systemFrame.copyOfRange(i, systemFrame.size) + cellsFrame, 2001)
            assertEquals(2, pair.size)
            assertArrayEquals(systemFrame, pair.first().bytes)
            assertArrayEquals(cellsFrame, pair.last().bytes)
            assertEquals(0, assembler.buffered)
        }
    }

    @Test fun fragmentExpiryAndResynchronization() {
        val errors = mutableListOf<String>()
        val assembler = PaceAssembler { errors.add(it) }
        assertTrue(assembler.append(systemFrame.copyOf(8), 0).isEmpty())
        val bad = systemFrame.apply { this[8] = 0 }
        val good = assembler.append(bad + cellsFrame, 2001).single()
        assertTrue(good.matches(PaceQuery.CELLS))
        assertTrue(errors.any { it.contains("Tiempo") })
        assertTrue(errors.any { it.contains("CRC") })
        assertEquals(0, assembler.buffered)
    }

    @Test fun signedCurrentCapacityAndThermalFields() {
        val s = PaceFrame.parse(systemFrame)!!.system("ID", 55)!!
        assertEquals("ID", s.device)
        assertEquals(55L, s.time)
        assertEquals(1, s.packs)
        assertEquals(-4.23, s.amps!!, .0001)
        assertEquals(53.01, s.volts!!, .0001)
        assertEquals(-4.23 * 53.01, s.watts!!, .0001)
        assertEquals(74.0, s.remaining)
        assertEquals(74.0, s.soc)
        assertEquals(100.0, s.soh)
        assertEquals(100.0, s.design)
        assertEquals(100.0, s.full)
        assertEquals(239, s.cycles)
        assertEquals(22.7, s.maxTemp)
        assertEquals(22.2, s.minTemp)
        val bytes = systemFrame.apply { this[24] = 0 }.checksummed()
        val changed = PaceFrame.parse(bytes)!!.system("ID", 56)!!
        assertEquals(99.84, changed.full)
        assertEquals(100.0, changed.design)
        assertNull(PaceFrame.parse(bytes)!!.cells(2))
    }

    @Test fun cellsKeepDistinctSystemTimeAndEmptySensorSlots() {
        val s = PaceFrame.parse(systemFrame)!!.system("ID", 45)!!
        val frame = PaceFrame.parse(cellsFrame)!!
        assertNull(frame.system("ID", 99))
        val combined = frame.cells(89)!!.attach(s)
        assertEquals(45L, combined.time)
        assertEquals(89L, combined.cellsTime)
        assertEquals(16, combined.cells.size)
        assertEquals(3.310, combined.cells.first(), .00001)
        assertEquals(3.308, combined.cells.last(), .00001)
        assertEquals(4.0, combined.delta!!, .00001)
        assertEquals(listOf(22.2, 22.4, 22.7, 22.4, null, null), combined.sensors)
    }

    @Test fun syntheticEightCellLayoutAndUnpopulatedMiddleSensor() {
        val frame = cellsFrame.copyOf(47)
        frame[7] = 36
        frame[11] = 8
        frame[frame.lastIndex] = 0x9d.toByte()
        for (i in 0..7) {
            val mv = 3300 + i
            frame[12 + i * 4] = (mv ushr 8).toByte()
            frame[13 + i * 4] = mv.toByte()
        }
        frame[18] = 0
        val cells = PaceFrame.parse(frame.checksummed())!!.cells(1)!!
        assertEquals(8, cells.cells.size)
        assertEquals(3.307, cells.cells.last(), .00001)
        assertEquals(listOf(22.2, null, 22.7, 22.4, null, null), cells.sensors)
    }

    @Test fun rangeChecksRejectBadValuesWithValidCrc() {
        for ((offset, bad) in listOf(0 to 0, 0 to 33, 5 to 255, 21 to 101, 22 to 101, 23 to 128)) {
            val bytes = systemFrame.apply { this[8 + offset] = bad.toByte() }.checksummed()
            assertNull(PaceFrame.parse(bytes)!!.system("ID", 1))
        }
        for ((offset, bad) in listOf(3 to 0, 3 to 17, 3 to 33, 4 to 0, 4 to 21)) {
            val bytes = cellsFrame.apply { this[8 + offset] = bad.toByte() }.checksummed()
            assertNull(PaceFrame.parse(bytes)!!.cells(1))
        }
        assertNull(PaceFrame.parse(PaceQuery.SYSTEM.bytes())!!.system("ID", 1))
        assertNull(PaceFrame.parse(PaceQuery.CELLS.bytes())!!.cells(1))
    }

    @Test fun passiveFramesRemainDecodeOnly() {
        fun frame(s: String) = PaceFrame.parse(s.bytes())!!
        val pack = frame("9a00000a0100002b02fe8014b61cff271027104a6400ef000000000000000014d70000030b8e010b890b930b9c0a0cf0100ceca4b49d")
        assertEquals(-3.84, pack.pack("ID", 1)!!.amps)
        assertEquals(53.02, pack.pack("ID", 1)!!.volts)
        assertNull(pack.system("ID", 1))
        assertEquals(0x1fb7, frame("9a00000a0300000d020000260600b71f0000000000fceb9d").balanceMask())
        val version = frame("9a00000001000043001550313653313030412d33313931362d312e303600002050313653313030412d33313931362d312e30362d3030310000000000000000000a323139333956313430006ca79d")
        assertEquals("21939V140", version.hardware())
        assertEquals("P16S100A-31916-1.06", version.firmware())
        assertEquals("123456789012Z", frame("9a0000000200000e0d3132333435363738393031325a7d7d9d").serial())
    }
}
