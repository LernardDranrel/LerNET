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
            DrawerZoneKind.PROFILE, DrawerZoneKind.MEMBER -> profiles.firstOrNull { it.id == source.profileId }?.let { item ->
                val managed = SubscriptionFolders.owned(item.subscriptionUrl) ||
                    groups.any { SubscriptionFolders.owned(it.subscriptionUrl) && item.id in it.profileIds }
                if (managementOnly && managed) return null
                val kind = if (managed) ProfileDrag.Kind.SUBSCRIPTION else ProfileDrag.Kind.CASSETTE
                ProfileDrag(item.id, names.profiles.getValue(item.id), pointer, grip, kind)
            }
            DrawerZoneKind.UNGROUPED -> null
        }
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
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.singleOrNull() ?: break
            if (change.id != hold.id || change.isConsumed) break
            val up = change.changedToUp()
            change.consume()
            move(change.position)
            if (up) {
                dropped = true
                break
            }
            if (!change.pressed) break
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
    val sourceGroup = groups.firstOrNull { draggedId in it.profileIds }
    return when (zone.kind) {
        DrawerZoneKind.FOLDER -> {
            val group = groups.firstOrNull { it.id == zone.groupId } ?: return null
            if (SubscriptionFolders.owned(group.subscriptionUrl)) return null
            DrawerDrop(zone.key, group.id, group.profileIds.size - if (sourceGroup?.id == group.id) 1 else 0)
        }
        DrawerZoneKind.MEMBER -> {
            val group = groups.firstOrNull { it.id == zone.groupId } ?: return null
            if (SubscriptionFolders.owned(group.subscriptionUrl)) return null
            val rowIndex = group.profileIds.indexOf(zone.profileId)
            if (rowIndex < 0) return null
            val after = landing.after
            val rawIndex = rowIndex + if (after) 1 else 0
            val sourceIndex = if (sourceGroup?.id == group.id) group.profileIds.indexOf(draggedId) else -1
            val index = rawIndex - if (sourceIndex >= 0 && sourceIndex < rawIndex) 1 else 0
            DrawerDrop(zone.key, group.id, index, after)
        }
        DrawerZoneKind.UNGROUPED -> DrawerDrop(zone.key, null, 0)
        DrawerZoneKind.PROFILE -> {
            val grouped = groups.flatMapTo(mutableSetOf()) { it.profileIds }
            val ungrouped = orderedProfileIds.filterNot { it in grouped }
            val rowIndex = ungrouped.indexOf(zone.profileId)
            if (rowIndex < 0) return null
            val after = landing.after
            val rawIndex = rowIndex + if (after) 1 else 0
            val sourceIndex = ungrouped.indexOf(draggedId)
            val index = rawIndex - if (sourceIndex >= 0 && sourceIndex < rawIndex) 1 else 0
            DrawerDrop(zone.key, null, index, after)
        }
    }
}

/** Keeps the global profile order stable while inserting into the visible ungrouped order. */
internal fun orderAfterUngroupedMove(
    orderedIds: List<String>,
    groupedIds: Set<String>,
    draggedId: String,
    targetIndex: Int,
): List<String> {
    if (draggedId !in orderedIds) return orderedIds
    val remaining = orderedIds.filterNot { it == draggedId }
    val ungrouped = remaining.filterNot { it in groupedIds }
    val beforeId = ungrouped.getOrNull(targetIndex.coerceAtLeast(0))
    val insertAt = when {
        beforeId != null -> remaining.indexOf(beforeId)
        ungrouped.isNotEmpty() -> remaining.indexOf(ungrouped.last()) + 1
        else -> remaining.size
    }
    return remaining.toMutableList().apply { add(insertAt, draggedId) }
}
