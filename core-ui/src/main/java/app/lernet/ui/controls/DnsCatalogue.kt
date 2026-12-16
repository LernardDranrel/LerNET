package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.engine.compile.DnsDraft
import app.lernet.engine.compile.DnsServerDraft

internal fun DnsServerDraft.label(order: Int): String =
    tag.ifBlank { "Сервер ${order + 1}" }.let { if (it.length > 80) it.take(77) + "…" else it }

internal fun DnsServerDraft.summary(): String {
    group?.let { return "Группа DNS · " + it.members.size }
    val typeLabel = type.uppercase().take(24)
    if (!DnsDraft.needsAddress(this) || server.isEmpty()) return typeLabel
    val host = if (':' in server) "[$server]" else server
    return typeLabel + " · " + host.take(256) + ":" + port.ifEmpty { DnsDraft.defaultPort(type).toString() }
}

/** Only one full address panel for large lists. Changing the visible row never changes DNS priority. */
@Composable
internal fun DnsCatalogue(rows: List<DnsServerDraft>, selected: DnsServerDraft, show: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val index = rows.indexOfFirst { it.index == selected.index }
    val invalid = remember(rows) { rows.filterNot(DnsDraft::valid) }
    InstrumentPlate {
        InstrumentJackRow(
            "Сервер ${index + 1} из ${rows.size}", selected.summary(), "К списку", { open = true },
            Modifier.testTag("dns_catalogue")
        )
        if (invalid.isNotEmpty()) {
            val first = invalid.first()
            InstrumentJackRow(
                "Проверить · " + invalid.size, first.label(rows.indexOf(first)), "К полю",
                { show(first.index) }, Modifier.testTag("dns_invalid_first"), valueColor = LightGuide.problem
            )
        }
    }
    if (!open) return
    val close = { open = false }
    var query by remember { mutableStateOf("") }
    val matches = remember(query, rows) {
        val key = query.trim()
        rows.withIndex().filter { (i, row) ->
            key.isEmpty() || row.label(i).contains(key, true) || row.summary().contains(key, true)
        }
    }
    val list = key(query) { rememberLazyListState(if (query.isBlank()) index.coerceAtLeast(0) else 0) }
    InstrumentDialog(close, title = { Text("Серверы DNS") }, text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (rows.size > 6) {
                InstrumentSearch(
                    query, { query = it }, "Имя, адрес или протокол", Modifier.fillMaxWidth(),
                    wellHeight = 46.dp, inputModifier = Modifier.testTag("dns_search")
                )
            }
            DialogList(
                Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 440.dp)
                    .testTag("dns_servers"),
                state = list, verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (matches.isEmpty()) item { Text("Совпадений нет", color = LightGuide.muted) }
                items(matches, key = { it.value.index }) { (order, row) ->
                    val valid = DnsDraft.valid(row)
                    val value = when {
                        !valid -> "Проверить"
                        row.primary -> "Основной"
                        row.index == selected.index -> "Открыт"
                        else -> ""
                    }
                    InstrumentJackRow(
                        row.label(order), row.summary(), value, {
                            close()
                            show(row.index)
                        }, Modifier.testTag("dns_pick_" + row.index),
                        valueColor = if (valid) LightGuide.phosphor else LightGuide.problem
                    )
                }
            }
        }
    }, confirmButton = { InstrumentAuxKey(close, Modifier.testTag("dns_catalogue_close")) { Text("Назад") } })
}
