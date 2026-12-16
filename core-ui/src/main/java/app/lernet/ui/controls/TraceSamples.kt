package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.lernet.ui.routes.RouteMapHop

@Composable
internal fun TraceSamplesKey(hop: RouteMapHop, pause: () -> Unit) {
    val groups = hop.measurements
    if (groups.isEmpty() || groups.size == 1 && groups.single().timesMs.size < 2) return
    var open by remember(hop) { mutableStateOf(false) }
    InstrumentAuxKey({
        pause()
        open = true
    }, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("trace_samples")) {
        Text(if (groups.size > 1) "Все адреса и замеры" else "Все замеры · ${groups.single().timesMs.size}")
    }
    if (open) TraceSamplesDialog(hop) { open = false }
}

@Composable
private fun TraceSamplesDialog(hop: RouteMapHop, close: () -> Unit) {
    InstrumentDialog(close, title = { Text("Узел ${hop.number} · замеры") }, text = {
        DialogList(Modifier.fillMaxWidth().heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            item {
                val note = if (hop.measurements.size > 1) " На карте показан первый адрес из строки." else ""
                Text(
                    "Время до узла и обратно, мс. Звёздочка означает, что ответа не было.$note",
                    style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                )
            }
            itemsIndexed(hop.measurements) { index, group ->
                Column(
                    Modifier.fillMaxWidth().phosphorDisplay().padding(11.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TraceTarget(
                        group.ip ?: "Адрес неизвестен", MaterialTheme.typography.bodyMedium, LightGuide.phosphor,
                        Modifier.testTag("trace_sample_ip_$index")
                    )
                    val times = group.timesMs.joinToString("  ·  ") { it?.replace('.', ',') ?: "*" }
                    Text(
                        times.ifEmpty { "Нет данных о времени" }, Modifier.testTag("trace_sample_values_$index"),
                        color = LightGuide.ink, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }, confirmButton = {
        InstrumentAuxKey(close, Modifier.testTag("trace_samples_close")) { Text("Назад") }
    })
}
