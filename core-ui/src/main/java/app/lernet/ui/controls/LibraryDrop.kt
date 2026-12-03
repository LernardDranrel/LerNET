package app.lernet.ui.controls

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect

enum class LibraryZoneKind { FOLDER, MEMBER, UNGROUPED, PROFILE }

data class LibraryZone(
    val key: String,
    val kind: LibraryZoneKind,
    val bounds: Rect,
    val groupId: String? = null,
    val profileId: String? = null,
)

data class LibraryLanding(val zone: LibraryZone, val after: Boolean = false)

/** Folders are pockets, profile rows have insertion edges, and the root is its own labelled target. */
fun libraryLanding(pointer: Offset, visibleZones: Collection<LibraryZone>, draggedId: String): LibraryLanding? {
    val zone = visibleZones.firstOrNull { !it.bounds.isEmpty && it.bounds.contains(pointer) } ?: return null
    if (zone.profileId == draggedId) return null
    return when (zone.kind) {
        LibraryZoneKind.FOLDER -> {
            val rim = zone.bounds.height * .17f
            if (pointer.y < zone.bounds.top + rim || pointer.y > zone.bounds.bottom - rim) null else LibraryLanding(zone)
        }
        LibraryZoneKind.UNGROUPED -> LibraryLanding(zone)
        LibraryZoneKind.MEMBER, LibraryZoneKind.PROFILE -> LibraryLanding(zone, pointer.y >= zone.bounds.center.y)
    }
}
