package solar.preview

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*

val DayColors = lightColorScheme(
    primary = Color(0xff105fbd), onPrimary = Color.White, primaryContainer = Color(0xffe7f0fc),
    onPrimaryContainer = Color(0xff103974), secondary = Color(0xff506476), tertiary = Color(0xff007466),
    secondaryContainer = Color(0xffdaebff), onSecondaryContainer = Color(0xff103974),
    surfaceContainerHighest = Color(0xffdce5eb), outline = Color(0xff657d90),
    background = Color(0xfff6f9fa), surface = Color.White, onSurface = Color(0xff122736),
    onBackground = Color(0xff122736), onSurfaceVariant = Color(0xff506476), outlineVariant = Color(0xffdce5eb),
    surfaceVariant = Color(0xffedf3f8), surfaceContainerLow = Color.White, surfaceContainerHigh = Color.White
)
val NightColors = darkColorScheme(
    primary = Color(0xff7bc7ff), onPrimary = Color(0xff092840), primaryContainer = Color(0xff173449),
    onPrimaryContainer = Color(0xffd0ebff), secondary = Color(0xffa3b7c6), tertiary = Color(0xff55e5bc),
    secondaryContainer = Color(0xff22455c), onSecondaryContainer = Color(0xffd0ebff),
    surfaceContainerHighest = Color(0xff314958), outline = Color(0xff8da9bd),
    background = Color(0xff09141e), surface = Color(0xff12232f), onSurface = Color(0xfff3f8fc),
    onBackground = Color(0xfff3f8fc), onSurfaceVariant = Color(0xffb2c6d5), outlineVariant = Color(0xff314958),
    surfaceVariant = Color(0xff203642), surfaceContainerLow = Color(0xff12232f), surfaceContainerHigh = Color(0xff183140)
)

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
internal fun Heading(text: String, large: Boolean = false) {
    Text(text, Modifier.semantics { heading() }, fontWeight = FontWeight.Bold,
        style = if (large) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleMedium)
}

@Composable
internal fun Sub(text: String, modifier: Modifier = Modifier, center: Boolean = false) {
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
        textAlign = if (center) TextAlign.Center else TextAlign.Start)
}

@Composable
internal fun Primary(text: String, enabled: Boolean = true, action: () -> Unit) {
    Button(action, Modifier.fillMaxWidth().heightIn(min = 54.dp), enabled, shape = RoundedCornerShape(14.dp)) {
        Text(text, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, fontSize = 16.sp)
    }
}

@Composable
internal fun BatteryArt() {
    Image(painterResource(R.drawable.battery), null,
        Modifier.fillMaxWidth().heightIn(max = 204.dp).aspectRatio(330f / 218f))
}

@Composable
internal fun Brand() {
    val ink = MaterialTheme.colorScheme.onSurface
    val orange = Color(0xffff8120)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(Modifier.size(32.dp)) {
            val u = size.width / 32f
            fun line(x: Int, y: Int, a: Int, b: Int, c: Color = orange) {
                drawLine(c, Offset(x*u, y*u), Offset(a*u, b*u), 2.8f*u, StrokeCap.Round)
            }
            drawArc(orange, 180f, 180f, true, Offset(8*u,9*u), Size(16*u,16*u))
            line(16,2,16,5); line(6,6,8,8); line(24,8,26,6); line(2,15,5,15); line(27,15,30,15)
            line(3,21,29,21,ink); line(8,26,24,26,ink)
        }
        Text("Solar Master", fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.65).sp)
    }
}

@Composable
internal fun Metrics(vararg values: Pair<String, String>) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth.value < values.size * 90f * LocalDensity.current.fontScale) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                values.forEach { (label, value) -> ChartLine(label, value) }
            }
        } else {
            Row(Modifier.height(IntrinsicSize.Min)) {
                values.forEachIndexed { i, (label, value) ->
                    if (i > 0) VerticalDivider()
                    Column(Modifier.weight(1f).semantics(mergeDescendants = true) {},
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Sub(label, center = true)
                        Text(value, textAlign = TextAlign.Center, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                    }
                }
            }
        }
    }
}
