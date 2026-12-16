package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** Unlit terminals describe an empty lane. Their labels never claim a measurement. */
@Composable
fun EmptySignalPanel(
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: (() -> Unit)? = null,
    media: Boolean = false
) {
    InstrumentPlate(modifier, fasteners = true) {
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(Modifier.size(50.dp).phosphorDisplay(), contentAlignment = Alignment.Center) {
                if (media) {
                    LibraryMediaGlyph(folder = true)
                } else {
                    KeyIcon(KeyGlyph.Pulse, Modifier.size(26.dp), tint = LightGuide.accent)
                }
            }
            Text(title, Modifier.weight(1f), color = LightGuide.ink, style = MaterialTheme.typography.titleMedium)
        }
        Canvas(Modifier.fillMaxWidth().height(13.dp)) {
            val px = 1.dp.toPx()
            val wire = Color(0xffaf865c)
            val a = Offset(px * 5, center.y)
            val b = Offset(size.width - 5 * px, center.y)
            val lane = Offset(size.width * .72f, center.y)
            val end = Offset((lane.x + 14 * px).coerceAtMost(b.x), center.y)
            drawLine(wire, a, lane, px)
            drawLine(wire, end, b, px)
            listOf(a, lane, end, b).forEach {
                drawCircle(LightGuide.well, 4f * px, it)
                drawCircle(wire, 3f * px, it, style = Stroke(1.25f * px))
            }
        }
        Text(description, color = LightGuide.muted, style = MaterialTheme.typography.bodyMedium)
        if (action != null && onAction != null) {
            InstrumentKey(onAction, Modifier.fillMaxWidth().testTag("empty_action")) { Text(action) }
        }
    }
}
