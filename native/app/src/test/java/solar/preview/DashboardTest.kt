package solar.preview

import org.junit.Test
import org.junit.Assert.*
import java.util.TimeZone

class DashboardTest {
    private val r = Reading("LAB", 10000, 78.0, 99.0, 26.57, -23.37, -621.0,
        full = 300.0, cells = List(8) { 3.32 }, sensors = listOf(null, 32.5), cellsTime = 5000, maxTemp = 30.0)
    private fun live(reading: Reading, now: Long = 10000) =
        Snapshot(BleState(BlePhase.CONNECTED, reading = reading), null, now)

    @Test fun ageSeparatesCellAndSystemFreshness() {
        assertTrue(live(r, 15000).currentCells)
        assertFalse(live(r, 15001).currentCells)
        assertTrue(live(r, 15999).live)
        assertFalse(live(r, 16000).live)
        assertFalse(live(r, 9999).live)
        assertFalse(Snapshot(BleState(BlePhase.CONNECTED), r, 10001).live)
        assertFalse(Snapshot(BleState(BlePhase.DIAGNOSTIC), r, 10001).live)
    }

    @Test fun staleSensorNeverMasksFreshSystemTemperature() {
        assertEquals(32.5, live(r).maximum!!, 0.0)
        assertEquals(30.0, live(r, 15001).maximum!!, 0.0)
        assertEquals(2, live(r.copy(maxTemp = 46.0), 15001).notices(emptyList()).size)
        assertTrue(live(r.copy(maxTemp = 45.0, delta = 30.0)).notices(emptyList()).isEmpty())
        assertEquals(2, live(r.copy(sensors = listOf(null, 45.1), delta = 31.0)).notices(emptyList()).size)
    }

    @Test fun comparesAverageOfThreeAgainstSevenAndIgnoresSavedPower() {
        val near = List(7) { -600.0 } + listOf(-600.0, -950.0, -1000.0)
        assertTrue(live(r).notices(near).isEmpty())
        val over = near.dropLast(1) + -1001.0
        assertEquals(1, live(r).notices(over).size)
        assertTrue(Snapshot(BleState(), r, 10001).notices(over).isEmpty())
    }

    @Test fun windowResetsOnGapDirectionOrDeviceAndRejectsDuplicates() {
        val list = (0..39).fold(emptyList<Reading>()) { samples, i ->
            samples.appendPower(r.copy(time = i * 1000L))
        }
        assertEquals(30, list.size)
        assertSame(list, list.appendPower(list.last()))
        assertEquals(1, list.appendPower(r.copy(time = 49001)).size)
        assertEquals(1, list.appendPower(r.copy(time = 40000, amps = 1.0)).size)
        assertEquals(1, list.appendPower(r.copy(time = 40000, device = "ALT")).size)
    }

    @Test fun chargeDischargeReserveAndHistoricalWeight() {
        val out = estimate(r, 10, List(30) { -621.0 }, 500.0)
        assertEquals(5.2224, out.usable!!, 1e-9)
        assertEquals(5222.4 / 596.8, out.hours!!, 1e-9)
        assertEquals(.1, out.spread!!, 0.0)
        val input = estimate(r.copy(amps = 1.0), 80, listOf(100.0), 500.0)
        assertEquals(16.896, input.hours!!, 1e-9)
        assertEquals(.35, input.spread!!, 0.0)
        assertEquals(0.0, input.usable!!, 0.0)
        assertNull(estimate(r, 0, emptyList(), null).hours)
        assertNull(estimate(r, 0, listOf(-9.0), null).hours)
        assertNull(estimate(r, 0, listOf(621.0), null).hours)
        assertNull(estimate(r.copy(amps = -.25), 0, listOf(-100.0), null).hours)
    }

    @Test fun localeChangesReformatSameUtcInstant() {
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Bogota"))
            assertEquals("15/12/26 · 23:59:57", stamp(1797397197377))
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            assertEquals("16/12/26 · 04:59:57", stamp(1797397197377))
            assertEquals("26,57 V", fmt(26.57, 2, " V"))
            assertEquals("—", fmt(null))
        } finally { TimeZone.setDefault(original) }
    }

    @Test fun oldBatteryNeverAppearsWhenChangingEquipment() {
        val selected = BleDevice("PC-B", "B")
        for (phase in listOf(BlePhase.CONNECTING, BlePhase.CONNECTED, BlePhase.RETRYING, BlePhase.ERROR)) {
            val state = BleState(phase, device = selected)
            assertEquals("B", state.historyDevice("LAB"))
            assertNull(Snapshot(state, r, 10001).r)
        }
        val idle = BleState()
        assertEquals("LAB", idle.historyDevice("LAB"))
        assertNull(Snapshot(idle, r, 10001, idle.historyDevice("B")).r)
        assertEquals(r, Snapshot(idle, r, 10001).r)
    }

    @Test fun sustainedChangeIncludesReversalWithoutMixingForecastWindows() {
        val list = (1..10).fold(emptyList<Reading>()) { acc, i ->
            val sign = if (i <= 7) 1.0 else -1.0
            acc.appendAlert(r.copy(time = 1000L * i, amps = sign * 20, watts = sign * 500))
        }
        assertEquals(1, live(r).notices(list.mapNotNull { it.watts }).size)
        assertSame(list, list.appendAlert(list.last()))
        assertEquals(1, list.appendAlert(r.copy(time = 30000)).size)
        assertEquals(1, list.appendAlert(r.copy(device = "B")).size)
    }
}
