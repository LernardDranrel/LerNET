package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp

@Composable
fun SourceChange(current: String?, next: String) {
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("source_change")) {
        val wide = maxWidth >= 405.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
        if (wide && current != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { ChangeCassette("Сейчас", current, LightGuide.muted) }
                Box(Modifier.weight(1f)) { ChangeCassette("После смены", next, LightGuide.accent) }
            }
        } else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (current != null) ChangeCassette("Сейчас", current, LightGuide.muted)
            ChangeCassette("После смены", next, LightGuide.accent)
        }
    }
}

@Composable
private fun ChangeCassette(label: String, name: String, tone: androidx.compose.ui.graphics.Color) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            InstrumentLamp(tone)
            Text(label, color = LightGuide.muted, style = MaterialTheme.typography.labelLarge)
        }
        BoxWithConstraints(Modifier.widthIn(max = 300.dp).fillMaxWidth()) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            val textSize = (maxWidth.value / 19f).coerceIn(14f, 19f).sp
            val labelWidth = with(density) { (maxWidth * .438f).toPx() }
            val natural = androidx.compose.ui.text.rememberTextMeasurer().measure(name,
                style = MaterialTheme.typography.titleSmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                    fontSize = textSize, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, fontWeight = FontWeight.Bold),
                softWrap = false).size.width
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CassetteFace("", name, "")
                if (natural > labelWidth) Text(name, color = LightGuide.ink)
            }
        }
    }
}
