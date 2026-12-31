package solar.master

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ChartTest {
    @Test fun hourLabelsFollowTheirBarsAndNeverOverlapTheSelection() {
        for ((width, labelWidth) in listOf(640 to 56, 496 to 86)) {
            for (selected in 0..23) {
                val sizes = listOf(selected, 0, 23, 12, 6, 18).associateWith { labelWidth }
                val left = hourLabelPositions(width, sizes, 12)
                assertTrue(selected in left)
                if (selected == 11) {
                    assertFalse(12 in left)
                    assertEquals(width * 11.5 / 24, left.getValue(11) + labelWidth / 2.0, .5)
                }
                assertTrue(left.values.all { it >= 0 && it + labelWidth <= width })
                assertTrue(left.values.sorted().zipWithNext().all { (a, b) -> a + labelWidth + 12 <= b })
            }
        }
    }

    private fun point(time: Long, outWh: Double = 100.0, covered: Long = 1_000L) =
        HistoryPoint(time, time, time + 1_000, -500.0, -800.0, 100.0, 76.0,
            25.5, 27.0, 210.0, 20.0, listOf(3.28) + List(7) { 3.3 },
            0.0, outWh, covered, 1L)

    private fun hour(time: Long, outWh: Double = 100.0, covered: Long = 1_000L) =
        HourlyEnergy(time, 0.0, outWh, covered)

    @Test fun missingCoverageIsDistinctFromZero() {
        assertNull(emptyList<HistoryPoint>().energy())
        assertNull(listOf(point(0, 0.0, 0)).energy())
        assertEquals(0.0, listOf(point(0, 0.0)).energy()!!.outWh, 0.0)
        assertEquals(1.25, listOf(point(0, 9600.0)).energy()!!.cycles, 0.0)
        assertNull(ChartData(HOUR, 1, emptyList()).coverage)
    }

    @Test fun weightedMeanAndPeakRespectSampleCountsAndCoverage() {
        val points = listOf(point(0), point(2_000).copy(count = 3, power = 100.0))
        val data = ChartData(4_000, 0, points)
        assertEquals(-50.0, data.mean!!, 0.0)
        assertEquals(800.0, data.peakOut!!, 0.0)
        assertEquals(50.0, data.coverage!!, 0.0)
        assertEquals(100.0, ChartData(1_000, 0, points).coverage!!, 0.0)
    }

    @Test fun comparisonsDoNotDoubleCountBoundaryHours() {
        val at = 100 * DAY
        val hours = listOf(hour(at - 15 * DAY), hour(at - 14 * DAY, 200.0),
            hour(at - 7 * DAY, 300.0), hour(at - HOUR, 50.0), hour(at + HOUR))
        val data = ChartData(at, 24, emptyList(), hourly = hours)
        assertEquals(350.0 to 200.0, data.comparison(7))
        assertEquals(650.0 to null, data.comparison(30))
    }

    @Test fun localMidnightSplitsUtcBucketsWithoutChangingSourceInstants() {
        val at = Instant.parse("2026-01-10T07:30:00Z").toEpochMilli()
        val localMidnight = Instant.parse("2026-01-10T06:00:00Z").toEpochMilli()
        val hours = listOf(hour(localMidnight - HOUR, 200.0), hour(localMidnight, 10.0),
            hour(localMidnight + HOUR, 15.0))
        val data = ChartData(at, 24, emptyList(), hourly = hours)
        val local = data.distribution(ZoneId.of("America/Mexico_City"))
        assertEquals(LocalDate.of(2026, 1, 10), local.today)
        assertEquals(25.0, local.daily[local.today]!!.outWh, 0.0)
        assertEquals(200.0, local.daily[local.today.minusDays(1)]!!.outWh, 0.0)
        assertEquals(23, local.peakHour)
        assertEquals(225.0, data.distribution(ZoneId.of("UTC")).daily[local.today]!!.outWh, 0.0)
        assertEquals(localMidnight, hours[1].t)
    }

    @Test fun initialDayMatchesExpandedHistoryAcrossLocalMidnightAndDst() {
        for ((name, time) in listOf("Europe/Madrid" to "2026-10-25T22:56:00Z",
            "Europe/Madrid" to "2026-03-29T21:59:00Z", "Asia/Kathmandu" to "2026-01-10T18:17:00Z",
            "America/Mexico_City" to "2026-01-10T06:00:00Z")) {
            val at = Instant.parse(time).toEpochMilli()
            val zone = ZoneId.of(name)
            val all = List(48) { hour((at / HOUR - it) * HOUR) }
            fun totals(detailed: Boolean): EnergyPair? {
                val cutoff = summaryStart(at, zone, detailed)
                val result = ChartData(at, 24, emptyList(), hourly = all.filter { it.t >= cutoff }).distribution(zone)
                return result.daily[result.today]
            }
            assertEquals(at - 91 * DAY, summaryStart(at, zone, true))
            assertEquals(totals(true), totals(false))
        }
    }

    @Test fun duplicateDstHourIsCountedTwiceAndNoDataRemainsUnknown() {
        val at = Instant.parse("2026-10-25T02:00:00Z").toEpochMilli()
        val hours = listOf(hour(at - 2 * HOUR), hour(at - HOUR), hour(at, 0.0, 0))
        val d = ChartData(at, 24, emptyList(), hourly = hours).distribution(ZoneId.of("Europe/Madrid"))
        assertEquals(2, d.peakHour)
        assertEquals(200.0, d.byHour[2]!!, 0.0)
        assertNull(d.byHour[3])
    }

    @Test fun twelveLocalWeeksIncludeToday() {
        val hours = listOf(hour(0L), hour(DAY, 0.0))
        val d = ChartData(84 * DAY, 24, emptyList(), hourly = hours).distribution(ZoneId.of("UTC"))
        assertEquals(1, d.daily.size)
        assertNull(d.peakHour)
        assertEquals(0.0, d.byHour[0]!!, 0.0)
    }

    @Test fun chartComparisonKeepsZeroAndMissingIntervalsDistinct() {
        val at = 100 * DAY
        val hours = listOf(hour(at - 8 * DAY, 0.0, 0), hour(at - HOUR, 0.0, 500))
        assertEquals(0.0 to null, ChartData(at, 24, emptyList(), hourly = hours).comparison(7))
    }

    @Test fun deviationRequiresFiveLowAndStrictlyMoreThanQuarter() {
        fun trends(total: Int) = ChartData(HOUR, 1, List(total) { i ->
            point(0).let { if (i < 5) it else it.copy(cells = emptyList()) }
        }).trends()[0]
        assertNull(trends(4).recurrentLow)
        assertEquals(5, trends(19).recurrentLow)
        assertNull(trends(20).recurrentLow)
        assertNull(trends(20).values.last())
        assertEquals(24, trends(25).values.size)
        assertEquals(-17.5, trends(10).values.first()!!, 0.00001)
    }

    @Test fun chartNeverConnectsUnmeasuredGaps() {
        assertTrue(point(0).connectsTo(point(11_000)))
        assertFalse(point(0).connectsTo(point(11_001)))
        assertFalse(point(0, covered = 700).connectsTo(point(1_000)))
        assertFalse(point(0).connectsTo(point(1_000, covered = 999)))
    }

    @Test fun zoomPanAndCursorStayBounded() {
        val full = TimeWindow(100, 6100)
        val left = full.zoom(2.0, 120, full)
        assertEquals(TimeWindow(100, 3100), left)
        val right = left.pan(2.0, full)
        assertEquals(TimeWindow(3100, 6100), right)
        assertEquals(left, right.pan(-5.0, full))
        assertEquals(full, left.zoom(0.5, null, full))
        assertEquals(100L, left.zoom(1000.0, null, full).width)
        assertEquals(1600L, left.timeAt(.5f))
        assertEquals(1f, left.fraction(3200L), 0f)
        assertEquals(0, listOf(point(0), point(1000)).nearest(1000L))
        assertNull(emptyList<HistoryPoint>().nearest(1000L))
    }

    @Test fun everyShippedMetricAndRangeIsSelectable() {
        assertEquals(listOf(1, 6, 24, 168, 720, 2160, 0), periods.keys.toList())
        assertEquals(listOf(-500.0, 76.0, 25.5, 210.0, 27.0, 20.0, 3.28) + List(7) { 3.3 },
            metrics.map { it.read(point(0)) })
        assertNull(metrics.last().read(point(0).copy(cells = listOf(null))))
    }
}
