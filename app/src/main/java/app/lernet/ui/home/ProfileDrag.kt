package app.lernet.ui.home

import androidx.compose.ui.geometry.Offset
import app.lernet.ui.controls.libraryLanding
import app.lernet.config.model.Group
import app.lernet.config.subscription.SubscriptionFolders

internal typealias DrawerZoneKind = app.lernet.ui.controls.LibraryZoneKind
internal typealias DrawerDropZone = app.lernet.ui.controls.LibraryZone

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
    val folder: Boolean = false,
)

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
