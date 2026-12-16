package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.lernet.engine.net.observation.ReportContents

private const val CONNECTIONS_HINT = "Могут быть видны приложения, службы, их соединения и системные события."

private val contentSaver = listSaver<ReportContents, Boolean>(
    save = { listOf(it.findings, it.routes, it.connections, it.comparison, it.recording, it.log) },
    restore = { if (it.size == 6) ReportContents(it[0], it[1], it[2], it[3], it[4], it[5]) else null }
)

@Composable
fun ReportContentsDialog(
    close: () -> Unit,
    hasBaseline: Boolean = false,
    hasRecording: Boolean = false,
    offerLog: Boolean = false,
    save: (ReportContents) -> Unit
) {
    val scope = Triple(hasBaseline, hasRecording, offerLog)
    val decision = rememberDialogDecision(scope)
    val cancel = decision.once(close)
    var selected by rememberSaveable(scope, stateSaver = contentSaver) { mutableStateOf(ReportContents()) }
    val shown = selected
    InstrumentDialog(
        onDismissRequest = cancel, title = { Text("Состав отчёта") }, scroll = rememberScrollState(), text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Файл включает время снимка и настройки интерфейсов. В нём могут быть видны имена сетей и IP-адреса.",
                    style = MaterialTheme.typography.bodyMedium
                )
                if (hasBaseline) ExportSwitch("Первый снимок и разница", shown.comparison) { selected = selected.copy(comparison = it) }
                ExportSwitch("Выводы с основаниями", shown.findings) { selected = selected.copy(findings = it) }
                ExportSwitch("Системные маршруты", shown.routes) { selected = selected.withRoutes(it) }
                ExportSwitch("Сведения о соединениях", shown.connections) { selected = selected.withConnections(it) }
                Text(
                    CONNECTIONS_HINT,
                    style = MaterialTheme.typography.bodySmall, color = if (shown.connections) LightGuide.warning else LightGuide.muted
                )
                if (shown.connections && hasRecording) {
                    ExportSwitch("События короткой записи", shown.recording) {
                        selected = selected.copy(recording = it && selected.connections)
                    }
                }
                if (shown.connections && offerLog) {
                    if (shown.routes) {
                        ExportSwitch("Журнал LerNET · до 400 строк", shown.log) {
                            selected = selected.copy(log = it && selected.routes && selected.connections)
                        }
                    } else {
                        Text(
                            "В журнале LerNET встречаются маршруты. Чтобы добавить его, включите «Системные маршруты».",
                            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                        )
                    }
                }
            }
        }, dismissButton = { InstrumentKey(cancel) { Text("Отмена") } },
        confirmButton = {
            key(shown) {
                InstrumentCommand({
                    if (selected === shown && decision.close()) save(shown)
                }) { Text("Сохранить в файл") }
            }
        }
    )
}

@Composable
private fun ExportSwitch(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    InstrumentToggleRow(checked, change) {
        Text(label, Modifier.weight(1f))
    }
}
