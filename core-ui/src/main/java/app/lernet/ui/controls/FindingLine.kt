package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lernet.engine.net.observation.FindingKind
import app.lernet.engine.net.observation.NetworkFinding

@Composable
internal fun FindingLine(finding: NetworkFinding, label: String, tint: Color, selected: Boolean, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(Modifier.size(24.dp)) {
            val r = size.minDimension * .34f
            val stroke = Stroke(1.4.dp.toPx())
            when (finding.kind) {
                FindingKind.FACT -> {
                    drawCircle(tint.copy(alpha = .18f), r)
                    drawCircle(tint, r, style = stroke)
                    drawCircle(tint, r * .32f)
                }
                FindingKind.POTENTIAL_CONFLICT -> {
                    val flag = Path().apply {
                        moveTo(center.x, center.y - r)
                        lineTo(center.x + r, center.y + r * .82f)
                        lineTo(center.x - r, center.y + r * .82f)
                        close()
                    }
                    drawPath(flag, tint, style = stroke)
                    drawLine(tint, center - Offset(0f, r * .32f), center + Offset(0f, r * .15f), 1.4.dp.toPx())
                    drawCircle(tint, .85.dp.toPx(), center + Offset(0f, r * .47f))
                }
                FindingKind.INSUFFICIENT_DATA -> {
                    val diamond = Path().apply {
                        moveTo(center.x, center.y - r)
                        lineTo(center.x + r, center.y)
                        lineTo(center.x, center.y + r)
                        lineTo(center.x - r, center.y)
                        close()
                    }
                    drawPath(diamond, tint, style = stroke)
                    drawLine(tint, center - Offset(r * .40f, 0f), center + Offset(r * .40f, 0f), 1.2.dp.toPx())
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(finding.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = LightGuide.paperInk)
            Text(label, style = MaterialTheme.typography.bodySmall, color = tint)
        }
        Canvas(Modifier.size(13.dp)) {
            val arrow = Path().apply {
                moveTo(size.width * .32f, size.height * .18f)
                lineTo(size.width * .66f, center.y)
                lineTo(size.width * .32f, size.height * .82f)
            }
            drawPath(arrow, if (selected) LightGuide.paperInk else tint, style = Stroke(1.5.dp.toPx()))
        }
    }
}
