package solar.master

import android.app.Notification
import android.app.NotificationManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Run in its own instrumentation process on the disposable AVD after granting notifications
 * and Nearby Devices. The actual Android service must observe the launcher's replay session. */
class MonitorLifecycleTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun click(text: String) {
        compose.waitUntil(30_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text).performScrollTo().performClick()
    }

    @Test fun optedInSessionPersistsWhileStoppedAndEndsOnDisconnect() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableAvd") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as LabApplication
        val model = app.model
        assertSame(app.radio, model.transport)
        val scenario = compose.activityRule.scenario
        val manager = requireNotNull(app.getSystemService(NotificationManager::class.java))
        fun notification() = manager.activeNotifications.firstOrNull { it.notification.channelId == "solar" }?.notification
        fun monitoring() = (notification()?.flags ?: 0) and Notification.FLAG_FOREGROUND_SERVICE != 0
        val option = "Monitorizar en segundo plano"
        try {
            click("Buscar batería")
            click("Iniciar búsqueda")
            click("Conectar")
            runBlocking {
                withTimeout(30_000) { model.session.state.first { it.reading?.cells?.size == 8 } }
            }
            click("Ver resumen")
            compose.onNodeWithText("Sistema").performClick()
            assertFalse(MonitorService.active.value)
            assertNull(notification())
            click(option)
            // startForegroundService returning alone does not establish a running notification.
            compose.waitUntil(30_000) { MonitorService.active.value && monitoring() }
            compose.onNodeWithText(option).assertIsOn()

            scenario.moveToState(Lifecycle.State.CREATED)
            val stoppedAt = System.currentTimeMillis()
            // Require two distinct new system samples and a newly polled cell frame in Room.
            runBlocking {
                withTimeout(30_000) {
                    model.store.recent("LAB").first { rows ->
                        rows.size >= 2 && rows[0].time > rows[1].time && rows[1].time > stoppedAt &&
                            rows[0].cells.size == 8 && (rows[0].cellsTime ?: 0) > stoppedAt
                    }
                }
            }
            assertEquals(Lifecycle.State.CREATED, scenario.state)
            assertTrue(monitoring())
            scenario.moveToState(Lifecycle.State.RESUMED)
            compose.onNodeWithText(option).assertIsOn()
            assertEquals(1, JSONObject(model.session.reportJson(BuildConfig.VERSION_NAME)).getInt("ConnectionAttempts"))
            click("Conectada a PC-5C0A")
            click("Desconectar")
            compose.waitUntil(30_000) { !MonitorService.active.value && notification() == null }
            assertEquals(BlePhase.IDLE, model.session.state.value.phase)
            assertNull(model.session.state.value.reading)
            compose.onNodeWithText(option).assertIsOff()
            scenario.recreate()
            compose.onNodeWithText(option).assertIsOff()
            assertEquals(BlePhase.IDLE, model.session.state.value.phase)
        } finally {
            instrumentation.runOnMainSync {
                model.session.disconnect()
                MonitorService.stop(app)
            }
        }
    }
}
