package solar.master

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** A separate instrumentation process keeps the launcher's synthetic Room store isolated. */
class HistoryRecoveryTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun waitFor(text: String) {
        compose.waitUntil(30_000) {
            compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun click(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    private fun tab(text: String) {
        compose.onNode(hasText(text) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .performClick().assertIsSelected()
    }

    @Test fun selectCopiedHistoryAfterDeniedScanAndRecreate() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposableAvd") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as LabApplication
        val model = app.model
        waitFor("Conecta tu batería")
        runBlocking(Dispatchers.IO) {
            val fixture = StoreTest()
            assertEquals(10, model.store.restore(fixture.legacy311().inputStream()))
            fixture.assertFullBackup(model.store)
        }
        waitFor("46 %")
        click("Conectar")
        app.radio.blocked = BlePhase.DENIED
        model.session.scan()
        waitFor("Falta un permiso")
        compose.onNodeWithContentDescription("Volver").performClick()
        tab("Sistema")
        click("Datos locales")
        waitFor("Historial del teléfono")
        waitFor("Historial por equipo")
        assertEquals(BlePhase.DENIED, model.session.state.value.phase)
        click("LAB-A")
        waitFor("Equipo · LAB-A")
        click("Lecturas recientes")
        repeat(2) { pass ->
            if (pass == 1) compose.activityRule.scenario.recreate()
            waitFor("Carga 72 %")
            compose.onAllNodesWithText("Carga 46 %", substring = true).assertCountEquals(0)
        }
        repeat(2) { compose.onNodeWithContentDescription("Volver").performClick() }
        tab("Resumen")
        waitFor("72 %")
        assertEquals("LAB-A", model.selected.value)
        assertEquals(BlePhase.IDLE, model.session.state.value.phase)
        assertNull(model.saved())
        assertFalse(model.auto.value)
    }
}
