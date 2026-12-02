package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lernet.engine.net.observation.ReportContents

@Composable
fun ReportContentsDialog(close: () -> Unit, save: (ReportContents) -> Unit) {
    var findings by rememberSaveable { mutableStateOf(true) }
    var routes by rememberSaveable { mutableStateOf(true) }
    var connections by rememberSaveable { mutableStateOf(false) }
    InstrumentDialog(onDismissRequest = close, title = { Text("Состав отчёта") }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Интерфейсы, их настройки и время измерения входят в локальный файл.", style = MaterialTheme.typography.bodyMedium)
            ExportSwitch("Выводы с основаниями", findings) { findings = it }
            ExportSwitch("Системные маршруты", routes) { routes = it }
            ExportSwitch("Сведения о соединениях", connections) { connections = it }
        }
    }, dismissButton = { InstrumentKey(close) { Text("Отмена") } },
        confirmButton = { InstrumentCommand({ save(ReportContents(findings, routes, connections)) }) { Text("Сохранить в файл") } })
}

@Composable
private fun ExportSwitch(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, Modifier.weight(1f))
        InstrumentSwitch(checked, null)
    }
}
