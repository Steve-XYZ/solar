package solar.preview

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

open class SolarApplication : Application() {
    internal val startup by lazy { StartupGuard(this) }
    open val model by lazy { SolarModel(this) }
}

class MainActivity : ComponentActivity() {
    private val guard get() = (application as SolarApplication).startup
    private val model get() = (application as SolarApplication).model
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            if (guard.recovering) Recovery({ model }) {
                model.reconnect(false)
                guard.retry()
                model.session.resume(null)
            } else Solar(model)
        }
    }

    override fun onStart() {
        super.onStart()
        if (!guard.recovering) model.session.resume(model.saved())
    }

    override fun onStop() {
        if (!guard.recovering && !isChangingConfigurations) model.session.stop(MonitorService.active.value)
        super.onStop()
    }
}

enum class Document(val file: String, val type: String) {
    HISTORY("energia.csv", "text/csv"),
    JSON("energia.json", "application/json"),
    RECENT("lecturas.csv", "text/csv"),
    REPORT("diagnostico.json", "application/json"),
    BACKUP("solar-native.db3", "application/octet-stream"),
    RESTORE("", "*/*")
}

class SolarModel(
    private val context: Context,
    val transport: BleTransport = AndroidBleTransport(context),
    val store: Store = Store(context),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    preferenceName: String = "solar-preview"
) {
    private val prefs = context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE)
    val dark = MutableStateFlow(prefs.getBoolean("dark", false))
    val days = MutableStateFlow(prefs.getInt("days", 2))
    val reserve = MutableStateFlow(prefs.getInt("reserve", 10))
    val auto = MutableStateFlow(prefs.getBoolean("auto", false))
    val message = MutableStateFlow<String?>(null)
    val working = MutableStateFlow(false)
    val power = MutableStateFlow<List<Reading>>(emptyList())
    val alerts = MutableStateFlow<List<Reading>>(emptyList())
    val selected = MutableStateFlow(prefs.getString("historyDevice", null) ?: saved()?.id)
    val cacheTime = MutableStateFlow<Long?>(null)
    val viewTime = MutableStateFlow<Long?>(null)
    val writeTime = MutableStateFlow<Long?>(null)
    val usual = MutableStateFlow<Double?>(null)
    private var lastLoadHour: Long? = null
    private var storedAt: Long? = null

    fun saved() = prefs.getString("id", null)?.let { BleDevice(prefs.getString("name", null) ?: it, it) }
    val session = BleSession(scope, transport,
        onOpen = {
            prefs.edit().putString("name", it.name).putString("id", it.id).remove("historyDevice").apply()
            power.value = emptyList()
            alerts.value = emptyList()
            selected.value = it.id
            usual.value = null
            lastLoadHour = null
            writeTime.value = null
            viewTime.value = null
            storedAt = null
            store.begin(it.id, it.name, it.rssi)
        },
        onReading = { r ->
            alerts.update { it.appendAlert(r) }
            power.update { it.appendPower(r) }
            if (r.time != storedAt) {
                val before = android.os.SystemClock.elapsedRealtime()
                if (store.save(r, days.value)) storedAt = r.time
                writeTime.value = android.os.SystemClock.elapsedRealtime() - before
                if (r.time / HOUR != lastLoadHour) {
                    val zone = java.time.ZoneId.systemDefault()
                    fun hour(t: Long) = java.time.Instant.ofEpochMilli(t).atZone(zone).hour
                    val h = hour(r.time)
                    usual.value = store.hours(r.device, r.time - 91 * DAY)
                        .filter { it.covered > 600000 && it.outWh > 0 && hour(it.t) == h }
                        .map { it.outWh * HOUR / it.covered }.average().takeIf { it.isFinite() }
                    lastLoadHour = r.time / HOUR
                }
            }
        },
        onClose = { _, reason ->
            power.value = emptyList()
            alerts.value = emptyList()
            store.end(reason)
        },
        onEntry = {
            val directions = listOf("Event", "Tx", "RxFragment", "RxFrame", "Error")
            store.log(it.message, directions.indexOf(it.direction).coerceAtLeast(0), it.hex, it.timestamp)
        }
    ).also { it.auto = auto.value }

    // Viewing an imported device never provisions it for Bluetooth reconnection.
    fun showHistory(id: String) {
        if (session.state.value.phase != BlePhase.IDLE || working.value) return
        selected.value = id
        prefs.edit().putString("historyDevice", id).apply()
    }

    fun theme(value: Boolean) { dark.value = value; prefs.edit().putBoolean("dark", value).apply() }
    fun retention(value: Int) { days.value = value; prefs.edit().putInt("days", value).apply() }
    fun reserve(value: Int) { reserve.value = value; prefs.edit().putInt("reserve", value).apply() }
    fun reconnect(value: Boolean) {
        session.auto = value
        auto.value = value
        prefs.edit().putBoolean("auto", value).apply()
    }

    fun monitor() {
        val started = MonitorService.start(context, session) {
            val state = Snapshot(session.state.value, null, System.currentTimeMillis())
            state.r?.takeIf { state.live }?.let { reading ->
                val eta = estimate(reading, reserve.value, power.value.mapNotNull { it.watts }, usual.value)
                eta.hours?.let {
                    (if (state.mode == "Cargando") "Hasta el 100 % · " else "Autonomía · ") + fmt(it, 1, " h")
                }
            }
        }
        if (!started) message.value = "Conecta la batería y permite las notificaciones para monitorizar."
    }

    fun diagnosticReport(copy: Boolean = false) {
        scope.launch {
            try {
                val json = session.reportJson(BuildConfig.VERSION_NAME)
                if (copy) {
                    withContext(Dispatchers.Main) {
                        context.getSystemService(android.content.ClipboardManager::class.java)
                            .setPrimaryClip(android.content.ClipData.newPlainText("Diagnóstico", json))
                    }
                    message.value = "Informe copiado"
                } else {
                    val file = android.util.AtomicFile(java.io.File(context.filesDir, "diagnostico.json"))
                    val stream = file.startWrite()
                    try {
                        stream.write(json.toByteArray())
                        file.finishWrite(stream)
                    } catch (e: Exception) {
                        file.failWrite(stream)
                        throw e
                    }
                    message.value = "Diagnóstico guardado en el almacenamiento privado de Solar Master."
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message.value = "No se pudo preparar el informe." }
        }
    }

    // Freeze the report before the system file picker can stop the foreground session.
    @Volatile private var pending: ByteArray? = null
    suspend fun prepareReport() {
        pending = withContext(Dispatchers.Default) { session.reportJson(BuildConfig.VERSION_NAME).toByteArray() }
    }

    fun discardReport() { pending = null }

    fun document(uri: Uri, kind: Document, device: String) {
        if (!working.compareAndSet(false, true)) return
        scope.launch {
            try {
                val resolver = context.contentResolver
                if (kind == Document.RESTORE) {
                    check(session.state.value.phase == BlePhase.IDLE) { "Desconecta la batería antes de importar." }
                    val count = requireNotNull(resolver.openInputStream(uri)).use { store.restore(it) }
                    reconnect(false)
                    selected.value = null
                    prefs.edit().remove("id").remove("name").remove("historyDevice").apply()
                    message.value = "Importación terminada · $count registros nuevos. Reconexión desactivada."
                } else {
                    val report = if (kind == Document.REPORT) checkNotNull(pending) else null
                    requireNotNull(resolver.openOutputStream(uri, "wt")).use { out ->
                        when (kind) {
                            Document.HISTORY, Document.JSON -> store.export(out, device, kind == Document.HISTORY)
                            Document.RECENT -> store.exportRecent(out, device)
                            Document.REPORT -> out.write(checkNotNull(report))
                            Document.BACKUP -> store.backup(out)
                            else -> error("Formato desconocido")
                        }
                    }
                    message.value = "Archivo guardado"
                }
            } catch (e: CancellationException) { throw e }
            catch (e: HistoryOverlapException) { message.value = e.message }
            catch (e: Exception) {
                message.value = if (kind == Document.RESTORE) "No se pudo importar. Comprueba el formato y el espacio disponible."
                    else "No se pudo guardar. Comprueba el espacio y los permisos de la carpeta."
            } finally {
                if (kind == Document.REPORT) discardReport()
                working.value = false
            }
        }
    }

    fun settings(action: String, app: Boolean) {
        try {
            context.startActivity(Intent(action).apply {
                if (app) data = Uri.parse("package:" + context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (_: Exception) { message.value = "Abre los ajustes del teléfono para continuar." }
    }
}
