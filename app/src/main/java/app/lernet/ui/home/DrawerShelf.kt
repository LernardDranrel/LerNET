package app.lernet.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.key
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.engine.text.ShelfReadings
import app.lernet.ui.controls.EmptyLibraryFolder
import app.lernet.ui.controls.FolderDisclosure
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.LibraryFolderReadings
import app.lernet.ui.controls.LibraryMediaGlyph
import app.lernet.ui.controls.LibraryResults
import app.lernet.ui.controls.LocalInstrumentMotionReduced
import app.lernet.ui.controls.SubscriptionNoticeKey
import app.lernet.ui.controls.cassetteShelf
import app.lernet.ui.theme.LerNetDimens

@Composable
internal fun DrawerScope.DrawerShelf(
    position: DrawerPosition,
    drag: DrawerDrag,
    found: LibraryResults,
    filtered: List<Profile>,
    modifier: Modifier,
) {
    val drop = drag.drop(this)
    drag.FollowPointer(this, position, drop)
    val motion = !LocalInstrumentMotionReduced.current && !search.searching && !choosingSource
    val indent = if (LocalDensity.current.fontScale > 1.15f) 24.dp else 48.dp
    val shelf = DrawerRows(this, position, found, drag, drop, motion, indent)
    Box(modifier.fillMaxWidth().onGloballyPositioned { drag.layerBounds = it.boundsInRoot() }) {
        LazyColumn(
            state = position.list,
            modifier = with(drag) {
                Modifier.fillMaxSize().cassetteShelf(position.list)
                    .onGloballyPositioned { drag.listBounds = it.boundsInRoot() }
                    .dragOnShelf(this@DrawerShelf)
            },
        ) {
            shelf.appendTo(this, filtered)
        }
        drag.item?.let { item ->
            ProfileDragPreview(item, drag.layerBounds, drag.overDock(this@DrawerShelf), drop, drop?.let { drag.zones[it.targetKey] }, names)
        }
    }
}

private class DrawerRows(
    private val scope: DrawerScope,
    private val position: DrawerPosition,
    private val found: LibraryResults,
    private val drag: DrawerDrag,
    private val drop: DrawerDrop?,
    private val motion: Boolean,
    private val indent: Dp,
) {
    private val moving get() = scope.dialogs.movingId != null

    fun appendTo(list: LazyListScope, filtered: List<Profile>) {
        val grouped = scope.groups.flatMapTo(mutableSetOf()) { it.profileIds }
        val visible = filtered.associateBy(Profile::id)
        for (group in scope.groups) {
            if (moving && SubscriptionFolders.owned(group.subscriptionUrl)) continue
            val members = group.profileIds.mapNotNull(visible::get)
            if (!found.filtered || members.isNotEmpty() || group.id in found.folders) {
                list.folder(group, members)
            }
        }
        val ungrouped = filtered.filterNot { it.id in grouped }
        if (ungrouped.isNotEmpty() || moving || drag.item?.canMove == true) {
            list.item(key = "ungrouped") { UngroupedHeader() }
        }
        val order = scope.profiles.mapNotNull { it.id.takeUnless(grouped::contains) }
        list.items(ungrouped, key = { "profile:${it.id}" }) { profile ->
            ProfileRow(profile, null, order)
        }
    }

    private fun LazyListScope.folder(group: Group, members: List<Profile>) {
        val open = group.id in position.expandedGroups
        val expanded = open || found.filtered
        item(key = "group:${group.id}") {
            drag.TrackZone("group:${group.id}")
            FolderHeader(group, members, expanded)
            if (!moving) SubscriptionStatus(group)
        }
        if (group.profileIds.isEmpty() && !moving && found.showEmptyFolder(group.id, open)) {
            item(key = "empty-folder:${group.id}") { EmptyFolder(group) }
        }
        if (expanded) {
            items(members, key = { "member:${group.id}:${it.id}" }) { profile ->
                ProfileRow(profile, group, group.profileIds)
            }
        }
    }

    @Composable
    private fun SubscriptionStatus(group: Group) {
        scope.subscriptionNotices?.get(group.subscriptionUrl)?.let { notice ->
            SubscriptionNoticeKey(group.id, notice) {
                scope.search.dismissInput()
                scope.dialogs.subscriptionInfo = group.id
            }
        }
    }

    @Composable
    private fun EmptyFolder(group: Group) {
        val subscribed = SubscriptionFolders.owned(group.subscriptionUrl)
        val add: (() -> Unit)? = if (scope.choosingSource) {
            null
        } else {
            (
                {
                    scope.search.dismissInput()
                    if (subscribed) scope.dialogs.subscriptionInfo = group.id else scope.actions.files.onImportIntoGroup(group.id)
                }
                )
        }
        EmptyLibraryFolder(group.id, subscribed, add)
    }

    private fun trackFolder(group: Group, bounds: Rect) {
        val key = "group:${group.id}"
        drag.zones[key] = DrawerDropZone(key, DrawerZoneKind.FOLDER, bounds, group.id)
    }

    private fun openFolderMenu(group: Group) {
        scope.search.dismissInput()
        scope.dialogs.folderBench = group.id
    }

    @Composable
    private fun FolderHeader(group: Group, members: List<Profile>, expanded: Boolean) {
        val probe = scope.catalog.probes
        val displayName = scope.names.folders.getValue(group.id)
        val selected = !scope.actions.managementOnly && scope.catalog.activeFolderId == group.id
        val dropHighlighted = drop?.targetKey == "group:${group.id}"
        val readings = remember(group.profileIds, probe) { ShelfReadings.of(group.profileIds) { probe[it].shelfCheck() } }
        LibraryObjectRow(
            modifier = Modifier.fillMaxWidth().onGloballyPositioned { trackFolder(group, it.boundsInRoot()) }
                .testTag("library_folder_" + group.id)
                .clickable(enabled = !scope.choosingSource || group.profileIds.isNotEmpty(), onClick = { scope.activateFolder(group) }),
            leadingContent = {
                val subscription = SubscriptionFolders.owned(group.subscriptionUrl)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FolderDisclosure(expanded, { position.toggle(group, members) }, "library_expand_" + group.id, enabled = !found.filtered)
                    if (subscription) {
                        Icon(
                            Icons.Outlined.Public, stringResource(R.string.expert_subscription_folder),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        LibraryMediaGlyph(folder = true)
                    }
                }
            },
            headlineContent = {
                Text(displayName, maxLines = 2, overflow = TextOverflow.Ellipsis)
            },
            supportingContent = {
                LibraryFolderReadings(readings, group.autoFailover)
            },
            selected = selected, highlighted = moving || dropHighlighted,
            trailingContent = {
                if (!scope.choosingSource && !moving) {
                    InstrumentIconKey(
                        onClick = { openFolderMenu(group) },
                        modifier = Modifier.testTag("library_folder_actions_" + group.id),
                    ) {
                        KeyIcon(KeyGlyph.MoreVertical, description = "Действия с папкой " + displayName)
                    }
                }
            },
        )
    }

    @Composable
    private fun LazyItemScope.ProfileRow(profile: Profile, group: Group?, siblings: List<String>) {
        val key = if (group == null) "profile:${profile.id}" else "member:${group.id}:${profile.id}"
        val kind = if (group == null) DrawerZoneKind.PROFILE else DrawerZoneKind.MEMBER
        drag.TrackZone(key)
        // Do not reuse a disappearing layer when a folder is expanded again.
        val placement = if (motion) Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null) else Modifier
        Box(if (group == null) placement else placement.padding(start = indent)) {
            val dragging = drag.item?.let { !it.folder && it.id == profile.id } == true
            DrawerProfile(scope, profile, group, siblings).Render(dragging) { bounds ->
                drag.zones[key] = DrawerDropZone(key, kind, bounds, group?.id, profile.id)
            }
            DropGuide(drop?.targetKey == key, drop?.after == true)
        }
    }

    @Composable
    private fun UngroupedHeader() {
        drag.TrackZone("ungrouped")
        val highlighted = drop?.targetKey == "ungrouped"
        val headerColor by animateColorAsState(
            if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
            label = "ungrouped-drop",
        )
        Text(
            stringResource(R.string.drawer_ungrouped),
            style = MaterialTheme.typography.labelLarge,
            color = if (highlighted) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier
                .fillMaxWidth()
                .background(headerColor)
                .onGloballyPositioned { bounds ->
                    drag.zones["ungrouped"] = DrawerDropZone(
                        "ungrouped", DrawerZoneKind.UNGROUPED, bounds.boundsInRoot(),
                    )
                }
                .then(
                    scope.dialogs.movingId?.let { id ->
                        Modifier.clickable {
                            scope.actions.profiles.onMoveProfile(id, null, 0)
                            scope.dialogs.movingId = null
                        }
                    } ?: Modifier
                )
                .padding(LerNetDimens.screenPadding),
        )
    }
}

@Composable
private fun BoxScope.DropGuide(visible: Boolean, after: Boolean) {
    val color by animateColorAsState(
        if (visible) MaterialTheme.colorScheme.primary else Color.Transparent,
        label = "profile-drop-guide",
    )
    Box(Modifier.matchParentSize()) {
        Box(
            Modifier
                .align(if (after) Alignment.BottomCenter else Alignment.TopCenter)
                .fillMaxWidth()
                .height(3.dp)
                .background(color),
        )
    }
}
