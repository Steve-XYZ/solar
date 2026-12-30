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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*

import java.time.*
import kotlin.math.*

@Composable
internal fun Home(model: SolarModel, snap: Snapshot, power: () -> Unit, open: (Page) -> Unit) {
    val r = snap.r
    if (r == null) {
        if (snap.ble.connected) {
            Heading("Resumen", true)
            Panel {
                if (snap.ble.phase == BlePhase.CONNECTED && LocalTabVisible.current) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(snap.ble.message)
                TextButton({ open(Page.DIAG) }) { Text("Ver diagnóstico") }
            }
        } else {
            Spacer(Modifier.height(8.dp))
            BatteryArt()
            Text("Conecta tu batería", Modifier.fillMaxWidth().semantics { heading() },
                style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)
            Text("Cierra otros monitores de la batería. Activa Bluetooth y acércate a tu MUST LP16-24300.",
                Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.secondary, textAlign = TextAlign.Center)
            Primary("Buscar batería") { open(Page.CONNECT) }
            TextButton({ open(Page.STORAGE) }, Modifier.fillMaxWidth()) { Text("Importar historial") }
            Sub("El historial y los ajustes se guardan aquí. La instalación anterior se conserva por separado.", center = true)
        }
        return
    }
    val recent by model.power.collectAsStateWithLifecycle()
    val usual by model.usual.collectAsStateWithLifecycle()
    val reserve by model.reserve.collectAsStateWithLifecycle()
    val watts = if (snap.live) recent.mapNotNull { it.watts } else emptyList()
    val forecast = estimate(r, reserve, watts, usual)
    val charging = snap.mode == "Cargando"
    val color = if (!snap.live) MaterialTheme.colorScheme.secondary else if (charging) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
    var detail by rememberSaveable { mutableStateOf(false) }

    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
        Heading("Resumen", true)
        val age = (snap.now - r.time) / 1000
        Sub(if (!snap.live) snap.status else if (age > 0) "Hace $age s" else "Ahora")
    }
    if (!snap.live && snap.ble.phase == BlePhase.CONNECTED && snap.ble.reading == null) {
        Sub(snap.ble.message)
    }
    val alerts by model.alerts.collectAsStateWithLifecycle()
    val notices = snap.notices(alerts.mapNotNull { it.watts })
    if (notices.isNotEmpty()) Panel {
        notices.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
    }
    Gauge(r, snap.mode, forecast.usable.takeIf { snap.live }, color)
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Column(Modifier.weight(1f).clickable(onClickLabel = "Abrir Energía", onClick = power),
            horizontalAlignment = Alignment.CenterHorizontally) {
            val label = when (chargeIndex(r.amps)) {
                1 -> "Potencia de entrada"
                2 -> "Potencia de salida"
                else -> "Potencia"
            }
            Sub("$label ›", center = true)
            Text(fmt(r.watts?.let { abs(it) }, 0, " W"), color = color,
                fontWeight = FontWeight.Bold, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            if (watts.size > 1) Canvas(Modifier.fillMaxWidth(.84f).height(30.dp)) {
                val low = watts.min()
                val span = max(1.0, watts.max() - low)
                val path = Path()
                watts.forEachIndexed { i, w ->
                    val x = i * size.width / watts.lastIndex
                    val y = size.height * (.9f - .8f * ((w - low) / span).toFloat())
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, color, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
            }
        }
        VerticalDivider()
        Column(Modifier.weight(1f).clickable(onClickLabel = "Ver supuestos de la estimación") { detail = !detail },
            horizontalAlignment = Alignment.CenterHorizontally) {
            Sub(if (charging) "Hasta el 100 % ⌄" else "Autonomía ⌄", center = true)
            Text(if (forecast.hours != null && forecast.hours < 1) fmt(forecast.hours * 60, 0, " min") else fmt(forecast.hours, 1, " h"), fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Sub(when {
                !snap.live -> "Sin datos en vivo"
                forecast.hours == null -> "Sin estimación"
                else -> forecast.range
            }, center = true)
        }
    }
    if (detail) Panel {
        Heading("Cómo se estima")
        Sub("Capacidad ${if (r.full == null) "nominal" else "del BMS"} · ${fmt((r.full ?: 300.0) * .0256, 2, " kWh")}. Reserva · $reserve %.")
        Sub(if (!snap.live) "Conecta la batería para calcular con lecturas recientes."
            else if (forecast.hours == null) "Se necesita potencia estable de al menos 10 W y un sentido de corriente definido."
            else if (charging) "Tiempo hasta el 100 % a la potencia media actual. El tramo final de carga puede tardar más."
            else "Tiempo hasta la reserva a la potencia media actual." +
                if (usual != null) " El consumo histórico de esta hora aporta un 20 % al cálculo." else "")
        forecast.spread?.let { Sub(if (it > .25) "Confianza baja · pocos datos o potencia variable" else "Confianza media · potencia estable") }
        TextButton({ open(Page.ENERGY) }) { Text("Abrir Energía y calculadora") }
    }
    HorizontalDivider()
    Metrics("Salud" to fmt(r.soh, 0, " %"), "Ciclos" to fmt(r.cycles?.toDouble()),
        "T. máxima" to fmt(snap.maximum, 1, " °C"))
    Panel(Modifier.clip(RoundedCornerShape(20.dp)).clickable { open(Page.CELLS) }) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
            Heading("Celdas")
            Sub("Diferencia ${fmt(r.delta, 0, " mV")}  ›")
        }
        if (r.cells.isNotEmpty()) Row(Modifier.fillMaxWidth().height(32.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.Bottom) {
            val mean = r.cells.average()
            r.cells.forEach {
                Box(Modifier.weight(1f).height((21 + (it - mean) * 850).coerceIn(4.0, 32.0).dp)
                    .background(color.copy(alpha = .85f), RoundedCornerShape(5.dp)))
            }
        }
        if (!snap.currentCells) Sub(r.cellsTime?.let { "Última lectura · " + stamp(it) } ?: "Sin fecha de lectura de celdas")
    }
    Metrics("Tensión" to fmt(r.volts, 2, " V"), "Corriente" to fmt(r.amps, 2, " A"),
        "Restante" to fmt(r.remaining, 1, " Ah"))
    DailyEnergy(model.store, r.device, r.time / 30_000)
}

@Composable
private fun DailyEnergy(store: Store, device: String, interval: Long) {
    // A saved reading can outlive the local day. Recheck at foreground/tab
    // entry and midnight without ticking or rebuilding the dashboard.
    fun startOfToday() = LocalDate.now().atStartOfDay(ZoneId.systemDefault())
    val owner = LocalLifecycleOwner.current
    val today by produceState(startOfToday(), owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val start = startOfToday()
                value = start
                val next = start.toLocalDate().plusDays(1).atStartOfDay(start.zone)
                delay((next.toInstant().toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(1))
            }
        }
    }
    val day by key(device, today) {
        produceState<EnergyPair?>(null, interval) {
            value = runCatching { store.hours(device, today.toInstant().toEpochMilli()).energy() }.getOrNull()
        }
    }
    Panel {
        Heading("Energía de hoy")
        Metrics("Carga" to kWhText(day?.inWh), "Descarga" to kWhText(day?.outWh))
        Sub("Solo se suman los intervalos registrados.")
    }
}

@Composable
private fun Gauge(r: Reading, mode: String, usable: Double?, color: Color) {
    val track = MaterialTheme.colorScheme.outlineVariant
    BoxWithConstraints(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, contentAlignment = Alignment.Center) {
        val d = minOf(260.dp, maxWidth - 20.dp)
        val compact = LocalDensity.current.fontScale > 1.2f || maxWidth < 270.dp
        if (!compact) Canvas(Modifier.size(d, d * .78f)) {
            val radius = size.width / 2
            val center = Offset(radius, radius)
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = .09f), color.copy(alpha = 0f)), center, radius),
                radius * .93f, center)
            for (i in 0..64) {
                val angle = Math.toRadians(146.0 + i * 248.0 / 64)
                val direction = Offset(cos(angle).toFloat(), sin(angle).toFloat())
                drawLine(if (i * 100 < (r.soc ?: 0.0) * 65) color else track,
                    center + direction * (radius * .82f), center + direction * radius, 4.dp.toPx(), StrokeCap.Round)
            }
            drawArc(track, 146f, 248f, false, Offset(.13f * size.width, .13f * size.width),
                Size(.74f * size.width, .74f * size.width), style = Stroke(1.dp.toPx()))
        }
        Column(Modifier.padding(top = if (compact) 0.dp else 42.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(mode, color = color, fontWeight = FontWeight.Bold)
            Text(fmt(r.soc, 0, " %"), fontSize = if (compact) 42.sp else 58.sp,
                lineHeight = if (compact) 50.sp else 70.sp, letterSpacing = (-2).sp, fontWeight = FontWeight.ExtraBold)
            if (usable != null) Sub(fmt(usable, 2, " kWh útiles"), center = true)
        }
        if (compact && r.soc != null) LinearProgressIndicator({ r.soc.toFloat() / 100 },
            Modifier.fillMaxWidth().align(Alignment.BottomCenter).offset(y = 6.dp))
    }
}
