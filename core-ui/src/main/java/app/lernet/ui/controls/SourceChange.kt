package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun SourceChange(current: String?, next: String) {
    Column(Modifier.fillMaxWidth().testTag("source_change"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (current != null) ChangeCassette("Сейчас", current, LightGuide.muted)
        ChangeCassette("После смены", next, LightGuide.accent)
    }
}

@Composable
private fun ChangeCassette(label: String, name: String, tone: androidx.compose.ui.graphics.Color) {
    Row(Modifier.fillMaxWidth().instrumentPlate(true).padding(7.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        InstrumentLamp(tone)
        Column(Modifier.weight(1f)
            .background(Brush.verticalGradient(listOf(LightGuide.paper, LightGuide.paperShade)), InstrumentShapes.extraSmall)
            .border(1.dp, LightGuide.metal, InstrumentShapes.extraSmall).padding(horizontal = 10.dp, vertical = 5.dp)) {
            Text(label, color = LightGuide.paperInk, style = MaterialTheme.typography.labelSmall)
            Text(name, color = LightGuide.paperInk, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
        }
    }
}
