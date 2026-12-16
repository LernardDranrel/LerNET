package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.config.net.AppTraffic
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.ObservationIpConsent
import app.lernet.ui.controls.ReportContentsDialog
import app.lernet.ui.controls.rememberDialogDecision

internal class ReportDialogs {
    var export by mutableStateOf(false)
    var trace by mutableStateOf(false)
    var probe by mutableStateOf<AppTraffic.Binding?>(null)
}

@Composable
internal fun ReportDecisions(
    report: DesktopReport,
    actions: DesktopReportActions,
    address: DesktopAddressReading,
    trace: DesktopTraceReading,
    dialogs: ReportDialogs,
) {
    if (dialogs.export && !report.busy && !report.exporting) {
        ReportContentsDialog(
            { dialogs.export = false },
            report.previous != null && report.previous !== report.comparisonSnapshot,
            hasRecording = report.snapshot?.sources?.any { it.id == "trace-events" } == true,
            offerLog = true,
        ) {
            dialogs.export = false
            actions.onExport(it)
        }
    }
    dialogs.probe?.let { ObservationIpConsent(it, { dialogs.probe = null }, address.onProbe) }
    if (dialogs.trace && !trace.traceRunning) ConfirmTrace(trace.onStartTrace) { dialogs.trace = false }
}

@Composable
private fun ConfirmTrace(onStartTrace: () -> Unit, close: () -> Unit) {
    val decision = rememberDialogDecision(Unit)
    val cancel = decision.once { close() }
    InstrumentDialog(
        onDismissRequest = cancel, title = { Text("Разобрать сбой") },
        scroll = rememberScrollState(), text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("45 секунд · до 32 МБ", style = MaterialTheme.typography.titleMedium, color = observationMint)
                Text("После старта повторите действие, которое дало сбой. Остановить запись можно в любом разделе анализа сети.")
                Text("В файл на компьютере попадут системные события TCP/IP и адреса соединений всех программ.")
                Text(
                    "VPN останется в текущем состоянии. Содержимое пакетов и расшифровка HTTPS для этой записи не запрашиваются.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            InstrumentCommand(
                decision.once {
                    close()
                    onStartTrace()
                }
            ) { Text("Начать запись") }
        },
        dismissButton = { InstrumentAuxKey(cancel) { Text("Отмена") } }
    )
}

@Composable
internal fun TraceProgress(trace: DesktopTraceReading) {
    val stoppingTrace = trace.stoppingTrace
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            trace.traceSummary, Modifier.weight(1f).testTag("network-trace-active"),
            color = Color(0xFF80DEBE), style = MaterialTheme.typography.labelLarge, maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        InstrumentKey(trace.onStopTrace, Modifier.testTag("network-trace-stop"), enabled = !stoppingTrace) {
            Text(if (stoppingTrace) "Останавливаем…" else "Остановить")
        }
    }
}
