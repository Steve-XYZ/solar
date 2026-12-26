package solar.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CalculatorTest {
    private val base = Scenario("7,68", "500", 80, 10, false, 92)

    @Test fun decimalInputMatchesWebCalculator() {
        for (input in listOf("2,5", "2.5", " 2,50 ")) assertEquals(2.5, parseDecimal(input)!!, 0.0)
        for (input in listOf(",5", ".5")) assertEquals(0.5, parseDecimal(input)!!, 0.0)
        for (input in listOf("", "  ", "+1", "1e3", "-0", "2.", "4,", "1,2,3", "NaN", "∞", "9".repeat(900)))
            assertNull(input, parseDecimal(input))
    }

    @Test fun publishedScenarioAndPresets() {
        assertEquals(10.752, base.hours!!, 1e-10)
        assertEquals(5.2224, base.copy(charge = 78, load = "1000").hours!!, 1e-10)
        assertEquals(52.224, base.copy(charge = 78, load = "100").hours!!, 1e-10)
        assertEquals(3.584, base.copy(load = "1500").hours!!, 1e-10)
    }

    @Test fun efficiencyOnlyAppliesToInverter() {
        assertEquals(base.hours!!, base.copy(efficiency = 50).hours!!, 0.0)
        assertEquals(9.89184, base.copy(ac = true).hours!!, 1e-10)
        assertEquals(5.376, base.copy(ac = true, efficiency = 50).hours!!, 1e-10)
    }

    @Test fun noEnergyBelowReserve() {
        for (charge in listOf(0, 9, 10)) assertEquals(0.0, base.copy(charge = charge).hours!!, 0.0)
        assertEquals(0.0, base.copy(reserve = 100).hours!!, 0.0)
    }

    @Test fun powerAndCapacityBounds() {
        for (load in listOf("0,99", "-500", "0", "")) assertNull(base.copy(load = load).hours)
        for (capacity in listOf("0,099", "100.01", "101")) assertNull(base.copy(capacity = capacity).hours)
        assertEquals(70.0, base.copy(capacity = ",1", load = "1").hours!!, 0.0)
        assertEquals(70_000.0, base.copy(capacity = "100", load = "1").hours!!, 0.0)
    }
}
