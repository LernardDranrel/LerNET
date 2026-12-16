package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.routing.RouteTree
import app.lernet.routing.RuleConditions

/** On-demand directory. The numbers identify siblings with the same caption, never a storage key. */
data class RouteParent(
    val id: String,
    val above: String?,
    val rank: Int,
    val caption: String,
    val otherwise: Boolean,
    val conditions: RuleConditions,
    val available: Boolean = true,
    val enabled: Boolean = true,
)

class RouteParents(entries: List<RouteParent>, moving: String) {
    class Place(val rule: RouteParent, val path: String, val number: String, val tokens: List<String>) {
        fun matches(query: String) = query.isEmpty() ||
            rule.caption.contains(query, true) ||
            path.contains(query, true) ||
            number.contains(query) ||
            tokens.any { it.contains(query, true) }
    }

    private val byId = entries.associateBy { it.id }

    fun path(parent: String?): String {
        val seen = hashSetOf<String>()
        val parts = mutableListOf<String>()
        var current = parent
        while (current != null && seen.add(current) && parts.size < RouteTree.MAX_DEPTH) {
            val item = byId[current] ?: break
            parts += item.caption
            current = item.above
        }
        parts += when (current) {
            null -> "Корень схемы"
            RouteTree.ORPHAN -> "Вне схемы"
            else -> "Неизвестный родитель"
        }
        return parts.asReversed().joinToString("  ›  ")
    }

    val choices: List<Place> by lazy {
        buildList {
            val children = entries.sortedWith(compareBy<RouteParent> { it.otherwise }.thenBy { it.rank }.thenBy { it.id })
                .groupBy { it.above }
            val movingTree = RouteTree.descendants(entries, moving, RouteParent::id, RouteParent::above) + moving
            val depths = mutableMapOf(moving to 1)
            var height = 1
            val pending = ArrayDeque<String>().apply { add(moving) }
            while (pending.isNotEmpty()) {
                val id = pending.removeFirst()
                val depth = depths.getValue(id)
                height = maxOf(height, depth)
                for (child in children[id].orEmpty()) {
                    if (child.id in depths) continue
                    depths[child.id] = depth + 1
                    pending.addLast(child.id)
                }
            }
            val seen = hashSetOf<String>()
            fun walk(above: String?, prefix: String, depth: Int) {
                if (depth + height > RouteTree.MAX_DEPTH) return
                children[above].orEmpty().forEachIndexed { index, rule ->
                    if (!seen.add(rule.id) || rule.id in movingTree) return@forEachIndexed
                    val number = prefix + (index + 1)
                    if (rule.available) {
                        val tokens = rule.conditions.blocks.flatMap { it.displayValues() }
                        add(Place(rule, path(above), number, tokens))
                    }
                    walk(rule.id, "$number.", depth + 1)
                }
            }
            walk(null, "", 1)
        }
    }
}

@Composable
fun RouteParentPicker(
    id: String,
    selectedId: String?,
    path: String,
    editable: Boolean,
    catalog: () -> List<RouteParent>,
    select: (String?) -> Unit,
) {
    var open by rememberSaveable(id) { mutableStateOf(false) }
    // A selected destination must remain distinguishable after the picker is closed.
    val detail = remember(id, selectedId, path) {
        parentDetail(selectedId, catalog)
    }
    if (!editable) {
        Text(
            "Родитель · $path" + detail?.let { "\n" + it }.orEmpty(),
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted,
        )
        return
    }
    InstrumentKey({ open = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("route_parent")) {
        Column(Modifier.weight(1f)) {
            Text("Родитель", color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
            Text(path, style = MaterialTheme.typography.bodyMedium)
            if (detail != null) {
                Text(
                    detail, Modifier.testTag("route_parent_detail"),
                    style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                )
            }
        }
        KeyIcon(KeyGlyph.Search, description = "Переместить правило")
    }
    if (!open) return
    ParentDialog(id, selectedId, catalog, select) { open = false }
}

/** A reused name denotes the same separate VPN connection for every referring rule. */
@Composable
fun NamedConnectionField(name: String, change: (String) -> Unit, names: List<String>) {
    var open by remember { mutableStateOf(false) }
    val existing = remember(names) { names.map { it.trim() }.filter(String::isNotBlank).distinct().sorted() }
    val error = "Введите название или выберите существующее соединение"
    InstrumentField(
        name,
        change,
        Modifier.fillMaxWidth().testTag("route_channel_name"),
        input = FieldInput(singleLine = true),
        content = FieldContent(label = { Text("Название отдельного соединения") }),
        feedback = FieldFeedback(
            isError = name.isBlank(),
            validationMessage = error,
            supportingText = {
                Text(
                    when {
                        name.isBlank() -> error
                        name.trim() in existing -> "Правила с таким именем используют общее соединение."
                        else -> "Новое имя создаст ещё одно соединение с тем же сервером."
                    }
                )
            },
        ),
    )
    if (existing.isEmpty()) return
    InstrumentAuxKey({ open = true }, Modifier.fillMaxWidth().testTag("route_channel_existing")) {
        Text("Выбрать существующее · " + existing.size)
    }
    if (!open) return
    var raw by remember { mutableStateOf("") }
    val choices = remember(existing, raw) { existing.filter { it.contains(raw.trim(), true) } }
    val list = rememberLazyListState()
    LaunchedEffect(raw) { list.scrollToItem(0) }
    InstrumentDialog({ open = false }, title = { Text("Отдельное соединение") }, text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            if (existing.size > 4) {
                InstrumentSearch(
                    raw, { raw = it }, "Название", Modifier.fillMaxWidth(),
                    inputModifier = Modifier.testTag("route_channel_search")
                )
            }
            DialogList(
                Modifier.fillMaxWidth().weight(1f, fill = false), state = list,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (choices.isEmpty()) item { Text("Совпадений нет", color = LightGuide.muted) }
                items(choices) { option ->
                    InstrumentKey(
                        {
                            open = false
                            change(option)
                        },
                        Modifier.fillMaxWidth()
                            .testTag("route_channel_option").semantics { selected = option == name.trim() }
                    ) { Text(option) }
                }
            }
        }
    }, confirmButton = {
        InstrumentCommand({ open = false }, Modifier.testTag("route_channel_back")) { Text("Назад") }
    })
}

private fun parentDetail(selectedId: String?, catalog: () -> List<RouteParent>): String? {
    if (selectedId == null || selectedId == RouteTree.ORPHAN) return null
    val rows = catalog()
    val row = rows.firstOrNull { it.id == selectedId } ?: return null
    val duplicate = rows.any { it.id != row.id && it.caption.equals(row.caption, true) }
    return buildList {
        if (duplicate) {
            val peers = rows.filter { it.above == row.above }
                .sortedWith(compareBy<RouteParent> { it.otherwise }.thenBy { it.rank }.thenBy { it.id })
            val rank = peers.indexOfFirst { it.id == row.id } + 1
            add("№" + rank)
            row.conditions.blocks.firstNotNullOfOrNull { it.displayValues().firstOrNull() }
                ?.takeIf { it != row.caption }?.let(::add)
        }
        if (!row.enabled) add("Правило выключено")
    }.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

@Composable
private fun ParentDialog(
    id: String,
    selectedId: String?,
    catalog: () -> List<RouteParent>,
    select: (String?) -> Unit,
    close: () -> Unit,
) {
    val directory = remember(id) { RouteParents(catalog(), id) }
    var raw by remember { mutableStateOf("") }
    val query = raw.trim()
    val choices = remember(directory, query) { directory.choices.filter { it.matches(query) } }
    val root = "Корень схемы".contains(query, true)
    val list = rememberLazyListState()
    LaunchedEffect(query) { list.scrollToItem(0) }
    fun pick(key: String?) {
        close()
        if (key != selectedId) select(key)
    }
    InstrumentDialog(close, title = { Text("Куда вложить правило?") }, text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            InstrumentSearch(
                raw, { raw = it }, "Название, номер или условие", Modifier.fillMaxWidth(),
                inputModifier = Modifier.testTag("route_parent_search")
            )
            DialogList(
                Modifier.fillMaxWidth().weight(1f, fill = false).testTag("route_parent_list"), state = list,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (root) {
                    item {
                        InstrumentKey(
                            { pick(null) },
                            Modifier.fillMaxWidth().testTag("route_parent_top")
                                .semantics { selected = selectedId == null }
                        ) {
                            Text(if (selectedId == null) "Корень схемы · здесь" else "Корень схемы")
                        }
                    }
                }
                if (!root && choices.isEmpty()) {
                    item {
                        Text("Нет подходящих правил", Modifier.padding(8.dp), color = LightGuide.muted)
                    }
                }
                items(choices, key = { it.rule.id }) { place ->
                    ParentPlace(place, selectedId, query, ::pick)
                }
            }
        }
    }, confirmButton = { InstrumentCommand(close, Modifier.testTag("route_parent_back")) { Text("Назад") } })
}

@Composable
private fun ParentPlace(place: RouteParents.Place, selectedId: String?, query: String, pick: (String?) -> Unit) {
    val rule = place.rule
    val active = rule.id == selectedId
    InstrumentKey(
        { pick(rule.id) },
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .testTag("route_parent:" + rule.id).semantics { selected = active }
    ) {
        Column(Modifier.fillMaxWidth()) {
            Text(place.number + " · " + rule.caption, style = MaterialTheme.typography.titleSmall)
            Text(
                (if (active) "Здесь · " else "") + place.path, style = MaterialTheme.typography.bodySmall,
                color = if (active) LightGuide.accent else LightGuide.muted
            )
            val token = place.tokens.firstOrNull { it.contains(query, true) } ?: place.tokens.firstOrNull()
            if (token != null && token != rule.caption) Text(token, style = MaterialTheme.typography.bodySmall)
            if (!rule.enabled) {
                Text(
                    "Правило выключено",
                    color = LightGuide.warning,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}
