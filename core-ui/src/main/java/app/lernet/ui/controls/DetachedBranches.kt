package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.routing.RouteTree

/** One review for both editors. Keeping a fork preserves the fallback and all nested levels. */
@Composable
fun RouteOutcomeDialog(
    name: String,
    destination: String,
    children: Int,
    channel: String,
    dismiss: () -> Unit,
    accept: (keepBranch: Boolean) -> Unit,
) {
    var keep by remember(name, children, channel, destination) { mutableStateOf(children > 0) }
    InstrumentDialog(
        onDismissRequest = dismiss, title = { Text("Сменить действие?") },
        scroll = rememberScrollState(), text = {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    name, Modifier.fillMaxWidth().paperStock().padding(horizontal = 13.dp, vertical = 7.dp),
                    color = LightGuide.paperInk, style = MaterialTheme.typography.titleMedium
                )
                Text("Новое действие · $destination")
                if (channel.isNotBlank()) Text("Правило перестанет направлять трафик в канал «$channel».")
                if (children > 0) {
                    Text("Вложенных правил вместе с «Иначе» · $children", color = LightGuide.muted)
                    InstrumentCheckLine("Сохранить прежнюю ветку", keep, modifier = Modifier.testTag("route_keep_branch")) { keep = it }
                    Text(
                        if (keep) {
                            "Ветка целиком перейдёт в «Вне схемы». Её можно будет вернуть."
                        } else {
                            "Все вложенные правила и их расположение будут удалены из черновика."
                        },
                        style = MaterialTheme.typography.bodySmall, color = if (keep) LightGuide.muted else LightGuide.problem
                    )
                }
            }
        },
        confirmButton = {
            InstrumentCommand({ accept(keep) }, Modifier.testTag("route_loss_accept")) {
                Text(if (children > 0 && !keep) "Сменить и удалить" else "Сменить")
            }
        }, dismissButton = { InstrumentAuxKey(dismiss, Modifier.testTag("route_loss_stay")) { Text("Отмена") } },
    )
}

/** A detached subtree is saved and transferable. Placement is an explicit choice of level. */
@Composable
fun DetachedBranches(
    rows: List<RouteParent>,
    currentParent: String?,
    outcome: (String) -> String,
    attach: (id: String, to: String?, replace: String?) -> Unit,
    edit: (String) -> Unit,
    remove: (String) -> Unit,
    close: () -> Unit,
) {
    val waiting = remember(rows) { rows.filter { it.above == RouteTree.ORPHAN }.sortedBy { it.rank } }
    val children = remember(rows) { rows.groupingBy { it.above }.eachCount() }
    var selected by remember(rows) { mutableStateOf<String?>(null) }
    val moving = waiting.firstOrNull { it.id == selected }
    val list = rememberLazyListState()
    var raw by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(raw) { if (list.firstVisibleItemIndex != 0 || list.firstVisibleItemScrollOffset != 0) list.scrollToItem(0) }
    if (moving != null) {
        ReturnBranch(rows, moving, currentParent, outcome, attach, BranchEdits(edit, remove)) { selected = null }
        return
    }
    val choices = remember(waiting, raw) {
        val part = raw.trim()
        waiting.filter { row ->
            part.isEmpty() || row.caption.contains(part, true) ||
                row.conditions.blocks.any { block -> block.displayValues().any { it.contains(part, true) } }
        }
    }
    InstrumentDialog(close, title = { Text("Вне схемы · " + waiting.size) }, text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (waiting.size > 4 || raw.isNotEmpty()) {
                InstrumentSearch(
                    raw, { raw = it }, "Название или условие", Modifier.fillMaxWidth(),
                    inputModifier = Modifier.testTag("detached_find")
                )
            }
            DialogList(
                Modifier.fillMaxWidth().weight(1f, fill = false).testTag("detached_list"), state = list,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item {
                    Text(
                        "Через эти ветки трафик не идёт. Они сохраняются вместе со схемой.", style = MaterialTheme.typography.bodySmall,
                        color = LightGuide.muted
                    )
                }
                if (choices.isEmpty()) item { Text(if (waiting.isEmpty()) "Все ветки в схеме" else "Совпадений нет") }
                items(choices, key = { it.id }) { row ->
                    InstrumentKey(
                        { selected = row.id },
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .testTag("detached:" + row.id)
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(row.caption)
                            val count = children[row.id] ?: 0
                            Text(
                                if (count > 0) "Следующий уровень · $count" else outcome(row.id),
                                style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                            )
                        }
                    }
                }
            }
        }
    }, confirmButton = { InstrumentCommand(close, Modifier.testTag("detached_close")) { Text("Закрыть") } })
}

@Composable
private fun ReturnBranch(
    rows: List<RouteParent>,
    moving: RouteParent,
    currentParent: String?,
    outcome: (String) -> String,
    attach: (String, String?, String?) -> Unit,
    edits: BranchEdits,
    back: () -> Unit,
) {
    val attached = remember(rows) { RouteTree.keepAttached(rows, RouteParent::id, RouteParent::above) }
    val fallbacks = remember(attached) { attached.filter { it.otherwise }.associateBy { it.above } }
    val places = remember(rows, moving) {
        if (moving.otherwise) rows.map { it.copy(available = it.id in fallbacks) } else rows
    }
    val directory = remember(places, moving) { RouteParents(places, moving.id) }
    var target by rememberSaveable(moving.id) {
        mutableStateOf(
            currentParent?.takeIf { id ->
                directory.choices.any { it.rule.id == id }
            }
        )
    }
    val eligible = target == null || directory.choices.any { it.rule.id == target }
    val displaced = if (moving.otherwise) fallbacks[target] else null
    val count = remember(rows, moving) {
        RouteTree.descendants(rows, moving.id, RouteParent::id, RouteParent::above).size
    }
    InstrumentDialog(
        back, title = { Text("Вернуть в схему") }, scroll = rememberScrollState(), text = {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text(moving.caption, style = MaterialTheme.typography.titleMedium)
                Text(if (count > 0) "Вложенных правил · $count" else outcome(moving.id), color = LightGuide.muted)
                RouteParentPicker(moving.id, target, directory.path(target), true, { places }) { target = it }
                val explanation = when {
                    !eligible -> "Место изменилось. Выберите родителя заново."
                    displaced != null ->
                        "Прежнее «Иначе» со всеми вложенными правилами перейдёт в раздел «Вне схемы». Сейчас выбрано «" +
                            outcome(displaced.id) + "»."
                    !moving.enabled -> "Эта ветка останется выключенной."
                    moving.otherwise -> "Эта ветка сработает, если другие правила не подошли."
                    else -> "Ветка встанет после остальных условий, перед «Иначе»."
                }
                Text(
                    explanation, Modifier.testTag("detached_detail"), style = MaterialTheme.typography.bodyMedium,
                    color = if (!eligible || displaced != null) LightGuide.warning else LightGuide.muted
                )
                InstrumentAuxKey({ edits.edit(moving.id) }, Modifier.fillMaxWidth().testTag("detached_edit")) {
                    Text("Изменить правило")
                }
                InstrumentAuxKey({ edits.remove(moving.id) }, Modifier.fillMaxWidth().testTag("detached_delete")) {
                    Text("Удалить ветку", color = LightGuide.problem)
                }
            }
        }, dismissButton = { InstrumentAuxKey(back, Modifier.testTag("detached_back")) { Text("Назад") } },
        confirmButton = {
            InstrumentCommand(
                { attach(moving.id, target, displaced?.id) },
                Modifier.testTag("detached_place"), enabled = eligible
            ) {
                Text(if (displaced == null) "Вернуть" else "Заменить «Иначе»")
            }
        }
    )
}

private class BranchEdits(val edit: (String) -> Unit, val remove: (String) -> Unit)
