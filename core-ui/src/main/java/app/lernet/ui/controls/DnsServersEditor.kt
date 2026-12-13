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
    val primary = remember(rows) { DnsDraft.primary(rows) }
    val tagCounts = remember(rows) { rows.groupingBy { it.tag }.eachCount() }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        if (rows.size > 1) Text("Основной сервер получает запросы, для которых в профиле нет отдельного правила DNS.",
            color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
        rows.forEachIndexed { order, server ->
            key(server.index) {
                fun replace(next: DnsServerDraft) { set(rows.map { if (it.index == server.index) next else it }) }
                var menu by remember { mutableStateOf(false) }
                InstrumentPlate {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(server.tag.ifBlank { "Сервер ${order + 1}" }, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Box {
                            InstrumentKey({ menu = true }, Modifier.testTag("dns_type_" + server.index)) { Text(server.type.uppercase() + "  ▾") }
                            InstrumentMenu(menu, { menu = false }) {
                                (listOf("udp", "tcp", "tls", "https", "quic", "h3", "local") + server.type).distinct().forEach { type ->
                                    InstrumentMenuItem({ Text(when (type) {
                                        "local" -> "Системный · LOCAL"
                                        "udp", "tcp", "https", "h3", "tls", "quic" ->
                                            type.uppercase() + " · порт " + DnsDraft.defaultPort(type)
                                        else -> type.uppercase()
                                    }) }, { menu = false; replace(server.copy(type = type)) })
                                }
                            }
                        }
                    }
                    if (rows.size > 1 && server.tag.isNotBlank() && tagCounts[server.tag] == 1) {
                        val chosen = primary?.index == server.index
                        InstrumentChoice(chosen, { set(DnsDraft.select(rows, server.index)) },
                            { Text(if (chosen) "Основной DNS" else "Сделать основным") },
                            modifier = Modifier.testTag("dns_primary_" + server.index))
                    }
                    if (DnsDraft.needsAddress(server)) {
                        NetworkHostField("Адрес DNS", server.server, { replace(server.copy(server = it)) })
                        val defaultPort = DnsDraft.defaultPort(server.type)
                        InstrumentNumberField("Порт DNS", server.port, { replace(server.copy(port = it)) }, 1..65535,
                            hint = "По умолчанию · $defaultPort", initial = defaultPort, blankUsesDefault = true,
                            error = "Допустимый порт от 1 до 65535".takeIf { server.port.isNotEmpty() && server.port.toIntOrNull() !in 1..65535 })
                        if (server.port.isNotBlank()) InstrumentAuxKey({ replace(server.copy(port = "")) },
                            Modifier.fillMaxWidth().testTag("dns_inherit_" + server.index)) {
                            Text("Брать порт из протокола · " + defaultPort)
                        }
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
            text = {
                val next = DnsDraft.primary(rows.filterNot { it.index == row.index })
                Text(row.tag.ifBlank { row.server } + if (primary?.index == row.index && next != null)
                    "\nОсновным станет " + next.tag else "")
            },
            dismissButton = { InstrumentKey({ deleting = null }) { Text("Отмена") } },
            confirmButton = { InstrumentCommand({ set(rows.filterNot { it.index == row.index }); deleting = null }) { Text("Убрать") } })
    }
}
