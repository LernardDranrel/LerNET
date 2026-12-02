package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

data class InspectorReading(val label: String, val value: String, val tone: Color = LightGuide.muted)

@Composable
fun InstrumentLamp(tone: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(9.dp)) {
        drawCircle(LightGuide.well)
        drawCircle(Brush.radialGradient(listOf(tone, tone.copy(alpha = .45f))), size.minDimension * .34f)
    }
}

/** Details scroll inside the panel. Its heading and report action retain their positions. */
@Composable
fun SessionInspector(
    title: String, readings: List<InspectorReading>, onReport: () -> Unit, modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxHeight().instrumentRail().padding(14.dp).testTag("session_inspector"),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = LightGuide.ink)
        HorizontalDivider(color = LightGuide.rim)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            readings.forEach { reading ->
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    InstrumentLamp(reading.tone, Modifier.padding(top = 5.dp))
                    Column {
                        Text(reading.label, style = MaterialTheme.typography.labelLarge, color = LightGuide.ink)
                        Text(reading.value, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                    }
                }
            }
        }
        LightGuideKey("Открыть отчёт сети", onReport, Modifier.fillMaxWidth())
    }
}
