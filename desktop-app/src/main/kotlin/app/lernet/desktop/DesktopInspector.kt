package app.lernet.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lernet.ui.controls.InspectorReading
import app.lernet.ui.controls.SessionInspector

/** The center always gets the remaining width. On smaller windows the same inspector is opened on demand. */
@Composable
internal fun DesktopInspector(
    title: String, readings: List<InspectorReading>, onReport: () -> Unit, expanded: Boolean, close: () -> Unit,
    docked: Boolean,
) {
    if (docked) SessionInspector(title, readings, onReport, Modifier.width(228.dp))
    else if (expanded) AlertDialog(onDismissRequest = close, text = {
        Box(Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
            SessionInspector(title, readings, { close(); onReport() }, Modifier.fillMaxWidth())
        }
    }, confirmButton = { TextButton(close) { Text("Закрыть") } })
}
