package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** The power socket, status glass and cassette are mounted on one immovable faceplate. */
@Composable
fun ConnectionConsole(status: String, hint: String?, signal: Color, modifier: Modifier = Modifier,
    power: @Composable () -> Unit, source: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().testTag("home_center").instrumentPlate(fasteners = true)
        .padding(horizontal = 13.dp, vertical = 13.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Canvas(Modifier.matchParentSize()) {
                val length = (size.width*.055f).coerceAtMost(32.dp.toPx())
                if (size.width < 228.dp.toPx()) return@Canvas
                listOf(.17f, .83f).forEach { fraction ->
                    val x = size.width*fraction
                    for (i in -1..1) {
                        val y = center.y+i*4.dp.toPx()
                        drawLine(Color(0xff141e20), Offset(x-length,y),Offset(x+length,y),1.5.dp.toPx(),StrokeCap.Round)
                        drawLine(Color(0xff384346), Offset(x-length,y+1.dp.toPx()),Offset(x+length,y+1.dp.toPx()),.65.dp.toPx())
                    }
                }
            }
            power()
        }
        Column(Modifier.widthIn(max = 420.dp).fillMaxWidth().heightIn(min = 60.dp).instrumentGlass()
            .padding(horizontal = 10.dp, vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            Text(status, Modifier.testTag("home_state"), color = signal, style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            if (!hint.isNullOrBlank()) Text(hint, color = LightGuide.muted, style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center)
        }
        if (source != null) Box(Modifier.widthIn(max = 420.dp).fillMaxWidth()) { source() }
    }
}
