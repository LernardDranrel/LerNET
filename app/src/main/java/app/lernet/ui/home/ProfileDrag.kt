package app.lernet.ui.home

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUp
import app.lernet.config.model.Group
import app.lernet.config.model.LibraryLabels
import app.lernet.config.model.Profile
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.ui.controls.LibraryLanding
import app.lernet.ui.controls.LibraryZone
import app.lernet.ui.controls.LibraryZoneKind
import app.lernet.ui.controls.libraryLanding

internal typealias DrawerZoneKind = LibraryZoneKind
internal typealias DrawerDropZone = LibraryZone

internal data class DrawerDrop(
    val targetKey: String,
    val groupId: String?,
    val index: Int,
    val after: Boolean = false,
)

internal data class ProfileDrag(
    val id: String,
    val name: String,
    val pointer: Offset,
    val grabOffset: Offset,
    val kind: Kind,
) {
    enum class Kind { CASSETTE, SUBSCRIPTION, FOLDER }
    val folder get() = kind == Kind.FOLDER
    val canMove get() = kind == Kind.CASSETTE
}

/** Immutable for one pointer gesture. Start over if the drawer shows a replacement library. */
internal class ShelfDragSource(
    private val profiles: List<Profile>,
    private val groups: List<Group>,
    private val names: LibraryLabels,
    private val managementOnly: Boolean,
) {
    fun lift(
        pointer: Offset,
        endInset: Float,
        zones: Collection<DrawerDropZone>,
        visible: Set<String>,
    ): ProfileDrag? {
        val source = zones.firstOrNull { zone ->
            zone.key in visible && zone.bounds.contains(pointer) && pointer.x < zone.bounds.right - endInset
        } ?: return null
        val grip = pointer - source.bounds.topLeft
        return when (source.kind) {
            DrawerZoneKind.FOLDER -> groups.firstOrNull {
                !managementOnly && it.id == source.groupId && it.profileIds.any(names.profiles::containsKey)
            }?.let { ProfileDrag(it.id, names.folders.getValue(it.id), pointer, grip, ProfileDrag.Kind.FOLDER) }
            DrawerZoneKind.PROFILE, DrawerZoneKind.MEMBER -> liftProfile(source.profileId, pointer, grip)
            DrawerZoneKind.UNGROUPED -> null
        }
    }

    private fun liftProfile(id: String?, pointer: Offset, grip: Offset): ProfileDrag? {
        val item = profiles.firstOrNull { it.id == id } ?: return null
        val managed = SubscriptionFolders.owned(item.subscriptionUrl) ||
            groups.any { SubscriptionFolders.owned(it.subscriptionUrl) && item.id in it.profileIds }
        if (managementOnly && managed) return null
        val kind = if (managed) ProfileDrag.Kind.SUBSCRIPTION else ProfileDrag.Kind.CASSETTE
        return ProfileDrag(item.id, names.profiles.getValue(item.id), pointer, grip, kind)
    }
}

/** Scroll normally until the hold succeeds. After lifting, the shelf owns movement before the list can consume it. */
internal suspend fun PointerInputScope.shelfDrag(
    lift: (Offset) -> Boolean,
    move: (Offset) -> Unit,
    release: () -> Unit,
    cancel: () -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    val hold = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
    if (!lift(hold.position)) return@awaitEachGesture
    var dropped = false
    try {
        var tracking = true
        while (tracking) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.singleOrNull()?.takeIf { it.id == hold.id && !it.isConsumed } ?: break
            val up = change.changedToUp()
            change.consume()
            move(change.position)
            dropped = up
            tracking = !up && change.pressed
        }
    } finally {
        if (dropped) release() else cancel()
    }
}

/** Converts the indicated shelf landing to an index after removing the source. */
internal fun resolveDrawerDrop(
    pointer: Offset,
    zones: Collection<DrawerDropZone>,
    visibleKeys: Set<String>,
    groups: List<Group>,
    orderedProfileIds: List<String>,
    draggedId: String,
): DrawerDrop? {
    if (groups.any { SubscriptionFolders.owned(it.subscriptionUrl) && draggedId in it.profileIds }) return null
    val landing = libraryLanding(pointer, zones.filter { it.key in visibleKeys }, draggedId) ?: return null
    val zone = landing.zone
    return when (zone.kind) {
        DrawerZoneKind.FOLDER, DrawerZoneKind.MEMBER -> {
            val folder = groups.firstOrNull { it.id == zone.groupId }?.takeUnless { SubscriptionFolders.owned(it.subscriptionUrl) }
            folder?.let { landing.place(draggedId, it.id, it.profileIds) }
        }
        DrawerZoneKind.UNGROUPED -> DrawerDrop(zone.key, null, 0)
        DrawerZoneKind.PROFILE -> {
            val grouped = groups.flatMapTo(mutableSetOf()) { it.profileIds }
            landing.place(draggedId, null, orderedProfileIds.filterNot { it in grouped })
        }
    }
}

private fun LibraryLanding.place(draggedId: String, folderId: String?, siblings: List<String>): DrawerDrop? {
    val remaining = siblings.filterNot { it == draggedId }
    if (zone.kind == DrawerZoneKind.FOLDER) return DrawerDrop(zone.key, folderId, remaining.size)
    val neighbour = remaining.indexOf(zone.profileId)
    if (neighbour < 0) return null
    val position = if (after) neighbour + 1 else neighbour
    return DrawerDrop(zone.key, folderId, position, after)
}
