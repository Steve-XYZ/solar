package solar.master

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Only included in the test APK built on a disposable CI emulator. */
class UpgradeTest {
    @Test fun checkInstallation() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName == "com.stevexyz.solarmaster")
        // The host verifies ro.kernel.qemu on its fresh AVD before installing either APK.
        check(InstrumentationRegistry.getArguments().getString("disposableAvd") == "true")
        val phase = InstrumentationRegistry.getArguments().getString("phase")
        Store(context).use { store ->
            val model = SolarModel(context, ReplayRadio(), store)
            assertFalse(model.auto.value)
            assertFalse(model.session.auto)
            assertNull(model.saved())
            assertEquals(BlePhase.IDLE, model.session.state.value.phase)
            val witness = StoreTest()
            when (phase) {
                "fresh" -> {
                    assertTrue(store.devicesWithHistory().first().isEmpty())
                    assertNull(model.selected.value)
                    assertFalse(model.dark.value)
                    assertEquals(2, model.days.value)
                    assertTrue(store.restore(witness.legacy311().inputStream()) > 0)
                    model.showHistory("LAB-A")
                    model.theme(true)
                    model.retention(7)
                    // Wait for pending preference writes before the test process exits.
                    check(context.getSharedPreferences("solar-native", 0).edit().commit())
                }
                "upgraded" -> {
                    assertEquals("LAB-A", model.selected.value)
                    assertTrue(model.dark.value)
                    assertEquals(7, model.days.value)
                }
                else -> error("Specify installation phase")
            }
            witness.assertFullBackup(store)
            assertEquals(0, store.restore(witness.legacy311().inputStream()))
            witness.assertFullBackup(store)
        }
    }
}
