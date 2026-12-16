package app.lernet.ui.home

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.key
import app.lernet.config.model.Group
import app.lernet.config.model.LibraryFilter
import app.lernet.config.model.Profile
import app.lernet.ui.controls.LibraryReveal
import app.lernet.ui.controls.RevealExpandedFolder

/** Browsing, picking a source and filtering each have their own scroll position. */
internal class DrawerPosition(
    val list: LazyListState,
    expanded: MutableState<Set<String>>,
) {
    var expandedGroups by expanded
    var reveal by mutableStateOf<LibraryReveal?>(null)

    fun toggle(group: Group, members: List<Profile>) {
        val openingFolder = group.id !in expandedGroups
        expandedGroups = if (openingFolder) expandedGroups + group.id else expandedGroups - group.id
        reveal = if (openingFolder) {
            val item = members.getOrNull(1) ?: members.firstOrNull()
            val target = item?.let { "member:${group.id}:${it.id}" }
                ?: "empty-folder:${group.id}"
            LibraryReveal("group:${group.id}", target)
        } else {
            null
        }
    }
}

@Composable
internal fun DrawerScope.rememberPosition(
    libraryFolders: MutableState<Set<String>>,
    libraryScroll: LazyListState,
): DrawerPosition {
    val activeFolderId = catalog.activeFolderId
    val activeProfileId = catalog.activeProfileId
    val opening = remember(choosingSource, groups, profiles, activeFolderId, activeProfileId) {
        if (choosingSource) sourceShelfOpening(groups, profiles, activeFolderId, activeProfileId) else ShelfOpening()
    }
    val pickerFolders = rememberSaveable(choosingSource, opening.folder) { mutableStateOf(opening.folder?.let { setOf(it) }.orEmpty()) }
    val expanded = if (choosingSource) pickerFolders else libraryFolders
    val pickerScroll = key(choosingSource, opening.folder) { rememberLazyListState(opening.firstIndex) }
    // Keep the first match out of the saved library position.
    val listState = when {
        search.query.isNotBlank() || search.filter != LibraryFilter.ALL -> key(search.query, search.filter) { rememberLazyListState() }
        choosingSource -> pickerScroll
        else -> libraryScroll
    }
    val position = remember(window.visible, listState, expanded) { DrawerPosition(listState, expanded) }
    RevealExpandedFolder(listState, position.reveal) { position.reveal = null }
    return position
}

private data class ShelfOpening(val folder: String? = null, val firstIndex: Int = 0)

/** Counts exactly the folder headers, visible members and ungrouped header that this LazyColumn emits. */
private fun sourceShelfOpening(groups: List<Group>, profiles: List<Profile>, folderId: String?, profileId: String?): ShelfOpening {
    val chosenFolder = groups.indexOfFirst { it.id == folderId }
    val folderIndex = if (chosenFolder >= 0) chosenFolder else groups.indexOfFirst { profileId in it.profileIds }
    if (folderIndex >= 0) {
        val group = groups[folderIndex]
        val available = profiles.mapTo(mutableSetOf()) { it.id }
        val memberIndex = if (chosenFolder >= 0) 0 else group.profileIds.filter(available::contains).indexOfFirst { it == profileId }
        // Keep the header for the first two members, otherwise the immediately preceding cassette.
        return ShelfOpening(group.id, folderIndex + if (memberIndex > 1) memberIndex else 0)
    }
    if (profileId == null) return ShelfOpening()
    val grouped = groups.flatMapTo(mutableSetOf()) { it.profileIds }
    val index = profiles.filterNot { it.id in grouped }.indexOfFirst { it.id == profileId }
    return ShelfOpening(firstIndex = if (index >= 0) groups.size + index else 0)
}
