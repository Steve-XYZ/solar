package solar.preview

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.IdlingPolicies
import java.util.concurrent.TimeUnit
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Starts MainActivity with its real Compose navigation, Room and session owner. */
class NavigationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as LabApplication

    // Under software CPU emulation, setting up a new Compose window can exceed
    // Espresso's idle timeout. Keep normal device policies unless requested.
    private val resourcePolicy = IdlingPolicies.getDynamicIdlingResourceErrorPolicy()
    private val masterPolicy = IdlingPolicies.getMasterIdlingPolicy()
    private val softwareAvd = InstrumentationRegistry.getArguments().getString("softwareAvd") == "true"

    @org.junit.Before fun configureTimeouts() {
        if (softwareAvd) {
            IdlingPolicies.setMasterPolicyTimeout(180, TimeUnit.SECONDS)
            IdlingPolicies.setIdlingResourceTimeout(120, TimeUnit.SECONDS)
        }
    }

    @org.junit.After fun restoreTimeouts() {
        if (softwareAvd) {
            IdlingPolicies.setIdlingResourceTimeout(resourcePolicy.idleTimeout, resourcePolicy.idleTimeoutUnit)
            IdlingPolicies.setMasterPolicyTimeout(masterPolicy.idleTimeout, masterPolicy.idleTimeoutUnit)
        }
    }

    private fun click(label: String) {
        compose.onNodeWithText(label).performScrollTo().performClick()
    }

    private fun waitFor(label: String) {
        compose.waitUntil(60_000) {
            compose.onAllNodesWithText(label, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun tab(label: String) {
        compose.onNode(hasText(label) and SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Tab)).performClick()
    }

    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("gallery") != "true") return
        compose.waitForIdle()
        SystemClock.sleep(500)
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(app.cacheDir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    @Test fun launchConnectionMonitoringAndHistory() {
        waitFor("Conecta tu batería")
        capture("welcome")
        click("Buscar batería")
        waitFor("Iniciar búsqueda")
        capture("permissions")
        // The test transport supplies permission states. The OS prompt is not mocked.
        app.radio.blocked = BlePhase.DENIED
        app.model.session.scan()
        waitFor("Falta un permiso")
        capture("denied")
        app.radio.blocked = BlePhase.DISABLED
        click("Buscar de nuevo")
        waitFor("Bluetooth desactivado")
        capture("disabled")
        app.radio.blocked = null
        click("Buscar de nuevo")
        waitFor("Batería encontrada")
        capture("discovery")
        click("Conectar")
        // Avoid waiting for Espresso idle while telemetry changes every second on software AVDs.
        // Verify actual persisted system and cell reads, then simulate a picker-induced stop.
        val model = app.model
        val readings = runBlocking {
            withTimeout(90_000) { model.store.recent("LAB").first { rows ->
                rows.size >= 2 && rows.first().cells.size == 8
            } }.also { model.prepareReport() }
        }
        assertEquals(BlePhase.CONNECTED, model.session.state.value.phase)
        assertTrue(readings[0].time > readings[1].time)
        model.session.stop()
        val frozen = File.createTempFile("report-", ".json", app.cacheDir)
        model.document(android.net.Uri.fromFile(frozen), Document.REPORT, "")
        runBlocking { withTimeout(30_000) { model.working.first { !it } } }
        val reportJson = org.json.JSONObject(frozen.readText())
        assertFalse(reportJson.isNull("Profile"))
        assertEquals(2, reportJson.getJSONObject("Device").getInt("ConnectionState"))
        model.message.value = null
        model.session.resume(null)
        compose.onNodeWithContentDescription("Volver").performClick()
        waitFor("Lectura guardada")
        waitFor("Diferencia 9 mV")
        capture("stored")
        tab("Celdas")
        waitFor("3,316 V")
        capture("cells")
        tab("Energía")
        waitFor("cobertura")
        capture("energy")
        click("Calculadora")
        waitFor("Carga inicial")
        capture("calculator")
        click("100 W")
        compose.onNodeWithTag("autonomy").assertTextContains("≈", substring = true)
        compose.onNode(hasText("Cerrar") and hasAnyAncestor(isDialog())).performScrollTo().performClick()
        tab("Sistema")
        waitFor("Modo oscuro")
        capture("system")
        click("Modo oscuro")
        assertTrue(app.model.dark.value)
        click("Diagnóstico")
        waitFor("Capturar tramas")
        capture("diagnostics")
        click("Capturar tramas")
        val report = File(app.filesDir, "diagnostico.json")
        val modified = report.lastModified()
        click("Guardar JSON en la app")
        compose.waitUntil(30_000) { report.lastModified() > modified && report.length() > 0 }
        assertEquals("LAB", org.json.JSONObject(report.readText()).getJSONObject("Device").getString("DeviceId"))
        // A long diagnostic confirmation can cover the lower settings rows.
        compose.waitUntil(60_000) { model.message.value == null }
        compose.onNodeWithContentDescription("Volver").performClick()
        waitFor("Modo oscuro")
        click("Datos locales")
        waitFor("Lecturas recientes")
        capture("data")
        click("Lecturas recientes")
        waitFor("Potencia")
        capture("recent")
        compose.onNodeWithContentDescription("Volver").performClick()
        compose.onNodeWithContentDescription("Volver").performClick()
        tab("Resumen")
        app.model.session.disconnect()
        waitFor("Lectura guardada")
        capture("offline")
        compose.activityRule.scenario.recreate()
        waitFor("Lectura guardada")
        assertTrue(app.model.dark.value)
        capture("recreated")
    }
}
