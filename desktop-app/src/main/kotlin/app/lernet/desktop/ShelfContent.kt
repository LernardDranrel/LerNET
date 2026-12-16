package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.config.model.LibraryFilter
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.config.subscription.SubscriptionNotices
import app.lernet.engine.text.ConfigListWords
import app.lernet.engine.text.ShelfCheck
import app.lernet.engine.text.ShelfReadings
import app.lernet.ui.controls.FolderPage
import app.lernet.ui.controls.InstrumentSearch
import app.lernet.ui.controls.LibraryChecks
import app.lernet.ui.controls.LibraryFilterKey
import app.lernet.ui.controls.LibraryMatches
import app.lernet.ui.controls.LibraryResults
import app.lernet.ui.controls.LibraryReveal
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.RevealExpandedFolder
import app.lernet.ui.controls.rememberLibraryResults
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class ShelfContent(
    val session: ShelfSession,
    val found: LibraryResults,
    val listState: LazyListState,
    val expanded: Set<String>,
    val subscriptionNotices: SubscriptionNotices?,
    val duplication: DesktopProfileCopy,
    val drag: ShelfDrag,
    revealState: MutableState<LibraryReveal?>,
) {
    private var reveal by revealState

    fun toggleFolder(id: String) {
        val shelfView = session.shelfView
        val grouped = session.grouped
        val opening = id !in expanded
        val members = grouped[id].orEmpty()
        if (members.isEmpty()) {
            shelfView.openEmpty = if (opening) shelfView.openEmpty + id else shelfView.openEmpty - id
        } else {
            shelfView.collapsed = if (opening) shelfView.collapsed - id else shelfView.collapsed + id
        }
        reveal = if (opening) {
            val preview = members.take(2).lastOrNull()?.id ?: "empty-folder-$id"
            LibraryReveal("group-$id", preview)
        } else {
            null
        }
    }

    fun duplicate(expected: StoredProfile) {
        duplication.start {
            withContext(Dispatchers.IO) { session.controller.library.duplicateReviewedProfile(expected) }
        }
    }
}

@Composable
internal fun ShelfSession.rememberShelfContent(): ShelfContent {
    val search = shelfView.search
    val filter = shelfView.filter
    val failed = remember(probes) {
        probes.filterValues {
            val check = it.shelfCheck()
            check == ShelfCheck.PATH_DOWN || check == ShelfCheck.SERVER_DOWN
        }.keys
    }
    val found = rememberLibraryResults(index.catalogue, search, filter, failed, prompts.searchActive, names.folders)
    val subscriptionNotices = if (!interaction.choosing && saved.groups.any { SubscriptionFolders.owned(it.subscriptionUrl) }) {
        controller.subscriptions.notices.collectAsState(null).value
    } else {
        null
    }
    val expanded = remember(saved.groups, grouped, shelfView.collapsed, shelfView.openEmpty) {
        saved.groups.mapNotNullTo(mutableSetOf()) { group ->
            val closed = if (grouped[group.id].isNullOrEmpty()) group.id !in shelfView.openEmpty else group.id in shelfView.collapsed
            group.id.takeUnless { closed }
        }
    }
    val libraryPosition = rememberLazyListState(shelfView.firstIndex, shelfView.firstOffset)
    val listState = if (found.filtered) {
        key(search, filter) { rememberLazyListState() }
    } else {
        libraryPosition
    }
    val reveal = remember(listState) { mutableStateOf<LibraryReveal?>(null) }
    RevealExpandedFolder(listState, reveal.value) { reveal.value = null }
    LaunchedEffect(libraryPosition) {
        snapshotFlow { libraryPosition.firstVisibleItemIndex to libraryPosition.firstVisibleItemScrollOffset }
            .collect { (index, offset) ->
                shelfView.firstIndex = index
                shelfView.firstOffset = offset
            }
    }
    val drag = remember { ShelfDrag() }
    DisposableEffect(drag, index, management, listState) {
        onDispose { drag.cancel() }
    }
    return ShelfContent(this, found, listState, expanded, subscriptionNotices, rememberProfileCopy(), drag, reveal)
}

@Composable
internal fun ShelfContent.Library(addAction: @Composable () -> Unit) {
    val hover = drag.hover(session)
    drag.Track(hover, session.drop, listState)
    with(session) {
        Column(keyboardShortcuts()) {
            Toolbar(hover.hint, addAction)
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = LightGuide.outlineMuted)
            Spacer(Modifier.height(6.dp))
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                // Reserve the action keys before laying out a nested profile name.
                val condensed = interaction.compact && maxWidth < 124.dp + 96.dp * LocalDensity.current.fontScale
                Rows(hover, condensed)
            }
            if (duplication.visible) {
                duplication.Status(name = { id -> saved.profiles.singleOrNull { it.id == id }?.name }) { id ->
                    val profile = controller.state.value.saved.profiles.singleOrNull { it.id == id && it.subscriptionUrl.isNullOrBlank() }
                    if (profile != null) openEditor(profile) else controller.showMessage("Копия больше недоступна")
                }
            } else {
                UndoOnShelf(controller)
            }
        }
    }
}

@Composable
private fun ShelfContent.Toolbar(hint: String?, addAction: @Composable () -> Unit) {
    with(session) {
        val search = shelfView.search
        val filter = shelfView.filter
        Row(
            Modifier.fillMaxWidth().heightIn(min = 31.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                hint ?: (ConfigListWords.TITLE + " · " + saved.profiles.size),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            if (saved.profiles.isNotEmpty()) {
                val checking = found.ids.any { probes[it]?.checking == true }
                GroupActionButton(
                    if (found.filtered) "Проверить найденные конфиги" else "Проверить все конфиги",
                    onClick = { controller.probes.check(found.ids.toList()) },
                    modifier = Modifier.testTag("library_probe"),
                    enabled = found.ids.isNotEmpty() && !found.preparing && !checking,
                ) { PingGlyph(if (checking) LightGuide.muted else LightGuide.success) }
            }
            addAction()
        }
        if (saved.profiles.isNotEmpty() || saved.groups.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                InstrumentSearch(
                    search, { shelfView.search = it }, "Имя, страна, сервер",
                    Modifier.weight(1f),
                    inputModifier = Modifier.focusRequester(prompts.searchFocus).onFocusChanged {
                        prompts.searchActive = it.hasFocus
                    }.testTag("library_search")
                )
                LibraryFilterKey(filter, { shelfView.filter = it })
            }
            LibraryMatches(found, filter) { shelfView.filter = LibraryFilter.ALL }
        }
        if (!found.preparing) Checks()
    }
}

@Composable
private fun ShelfContent.Checks() {
    with(session) {
        val filter = shelfView.filter
        val counts = remember(found.ids, probes) { ShelfReadings.of(found.ids) { probes[it].shelfCheck() } }
        val target = remember(saved.groups, names, found.ids, saved.selectedFolderId) {
            val enabled = saved.groups.filter { it.connection.boost.enabled }.mapTo(mutableSetOf()) { it.id }
            names.boostTarget(found.ids, saved.selectedFolderId, enabled)
        }
        LibraryChecks(
            counts, filter, names.folders[target], showFailed = { shelfView.filter = LibraryFilter.FAILED },
            openBoost = { if (target != null) prompts.openFolderSettings(target, FolderPage.REPORT) }
        )
    }
}

private fun ShelfContent.keyboardShortcuts(): Modifier = with(session) {
    Modifier.fillMaxSize().onPreviewKeyEvent {
        when {
            it.type != KeyEventType.KeyDown -> false
            drag.grip != null && it.key == Key.Escape -> {
                drag.cancel()
                true
            }
            it.isCtrlPressed && it.key == Key.F && (saved.profiles.isNotEmpty() || saved.groups.isNotEmpty()) -> {
                prompts.searchFocus.requestFocus()
                true
            }
            it.key == Key.Escape && found.filtered -> {
                resetSearch()
                true
            }
            else -> false
        }
    }
}
