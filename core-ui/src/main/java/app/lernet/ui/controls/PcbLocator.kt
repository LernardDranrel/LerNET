package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.routing.RouteBoardLayout

/** The loupe moves the camera only on confirmation. The address never identifies a routing target. */
data class PcbAddress(
    val bounds: Rect,
    val rule: String? = null,
    val input: Boolean = false,
    val focus: Rect? = null,
)

class PcbDirectory(
    val panels: Map<String, PcbRulePanel>,
    val parents: Map<String, String?>,
    val outputs: List<String>,
    val input: String = "Весь трафик",
)

private data class Entry(
    val key: String,
    val title: String,
    val location: String,
    val address: PcbAddress,
    val lane: PcbBranchKey? = null,
    val rows: List<PcbConditionRow> = emptyList(),
) {
    fun condition(query: String): PcbConditionRow? = rows.firstOrNull {
        it.label.contains(query, true) || it.value.contains(query, true)
    }

    fun matches(query: String) = title.contains(query, true) || condition(query) != null
}

/** Keep the matched address intact instead of attaching part of the previous address. */
private fun PcbConditionRow.preview(query: String): String {
    val hit = value.indexOf(query, ignoreCase = true)
    val part = if (hit >= 0 && query.isNotEmpty()) {
        val first = value.lastIndexOf('\n', hit - 1) + 1
        val last = value.indexOf('\n', hit + query.length).takeIf { it >= 0 } ?: value.length
        if (last - first <= 255) return value.substring(first, last)
        (hit - 25).coerceAtLeast(first)
    } else {
        0
    }
    val start = if (part > 0 && value.getOrNull(part)?.isLowSurrogate() == true) part - 1 else part
    val lineEnd = value.indexOf('\n', start).takeIf { it >= 0 } ?: value.length
    val stop = (start + 90).coerceAtMost(lineEnd)
    val end = if (value.getOrNull(stop)?.isLowSurrogate() == true) stop - 1 else stop
    return (if (start > 0) "…" else "") + value.substring(start, end) + (if (end < value.length) "…" else "")
}

private fun PcbDirectory.entries(layout: RouteBoardLayout, branches: List<PcbBranchKey>): List<Entry> = buildList {
    add(Entry("input", input, "Вход", PcbAddress(layout.input.pcbRect(), input = true)))
    val lanes = branches.associateBy { it.id }
    var number = 0
    layout.rules.forEach { (id, part) ->
        val panel = panels[id] ?: return@forEach
        val lane = lanes[layout.ruleLanes[id]] ?: return@forEach
        val header = id == lane.id
        if (header) number = 0
        number++
        val location = buildList {
            add(if (lane.rank == "—") "Иначе" else "Ветка " + lane.rank.padStart(2, '0'))
            if (!header) {
                add("№$number")
                val parent = parents[id]
                if (parent != lane.id) add(lane.title)
                panels[parent]?.let { add(it.title) }
            }
        }.joinToString("  ›  ")
        add(Entry("rule:$id", panel.title, location, PcbAddress(part.pcbRect(), id), lane, panel.readout.rows))
    }
    layout.outputs.forEachIndexed { index, part ->
        val title = outputs.getOrNull(index) ?: return@forEachIndexed
        add(Entry("output:$index", title, "Выход " + (index + 1), PcbAddress(part.pcbRect())))
    }
}

@Composable
fun PcbLocatorKey(open: () -> Unit) {
    InstrumentIconKey(open, Modifier.size(44.dp).testTag("pcb-locate")) {
        KeyIcon(KeyGlyph.Locate, description = "Найти на плате")
    }
}

/** Full-size equivalents for scaled parts, even when the entire board fits on a few pixels. */
@Composable
fun PcbLocatorDialog(
    layout: RouteBoardLayout,
    branches: List<PcbBranchKey>,
    directory: PcbDirectory,
    onPart: (PcbAddress) -> Unit,
    onFit: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    // Queries can include a private network name or host. Keep them out of saved instance state.
    var raw by remember { mutableStateOf("") }
    val query = raw.trim()
    val entries = remember(layout, branches, directory.panels, directory.parents, directory.outputs, directory.input) {
        directory.entries(layout, branches)
    }
    val matches = remember(entries, query) { if (query.isBlank()) entries else entries.filter { it.matches(query) } }
    val list = rememberLazyListState()
    LaunchedEffect(query, entries) { list.scrollToItem(0) }
    val decision = rememberDialogDecision(entries)
    val back = decision.once(onDismiss)
    val findLine = rememberPcbSearchLine()
    fun confirm(): Boolean = raw.trim() == query && decision.close()

    fun locate(entry: Entry) {
        if (!confirm()) return
        val address = entry.address
        val panel = address.rule?.let(directory.panels::get)
        val focus = if (panel != null && query.isNotEmpty() && !entry.title.contains(query, true)) {
            findLine(panel, address.bounds, query)
        } else {
            null
        }
        onDismiss()
        onPart(address.copy(focus = focus))
    }
    InstrumentDialog(back, title = { Text("Найти на плате") }, text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            InstrumentSearch(
                raw, { raw = it }, "Название или условие", Modifier.fillMaxWidth(),
                inputModifier = Modifier.testTag("pcb-find").onPreviewKeyEvent { event ->
                    val only = matches.singleOrNull()
                    if (event.type == KeyEventType.KeyDown && only != null && event.key in listOf(Key.Enter, Key.NumPadEnter)) {
                        locate(only)
                        true
                    } else {
                        false
                    }
                }
            )
            DialogList(
                Modifier.fillMaxWidth().weight(1f, fill = false).testTag("pcb-directory"), state = list,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (matches.isEmpty()) item { Text("На этой плате совпадений нет", Modifier.padding(8.dp)) }
                items(matches, key = { it.key }) { entry ->
                    val lane = entry.lane
                    val row = entry.condition(query) ?: entry.rows.firstOrNull()
                    Row(
                        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        InstrumentKey(
                            { locate(entry) },
                            Modifier.weight(1f).heightIn(min = 48.dp)
                                .testTag("pcb-locate:" + entry.key)
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(entry.location, style = MaterialTheme.typography.labelSmall, color = LightGuide.phosphor)
                                Text(entry.title, style = MaterialTheme.typography.bodyMedium)
                                if (row != null) {
                                    Text(
                                        listOf(row.label, row.preview(query)).filter(String::isNotBlank).joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                                    )
                                }
                            }
                        }
                        if (lane != null && (lane.id == entry.address.rule || query.isNotBlank())) {
                            InstrumentIconKey(
                                {
                                    if (confirm()) {
                                        onDismiss()
                                        onFit(lane.id)
                                    }
                                },
                                Modifier.size(48.dp)
                                    .testTag("pcb-locate-fit:" + entry.address.rule).semantics {
                                        contentDescription = "Вписать ветку «${lane.title}»"
                                    }
                            ) { KeyIcon(KeyGlyph.FitView) }
                        }
                    }
                }
            }
        }
    }, confirmButton = { InstrumentCommand(back, Modifier.testTag("pcb-locate-back")) { Text("Назад") } })
}
