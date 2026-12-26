package solar.preview

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class HistoryTest {
    @Test fun zeroCrossingUsesMeasuredFractions() {
        val slice = HistorySlice.between(1800.0, -5400.0, 4000)
        assertEquals(HistorySlice(.25, 2.25, 4000), slice)
        assertEquals(listOf(HistoryFlow(10, 1010, 1, .25), HistoryFlow(1010, 4010, -1, 2.25)),
            slice.segments(10, 1800.0, -5400.0))
    }

    @Test fun neverBridgeInvalidOrLongGaps() {
        listOf(-1L, 0L, 10_001L).forEach { assertEquals(HistorySlice(), HistorySlice.between(1.0, 1.0, it)) }
        for (invalid in listOf(null, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertEquals(HistorySlice(), HistorySlice.between(invalid, 1.0, 1000))
            assertEquals(HistorySlice(), HistorySlice.between(1.0, invalid, 1000))
        }
        assertEquals(HistorySlice(0.0, 10.0, 10_000), HistorySlice.between(-3600.0, -3600.0, 10_000))
    }

    @Test fun trapezoidsAndLinearCrossingsConserveSignedEnergy() {
        val powers = listOf(-648.0, -11.0, 0.0, 11.0, 500.0)
        for (a in powers) for (b in powers) {
            val slice = HistorySlice.between(a, b, 4123)
            assertEquals((a + b) / 2 * 4123 / HOUR, slice.inWh - slice.outWh, 1e-10)
            val segments = slice.segments(300, a, b)
            assertEquals(slice.inWh + slice.outWh, segments.sumOf { it.wh }, 1e-10)
            if (segments.isNotEmpty()) assertEquals(4123L, segments.sumOf { it.end - it.start })
        }
    }

    @Test fun chargeDeadbandAndWindowSelectionMatchDashboard() {
        assertEquals(listOf(0, 2, 3, 3, 1), listOf(null, -.26, -.25, .25, .26).map(::chargeIndex))
        assertEquals(6000L, HistoryScale.select(1, HOUR).stride)
        assertEquals(36000L, HistoryScale.select(6, HOUR * 6).stride)
        assertEquals(60_000L, HistoryScale.select(168, DAY * 7).width)
        assertEquals(900_000L, HistoryScale.select(2160, DAY * 90).width)
        assertEquals(HOUR, HistoryScale.select(0, DAY * 365).width)
    }

    @Test fun weightedMeansIgnoreMissingAndKeepPeaks() {
        val bucket = HistoryBucket(0)
        bucket.add(1, 0.0, 0.0, 0, listOf(-520.0, 81.0, 26.2, 45.0, 202.0, 11.0, 3.2))
        bucket.add(2, 0.0, .1, 1, listOf(-200.0, null, 26.0, 25.0, 200.0))
        assertEquals(HistoryPoint(0, 1, 2, -360.0, -520.0, -200.0, 81.0, 26.1, 45.0,
            201.0, 11.0, listOf(3.2, null, null, null, null, null, null, null), 0.0, .1, 1, 2),
            bucket.point())
    }

    @Test fun preserveNullProbeSlotsAndExcludeRepeatedCellsFromPeak() {
        val reading = Reading("LAB", 42, cells = listOf(3.25, 3.27), sensors = listOf(31.5, null, 27.0),
            maxTemp = 28.0, cellsTime = 41)
        val fresh = reading.stored(1, null, false)
        val repeated = reading.stored(1, null, true)
        assertEquals(reading, fresh.reading())
        assertEquals(31.5, fresh.peak)
        assertEquals(28.0, repeated.peak)
    }

    @Test fun recentCsvPreservesOffsetAndEscapesQuotedId() {
        val row = Reading("LAB,\"2\"", 1797397197377, 78.0, volts = 26.57, amps = -19.00663,
            sensors = listOf(27.0, null, 28.0)).stored(1, null, false)
        val bytes = ByteArrayOutputStream()
        writeRecent(listOf(row), bytes)
        val lines = bytes.toString("UTF-8").lines()
        assertTrue(lines[0].startsWith("\uFEFFtimestamp,device_id"))
        val fields = splitCsv(lines[1])
        assertEquals("2026-12-16T04:59:57.3770000+00:00", fields[0])
        assertEquals("LAB,\"2\"", fields[1])
        assertEquals("-19.007", fields[4])
        assertEquals("27.5", fields[7])
        assertEquals(listOf("Discharging", "Partial"), fields.takeLast(2))
    }

    @Test fun csvRetainsBlankFieldsAndEscapedArrays() {
        assertEquals(listOf("1", "", "[3,4]", "[1,null,3]", ""),
            splitCsv("1,,\"[3,4]\",\"[1,null,3]\","))
        assertThrows(IllegalArgumentException::class.java) { splitCsv("\"broken") }
        assertThrows(IllegalArgumentException::class.java) { splitCsv("\"ok\"oops") }
    }
}
