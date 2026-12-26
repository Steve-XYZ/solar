package solar.preview

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun Calculator(
    reading: Reading?, reserve: Int, onReserveChange: (Int) -> Unit, dismiss: () -> Unit,
) {
    // Keep a scenario stable across new BLE readings and configuration changes.
    var charge by rememberSaveable { mutableIntStateOf(reading?.soc?.roundToInt()?.coerceIn(0, 100) ?: 80) }
    var source by rememberSaveable { mutableStateOf(reading?.takeIf { it.soc != null }?.time) }
    var adjusted by rememberSaveable { mutableStateOf(false) }
    var threshold by rememberSaveable(reserve) { mutableIntStateOf(reserve) }
    var capacity by rememberSaveable { mutableStateOf("7,68") }
    var load by rememberSaveable { mutableStateOf("500") }
    var ac by rememberSaveable { mutableStateOf(false) }
    var efficiency by rememberSaveable { mutableIntStateOf(92) }
    val scenario = Scenario(capacity, load, charge, threshold, ac, efficiency)
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Calcular autonomía", Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                TextButton(onClick = dismiss) { Text("Cerrar") }
            }
            ChartNote(when {
                adjusted -> "Simulación · Carga inicial ajustada manualmente."
                source != null -> "Simulación · Carga inicial del ${stamp(source!!)}. Ajustable."
                else -> "Simulación · Ajusta la carga inicial y el consumo."
            })
            Percent("Carga inicial", charge, change = { charge = it; adjusted = true; source = null })
            Percent("Reserva del monitor", threshold, change = { threshold = it },
                finished = { if (threshold != reserve) onReserveChange(threshold) })
            NumericField("Capacidad total (kWh)", capacity, scenario.kwh == null,
                "Introduce entre 0,1 y 100 kWh.") { capacity = it }
            NumericField("Potencia (W)", load, scenario.watts == null,
                "Introduce al menos 1 W.") { load = it }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                for ((watts, label) in listOf("100" to "100 W", "500" to "500 W", "1500" to "1,5 kW")) {
                    FilledTonalButton(onClick = { load = watts }, contentPadding = PaddingValues(horizontal = 14.dp)) {
                        Text(label)
                    }
                }
            }
            ChartToggle("Consumo en corriente alterna", ac) { ac = it }
            if (ac) Percent("Eficiencia del inversor", efficiency, min = 50, change = { efficiency = it })
            Text(scenario.hours?.let { "≈ " + fmt(it, 1, " h") } ?: "—",
                Modifier.testTag("autonomy").semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold)
            if (charge <= threshold) ChartNote("La carga inicial no supera la reserva.")
            ChartNote("A potencia constante, sin aportes externos. La reserva se guarda para la previsión. " +
                "Los demás ajustes solo afectan al cálculo.")
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun NumericField(label: String, value: String, invalid: Boolean, hint: String, edit: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = edit, singleLine = true, modifier = Modifier.fillMaxWidth(),
        label = { Text(label) }, isError = invalid,
        supportingText = if (invalid) ({ Text(hint) }) else null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
}

@Composable
private fun Percent(label: String, value: Int, min: Int = 0, change: (Int) -> Unit, finished: (() -> Unit)? = null) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f))
            Text("$value %", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Slider(
            value = value.toFloat(), valueRange = min.toFloat()..100f, steps = 99 - min,
            onValueChange = { change(it.roundToInt()) }, onValueChangeFinished = finished,
            modifier = Modifier.semantics { contentDescription = label; stateDescription = "$value %" },
        )
    }
}

@Composable
internal fun ChartToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, onCheckedChange = null)
    }
}
