@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package solar.preview

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*

import android.os.Build
import android.provider.Settings
import androidx.core.view.WindowCompat

internal enum class Page(val label: String) {
    HOME("Resumen"), ENERGY("Energía"), CELLS("Celdas"), SYSTEM("Sistema"), CONNECT("Conexión"),
    BATTERY("Estado de la batería"), STORAGE("Datos locales"), RECENT("Lecturas recientes"),
    DIAG("Diagnóstico"), INFO("Información"), UPDATE("Actualizaciones")
}

@Composable
internal fun Solar(model: SolarModel) {
    val dark by model.dark.collectAsStateWithLifecycle()
    val activity = androidx.activity.compose.LocalActivity.current
    LaunchedEffect(activity, dark) {
        activity?.window?.let { window ->
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }
    MaterialTheme(colorScheme = if (dark) NightColors else DayColors) {
        Shell(model)
    }
}

@Composable
private fun Shell(model: SolarModel) {
    val ble by model.session.state.collectAsStateWithLifecycle()
    val working by model.working.collectAsStateWithLifecycle()
    val message by model.message.collectAsStateWithLifecycle()
    val reserve by model.reserve.collectAsStateWithLifecycle()
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    val selected by model.selected.collectAsStateWithLifecycle()
    val device = ble.historyDevice(selected)
    val recent by remember(retry, device) {
        flow {
            val start = android.os.SystemClock.elapsedRealtime()
            var first = true
            model.store.recent(device, limit = 1).collect {
                if (first) model.cacheTime.value = android.os.SystemClock.elapsedRealtime() - start
                first = false
                emit(it)
            }
        }.catch { failed = true; emit(emptyList()) }
    }.collectAsStateWithLifecycle(initialValue = null)
    val startup = (LocalContext.current.applicationContext as? SolarApplication)?.startup
    if (recent != null) LaunchedEffect(startup) {
        withFrameNanos { }
        startup?.visible()
    }
    val cachePending = recent == null
    // The just-persisted copy of a live sample must not create another
    // dashboard snapshot. Keep observing Room so disconnect still falls back.
    val saved = if (ble.reading == null) recent?.firstOrNull() else null
    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    var powerInspection by rememberSaveable { mutableIntStateOf(0) }
    var origin by rememberSaveable { mutableStateOf(Page.HOME) }
    val scroll = rememberSaveableStateHolder()
    val snackbar = remember { SnackbarHostState() }
    val now by produceState(System.currentTimeMillis(), ble.reading?.time, ble.reading?.cellsTime) {
        if (ble.reading != null) repeat(11) { delay(1000); value = System.currentTimeMillis() }
    }
    val snapshot = remember(ble, saved, now, device) {
        Snapshot(ble, saved, maxOf(now, System.currentTimeMillis()), device)
    }
    val sample = ble.reading
    LaunchedEffect(sample?.time) {
        if (sample != null && snapshot.live) {
            withFrameNanos { }
            model.viewTime.value = (System.currentTimeMillis() - sample.time).takeIf { it >= 0 }
        }
    }
    val primary = page.ordinal < 4
    val open: (Page) -> Unit = remember(model) { { dest ->
        if (page.ordinal < 4 && dest.ordinal >= 4) origin = page
        if (page == Page.CONNECT && dest != Page.CONNECT) model.session.cancelScan()
        page = dest
    } }
    fun back() = open(when {
        page == Page.RECENT -> Page.STORAGE
        !primary -> origin
        else -> Page.HOME
    })
    BackHandler(page != Page.HOME) { back() }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it, "Cerrar", duration = SnackbarDuration.Long)
            model.message.compareAndSet(it, null)
        }
    }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = { if (primary) BottomTabs(page, open) },
        contentWindowInsets = WindowInsets.safeDrawing
    ) { insets ->
        Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.TopCenter) {
            PrimaryTabs(page, snapshot) { page, snapshot ->
                val ble = snapshot.ble
                val empty = snapshot.r == null && page == Page.HOME && !ble.connected
                scroll.SaveableStateProvider(page.name) {
                    Column(Modifier.widthIn(max = 640.dp).fillMaxSize().verticalScroll(key(if (page == Page.ENERGY) powerInspection else 0) { rememberScrollState() })
                        .padding(horizontal = 19.dp).padding(top = 10.dp, bottom = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        if (primary) {
                            FlowRow(Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                itemVerticalAlignment = Alignment.CenterVertically) {
                                Brand()
                                if (!empty) {
                                    OutlinedButton({ open(Page.CONNECT) }, Modifier.heightIn(min = 48.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = MaterialTheme.colorScheme.surface,
                                            contentColor = MaterialTheme.colorScheme.onSurface)) {
                                        if (ble.connected) Text("● ", color = MaterialTheme.colorScheme.tertiary)
                                        Text(when (ble.phase) {
                                            BlePhase.CONNECTED -> ble.device?.name ?: "Conectada"
                                            BlePhase.DIAGNOSTIC -> "Solo diagnóstico"
                                            BlePhase.CONNECTING, BlePhase.RETRYING -> "Conectando…"
                                            else -> "Conectar"
                                        })
                                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp))
                                    }
                                }
                            }
                            if (ble.phase !in listOf(BlePhase.CONNECTED, BlePhase.IDLE, BlePhase.UNSUPPORTED) ||
                                ble.message.contains("no se pudo") || ble.message.contains("inválida")) {
                                Panel(Modifier.clickable { open(Page.CONNECT) }) {
                                    Text(ble.message, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                                }
                            }
                        } else Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton({ back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
                            Heading(page.label)
                        }
                        if (working && LocalTabVisible.current) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (failed) Panel {
                            Text("No se pudo abrir el historial. Comprueba el espacio disponible.")
                            TextButton({ failed = false; retry++ }) { Text("Reintentar") }
                        }
                        when (page) {
                            Page.HOME -> if (cachePending && snapshot.r == null) {
                                if (LocalTabVisible.current) LinearProgressIndicator(Modifier.fillMaxWidth())
                            } else Home(model, snapshot, { powerInspection++; open(Page.ENERGY) }, open)
                            Page.ENERGY -> EnergyScreen(model.store, snapshot.r, reserve, model::reserve, snapshot.status, powerInspection, snapshot.r?.device ?: snapshot.historyDevice)
                            Page.CELLS -> Cells(model.store, snapshot) { open(Page.CONNECT) }
                            Page.CONNECT -> Connection(model, ble, working) { open(it ?: origin) }
                            else -> SystemPage(page, model, snapshot, open)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomTabs(page: Page, change: (Page) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.navigationBarsPadding().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
            HorizontalDivider()
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val stacked = maxWidth < 254.dp * LocalDensity.current.fontScale
                Column {
                    Page.entries.take(4).chunked(if (stacked) 2 else 4).forEach { group ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            group.forEach { dest ->
                                BottomTab(dest, page == dest, stacked, Modifier.weight(1f), change)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomTab(dest: Page, active: Boolean, stacked: Boolean, modifier: Modifier, change: (Page) -> Unit) {
    val color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    // Immediate pressed/focus feedback without a trailing ripple animation
    // competing with the incoming dashboard and subsequent touches.
    val target = modifier.heightIn(min = if (stacked) 48.dp else 64.dp)
        .background(if (pressed || focused) color.copy(alpha = .14f) else Color.Transparent)
        .clickable(interactionSource = interaction, indication = null, role = Role.Tab) { change(dest) }.semantics { selected = active }
    val item: @Composable () -> Unit = {
        val icon = if (dest == Page.HOME) Icons.Default.Home else Icons.Default.Settings
        if (dest == Page.ENERGY || dest == Page.CELLS) Canvas(Modifier.size(24.dp)) {
            val k = size.width / 24
            if (dest == Page.CELLS) for (i in listOf(3, 13)) {
                drawRect(color, Offset(k*i, 5*k), Size(7*k, 15*k), style = Stroke(1.8f*k))
                drawLine(color, Offset(k*(i+2), 2*k), Offset(k*(i+5), 2*k), k*2)
            } else {
                val bolt = Path().apply {
                    moveTo(14*k, k); lineTo(4*k,14*k); lineTo(11*k,14*k)
                    lineTo(10*k,23*k); lineTo(20*k,10*k); lineTo(13*k,10*k); close()
                }
                drawPath(bolt, color, style = Stroke(1.8f*k, join = StrokeJoin.Round))
            }
        } else Icon(icon, null, tint = color)
        Text(dest.label, color = color, fontSize = 13.sp, textAlign = TextAlign.Center,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
    }
    if (stacked) Row(target, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) { item() }
    else Column(target, horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) { item() }
}

@Composable
private fun Connection(model: SolarModel, ble: BleState, working: Boolean, exit: (Page?) -> Unit) {
    val session = model.session
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        session.scan()
    }
    val modern = Build.VERSION.SDK_INT >= 31
    val busy = ble.phase in listOf(BlePhase.CONNECTING, BlePhase.RETRYING, BlePhase.SCANNING)
    val saved = model.saved()
    val rationale = if (modern) "Permite el acceso a dispositivos cercanos para buscar y conectar tu batería."
        else "Android requiere permiso de ubicación para buscar dispositivos Bluetooth. No guardamos tu ubicación."
    BatteryArt()
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(when {
            ble.phase == BlePhase.DIAGNOSTIC -> "Solo diagnóstico"
            ble.connected -> "Batería conectada"
            ble.devices.isNotEmpty() -> if (ble.devices.size == 1) "Batería encontrada" else "Baterías encontradas"
            else -> when (ble.phase) {
                BlePhase.DISABLED -> "Bluetooth desactivado"
                BlePhase.DENIED -> "Falta un permiso"
                BlePhase.UNSUPPORTED -> "Bluetooth no compatible"
                BlePhase.CONNECTING, BlePhase.RETRYING -> "Conectando…"
                BlePhase.ERROR -> "Sin conexión"
                BlePhase.SCANNING -> "Buscando baterías"
                else -> "Busca tu batería"
            }
        }, textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite })
        Sub(when {
            ble.phase == BlePhase.DIAGNOSTIC -> "No se encontró un canal de lectura compatible. Puedes consultar el diagnóstico o desconectarte."
            ble.devices.isNotEmpty() -> "Comprueba el nombre antes de conectar."
            ble.phase == BlePhase.IDLE || ble.phase == BlePhase.DENIED -> rationale
            else -> ble.message
        }, center = true)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    if (ble.connected) {
        Panel {
            Heading(ble.device?.name ?: "Batería")
            Sub(ble.device?.id.orEmpty())
            if (ble.phase == BlePhase.DIAGNOSTIC) Primary("Ver diagnóstico") { exit(Page.DIAG) }
            else Primary("Ver resumen") { exit(Page.HOME) }
            TextButton({ session.disconnect(); exit(null) }, Modifier.fillMaxWidth()) { Text("Desconectar") }
        }
    } else {
        ble.devices.forEach { device ->
            Panel {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Heading(device.name)
                        Sub(device.id)
                        Sub("${device.rssi} dBm" + if (saved?.id == device.id) " · Guardada" else "")
                    }
                    Button({ session.connect(device) }, enabled = !working) { Text("Conectar") }
                }
            }
        }
        if (ble.phase == BlePhase.DENIED || ble.phase == BlePhase.DISABLED) {
            Primary("Abrir ajustes") {
                if (ble.phase == BlePhase.DENIED) model.settings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
                else model.settings(Settings.ACTION_BLUETOOTH_SETTINGS, false)
            }
        }
        if (ble.phase == BlePhase.UNSUPPORTED) {
            Primary("Volver al panel") { exit(Page.HOME) }
        } else if (busy) {
            TextButton({ if (ble.phase == BlePhase.SCANNING) session.cancelScan() else session.disconnect() },
                Modifier.fillMaxWidth()) { Text("Cancelar") }
        } else {
            Primary(if (ble.phase == BlePhase.IDLE) "Iniciar búsqueda" else "Buscar de nuevo", !working) {
                if (model.transport.unavailable() == BlePhase.DENIED) permission.launch(blePermissions())
                else session.scan()
            }
            if (saved != null && model.transport.unavailable() == null && ble.devices.none { it.id == saved.id })
                TextButton({ session.connect(saved) }, Modifier.fillMaxWidth(), enabled = !working) {
                    Text("Reconectar a ${saved.name}")
                }
        }
    }
    Sub("Solo lectura · Solar Master no modifica la batería.", Modifier.fillMaxWidth(), center = true)
}
