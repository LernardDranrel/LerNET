package app.lernet.desktop.expert

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.desktop.FolderGlyph
import app.lernet.desktop.ProfileGlyph
import app.lernet.ui.controls.FolderDisclosure
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.LibraryProfileDetails
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.cassetteShelf

/** Choosing an object here only inspects the workspace draft. */
@Composable
internal fun ExpertLibraryRail(state: ExpertUiState, inspect: (LibraryObject) -> Unit, onAdd: (() -> Unit)? = null) {
    var query by rememberSaveable { mutableStateOf("") }
    val collapsed = remember { mutableStateMapOf<String, Boolean>() }
    val grouped = remember(state.profiles) { state.profiles.groupBy { it.folderId } }
    val search = query.trim()
    val empty = state.profiles.isEmpty() && state.folders.isEmpty()
    LaunchedEffect(empty, state.workspaceReady) {
        if (empty && state.workspaceReady) query = ""
    }
    Box(Modifier.heightIn(min = 31.dp), contentAlignment = Alignment.CenterStart) {
        Text("Конфиги · ${state.profiles.size}", style = MaterialTheme.typography.titleMedium, color = ExpertColors.text)
    }
    if (!empty) {
        InstrumentSearch(
            query, { query = it.take(256) }, "Поиск по библиотеке",
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp), inputModifier = Modifier.testTag("expert_library_query")
        )
    }
    HorizontalDivider(color = LightGuide.outlineMuted)
    Spacer(Modifier.height(6.dp))
    val list = rememberLazyListState()
    LazyColumn(Modifier.fillMaxSize().cassetteShelf(list), state = list) {
        libraryFolders(state, search, grouped, collapsed, inspect)
        val known = state.folders.map { it.id }.toSet()
        val loose = state.profiles.filter { it.folderId !in known && it.name.contains(search, ignoreCase = true) }
        if (loose.isNotEmpty()) {
            item("ungrouped") {
                Text(
                    "Без папки", Modifier.padding(vertical = 8.dp),
                    style = MaterialTheme.typography.labelMedium, color = ExpertColors.muted
                )
            }
            items(loose, key = { "profile/${it.id}" }) { LibraryProfile(it, false, inspect) }
        }
        if (state.workspaceReady && empty) {
            item { Text("Библиотека пуста", color = ExpertColors.muted) }
            if (onAdd != null) {
                item {
                    InstrumentKey(
                        onAdd,
                        Modifier.fillMaxWidth().testTag("expert_library_add").padding(top = 8.dp)
                    ) { Text("Добавить конфиг") }
                }
            }
        } else if (search.isNotEmpty() &&
            state.profiles.none { it.name.contains(search, true) } &&
            state.folders.none { it.name.contains(search, true) }
        ) {
            item {
                Text("Ничего не найдено", color = ExpertColors.muted)
                InstrumentAuxKey({ query = "" }) { Text("Сбросить поиск") }
            }
        }
    }
}

@Composable
private fun LibraryProfile(profile: ExpertProfile, nested: Boolean, inspect: (LibraryObject) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 37.dp).clickable(role = Role.Button) { inspect(LibraryObject(profile.id, false)) }
            .padding(start = if (nested) 49.dp else 2.dp, end = 3.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        ProfileGlyph()
        Column {
            Text(
                profile.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium, color = ExpertColors.text
            )
            LibraryProfileDetails(profile.name) {
                if (profile.protocol.isNotBlank()) {
                    Text(
                        profile.protocol, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

private fun LazyListScope.libraryFolders(
    state: ExpertUiState,
    search: String,
    grouped: Map<String?, List<ExpertProfile>>,
    collapsed: MutableMap<String, Boolean>,
    inspect: (LibraryObject) -> Unit,
) {
    state.folders.forEach { directory ->
        val members = grouped[directory.id].orEmpty()
        val matchesFolder = directory.name.contains(search, ignoreCase = true)
        val visible = if (matchesFolder) members else members.filter { it.name.contains(search, ignoreCase = true) }
        if (matchesFolder || visible.isNotEmpty()) {
            val expanded = search.isNotEmpty() || collapsed[directory.id] != true
            item("folder/${directory.id}") {
                Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                    FolderDisclosure(
                        expanded, { collapsed[directory.id] = expanded },
                        "library_expand_" + directory.id, enabled = search.isEmpty()
                    )
                    Row(
                        Modifier.weight(1f).clickable(role = Role.Button) { inspect(LibraryObject(directory.id, true)) }
                            .padding(vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FolderGlyph()
                        Column {
                            Text(directory.name, maxLines = 1, overflow = TextOverflow.Ellipsis, color = ExpertColors.text)
                            Text(
                                "${members.size} в папке", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            if (expanded) items(visible, key = { "profile/${it.id}" }) { member -> LibraryProfile(member, true, inspect) }
        }
    }
}
