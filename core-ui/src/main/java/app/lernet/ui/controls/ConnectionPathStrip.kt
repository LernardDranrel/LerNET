package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun ConnectionPathStrip(
    network: String, scheme: String, exit: String,
    openNetwork: (() -> Unit)?, openScheme: (() -> Unit)?, openExit: (() -> Unit)?,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().instrumentPlate().padding(5.dp).testTag("connection_path_strip")) {
        val compact = maxWidth < 515.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PathContact("Сеть", network, KeyGlyph.Signal, "home_source_network", compact, openNetwork, Modifier.weight(.94f))
            CircuitLead(compact)
            PathContact("Правила", scheme, KeyGlyph.Branch, "home_source_rules", compact, openScheme, Modifier.weight(1.02f))
            CircuitLead(compact)
            PathContact("Выход", exit, KeyGlyph.Eject, "home_source_exit", compact, openExit, Modifier.weight(1f))
        }
    }
}

@Composable
private fun PathContact(
    legend: String, value: String, icon: KeyGlyph, tag: String, compact: Boolean, action: (() -> Unit)?, modifier: Modifier,
) {
    val cell = modifier.heightIn(min = if (compact) 52.dp else 55.dp).clip(InstrumentShapes.small).testTag(tag)
        .then(if (action == null) Modifier else Modifier.clickable(role = Role.Button, onClick = action))
        .padding(4.dp)
    if (compact) {
        Column(cell, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            KeyIcon(icon, Modifier.size(15.dp), tint = LightGuide.accent)
            Text(legend, style = MaterialTheme.typography.labelSmall, color = LightGuide.muted, maxLines = 1)
            if (value.isNotBlank()) Text(value, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                overflow = TextOverflow.Ellipsis, color = LightGuide.ink)
        }
    } else Row(cell, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.size(29.dp).phosphorDisplay(), contentAlignment = Alignment.Center) {
            KeyIcon(icon, Modifier.size(17.dp), tint = LightGuide.accent)
        }
        Column {
            Text(legend, style = MaterialTheme.typography.labelSmall, color = LightGuide.muted, maxLines = 1)
            if (value.isNotBlank()) Text(value, style = MaterialTheme.typography.labelLarge, color = LightGuide.ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun CircuitLead(compact: Boolean) {
    Canvas(Modifier.size(if (compact) 9.dp else 36.dp, 10.dp)) {
        val rim = 1.dp.toPx()
        val left = Offset(2.dp.toPx(), center.y)
        val right = Offset(size.width - 2.dp.toPx(), center.y)
        drawLine(LightGuide.rim, left, right, rim)
        drawCircle(LightGuide.well, 2.dp.toPx(), left)
        drawCircle(LightGuide.well, 2.dp.toPx(), right)
        drawCircle(LightGuide.accent, rim, left)
        drawCircle(LightGuide.accent, rim, right)
    }
}
