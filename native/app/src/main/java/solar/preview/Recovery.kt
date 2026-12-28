package solar.preview

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** One startup marker per process. A configuration change must never look like an interrupted launch. */
internal class StartupGuard(context: Context) {
    private val prefs = context.getSharedPreferences("launch", Context.MODE_PRIVATE)
    var recovering by mutableStateOf(prefs.getBoolean("pending", false))
        private set
    private var ready = false

    init {
        if (!recovering) prefs.edit().putBoolean("pending", true).commit()
    }

    fun retry() { recovering = false }

    fun visible() {
        if (!ready && !recovering) {
            ready = true
            prefs.edit().remove("pending").apply()
        }
    }
}

@Composable
internal fun Recovery(model: () -> SolarModel, open: () -> Unit) {
    val context = LocalContext.current
    var saving by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf("") }
    val report = "Solar Master ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE}\n" +
        "Inicio interrumpido antes de mostrar el panel."
    val backup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        if (it != null) runCatching {
            model().document(it, Document.BACKUP, "")
            saving = true
        }.onFailure { detail = "No se pudo preparar la copia." }
    }
    MaterialTheme(colorScheme = DayColors) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Brand()
                Heading("Recuperación", true)
                Text("El inicio anterior se interrumpió. Conserva la aplicación y guarda una copia antes de abrir el panel.")
                Sub(report)
                if (saving) {
                    val status by model().message.collectAsStateWithLifecycle()
                    Text(status ?: "Preparando la copia…")
                }
                if (detail.isNotEmpty()) Text(detail)
                OutlinedButton({ runCatching { backup.launch("solar-recuperacion.db3") }
                    .onFailure { detail = "No se pudo abrir el selector de archivos." } }) {
                    Text("Guardar copia del historial")
                }
                OutlinedButton({
                    runCatching {
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("Solar Master", report))
                    }.onSuccess { detail = "Diagnóstico copiado." }
                        .onFailure { detail = "No se pudo copiar el diagnóstico." }
                }) { Text("Copiar diagnóstico") }
                Primary("Abrir sin reconexión automática", action = open)
            }
        }
    }
}
