package app.lernet.desktop

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.ui.controls.FolderDisclosure
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.cassetteShelf
import kotlinx.coroutines.launch

private data class CassetteChoice(
    val id: String,
    val title: String,
    val detail: String,
    val folder: Boolean,
    val nested: Boolean = false,
    val available: Boolean = true,
    val selected: Boolean = false
) {
    val tag get() = (if (folder) "library_folder_" else "library_profile_") + id
    val disclosure get() = "library_expand_" + id
}

@Composable
internal fun DesktopCassetteChooser(
    saved: StoredState,
    probes: Map<String, ProbeResult>,
    shelf: DesktopShelfView,
    close: () -> Unit,
    select: (String) -> Unit,
    selectFolder: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val catalog = remember(saved) { CassetteChoices(saved) }
    var collapsed by remember {
        val currentFolder = saved.profiles.firstOrNull { it.id == saved.selectedProfileId && saved.selectedFolderId == null }?.groupId
        mutableStateOf(if (currentFolder == null) shelf.collapsed else shelf.collapsed - currentFolder)
    }
    val choices = remember(catalog, probes, query, collapsed) { catalog.visible(query, collapsed, probes) }
    val order = remember(choices, query) { focusOrder(choices, query) }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (choices.indexOfFirst { it.selected } - 1).coerceAtLeast(0))
    val scope = rememberCoroutineScope()
    val focus = remember { PickerFocus() }
    LaunchedEffect(Unit) {
        withFrameNanos {}
        focus.request(CANCEL_SELECTION)
    }
    Column(
        Modifier.fillMaxSize().testTag("cassette_picker").onPreviewKeyEvent { event ->
            when {
                event.type != KeyEventType.KeyDown -> false
                event.key == Key.Escape -> {
                    close()
                    true
                }
                event.key == Key.Tab -> {
                    val next = focus.next(order, event.isShiftPressed)
                    scope.launch {
                        val index = choices.indexOfFirst { next == it.tag || next == it.disclosure }
                        if (index >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == index }) list.scrollToItem(index)
                        withFrameNanos {}
                        focus.request(next)
                    }
                    true
                }
                else -> false
            }
        }.focusGroup(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Выбор кассеты", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            InstrumentAuxKey(close, focus.control(CANCEL_SELECTION)) { Text("Отмена") }
        }
        InstrumentSearch(
            query,
            { query = it },
            "Поиск по библиотеке",
            Modifier.fillMaxWidth(),
            inputModifier = focus.control(SEARCH_SELECTION)
        )
        LazyColumn(Modifier.fillMaxWidth().weight(1f).cassetteShelf(list), state = list, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            if (choices.isEmpty()) item { Text("Совпадений нет", color = LightGuide.muted) }
            items(choices, key = { row -> row.tag }) { row ->
                CassetteRow(
                    row, focus, collapsed, query,
                    toggle = { collapsed = if (row.id in collapsed) collapsed - row.id else collapsed + row.id },
                    select = { if (row.folder) selectFolder(row.id) else select(row.id) },
                )
            }
        }
    }
}

private const val CANCEL_SELECTION = "cancel_cassette_selection"
private const val SEARCH_SELECTION = "library_search"

/** Stable requesters follow the row id even when filtering or lazy scrolling reorders the visible children. */
private class PickerFocus {
    private val requesters = mutableMapOf<String, FocusRequester>()
    private var focused = CANCEL_SELECTION

    fun control(tag: String, tagged: Boolean = true): Modifier {
        val requester = requesters.getOrPut(tag) { FocusRequester() }
        val target = Modifier.focusRequester(requester).onFocusChanged { if (it.hasFocus) focused = tag }
        return if (tagged) target.testTag(tag) else target
    }

    fun request(tag: String) {
        requesters[tag]?.requestFocus()
    }

    fun next(order: List<String>, backwards: Boolean): String =
        order[Math.floorMod(order.indexOf(focused) + if (backwards) -1 else 1, order.size)]
}

private fun focusOrder(choices: List<CassetteChoice>, query: String) = buildList {
    add(CANCEL_SELECTION)
    add(SEARCH_SELECTION)
    choices.forEach { choice ->
        if (choice.folder && choice.available && query.isBlank()) add(choice.disclosure)
        if (choice.available) add(choice.tag)
    }
}

private class CassetteChoices(private val saved: StoredState) {
    private val grouped = saved.profiles.groupBy { it.groupId }
    private val names = saved.libraryLabels()

    fun visible(query: String, collapsed: Set<String>, probes: Map<String, ProbeResult>): List<CassetteChoice> {
        fun profile(item: StoredProfile) = CassetteChoice(
            item.id, names.profiles.getValue(item.id),
            configCheckLine(probes[item.id])?.compactText ?: item.selectedOutbound?.type?.uppercase().orEmpty(),
            false, nested = item.groupId != null, selected = saved.selectedFolderId == null && saved.selectedProfileId == item.id
        )
        return buildList {
            saved.groups.forEach { group ->
                val members = grouped[group.id].orEmpty()
                val groupMatches = names.folders.getValue(group.id).contains(query, ignoreCase = true)
                val visible = members.filter { groupMatches || names.profiles.getValue(it.id).contains(query, ignoreCase = true) }
                if (groupMatches || visible.isNotEmpty()) {
                    add(
                        CassetteChoice(
                            group.id, names.folders.getValue(group.id), configCount(members.size),
                            true, available = members.isNotEmpty(), selected = saved.selectedFolderId == group.id
                        )
                    )
                    if (group.id !in collapsed || query.isNotBlank()) visible.forEach { add(profile(it)) }
                }
            }
            grouped[null].orEmpty().filter { names.profiles.getValue(it.id).contains(query, true) }.forEach { add(profile(it)) }
        }
    }
}

@Composable
private fun CassetteRow(
    row: CassetteChoice,
    focus: PickerFocus,
    collapsed: Set<String>,
    query: String,
    toggle: () -> Unit,
    select: () -> Unit,
) {
    LibraryRow(Modifier.fillMaxWidth().padding(start = if (row.nested) 24.dp else 0.dp), row.selected) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (row.folder && row.available) {
                Box(focus.control(row.disclosure, tagged = false)) {
                    FolderDisclosure(row.id !in collapsed || query.isNotBlank(), toggle, row.disclosure, enabled = query.isBlank())
                }
            }
            Row(
                focus.control(row.tag).weight(1f)
                    .selectable(row.selected, enabled = row.available, role = Role.RadioButton, onClick = select)
                    .heightIn(min = 45.dp).padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (row.folder) FolderGlyph() else ProfileGlyph()
                Column(Modifier.weight(1f)) {
                    Text(row.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (row.detail.isNotBlank()) {
                        Text(
                            row.detail, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelSmall, color = LightGuide.muted
                        )
                    }
                }
                if (row.selected) Text("●", color = LightGuide.accent)
            }
        }
    }
}
