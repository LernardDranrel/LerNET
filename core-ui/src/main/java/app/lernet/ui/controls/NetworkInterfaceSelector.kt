package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.NetworkTable
import app.lernet.engine.net.observation.ObservedAdapter

private fun ObservedAdapter.caption() = name.ifBlank { description.ifBlank { "Интерфейс №$index" } }
private fun ObservedAdapter.details() = listOfNotNull(
    if (up) "Подключён" else "Не подключён",
    if (virtual) "виртуальный" else null,
    if (index > 0) "№$index" else null,
    description.takeIf { it.isNotBlank() && it != caption() },
).joinToString(" · ")

/** Changes the scope of the readings only. Never binds sockets or changes the live network. */
@Composable
fun NetworkInterfaceSelector(snapshot: NetworkSnapshot, selectedId: String?, onSelect: (String?) -> Unit) {
    val automatic = remember(snapshot) { NetworkTable.preferredAdapter(snapshot) }
    if (snapshot.adapters.size < 2 && automatic != null || snapshot.adapters.isEmpty()) return
    val current = if (selectedId == null) automatic else snapshot.adapters.singleOrNull { it.id == selectedId }
    var opened by rememberSaveable(snapshot.id) { mutableStateOf(false) }
    InstrumentJackRow(
        current?.caption() ?: "Выбрать интерфейс",
        "Адреса, DNS и маршруты · VPN и радиосвязь по всему устройству",
        if (selectedId == null) "Авто · ${snapshot.adapters.size}" else "Выбран",
        { opened = true }, Modifier.testTag("network-interface")
    )
    if (opened) {
        var query by rememberSaveable(snapshot.id) { mutableStateOf("") }
        val choices = remember(snapshot, query) {
            val term = query.trim()
            snapshot.adapters.filter { a ->
                term.isEmpty() ||
                    a.caption().contains(term, true) ||
                    a.details().contains(term, true) ||
                    a.addresses.any { it.contains(term, true) } ||
                    a.dns.any { it.contains(term, true) }
            }
        }
        fun pick(id: String?) {
            onSelect(id)
            opened = false
        }
        InstrumentDialog({ opened = false }, title = { Text("Интерфейс в таблице") }, text = {
            DialogList(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    Text(
                        "Меняется только таблица этого снимка. Подключение останется прежним.",
                        style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                    )
                }
                if (snapshot.adapters.size > 4) {
                    item {
                        InstrumentSearch(
                            query,
                            { query = it },
                            "Имя, номер, IP или DNS",
                            Modifier.fillMaxWidth(),
                            inputModifier = Modifier.testTag("network-interface-search")
                        )
                    }
                }
                if (query.isBlank()) {
                    item {
                        InstrumentJackRow(
                            "Авто", automatic?.caption() ?: "Нет активных интерфейсов",
                            if (selectedId == null) "Выбрано" else "", { pick(null) },
                            Modifier.testTag("network-interface-auto").semantics { selected = selectedId == null }
                        )
                    }
                }
                itemsIndexed(choices) { index, adapter ->
                    PrintedDivider()
                    val chosen = selectedId == adapter.id
                    InstrumentJackRow(
                        adapter.caption(), adapter.details(), if (chosen) "Выбрано" else "",
                        { pick(adapter.id) }, Modifier.testTag("network-interface-choice-$index").semantics { selected = chosen }
                    )
                }
                if (choices.isEmpty()) item { Text("Совпадений нет", style = MaterialTheme.typography.bodySmall) }
            }
        }, confirmButton = { InstrumentKey({ opened = false }) { Text("К таблице") } })
    }
}
