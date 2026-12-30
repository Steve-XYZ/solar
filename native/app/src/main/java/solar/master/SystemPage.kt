@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package solar.master

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.*

import android.os.Build
import android.content.Intent
import androidx.activity.result.contract.ActivityResultContracts.*

@Composable
private fun Option(title: String, caption: String, checked: Boolean, change: (Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
        role = Role.Switch
        toggleableState = androidx.compose.ui.state.ToggleableState(checked)
    }.clickable { change(!checked) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f))
            Switch(checked, null, Modifier.heightIn(min = 48.dp))
        }
        Sub(caption)
    }
}

@Composable
private fun Route(label: String, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClick = action),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.secondary)
    }
    HorizontalDivider()
}

@Composable
internal fun SystemPage(page: Page, model: SolarModel, snapshot: Snapshot, open: (Page) -> Unit) {
    val ble = snapshot.ble
    val r = snapshot.r
    val context = LocalContext.current
    val active by MonitorService.active.collectAsStateWithLifecycle()
    val auto by model.auto.collectAsStateWithLifecycle()
    val dark by model.dark.collectAsStateWithLifecycle()
    val working by model.working.collectAsStateWithLifecycle()
    val notify = rememberLauncherForActivityResult(remember { RequestPermission() }) {
        if (it) model.monitor() else model.message.value = "Permite las notificaciones para monitorizar en segundo plano."
    }
    var document by rememberSaveable { mutableStateOf(Document.HISTORY) }
    var device by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(remember { StartActivityForResult() }) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            result.data?.data?.let { model.document(it, document, device) }
        } else if (document == Document.REPORT) model.discardReport()
    }
    fun choose(kind: Document) {
        if (working) return
        document = kind
        device = (r?.device ?: snapshot.historyDevice).orEmpty()
        if (kind == Document.RESTORE) {
            model.reconnect(false)
            model.session.disconnect()
        }
        scope.launch {
            try {
                if (kind == Document.REPORT) model.prepareReport()
                picker.launch(Intent(if (kind == Document.RESTORE) Intent.ACTION_OPEN_DOCUMENT else Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType(kind.type).apply {
                        if (kind != Document.RESTORE) putExtra(Intent.EXTRA_TITLE, kind.file)
                    })
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { model.message.value = "No se pudo abrir el selector de archivos." }
        }
    }
    when (page) {
        Page.SYSTEM -> {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically) {
                Heading("Sistema", true)
                Sub("v" + BuildConfig.VERSION_NAME)
            }
            Panel {
                Heading("MUST LP16-24300")
                Sub("LiFePO₄ · 8S · 25,6 V · 300 Ah · 7,68 kWh")
                HorizontalDivider()
                TextButton({ open(Page.CONNECT) }, Modifier.fillMaxWidth()) {
                    Text(if (ble.connected) "Conectada a ${ble.device?.name}" else "Conectar batería", Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
                }
            }
            Heading("Preferencias")
            Option("Reconexión automática", "Reintenta la conexión al volver a la app o si se pierde la señal.", auto, model::reconnect)
            Option("Monitorizar en segundo plano", "Mantiene una notificación durante esta conexión.", active) {
                if (!it) MonitorService.stop(context)
                else if (ble.phase != BlePhase.CONNECTED) model.message.value = "Se necesita un canal de lectura activo."
                else if (Build.VERSION.SDK_INT >= 33) notify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                else model.monitor()
            }
            Option("Modo oscuro", "Se guarda en este teléfono.", dark, model::theme)
            Heading("Información y datos")
            Column {
                listOf(Page.BATTERY, Page.STORAGE, Page.DIAG, Page.UPDATE, Page.INFO).forEach { dest ->
                    Route(dest.label) { open(dest) }
                }
            }
        }
        Page.BATTERY -> {
            Panel {
                Heading("MUST LP16-24300")
                Sub(if (snapshot.live) "Ahora" else snapshot.status)
                ChartLine("Identificador", r?.device ?: "—")
                ChartLine("Carga", fmt(r?.soc, 0, " %"))
                ChartLine("Salud", fmt(r?.soh, 0, " %"))
                ChartLine("Ciclos", fmt(r?.cycles?.toDouble()))
                ChartLine("Capacidad restante", fmt(r?.remaining, 2, " Ah"))
                ChartLine("Capacidad total", fmt(r?.full, 2, " Ah"))
                ChartLine("Capacidad de diseño", fmt(r?.design, 2, " Ah"))
                ChartLine("Tensión", fmt(r?.volts, 2, " V"))
                ChartLine("Corriente", fmt(r?.amps, 2, " A"))
                ChartLine("Potencia", fmt(r?.watts, 1, " W"))
                ChartLine("Paquetes", fmt(r?.packs?.toDouble()))
                ChartLine("Celdas recibidas", r?.cells?.size?.takeIf { it > 0 }?.toString() ?: "—")
            }
            Panel {
                Heading("Protecciones y alarmas")
                Sub("Sin verificar. Las consultas de lectura no confirman el estado de los interruptores, las alarmas ni el balanceo.")
            }
        }
        Page.STORAGE -> {
            val days by model.days.collectAsStateWithLifecycle()
            var confirm by rememberSaveable { mutableStateOf(false) }
            val size by produceState<Long?>(null, working) { value = runCatching { model.store.size() }.getOrNull() }
            if (ble.canSelectHistory) {
                val devices by remember { model.store.devicesWithHistory().catch {
                    model.message.value = "No se pudo consultar la lista de equipos."
                } }.collectAsStateWithLifecycle(initialValue = emptyList())
                if (devices.size > 1) Panel {
                    Heading("Historial por equipo")
                    Sub("Elige qué datos consultar. Esta selección no inicia una conexión Bluetooth.")
                    val current = snapshot.historyDevice ?: r?.device
                    devices.forEach { id ->
                        FilterChip(current == id, { model.showHistory(id) },
                            { Text(id) }, enabled = !working,
                            leadingIcon = if (id == current) {{ Icon(Icons.Default.Check, null) }} else null)
                    }
                }
            }
            Panel {
                Heading("Historial del teléfono")
                ChartLine("Base de datos", fmt(size?.div(1048576.0), 2, " MB"))
                Sub("Conservar lecturas detalladas")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(2, 7, 30).forEach {
                        FilterChip(days == it, { model.retention(it) }, { Text("$it días") })
                    }
                }
                Sub("Resúmenes por minuto durante 90 días y cada 15 minutos durante un año. Los resúmenes por hora se conservan sin límite.")
                Route("Lecturas recientes") { open(Page.RECENT) }
            }
            Panel {
                Heading("Exportar historial")
                Sub(r?.let { "Equipo · " + it.device } ?: "Aún no hay lecturas.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton({ choose(Document.HISTORY) }, enabled = !working && r != null) { Text("CSV") }
                    OutlinedButton({ choose(Document.JSON) }, enabled = !working && r != null) { Text("JSON") }
                }
                Sub("Los archivos pueden contener identificadores del equipo. Guárdalos en un lugar privado.")
            }
            Panel {
                Heading("Copia de seguridad")
                Primary("Guardar copia .db3", !working && !ble.connected) { choose(Document.BACKUP) }
                Sub("Para traer el historial de Solar Master, guarda primero una copia .db3 desde la aplicación anterior. También se admiten JSON y CSV de lecturas.")
                Sub("La importación agrega datos sin borrar los existentes. El CSV sin identificador se agrupa como IMPORT.")
                OutlinedButton({ confirm = true }, enabled = !working && !ble.connected) { Text("Seleccionar archivo") }
                if (ble.connected) Sub("Desconecta la batería para guardar o importar una copia sin interrumpir las lecturas.")
            }
            if (confirm) AlertDialog({ confirm = false },
                title = { Text("¿Importar historial?") },
                text = { Text("La búsqueda se detendrá y la reconexión automática quedará desactivada, incluso si cancelas el selector. Tu aplicación anterior no cambia.") },
                confirmButton = { TextButton({ confirm = false; choose(Document.RESTORE) }) { Text("Continuar") } },
                dismissButton = { TextButton({ confirm = false }) { Text("Cancelar") } })
        }
        Page.RECENT -> {
            val id = snapshot.historyDevice ?: r?.device
            val recent by key(id) { remember(id) { model.store.recent(id).catch { model.message.value = "No se pudieron cargar las lecturas." } }
                .collectAsStateWithLifecycle(initialValue = null) }
            Panel {
                Heading(r?.device ?: "Sin lecturas guardadas")
                Sub("Hasta 100 lecturas · hora local del teléfono. La exportación conserva los instantes en UTC.")
                Primary("Guardar CSV", !working && !recent.isNullOrEmpty()) { choose(Document.RECENT) }
            }
            if (recent == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            var count by rememberSaveable { mutableIntStateOf(10) }
            recent.orEmpty().take(count).forEach {
                Panel {
                    Heading(stamp(it.time))
                    Sub("Carga ${fmt(it.soc, 0, " %")} · ${fmt(it.volts, 2, " V")} · ${fmt(it.amps, 2, " A")}")
                    Sub("Potencia ${fmt(it.watts, 1, " W")} · Diferencia ${fmt(it.delta, 0, " mV")}")
                }
            }
            if (count < recent.orEmpty().size) TextButton({ count += 10 }) { Text("Mostrar más lecturas") }
        }
        Page.DIAG -> Diagnostics(model, ble) { choose(Document.REPORT) }
        Page.UPDATE -> Panel {
            Heading(androidx.compose.ui.res.stringResource(R.string.app_name))
            Text(BuildConfig.VERSION_NAME)
            Sub("Antes de actualizar, guarda una copia. Si Android rechaza la firma, conserva la instalación y pide el APK con la firma anterior.")
            Sub("Solar Master 4 se instala por separado. Empieza sin historial ni ajustes anteriores. Puedes importar una copia en Datos locales.")
        }
        Page.INFO -> {
            Panel {
                Brand()
                Sub("Monitor local para MUST LP16-24300 · PaceEX. Solo lectura por Bluetooth.")
                Text("25,6 V · 300 Ah · 7,68 kWh")
                Sub("Las estimaciones dependen del consumo y de los datos disponibles. No sustituyen las protecciones del fabricante.")
            }
            Panel {
                Heading("Privacidad")
                Sub("Sin cuenta ni envío a servidores. El historial y los registros permanecen en el teléfono hasta que los exportes. El diagnóstico puede incluir direcciones Bluetooth y tramas.")
                Sub("Solar Master · Steve-XYZ · " + BuildConfig.VERSION_NAME)
            }
        }
        else -> Unit
    }
}

@Composable
private fun Diagnostics(model: SolarModel, ble: BleState, export: () -> Unit) {
    var capture by remember { mutableStateOf(model.session.capture) }
    val entries by model.session.entries.collectAsStateWithLifecycle()
    val history by produceState<List<StoreLog>>(emptyList()) {
        value = runCatching { model.store.diagnostics() }.getOrDefault(emptyList())
    }
    var count by rememberSaveable { mutableIntStateOf(10) }
    Panel {
        Heading(ble.device?.name ?: "Bluetooth")
        Sub(ble.message)
        if (ble.metrics.isNotBlank()) {
            Text(ble.metrics)
            val write by model.writeTime.collectAsStateWithLifecycle()
            val time = System.currentTimeMillis()
            fun age(at: Long?) = at?.takeIf { it <= time }?.let { "${time - it} ms" } ?: "—"
            ChartLine("Sistema · antigüedad", age(ble.reading?.time))
            ChartLine("Celdas · antigüedad", age(ble.reading?.cellsTime))
            ChartLine("Escritura en SQLite", write?.let { "$it ms" } ?: "—")
            ble.device?.rssi?.takeIf { it < 0 }?.let { ChartLine("Señal al detectar", "$it dBm") }
        }
        val query by model.store.queryTime.collectAsStateWithLifecycle()
        val cache by model.cacheTime.collectAsStateWithLifecycle()
        val view by model.viewTime.collectAsStateWithLifecycle()
        val size by produceState<Long?>(null) { value = runCatching { model.store.size() }.getOrNull() }
        ChartLine("Entrega a vista", view?.let { "$it ms" } ?: "—")
        ChartLine("Lectura de caché", cache?.let { "$it ms" } ?: "—")
        ChartLine("Consulta histórica", query?.let { "$it ms" } ?: "—")
        ChartLine("SQLite", fmt(size?.div(1048576.0), 2, " MB"))
        if (ble.phase == BlePhase.CONNECTED) TextButton({ model.session.refresh() }) { Text("Actualizar lectura") }
        Option("Capturar tramas", "Añade tramas a los eventos durante esta sesión. Los registros se conservan 7 días y pueden incluir identificadores.", capture) {
            capture = it
            model.session.capture = it
        }
    }
    Panel {
        Heading("Informe de diagnóstico")
        if (ble.connected) Sub("Al abrir el selector de archivos, la conexión se detiene si no has activado la monitorización en segundo plano.")
        Sub("Incluye la sesión actual, el perfil Bluetooth y los eventos disponibles. La copia privada sustituye al informe anterior.")
        Primary("Guardar JSON en la app") { model.diagnosticReport() }
        FlowRow {
            TextButton({ model.diagnosticReport(true) }) { Text("Copiar informe") }
            TextButton(export) { Text("Exportar a archivo") }
        }
    }
    if (ble.profile.isNotBlank()) Panel {
        Heading("Perfil GATT")
        Sub(ble.profile)
    }
    Heading("Eventos recientes")
    val logs = (entries.map { Triple(it.timestamp, it.message, it.hex) } +
        history.map { Triple(it.time, it.message, it.hex) }).distinct()
    if (logs.isEmpty()) Sub("Los eventos aparecerán al buscar o conectar una batería.")
    logs.take(count).forEach { (time, text, hex) ->
        Panel {
            Sub(stamp(time))
            Text(text)
            if (hex != null) Sub(hex)
        }
    }
    if (count < logs.size) TextButton({ count += 10 }) { Text("Mostrar más eventos") }
}
