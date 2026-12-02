package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.engine.compile.DnsDraft
import app.lernet.engine.compile.DnsServerDraft

@Composable
fun DnsServersEditor(rows: List<DnsServerDraft>, set: (List<DnsServerDraft>) -> Unit) {
    var deleting by remember { mutableStateOf<Int?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        rows.forEachIndexed { order, server ->
            key(server.index) {
                fun replace(next: DnsServerDraft) { set(rows.map { if (it.index == server.index) next else it }) }
                var menu by remember { mutableStateOf(false) }
                InstrumentPlate {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(server.tag.ifBlank { "Сервер ${order + 1}" }, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Box {
                            InstrumentKey({ menu = true }) { Text(server.type.uppercase()) }
                            InstrumentMenu(menu, { menu = false }) {
                                (listOf("udp", "tcp", "tls", "https", "quic", "h3", "local") + server.type).distinct().forEach { type ->
                                    InstrumentMenuItem({ Text(type.uppercase()) }, { menu = false; replace(server.copy(type = type)) })
                                }
                            }
                        }
                    }
                    if (DnsDraft.needsAddress(server)) {
                        NetworkHostField("Адрес DNS", server.server, { replace(server.copy(server = it)) })
                        val defaultPort = when (server.type) { "https", "h3" -> 443; "tls", "quic" -> 853; else -> 53 }
                        InstrumentNumberField("Порт DNS", server.port, { replace(server.copy(port = it)) }, 1..65535,
                            hint = "По умолчанию · $defaultPort", initial = defaultPort,
                            error = "Допустимый порт от 1 до 65535".takeIf { server.port.isNotEmpty() && server.port.toIntOrNull() !in 1..65535 })
                    }
                    if (server.referenced) Text("Используется другим резолвером или правилом DNS", style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                    else if (rows.size > 1) InstrumentAuxKey({ deleting = server.index }) { Text("Убрать сервер") }
                }
            }
        }
        InstrumentKey({ set(DnsDraft.add(rows)) }, Modifier.fillMaxWidth().testTag("dns_add_server")) { Text("Добавить DNS-сервер") }
    }
    rows.firstOrNull { it.index == deleting }?.let { row ->
        InstrumentDialog({ deleting = null }, title = { Text("Убрать DNS-сервер?") },
            text = { Text(row.tag.ifBlank { row.server }) },
            dismissButton = { InstrumentKey({ deleting = null }) { Text("Отмена") } },
            confirmButton = { InstrumentCommand({ set(rows.filterNot { it.index == row.index }); deleting = null }) { Text("Убрать") } })
    }
}
