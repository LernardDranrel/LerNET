package app.lernet.desktop

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.key
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.lernet.config.subscription.SubscriptionFolders
import app.lernet.ui.controls.LibraryLanding
import app.lernet.ui.controls.LibraryZone
import app.lernet.ui.controls.LibraryZoneKind
import app.lernet.ui.controls.cassetteShelf
import app.lernet.ui.controls.libraryLanding
import kotlinx.coroutines.delay

/** Pointer geometry lives in window coordinates, shared by the library, VPN dock and site probe slot. */
internal class ShelfDrag {
    val profileBounds = mutableStateMapOf<String, Rect>()
    val groupBounds = mutableStateMapOf<String, Rect>()
    var rootBounds by mutableStateOf<Rect?>(null)
    var listBounds by mutableStateOf<Rect?>(null)
    var grip by mutableStateOf<LibraryGrip?>(null)
    var origin by mutableStateOf(Offset.Zero)
    var pointer by mutableStateOf(Offset.Zero)
        private set
    val draggingId get() = grip?.takeUnless { it.folder }?.id
    val draggingGroupId get() = grip?.takeIf { it.folder }?.id
    val dragDelta get() = pointer - origin

    fun cancel() {
        grip = null
    }

    private fun windowPoint(local: Offset) = local + (listBounds?.topLeft ?: Offset.Zero)

    private fun landing(index: ShelfIndex, point: Offset, id: String): LibraryLanding? {
        val profilesById = index.profilesById
        val groupsById = index.groupsById
        if (listBounds?.contains(point) != true) return null
        val zones = buildList {
            for ((key, rect) in profileBounds) {
                val profile = profilesById[key] ?: continue
                add(LibraryZone(key, LibraryZoneKind.PROFILE, rect, profile.groupId, key))
            }
            for ((key, rect) in groupBounds) add(LibraryZone(key, LibraryZoneKind.FOLDER, rect, groupId = key))
            rootBounds?.let { add(LibraryZone("root", LibraryZoneKind.UNGROUPED, it)) }
        }
        val destination = libraryLanding(point, zones, id) ?: return null
        if (SubscriptionFolders.owned(profilesById[id]?.subscriptionUrl) ||
            SubscriptionFolders.owned(groupsById[destination.zone.groupId]?.subscriptionUrl) ||
            SubscriptionFolders.owned(profilesById[destination.zone.profileId]?.subscriptionUrl)
        ) {
            return null
        }
        return destination
    }

    private fun folderNeighbour(point: Offset, id: String) = groupBounds.entries.firstOrNull {
        listBounds?.contains(point) == true && it.key != id && it.value.contains(point)
    }

    fun hover(session: ShelfSession): ShelfHover {
        val siteDrop = session.drop.siteDrop
        return ShelfHover(
            session.index, pointer,
            draggingId?.let { landing(session.index, pointer, it) },
            draggingGroupId?.let { folderNeighbour(pointer, it) },
            overDock = grip != null && session.drop.dockBounds()?.contains(pointer) == true,
            overProbeSlot = draggingId?.let { siteDrop?.accepts(it) == true } == true && siteDrop?.bounds?.contains(pointer) == true,
        )
    }

    @Composable
    fun Track(hover: ShelfHover, drop: ShelfDrop, listState: LazyListState) {
        val density = LocalDensity.current
        val onHover by rememberUpdatedState(drop.onDockHover)
        DisposableEffect(hover.overDock) {
            onHover(hover.overDock)
            onDispose { if (hover.overDock) onHover(false) }
        }
        DisposableEffect(drop.siteDrop, hover.overProbeSlot) {
            drop.siteDrop?.highlighted = hover.overProbeSlot
            onDispose { drop.siteDrop?.highlighted = false }
        }
        LaunchedEffect(grip, listState, density) {
            while (grip != null) {
                val view = listBounds
                if (view != null && view.contains(pointer)) {
                    val edge = with(density) { 38.dp.toPx() }
                    val speed = when {
                        pointer.y < view.top + edge -> -(view.top + edge - pointer.y) / edge
                        pointer.y > view.bottom - edge -> (pointer.y - view.bottom + edge) / edge
                        else -> 0f
                    }
                    if (speed != 0f) listState.scrollBy(speed * with(density) { 11.dp.toPx() })
                }
                delay(16)
            }
        }
    }

    @Composable
    fun input(session: ShelfSession, listState: LazyListState, condensed: Boolean): Modifier {
        val density = LocalDensity.current
        return Modifier.fillMaxSize().cassetteShelf(listState).onGloballyPositioned { listBounds = it.boundsInWindow() }
            .libraryPointer(
                sourceAt = { local ->
                    val point = windowPoint(local)
                    val profile = profileBounds.entries.firstOrNull {
                        it.value.contains(point) &&
                            point.x < it.value.right - with(density) { 40.dp.toPx() }
                    }
                    val group = groupBounds.entries.firstOrNull {
                        it.value.contains(point) &&
                            point.x < it.value.right - with(density) { (if (condensed) 40.dp else 72.dp).toPx() }
                    }
                    when {
                        profile != null -> LibraryGrip(profile.key, false)
                        group != null -> LibraryGrip(group.key, true)
                        else -> null
                    }
                }, begin = { source, local ->
                    origin = windowPoint(local)
                    pointer = origin
                    grip = source
                },
                move = { pointer = windowPoint(it) }, finish = { drop(session, it) }, cancel = ::cancel
            )
    }

    private fun drop(session: ShelfSession, local: Offset) {
        val source = grip ?: return
        // The store may publish a replacement before Compose receives its next frame.
        if (!session.saved.hasSameShelf(session.controller.state.value.saved)) return cancel()
        val point = windowPoint(local)
        val probeSlot = session.drop.siteDrop
        when {
            probeSlot?.bounds?.contains(point) == true && !source.folder -> probeSlot.drop(source.id)
            session.drop.dockBounds()?.contains(point) == true -> session.mount(source)
            source.folder -> folderNeighbour(point, source.id)?.let {
                session.controller.library.reorderGroup(source.id, it.key, point.y > it.value.center.y, session.saved)
            }
            else -> landing(session.index, point, source.id)?.let { place ->
                val moved = session.controller.library.dropProfile(
                    source.id, place.zone.profileId, place.zone.groupId, place.after, session.saved,
                )
                if (moved) place.zone.groupId?.let(session::openFolder)
            }
        }
        cancel()
    }

    private fun ShelfSession.mount(source: LibraryGrip) {
        if (!source.folder) {
            selectProfile(source.id)
        } else if (!grouped[source.id].isNullOrEmpty()) {
            selectFolder(source.id)
        }
    }
}

internal class ShelfHover(
    index: ShelfIndex,
    pointer: Offset,
    val target: LibraryLanding?,
    val hoveredGroupOrder: Map.Entry<String, Rect>?,
    val overDock: Boolean,
    val overProbeSlot: Boolean,
) {
    val hoveredGroup = target?.zone?.takeIf { it.kind == LibraryZoneKind.FOLDER }?.groupId
    val hoveredRoot = target?.zone?.kind == LibraryZoneKind.UNGROUPED
    val hint = when {
        overProbeSlot -> "Резерв для замера"
        overDock -> "В слот VPN"
        hoveredGroup != null -> "В папку «${index.groupsById[hoveredGroup]?.name}»"
        hoveredRoot -> "Без папки"
        target?.zone?.profileId != null -> {
            val side = if (target.after) "После" else "Перед"
            "$side «${index.profilesById[target.zone.profileId]?.name}»"
        }
        hoveredGroupOrder != null -> if (pointer.y > hoveredGroupOrder.value.center.y) "После папки" else "Перед папкой"
        else -> null
    }
}
