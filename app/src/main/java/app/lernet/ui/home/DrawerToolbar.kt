package app.lernet.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.model.LibraryFilter
import app.lernet.config.model.Profile
import app.lernet.engine.text.ShelfReadings
import app.lernet.ui.controls.FolderPage
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.LibraryChecks
import app.lernet.ui.controls.LibraryFilterKey
import app.lernet.ui.controls.LibraryMatches
import app.lernet.ui.controls.LibraryResults
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.theme.LerNetDimens

@Composable
internal fun DrawerScope.DrawerToolbar(drag: DrawerDrag, found: LibraryResults, filteredProfiles: List<Profile>) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        DockRow(drag, found)
        if (window.visible && search.searching) SearchBox(found)
        if (!choosingSource && dialogs.movingId == null && !found.preparing) LibraryCounts(found, filteredProfiles)
    }
    if (dialogs.movingId != null) MovementHint()
}

@Composable
private fun DrawerScope.DockRow(drag: DrawerDrag, found: LibraryResults) {
    val docking = drag.docking(this)
    val dockHeight = if (docking) with(LocalDensity.current) { drag.dockBounds.height.toDp().coerceAtLeast(44.dp) } else 44.dp
    Row(
        Modifier.fillMaxWidth().heightIn(min = dockHeight).onGloballyPositioned { drag.dockBounds = it.boundsInRoot() },
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        if (docking) {
            ShelfDock(drag.item?.folder == true, drag.overDock(this@DockRow))
        } else {
            Text(
                if (choosingSource) "На пульт" else stringResource(R.string.drawer_title) + " · " + profiles.size,
                style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f)
            )
            if (hasItems) SearchButton()
            if (choosingSource) {
                CloseButton()
            } else {
                ProbeButton(found)
                CreateMenu()
            }
        }
    }
}

@Composable
private fun DrawerScope.SearchButton() {
    InstrumentIconKey(
        { if (search.searching) search.finishSearch() else search.start() },
        Modifier.testTag("library_search_toggle"),
    ) {
        if (search.searching) {
            Icon(LerNetSymbols.close(), "Закрыть поиск")
        } else {
            Icon(Icons.Filled.Search, stringResource(R.string.search_profiles))
        }
    }
}

@Composable
private fun DrawerScope.CloseButton() {
    val onClose = window.onClose ?: return
    InstrumentIconKey({
        search.finishSearch()
        onClose()
    }, Modifier.focusRequester(search.dismissFocus).testTag("library_picker_close")) {
        Icon(LerNetSymbols.close(), "Закрыть выбор источника")
    }
    LaunchedEffect(window.visible) {
        if (window.visible) {
            withFrameNanos { }
            if (!search.searching) search.dismissFocus.requestFocus()
        }
    }
}

@Composable
private fun DrawerScope.ProbeButton(found: LibraryResults) {
    InstrumentIconKey(
        onClick = { actions.onProbe(found.ids.toList()) },
        enabled = found.ids.isNotEmpty() && !found.preparing && found.ids.none { catalog.probes[it]?.running == true }
    ) {
        Icon(
            LerNetSymbols.probe(),
            contentDescription = if (found.filtered) "Проверить найденные конфиги" else "Проверить все конфиги",
            tint = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun DrawerScope.CreateMenu() {
    Box {
        InstrumentIconKey(onClick = {
            search.dismissInput()
            dialogs.createMenu = true
        }) {
            KeyIcon(KeyGlyph.Add, description = stringResource(R.string.drawer_create))
        }
        InstrumentMenu(expanded = dialogs.createMenu, onDismissRequest = { dialogs.createMenu = false }) {
            InstrumentMenuItem(text = { Text(stringResource(R.string.drawer_new_folder)) }, onClick = {
                dialogs.createMenu = false
                dialogs.creatingGroup = true
            })
            InstrumentMenuItem(text = { Text(stringResource(R.string.drawer_new_profile)) }, onClick = {
                dialogs.createMenu = false
                actions.files.onImport()
            })
            InstrumentMenuItem(text = { Text(stringResource(R.string.transfer_import)) }, onClick = {
                dialogs.createMenu = false
                actions.files.onImportArchive()
            })
            InstrumentMenuItem(text = { Text(stringResource(R.string.transfer_export_all)) }, onClick = {
                dialogs.createMenu = false
                actions.files.onExportAll()
            })
        }
    }
}

@Composable
private fun DrawerScope.SearchBox(found: LibraryResults) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        InstrumentSearch(
            search.query, { search.query = it }, stringResource(R.string.library_search_hint),
            Modifier.weight(1f),
            inputModifier = Modifier.onFocusChanged { search.searchFocused = it.hasFocus }
                .focusRequester(search.searchFocus).testTag("library_search"),
            wellHeight = 46.dp
        )
        LibraryFilterKey(search.filter, { search.filter = it }, search::dismissInput)
    }
    LibraryMatches(found, search.filter) { search.filter = LibraryFilter.ALL }
    LaunchedEffect(search.requestSearchFocus) {
        if (search.requestSearchFocus) search.showKeyboard()
    }
}

@Composable
private fun DrawerScope.LibraryCounts(found: LibraryResults, filteredProfiles: List<Profile>) {
    val counts = remember(filteredProfiles, catalog.probes) {
        ShelfReadings.of(filteredProfiles) { catalog.probes[it.id].shelfCheck() }
    }
    val target = remember(groups, names, found.ids, catalog.activeFolderId) {
        val enabled = groups.filter { it.connection.boost.enabled }.mapTo(mutableSetOf()) { it.id }
        names.boostTarget(found.ids, catalog.activeFolderId, enabled)
    }
    LibraryChecks(counts, search.filter, names.folders[target], showFailed = {
        search.dismissInput()
        search.filter = LibraryFilter.FAILED
        search.searching = true
    }, openBoost = {
        search.dismissInput()
        if (target != null) dialogs.openFolderSettings(target, FolderPage.REPORT)
    })
}

@Composable
private fun DrawerScope.MovementHint() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = LerNetDimens.screenPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.drawer_move_hint),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
        InstrumentAuxKey(onClick = { dialogs.movingId = null }, modifier = Modifier.testTag("library_cancel_position")) {
            Text(stringResource(R.string.cancel))
        }
    }
}
