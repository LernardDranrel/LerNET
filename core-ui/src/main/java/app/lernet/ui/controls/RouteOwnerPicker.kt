package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.config.model.DisplayNames

data class RouteOwnerChoice(
    val id: String,
    val name: String,
    val folder: Boolean = false,
    val routingOwner: String = id,
    val editable: Boolean = true,
)

/** Only the folder owns the effective rules of its members. Find it by any member name. */
class RouteOwnerDirectory(choices: List<RouteOwnerChoice>) {
    val searchable = choices.size > 6
    private val byId = choices.associateBy { it.id }
    private val members = choices.filter { it.routingOwner != it.id }.groupBy { it.routingOwner }
    private val labels = DisplayNames.siblings(
        choices, { owner -> owner.folder to owner.routingOwner.takeUnless { it == owner.id } },
        RouteOwnerChoice::id, RouteOwnerChoice::name,
    )
    val primary = choices.filter { it.folder && it.editable } +
        choices.filter { !it.folder && it.id == it.routingOwner && it.editable }

    operator fun get(id: String) = byId[id]
    fun name(owner: RouteOwnerChoice) = labels[owner.id] ?: owner.name
    fun label(owner: RouteOwnerChoice) = (if (owner.folder) "Папка · " else "Конфиг · ") + name(owner)
    fun sources() = primary.map { it.id to label(it) }

    data class Row(val owner: RouteOwnerChoice, val detail: String, val personal: Boolean = false)

    fun matches(query: String, personalIn: String? = null): List<Row> {
        val needle = query.trim()
        if (personalIn != null) {
            val group = byId[personalIn]?.takeIf { it.folder } ?: return emptyList()
            return members[personalIn].orEmpty().filter { it.editable && name(it).contains(needle, true) }
                .map { Row(it, "Сейчас действуют правила «${name(group)}»") }
        }
        return primary.mapNotNull { owner ->
            val children = members[owner.id].orEmpty()
            val found = if (needle.isEmpty() || name(owner).contains(needle, true)) {
                emptyList()
            } else {
                children.filter { name(it).contains(needle, true) }.ifEmpty { return@mapNotNull null }
            }
            val detail = when {
                !owner.folder -> "Конфиг"
                found.isNotEmpty() -> "В папке · " + found.take(2).joinToString(", ", transform = ::name) +
                    if (found.size > 2) " и ещё ${found.size - 2}" else ""
                children.isEmpty() -> "Пустая папка"
                else -> "Папка · кассет ${children.size}"
            }
            Row(owner, detail, children.any { it.editable })
        }
    }
}

@Composable
fun RouteOwnerPicker(
    directory: RouteOwnerDirectory,
    current: String,
    select: (String) -> Unit,
    close: () -> Unit,
    allowPersonal: Boolean = false
) {
    var search by rememberSaveable(current) { mutableStateOf("") }
    var folder by rememberSaveable(current) { mutableStateOf<String?>(null) }
    var within by rememberSaveable(current) { mutableStateOf("") }
    val inside = folder?.takeIf { allowPersonal && directory[it]?.folder == true }
    val query = if (inside == null) search else within
    val matches = remember(directory, query, inside) { directory.matches(query, inside) }
    val list = rememberLazyListState()
    LaunchedEffect(query, inside) { list.scrollToItem(0) }
    val back: () -> Unit = { if (inside == null) close() else folder = null }
    InstrumentDialog(
        back, title = { Text(if (inside == null) "Чьи правила открыть?" else "Личные правила") },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (inside != null || directory.searchable || query.isNotEmpty()) {
                    InstrumentSearch(
                        query, { if (inside == null) search = it else within = it },
                        if (inside == null) "Папка или кассета" else "Кассета в папке", Modifier.fillMaxWidth(),
                        inputModifier = Modifier.testTag("routes_owner_search")
                    )
                }
                DialogList(
                    Modifier.fillMaxWidth().weight(1f, fill = false).testTag("routes_owner_list"),
                    state = list, verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (matches.isEmpty()) {
                        item {
                            Text(if (query.isBlank()) "Нет доступных схем" else "Совпадений нет", color = LightGuide.muted)
                        }
                    }
                    items(matches, key = { it.owner.id }) { row ->
                        val entry = row.owner
                        val chosen = entry.id == current
                        Row(
                            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            InstrumentKey(
                                { select(entry.id) },
                                Modifier.weight(1f).heightIn(min = 46.dp)
                                    .testTag("routes_owner:${entry.id}").semantics { selected = chosen }
                            ) {
                                Column(Modifier.fillMaxWidth()) {
                                    Text(directory.name(entry), style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        (if (chosen) "Открыто · " else "") + row.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (chosen) LightGuide.accent else LightGuide.muted
                                    )
                                }
                            }
                            if (allowPersonal && row.personal) {
                                InstrumentAuxKey(
                                    {
                                        within = ""
                                        folder = entry.id
                                    },
                                    Modifier.heightIn(min = 46.dp).widthIn(max = 108.dp)
                                        .testTag("routes_personal:${entry.id}")
                                ) {
                                    Text("Личные правила")
                                }
                            }
                        }
                    }
                }
            }
        }, confirmButton = { InstrumentCommand(back, Modifier.testTag("routes_owner_back")) { Text("Назад") } }
    )
}
