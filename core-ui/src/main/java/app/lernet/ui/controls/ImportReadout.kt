package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.config.parse.ImportInspection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun inspectImport(raw: String): ImportInspection? = key(raw) {
    produceState<ImportInspection?>(null) {
        if (raw.isNotBlank()) {
            delay(180)
            this.value = withContext(Dispatchers.Default) { ImportInspection.read(raw) }
        }
    }.value
}

@Composable
fun ImportReadout(inspection: ImportInspection?, value: String, enabled: Boolean, change: (String) -> Unit) {
    var beforeRemoval by remember { mutableStateOf<Pair<String, String>?>(null) }
    val undo = beforeRemoval?.takeIf { it.second == value }
    LaunchedEffect(value) { if (undo == null) beforeRemoval = null }
    if (inspection == null && undo == null) return
    Column(Modifier.fillMaxWidth().phosphorDisplay().padding(11.dp).testTag("import_readout"),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (inspection != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val ink = if (inspection.warning) LightGuide.warning else LightGuide.phosphor
                InstrumentLamp(ink)
                Text(inspection.kind, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = ink,
                    style = MaterialTheme.typography.titleSmall)
            }
            Text(inspection.detail, color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
            if (inspection.repeated > 0) InstrumentAuxKey({
                val clean = ImportInspection.withoutRepeatedLinks(value)
                beforeRemoval = value to clean
                change(clean)
            }, Modifier.fillMaxWidth().testTag("import_unique"), enabled = enabled) { Text("Убрать точные повторы") }
        }
        if (undo != null) InstrumentAuxKey({
            beforeRemoval = null
            change(undo.first)
        }, Modifier.fillMaxWidth().testTag("import_undo_unique"), enabled = enabled) { Text("Вернуть повторы") }
    }
}
