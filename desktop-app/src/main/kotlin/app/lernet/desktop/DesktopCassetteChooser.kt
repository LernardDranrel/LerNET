package app.lernet.desktop

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.ui.controls.*
import kotlinx.coroutines.launch

private data class CassetteChoice(val id: String, val title: String, val detail: String, val folder: Boolean,
    val nested: Boolean = false, val available: Boolean = true, val selected: Boolean = false) {
    val tag get() = (if (folder) "library_folder_" else "library_profile_") + id
    val disclosure get() = "library_expand_" + id
}

@Composable
internal fun DesktopCassetteChooser(saved: StoredState, probes: Map<String, ProbeResult>, shelf: DesktopShelfView,
                                   close: () -> Unit, select: (String) -> Unit, selectFolder: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    val grouped = remember(saved.profiles) { saved.profiles.groupBy { it.groupId } }
    var collapsed by remember {
        val currentFolder = saved.profiles.firstOrNull { it.id == saved.selectedProfileId && saved.selectedFolderId == null }?.groupId
        mutableStateOf(if (currentFolder == null) shelf.collapsed else shelf.collapsed - currentFolder)
    }
    val choices = remember(saved, grouped, probes, query, collapsed) {
        fun profile(item: StoredProfile) = CassetteChoice(item.id, item.name,
            configCheckLine(probes[item.id])?.compactText ?: item.selectedOutbound?.type?.uppercase().orEmpty(),
            false, nested = item.groupId != null, selected = saved.selectedFolderId == null && saved.selectedProfileId == item.id)
        buildList {
            saved.groups.forEach { group ->
                val members = grouped[group.id].orEmpty()
                val groupMatches = group.name.contains(query, ignoreCase = true)
                val visible = members.filter { groupMatches || it.name.contains(query, ignoreCase = true) }
                if (groupMatches || visible.isNotEmpty()) {
                    add(CassetteChoice(group.id, group.name, configCount(members.size),
                        true, available = members.isNotEmpty(), selected = saved.selectedFolderId == group.id))
                    if (group.id !in collapsed || query.isNotBlank()) visible.forEach { add(profile(it)) }
                }
            }
            grouped[null].orEmpty().filter { it.name.contains(query, true) }.forEach { add(profile(it)) }
        }
    }
    val stop = "cancel_cassette_selection"
    val search = "library_search"
    val order = buildList {
        add(stop)
        add(search)
        choices.forEach { choice ->
            if (choice.folder && choice.available && query.isBlank()) add(choice.disclosure)
            if (choice.available) add(choice.tag)
        }
    }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (choices.indexOfFirst { it.selected } - 1).coerceAtLeast(0))
    val scope = rememberCoroutineScope()
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    fun requester(tag: String) = requesters.getOrPut(tag) { FocusRequester() }
    var focused by remember { mutableStateOf(stop) }
    fun Modifier.inOrder(tag: String) = focusRequester(requester(tag)).onFocusChanged { if (it.hasFocus) focused = tag }
    LaunchedEffect(Unit) { withFrameNanos {}; requester(stop).requestFocus() }
    Column(Modifier.fillMaxSize().testTag("cassette_picker").onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) false
        else when(event.key) {
            Key.Escape -> { close(); true }
            Key.Tab -> {
                val next = order[Math.floorMod(order.indexOf(focused) + if (event.isShiftPressed) -1 else 1, order.size)]
                scope.launch {
                    val index = choices.indexOfFirst { next == it.tag || next == it.disclosure }
                    if (index >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == index }) list.scrollToItem(index)
                    withFrameNanos {}
                    requester(next).requestFocus()
                }
                true
            }
            else -> false
        }
    }.focusGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Выбор кассеты", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            InstrumentAuxKey(close, Modifier.inOrder(stop).testTag(stop)) { Text("Отмена") }
        }
        InstrumentSearch(query, { query = it }, "Поиск по библиотеке", Modifier.fillMaxWidth().inOrder(search).testTag(search))
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            if (choices.isEmpty()) item { Text("Совпадений нет", color = LightGuide.muted) }
            items(choices, key = { row -> row.tag }) { row ->
                LibraryRow(Modifier.fillMaxWidth().padding(start = if (row.nested) 24.dp else 0.dp), row.selected) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (row.folder && row.available) Box(Modifier.inOrder(row.disclosure)) {
                            FolderDisclosure(row.id !in collapsed || query.isNotBlank(), {
                                collapsed = if (row.id in collapsed) collapsed - row.id else collapsed + row.id
                            }, row.disclosure, enabled = query.isBlank())
                        }
                        Row(Modifier.weight(1f).inOrder(row.tag).testTag(row.tag)
                            .selectable(row.selected, enabled = row.available, role = Role.RadioButton) {
                                if (row.folder) selectFolder(row.id) else select(row.id)
                            }.heightIn(min = 45.dp).padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (row.folder) FolderGlyph() else ProfileGlyph()
                            Column(Modifier.weight(1f)) {
                                Text(row.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (row.detail.isNotBlank()) Text(row.detail, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
                            }
                            if (row.selected) Text("●", color = LightGuide.accent)
                        }
                    }
                }
            }
        }
    }
}
