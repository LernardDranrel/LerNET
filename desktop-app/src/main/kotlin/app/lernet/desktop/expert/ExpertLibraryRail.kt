package app.lernet.desktop.expert

import app.lernet.ui.controls.InstrumentField
import app.lernet.ui.controls.InstrumentIconKey

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.desktop.FolderChevron
import app.lernet.desktop.FolderGlyph
import app.lernet.desktop.ProfileGlyph

internal data class LibraryObject(val id: String, val folder: Boolean)

/** Choosing an object here only inspects the workspace draft. */
@Composable
internal fun ExpertLibraryRail(state: ExpertUiState, inspect: (LibraryObject) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val collapsed = remember { mutableStateMapOf<String, Boolean>() }
    val grouped = remember(state.profiles) { state.profiles.groupBy { it.folderId } }
    val search = query.trim()
    Text("Конфиги", style = MaterialTheme.typography.titleMedium)
    InstrumentField(query, { query = it }, Modifier.fillMaxWidth().padding(vertical = 7.dp), singleLine = true,
        label = { Text("Поиск по библиотеке") })
    LazyColumn(Modifier.fillMaxSize()) {
        state.folders.forEach { directory ->
            val members = grouped[directory.id].orEmpty()
            val matchesFolder = directory.name.contains(search, ignoreCase = true)
            val visible = if (matchesFolder) members else members.filter { it.name.contains(search, ignoreCase = true) }
            if (matchesFolder || visible.isNotEmpty()) {
                val expanded = search.isNotEmpty() || collapsed[directory.id] != true
                item("folder/${directory.id}") {
                    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).clickable(role = Role.Button) { inspect(LibraryObject(directory.id, true)) }
                            .padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            FolderGlyph()
                            Column {
                                Text(directory.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${members.size} в папке", style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        InstrumentIconKey({ collapsed[directory.id] = expanded }, Modifier.semantics {
                            contentDescription = if (expanded) "Свернуть папку" else "Раскрыть папку"
                        }, enabled = search.isEmpty()) { FolderChevron(expanded) }
                    }
                }
                if (expanded) items(visible, key = { "profile/${it.id}" }) { member -> LibraryProfile(member, true, inspect) }
            }
        }
        val known = state.folders.map { it.id }.toSet()
        val loose = state.profiles.filter { it.folderId !in known && it.name.contains(search, ignoreCase = true) }
        if (loose.isNotEmpty()) {
            item("ungrouped") { Text("Без папки", Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.labelMedium) }
            items(loose, key = { "profile/${it.id}" }) { LibraryProfile(it, false, inspect) }
        }
        if (state.workspaceReady && state.profiles.isEmpty() && state.folders.isEmpty())
            item { Text("Библиотека пуста", color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun LibraryProfile(profile: ExpertProfile, nested: Boolean, inspect: (LibraryObject) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 37.dp).clickable(role = Role.Button) { inspect(LibraryObject(profile.id, false)) }
        .padding(start = if (nested) 18.dp else 2.dp, end = 3.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        ProfileGlyph()
        Column {
            Text(profile.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            if (profile.protocol.isNotBlank()) Text(profile.protocol, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
