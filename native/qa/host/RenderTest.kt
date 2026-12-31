package solar.master

import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.drawToBitmap
import org.robolectric.shadows.ShadowDialog
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlin.math.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = RenderApplication::class, sdk = [35], qualifiers = "es-rES-w390dp-h844dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RenderTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val battery = BleDevice("PC-5C0A", "LAB", -51)
    private val app get() = ApplicationProvider.getApplicationContext<RenderApplication>()
    private val model get() = app.model
    private val folder = File(requireNotNull(System.getProperty("qa.folder")))

    private fun shot(name: String, dialog: Boolean = false) {
        compose.waitForIdle()
        val node = if (dialog) compose.onNode(isDialog()) else compose.onRoot()
        File(folder, "$name.txt").writeText(node.printToString())
        val image = compose.runOnIdle {
            val window = if (dialog) ShadowDialog.getLatestDialog().window!! else compose.activity.window
            window.decorView.drawToBitmap()
        }
        File(folder, "$name.png").outputStream().use {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        println("RENDER $name ${image.width} × ${image.height}")
    }

    private fun click(label: String) {
        val node = compose.onAllNodes(hasText(label) and hasClickAction()).onFirst()
        if (label !in listOf("Resumen", "Celdas", "Energía", "Sistema")) node.performScrollTo()
        node.assertIsDisplayed().performClick()
        compose.waitForIdle()
    }

    private fun waitText(label: String) {
        compose.waitUntil(30000) { compose.onAllNodesWithText(label, substring=true).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tab(label: String) = compose.onNode(
        hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
    )

    private fun switch(label: String) {
        tab(label).assertIsDisplayed().performClick()
        tab(label).assertIsSelected()
    }

    // Queue the entire touch sequence before synchronizing. A separate performClick per tab
    // would wait for idle between taps and miss the case where another tab is still loading.
    private fun burst(vararg destinations: String) {
        val targets = destinations.map { tab(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center }
        compose.onRoot().performTouchInput {
            for (point in targets) {
                down(point)
                advanceEventTime(12)
                up()
                advanceEventTime(12)
            }
        }
        val selected = destinations.last()
        tab(selected).assertIsSelected()
        destinations.toSet().minus(selected).forEach { tab(it).assertIsNotSelected() }
    }

    private fun back() = compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }

    @Test fun repeatedTabsDuringSetupLivePollingAndResume() {
        launch()
        val gate = CompletableDeferred<Unit>()
        app.radio.connectionGate = gate
        try {
            click("Conectar")
            click("Iniciar búsqueda")
            waitText("PC-5C0A")
            click("Conectar")
            compose.waitUntil(10_000) { app.radio.connections.get() == 1 }
            back()
            burst("Energía", "Sistema", "Resumen", "Celdas")
            Assert.assertEquals(BlePhase.CONNECTING, model.session.state.value.phase)
        } finally {
            gate.complete(Unit)
        }
        // Keep the semantics query out of the first system-to-cells layout transition.
        // As on resume, require an actual complete poll before checking the displayed value.
        compose.waitUntil(20_000) { model.session.state.value.reading?.cells?.size == 8 }
        waitText("3,316 V")
        val first = requireNotNull(model.session.state.value.reading)
        repeat(4) {
            burst("Energía", "Sistema", "Celdas", "Resumen", "Energía")
            waitText("Potencia media")
            switch("Celdas")
            waitText("Temperaturas")
            switch("Sistema")
            waitText("Modo oscuro")
            switch("Resumen")
            waitText("Diferencia 9 mV")
        }
        compose.waitUntil(20_000) {
            val latest = model.session.state.value.reading
            latest != null && latest.time > first.time && (latest.cellsTime ?: 0) > (first.cellsTime ?: 0)
        }
        Assert.assertEquals(1, app.radio.connections.get())
        switch("Sistema")
        click("Reconexión automática")
        Assert.assertTrue(model.auto.value)
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        Assert.assertEquals(BlePhase.IDLE, model.session.state.value.phase)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        burst("Resumen", "Energía", "Sistema", "Celdas")
        compose.waitUntil(20_000) {
            app.radio.connections.get() == 2 && model.session.state.value.reading?.cells?.size == 8
        }
        waitText("3,316 V")
        model.session.disconnect()
        switch("Resumen")
        waitText("Lectura guardada")
        runBlocking {
            val rows = model.store.recent(battery.id).first()
            Assert.assertTrue(rows.first().time > first.time)
            Assert.assertTrue(rows.all { it.device == battery.id })
        }
    }

    @Test @Config(qualifiers = "es-rES-w320dp-h640dp-port-xhdpi")
    fun narrowOfflineBurstsPreserveChartsCalculatorAndBack() {
        launch(dark = true)
        switch("Energía")
        click("7 d")
        waitText("Potencia media")
        click("Calculadora")
        click("100 W")
        compose.onNodeWithTag("autonomy").assertTextContains("≈", substring = true)
        click("Cerrar")
        repeat(3) {
            burst("Sistema", "Resumen", "Celdas", "Energía", "Sistema", "Celdas")
            switch("Energía")
            tab("7 d").assertIsSelected()
            waitText("Potencia media")
            switch("Resumen")
            waitText("Lectura guardada")
        }
        switch("Sistema")
        click("Datos locales")
        click("Lecturas recientes")
        waitText("Mostrar más lecturas")
        back()
        waitText("Historial del teléfono")
        back()
        tab("Sistema").assertIsSelected()
        back()
        tab("Resumen").assertIsSelected()
        switch("Energía")
        compose.activityRule.scenario.recreate()
        tab("Energía").assertIsSelected()
        tab("7 d").assertIsSelected()
        waitText("Potencia media")
        burst("Celdas", "Resumen", "Energía", "Sistema")
        Assert.assertEquals(0, app.radio.connections.get())
        Assert.assertEquals(20, runBlocking { model.store.recent(battery.id).first().size })
    }

    @Test fun chartResultOnSameFrameAsDepartureWaitsForVisibleTab() {
        val selected = mutableStateOf(Page.ENERGY)
        val result = mutableStateOf("loading")
        val commits = mutableListOf<Pair<Boolean, String>>()
        val snapshot = Snapshot(BleState(), null, 0)
        compose.activityRule.scenario.onActivity { activity ->
            activity.setContent {
                PrimaryTabs(selected.value, snapshot) { page, _ ->
                    androidx.compose.foundation.layout.Box {
                        if (page == Page.ENERGY) {
                            val visible = LocalTabVisible.current
                            val displayed = result.visibleChartValue()
                            SideEffect { commits.add(visible to displayed) }
                            androidx.compose.material3.Text(displayed)
                        } else androidx.compose.material3.Text("other")
                    }
                }
            }
        }
        waitText("loading")
        compose.runOnIdle {
            result.value = "populated"
            selected.value = Page.CELLS
        }
        waitText("other")
        compose.runOnIdle {
            Assert.assertEquals(false to "loading", commits.last())
            Assert.assertFalse(commits.any { it.second == "populated" })
            selected.value = Page.ENERGY
        }
        waitText("populated")
        compose.runOnIdle {
            result.value = "failed"
            selected.value = Page.CELLS
        }
        waitText("other")
        compose.runOnIdle {
            Assert.assertEquals(false to "populated", commits.last())
            selected.value = Page.ENERGY
        }
        waitText("failed")
    }

    @Test fun visitedTabsExposeOnlyActiveControlsAndRestoreScroll() {
        launch()
        switch("Energía")
        waitText("Potencia media")
        click("Comparar periodos")
        waitText("Ciclos equivalentes")
        val cycles = compose.onNodeWithText("Ciclos equivalentes", substring = true)
        cycles.performScrollTo().assertIsDisplayed()
        switch("Celdas")
        compose.onNodeWithText("Calculadora").assertDoesNotExist()
        click("C4")
        waitText("Celda 4 · V")
        val cell = compose.onNodeWithText("Celda 4 · V")
        cell.performScrollTo().assertIsDisplayed()
        switch("Sistema")
        compose.onNodeWithText("C4").assertDoesNotExist()
        click("Modo oscuro")
        Assert.assertTrue(model.dark.value)
        switch("Resumen")
        compose.onNodeWithText("Modo oscuro").assertDoesNotExist()
        compose.onNodeWithText("Conectar").assertIsDisplayed()
        compose.onNodeWithText("Calculadora").assertDoesNotExist()
        compose.onNodeWithText("Temperaturas").assertDoesNotExist()
        switch("Celdas")
        cell.assertIsDisplayed()
        switch("Energía")
        cycles.assertIsDisplayed()
        compose.onNodeWithText("Conectar").assertIsNotDisplayed()
        compose.onNodeWithText("C4").assertDoesNotExist()
        click("Calculadora")
        waitText("Potencia (W)")
        click("Cerrar")
        back()
        tab("Resumen").assertIsSelected()
        compose.onNodeWithText("Conectar").assertIsDisplayed()
    }

    private fun seed(knownPeak: Boolean = false) = runBlocking(Dispatchers.IO) {
        val store = model.store
        val at = System.currentTimeMillis() - 90_000L
        val initial = if (knownPeak) java.time.LocalDate.now().minusDays(1)
            .atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() else at - DAY
        store.begin(battery.id, battery.name, at = initial)
        store.db.withTransaction {
            val dao = store.db.dao()
            val session = dao.active()!!.id
            val rollups = HistoryRollups(store.db.openHelper.writableDatabase)
            var prev: Reading? = null
            for (n in 0..8640) {
                if (n in 1860..2400) continue
                val t = initial + n * 10_000L
                val power = if (knownPeak && java.time.Instant.ofEpochMilli(t)
                    .atZone(java.time.ZoneId.systemDefault()).hour == 11) -2000.0
                else 765 * sin(n / 810.0 + 1.6) + 55 * sin(n / 83.0) + 17 * cos(n / 13.0)
                val level = 67.0 + 11 * sin(n / 870.0)
                val cells = listOf(3.320,3.319,3.323,3.316,3.325,3.319,3.321,3.322).map { it + .008 * sin(n / 500.0) }
                val sample = Reading(battery.id, t, level, 99.0, 26.54, power/26.54, power,
                    3 * level, 300.0, 300.0, 91, cells, listOf(24.0,25.1,24.8,25.2,28.2,24.2), t, 1, 24.0, 25.2)
                val energy = prev?.let { HistorySlice.between(it.watts, power, t - it.time) }
                val row = sample.stored(session, energy, false)
                if (n > 8620) dao.add(row)
                rollups.add(row, cells)
                prev = sample
            }
            rollups.flush()
        }
        store.end("Fin de muestra", at)
    }

    private fun launch(populated: Boolean = true, dark: Boolean = false) {
        model.theme(dark)
        if (populated) seed()
        waitText(if (populated) "Guardado" else "Conecta tu batería")
    }

    @After fun cleanup() {
        app.radio.pause = false
        compose.activityRule.scenario.close()
        runBlocking { app.job.cancelAndJoin() }
        model.store.close()
    }

    @Test fun status() {
        launch(false)
        click("Buscar batería")
        for ((state, title, file) in listOf(
            Triple(BlePhase.DENIED, "Falta un permiso", "18-denied"),
            Triple(BlePhase.DISABLED, "Bluetooth desactivado", "19-disabled"),
            Triple(BlePhase.UNSUPPORTED, "Bluetooth no compatible", "20-unsupported")
        )) {
            app.radio.blocked = state
            model.session.scan()
            waitText(title)
            shot(file)
        }
        app.radio.blocked = null
        app.radio.diagnostic = true
        model.session.connect(battery)
        waitText("Solo diagnóstico")
        shot("21-diagnostic-only")
    }

    @Test fun live() {
        launch()
        click("Conectar")
        click("Iniciar búsqueda")
        waitText("PC-5C0A")
        click("Conectar")
        waitText("Ver resumen")
        shot("22-connected")
        click("Ver resumen")
        waitText("Diferencia 9 mV")
        waitText("Descarga")
        shot("23-live")
        click("Celdas")
        waitText("3,316 V")
        shot("24-live-cells")
        click("Energía")
        waitText("Potencia media")
        shot("25-live-chart")
        click("Resumen")
        click("Sistema")
        click("Diagnóstico")
        waitText("Actualizar lectura")
        shot("28-live-diagnostics")
        compose.onNodeWithContentDescription("Volver").performClick()
        click("Resumen")
        app.radio.charging = true
        waitText("Cargando")
        shot("26-charge")
        app.radio.pause = true
        Thread.sleep(6400)
        compose.mainClock.advanceTimeBy(7000)
        waitText("Sin actualizar")
        shot("27-stale")
    }

    @Test @Config(application = InterruptedApplication::class)
    fun recovery() {
        waitText("Recuperación")
        shot("36-recovery")
        click("Abrir sin reconexión automática")
        waitText("Conecta tu batería")
        Assert.assertFalse(model.auto.value)
    }

    @Test fun normal() {
        launch()
        shot("01-resumen")
        click("Energía")
        waitText("Potencia media")
        shot("02-energia")
        click("Superponer carga (%)")
        shot("03-overlay")
        click("Celdas")
        waitText("Temperaturas")
        shot("04-celdas")
        click("C4")
        waitText("Celda 4 · V")
        shot("05-cell-trend")
        click("Sistema")
        shot("06-sistema")
        click("Diagnóstico")
        shot("07-diag")
        compose.onNodeWithContentDescription("Volver").performClick()
        click("Datos locales")
        shot("08-data")
        click("Lecturas recientes")
        waitText("Mostrar más lecturas")
        shot("09-recent")
    }

    @Test fun details() {
        launch()
        click("Sistema")
        for ((label, file) in listOf(
            "Estado de la batería" to "29-battery",
            "Actualizaciones" to "30-updates",
            "Información" to "31-info"
        )) {
            click(label)
            compose.onNodeWithContentDescription("Volver").assertIsDisplayed()
            shot(file)
            compose.onNodeWithContentDescription("Volver").performClick()
        }
        click("Celdas")
        waitText("Desviación frente a la media")
        click("Desviación frente a la media")
        compose.onNodeWithText("Sin evidencia suficiente", substring = true).performScrollTo()
        shot("32-deviation")
        click("Energía")
        waitText("Potencia media")
        compose.onNodeWithContentDescription("Acercar").performScrollTo().performClick()
        compose.onNodeWithText("Más adelante").performScrollTo().assertIsNotEnabled()
        shot("33-zoom")
        click("Comparar periodos")
        waitText("Ciclos equivalentes")
        compose.onNodeWithText("Más adelante").assertIsNotEnabled()
        compose.onNodeWithText("Ciclos equivalentes", substring = true).performScrollTo()
        shot("34-comparison")
        click("Descarga por hora y día")
        compose.onNodeWithText("Toca un día", substring = true).performScrollTo()
        shot("35-heatmap")
    }

    private fun checkHourPeak(name: String, dark: Boolean) {
        model.theme(dark)
        seed(knownPeak = true)
        waitText("Guardado")
        click("Energía")
        waitText("Descarga por hora y día")
        click("Descarga por hora y día")
        waitText("Mayor descarga acumulada a las 11 h.")
        compose.onNodeWithContentDescription("Hora local").performScrollTo()
        compose.onAllNodesWithText("11 h").onFirst().assertIsDisplayed()
        shot(name)
    }

    @Test fun selectedHourIsAligned() = checkHourPeak("44-peak", false)

    @Test @Config(qualifiers = "es-rES-w320dp-h640dp-port-xhdpi")
    fun narrowSelectedHourIsAligned() = checkHourPeak("45-narrow-peak", true)

    @Test fun calc() {
        launch()
        click("Energía")
        waitText("Potencia media")
        click("Calculadora")
        waitText("Potencia (W)")
        shot("10-calc", true)
    }

    @Test fun empty() {
        launch(false)
        shot("11-start")
        click("Buscar batería")
        shot("12-discovery")
        click("Iniciar búsqueda")
        waitText("PC-5C0A")
        shot("13-found")
    }

    @Test @Config(qualifiers = "es-rES-w320dp-h640dp-port-xhdpi")
    fun narrow() {
        launch(dark = true)
        shot("14-narrow")
        click("Energía")
        waitText("Potencia media")
        shot("15-narrow-energia")
        click("Celdas")
        shot("16-narrow-cells")
        click("Sistema")
        shot("17-narrow-system")
    }

    @Test fun midnightImportAndBack() {
        val zone = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/Bogota"))
            launch(false)
            val db = File(app.cacheDir, "legacy.db3")
            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(db, null).use { target ->
                File(folder, "legacy.sql").readText().split(';').forEach {
                    if (it.isNotBlank()) target.execSQL(it.trim())
                }
            }
            runBlocking(Dispatchers.IO) {
                Assert.assertEquals(3, db.inputStream().use { model.store.restore(it) })
            }
            val timestamp = "15/12/26 · 23:59:57"
            waitText(timestamp)
            shot("37-midnight-dashboard")
            click("Sistema")
            click("Datos locales")
            click("Lecturas recientes")
            waitText(timestamp)
            shot("38-midnight-recent")
            compose.activityRule.scenario.recreate()
            waitText("Guardar CSV")
            waitText(timestamp)
            shot("39-midnight-recreated")
            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            waitText("Historial del teléfono")
            runBlocking {
                Assert.assertEquals(1797397197377L, model.store.recent("LAB").first().first().time)
            }
        } finally { java.util.TimeZone.setDefault(zone) }
    }

    @Test fun switchImportedHistoriesWithoutConnecting() {
        launch(false)
        val encoded = File(folder, "solar-311.db3.gz.b64").readText()
        val bytes = java.util.Base64.getMimeDecoder().decode(encoded)
        runBlocking(Dispatchers.IO) {
            val count = java.util.zip.GZIPInputStream(bytes.inputStream()).use { model.store.restore(it) }
            Assert.assertEquals(10, count)
            Assert.assertEquals(listOf("LAB-A", "LAB-B"), model.store.devicesWithHistory().first())
        }
        waitText("46 %")
        click("Conectar")
        app.radio.blocked = BlePhase.DENIED
        model.session.scan()
        waitText("Falta un permiso")
        compose.onNodeWithContentDescription("Volver").performClick()
        switch("Sistema")
        click("Datos locales")
        waitText("Historial del teléfono")
        Assert.assertEquals(BlePhase.DENIED, model.session.state.value.phase)
        try {
            waitText("Historial por equipo")
        } catch (e: ComposeTimeoutException) {
            throw AssertionError("Selector missing after denial: ${model.session.state.value.phase}, " +
                "${model.message.value}\n${compose.onRoot().printToString()}", e)
        }
        Assert.assertEquals(BlePhase.DENIED, model.session.state.value.phase)
        shot("43-history-after-denial")
        click("LAB-A")
        waitText("Equipo · LAB-A")
        shot("40-selected-history")
        click("Lecturas recientes")
        waitText("Carga 72 %")
        compose.onAllNodesWithText("Carga 46 %", substring = true).assertCountEquals(0)
        shot("41-device-rows")
        compose.onNodeWithContentDescription("Volver").performClick()
        compose.onNodeWithContentDescription("Volver").performClick()
        click("Resumen")
        waitText("72 %")
        shot("42-device-dashboard")
        Assert.assertEquals(BlePhase.IDLE, model.session.state.value.phase)
        Assert.assertNull(model.saved())
        Assert.assertFalse(model.auto.value)
    }
}
