package app.lernet.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.desktop.expert.SubscriptionGlobe
import app.lernet.engine.text.ShelfReadings
import app.lernet.ui.controls.EmptyLibraryFolder
import app.lernet.ui.controls.EmptySignalPanel
import app.lernet.ui.controls.FolderDisclosure
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.LibraryFolderReadings
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.SubscriptionNoticeKey

@Composable
internal fun ShelfContent.Rows(hover: ShelfHover, condensed: Boolean) {
    val saved = session.saved
    val grouped = session.grouped
    LazyColumn(
        state = listState,
        modifier = drag.input(session, listState, condensed),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (saved.profiles.isEmpty() && saved.groups.isEmpty()) {
            item {
                EmptySignalPanel(
                    "Библиотека пуста",
                    "Добавь ссылку или выбери файл. Кассету можно будет перенести в папку и поставить в гнездо.",
                    Modifier.testTag("library_empty"), "Импорт", { session.commands.onImport(null) }, media = true
                )
            }
        } else if (found.filtered && !found.preparing && found.ids.isEmpty() && found.folders.isEmpty()) {
            item {
                EmptySignalPanel(
                    "Нет совпадений",
                    "Проверьте фильтр или укажите имя, страну, сервер, порт или протокол.",
                    Modifier.testTag("library_empty_filter"), "Сбросить поиск", session::resetSearch, media = true
                )
            }
        }
        saved.groups.forEach { group ->
            val visible = grouped[group.id].orEmpty().filter { it.id in found.ids }
            if (visible.isEmpty() && group.id !in found.folders) return@forEach
            item("group-" + group.id) {
                FolderRow(group, hover, condensed)
            }
            if (grouped[group.id].isNullOrEmpty() && found.showEmptyFolder(group.id, group.id in expanded)) {
                item("empty-folder-" + group.id) {
                    EmptyFolder(group)
                }
            }
            items(if (group.id in expanded || found.filtered) visible else emptyList(), key = { it.id }) { profile ->
                ProfileRow(profile, group, hover, condensed)
            }
        }
        items(grouped[null].orEmpty().filter { it.id in found.ids }, key = { it.id }) { profile ->
            ProfileRow(profile, null, hover, condensed)
        }
        if (drag.draggingId != null) {
            item("drop-root") { RootDrop(hover.hoveredRoot) }
        }
    }
}

@Composable
private fun ShelfContent.RootDrop(hoveredRoot: Boolean) {
    DisposableEffect(Unit) { onDispose { drag.rootBounds = null } }
    Surface(
        color = if (hoveredRoot) LightGuide.selection else panel, shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (hoveredRoot) blue else desktopColors.outline),
        modifier = Modifier.fillMaxWidth().onGloballyPositioned { drag.rootBounds = it.boundsInWindow() }
    ) {
        Text("На верхний уровень", color = if (hoveredRoot) blue else muted, modifier = Modifier.padding(14.dp))
    }
}

@Composable
private fun ShelfContent.EmptyFolder(group: StoredGroup) {
    val subscribed = SubscriptionFolders.owned(group.subscriptionUrl)
    EmptyLibraryFolder(
        group.id, subscribed,
        if (session.interaction.choosing) {
            null
        } else {
            {
                if (subscribed) session.prompts.subscriptionInfo = group.id else session.commands.onImport(group.id)
            }
        },
    )
}

@Composable
private fun ShelfContent.FolderRow(group: StoredGroup, hover: ShelfHover, condensed: Boolean) {
    with(session) {
        DisposableEffect(group.id) { onDispose { drag.groupBounds.remove(group.id) } }
        val groupFocus = remember(group.id) { FocusRequester() }
        LibraryRow(
            modifier = Modifier.fillMaxWidth().testTag("library_folder_" + group.id)
                .onGloballyPositioned { drag.groupBounds[group.id] = it.boundsInWindow() }
                .insertionEdge(hover.hoveredGroupOrder?.takeIf { it.key == group.id }?.let { drag.pointer.y > it.value.center.y })
                .graphicsLayer {
                    translationY = if (drag.draggingGroupId == group.id) drag.dragDelta.y else 0f
                    shadowElevation = if (drag.draggingGroupId == group.id) 20f else 0f
                }
                .focusRequester(groupFocus).focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key in setOf(Key.Delete, Key.Backspace)) {
                        prompts.deleteGroup = DesktopLibrary.removal(saved, group)
                        true
                    } else {
                        false
                    }
                }
                .clickable {
                    groupFocus.requestFocus()
                    when {
                        management -> selectFolder(group.id)
                        !grouped[group.id].isNullOrEmpty() -> selectFolder(group.id)
                        group.subscriptionUrl != null -> prompts.openFolderSettings(group.id)
                        else -> commands.onImport(group.id)
                    }
                },
            selected = !management && saved.selectedFolderId == group.id,
            lifted = drag.draggingGroupId == group.id,
            target = hover.hoveredGroup == group.id,
        ) {
            FolderHeader(group, condensed)
        }
        subscriptionNotices?.get(group.subscriptionUrl)?.let { notice ->
            SubscriptionNoticeKey(group.id, notice) { prompts.subscriptionInfo = group.id }
        }
    }
}

@Composable
private fun ShelfContent.FolderHeader(group: StoredGroup, condensed: Boolean) {
    val members = session.grouped[group.id].orEmpty()
    val probes = session.probes
    val displayName = session.names.folders.getValue(group.id)
    val searching = found.filtered
    val readings = remember(members, probes) { ShelfReadings.of(members) { probes[it.id].shelfCheck() } }
    val glyph: @Composable () -> Unit = {
        if (SubscriptionFolders.owned(group.subscriptionUrl)) SubscriptionGlobe() else FolderGlyph()
        Spacer(Modifier.width(6.dp))
    }
    val probe: @Composable () -> Unit = {
        if (readings.total > 0) {
            GroupActionButton(
                "Проверить серверы папки",
                onClick = { session.controller.probes.check(members.map { it.id }) }, enabled = readings.pending == 0
            ) { PingGlyph(it) }
        }
    }
    val menu: @Composable () -> Unit = {
        GroupActionButton(
            "Действия с папкой", onClick = { session.prompts.groupMenu = group.id },
            modifier = Modifier.testTag("library_folder_actions_" + group.id)
        ) {
            KeyIcon(KeyGlyph.MoreVertical, tint = it)
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 1.dp, end = 5.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FolderDisclosure(
            group.id in expanded || searching, { toggleFolder(group.id) },
            "library_expand_" + group.id, enabled = !searching
        )
        if (!condensed) glyph()
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (condensed) glyph()
                Text(displayName, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            }
            LibraryFolderReadings(readings, group.autoSwap)
        }
        if (condensed) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                menu()
                probe()
            }
        } else {
            probe()
            Spacer(Modifier.width(2.dp))
            menu()
        }
    }
}
