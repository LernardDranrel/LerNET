package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.engine.compile.ProfileExitChoice
import app.lernet.engine.compile.ProfileOutbounds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Never changes a live connection. A choice only moves the editor to another exit in this draft. */
@Composable
fun ProfileExitChooser(
    exits: ProfileOutbounds?,
    server: String,
    port: String,
    enabled: Boolean,
    subscription: Boolean,
    choose: (String) -> Unit,
) {
    if (exits == null || !exits.multiple) return
    var open by remember(exits) { mutableStateOf(false) }
    val current = remember(exits, server, port) { exits.reading(server, port) }
    val changed = exits.initial.outboundId != current.id
    InstrumentPlate {
        InstrumentJackRow(
            "Выход ${current.number} из ${exits.originals.size} · ${current.protocol}",
            current.address, "Выбрать", { open = true }, Modifier.testTag("profile_exit_picker"), enabled
        )
        if (changed || subscription) {
            Text(
                if (changed) {
                    "После сохранения этот выход будет выбран для следующего подключения."
                } else {
                    "Можно выбрать выход для этого устройства. Содержимое подписки сохранится."
                },
                style = MaterialTheme.typography.bodySmall, color = if (changed) LightGuide.accent else LightGuide.muted,
            )
        }
    }
    if (!open || !enabled) return
    ExitSelection(exits, current, changed, close = { open = false }) { row ->
        if (open) {
            open = false
            if (row.id != current.id) choose(row.id)
        }
    }
}

@Composable
private fun ExitSelection(
    exits: ProfileOutbounds,
    current: ProfileExitChoice,
    changed: Boolean,
    close: () -> Unit,
    select: (ProfileExitChoice) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val choices = exitChoices(exits, current)
    val visible = remember(choices, query) {
        val normalized = query.trim()
        choices.orEmpty().let { rows -> if (normalized.isEmpty()) rows else rows.filter { it.matches(normalized) } }
    }
    val list = rememberLazyListState()
    LaunchedEffect(visible, current.id) {
        if (visible.isNotEmpty()) {
            list.scrollToItem(
                if (query.isBlank()) {
                    visible.indexOfFirst { it.id == current.id }.coerceAtLeast(0)
                } else {
                    0
                }
            )
        }
    }
    InstrumentDialog(close, title = { Text("Выход кассеты") }, text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            if (exits.originals.size > 6) {
                InstrumentSearch(
                    query, { query = it }, "Адрес, порт или протокол",
                    Modifier.fillMaxWidth(), wellHeight = 46.dp, inputModifier = Modifier.testTag("profile_exit_search")
                )
            }
            DialogList(
                Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 440.dp)
                    .testTag("profile_exits").selectableGroup(),
                state = list,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (visible.isEmpty()) {
                    item {
                        Text(if (choices == null) "Читаем список…" else "Совпадений нет", color = LightGuide.muted)
                    }
                }
                items(visible, key = { it.id }) { row ->
                    val selected = row.id == current.id
                    ExitKey(row, selected, changed && row.id == exits.initial.outboundId, row.id in exits.changedIds) { select(row) }
                }
            }
        }
    }, confirmButton = { InstrumentAuxKey(close, Modifier.testTag("profile_exit_close")) { Text("Назад") } })
}

@Composable
private fun exitChoices(exits: ProfileOutbounds, current: ProfileExitChoice): List<ProfileExitChoice>? {
    val choices by produceState<List<ProfileExitChoice>?>(null, exits, current) {
        value = if (exits.originals.size < 36) {
            exits.list(current)
        } else {
            withContext(Dispatchers.Default) { exits.list(current) }
        }
    }
    return choices
}

@Composable
private fun ExitKey(row: ProfileExitChoice, selected: Boolean, initial: Boolean, edited: Boolean, pick: () -> Unit) {
    InstrumentChoice(selected, pick, {
        Column(Modifier.fillMaxWidth()) {
            Text(row.title, style = MaterialTheme.typography.titleSmall)
            Text(row.address, style = MaterialTheme.typography.bodyMedium)
            val marks = listOfNotNull(
                "Выбран".takeIf { selected },
                "В библиотеке".takeIf { initial },
                "Есть правки".takeIf { edited },
            )
            if (marks.isNotEmpty()) Text(marks.joinToString(" · "), style = MaterialTheme.typography.labelMedium)
        }
    }, Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("profile_exit_${row.number}"))
}
