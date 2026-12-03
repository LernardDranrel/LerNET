package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The power socket, status glass and cassette are mounted on one immovable faceplate. */
@Composable
fun ConnectionConsole(status: String, hint: String?, signal: Color, modifier: Modifier = Modifier,
    power: @Composable (Dp) -> Unit, source: (@Composable () -> Unit)? = null) {
    BoxWithConstraints(modifier.fillMaxWidth().testTag("home_center").instrumentPlate(fasteners = true)) {
        val windowPixels = LocalWindowInfo.current.containerSize.width
        val viewportWidth = if (windowPixels > 0) with(LocalDensity.current) { windowPixels.toDp() } else maxWidth
        val compact = viewportWidth <= 760.dp
        val readoutWidth = if (compact) 310.dp else 358.dp
        val powerDiameter = if (compact) 133.dp else (viewportWidth * .15f).coerceIn(123.dp, 179.dp)
        Column(Modifier.fillMaxWidth().padding(horizontal = if (compact) 8.dp else 12.dp)
            .padding(top = if (compact) 10.dp else 14.dp, bottom = if (compact) 13.dp else 17.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(Modifier.fillMaxWidth().testTag("console_socket"), contentAlignment = Alignment.Center) {
                SocketVents(Modifier.matchParentSize())
                power(powerDiameter)
            }
            Column(Modifier.widthIn(max = readoutWidth).fillMaxWidth().heightIn(min = 82.dp)
                .instrumentGlass().padding(horizontal = 12.dp, vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(status, Modifier.testTag("home_state"), color = signal, style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                if (!hint.isNullOrBlank()) Text(hint, color = LightGuide.muted, style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center)
            }
            if (source != null) Box(Modifier.widthIn(max = readoutWidth).fillMaxWidth()) { source() }
        }
    }
}
