package app.lernet.ui.home

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import app.lernet.config.model.Profile
import kotlinx.coroutines.delay

/** Hit tests use the current layout. Both the preview and the pointer release resolve the same target. */
internal class DrawerDrag(private val list: LazyListState) {
    var item by mutableStateOf<ProfileDrag?>(null)
        private set
    var layerBounds by mutableStateOf(Rect.Zero)
    var dockBounds by mutableStateOf(Rect.Zero)
    var listBounds by mutableStateOf(Rect.Zero)
    val zones = mutableStateMapOf<String, DrawerDropZone>()

    // Reading layoutInfo without a derived state would redraw a closed drawer on every measure.
    private val visibleKeys by derivedStateOf {
        list.layoutInfo.visibleItemsInfo.mapTo(hashSetOf()) { it.key.toString() }
    }

    @Composable
    fun TrackZone(key: String) {
        DisposableEffect(this, key) { onDispose { zones.remove(key) } }
    }

    fun docking(scope: DrawerScope) = item != null && !scope.actions.managementOnly
    fun overDock(scope: DrawerScope) = docking(scope) && item?.let { dockBounds.contains(it.pointer) } == true

    fun drop(scope: DrawerScope): DrawerDrop? {
        val drag = item?.takeIf { it.canMove && !overDock(scope) } ?: return null
        return resolveDrawerDrop(drag.pointer, zones.values, visibleKeys, scope.groups, scope.profiles.map(Profile::id), drag.id)
    }

    private fun release(scope: DrawerScope) {
        val source = item ?: return
        if (!scope.window.visible || scope.choosingSource) return
        if (overDock(scope)) {
            scope.dock(source)
        } else if (source.canMove && scope.canMove(source.id)) {
            drop(scope)?.let { scope.moveIfChanged(source.id, it) }
        }
    }

    private fun clear(scope: DrawerScope) {
        if (item != null) {
            item = null
            scope.window.onDragActiveChange(false)
        }
    }

    @Composable
    fun Modifier.dragOnShelf(scope: DrawerScope): Modifier {
        val management = scope.actions.managementOnly
        val source = remember(scope.profiles, scope.groups, scope.names, management) {
            ShelfDragSource(scope.profiles, scope.groups, scope.names, management)
        }
        val visible = scope.window.visible
        val choosing = scope.choosingSource
        val current by rememberUpdatedState(scope)
        val view = LocalView.current
        // Cancel before reusing a gesture across a replacement library or a different scroll owner.
        DisposableEffect(this@DrawerDrag, visible, choosing, source) { onDispose { clear(current) } }
        return pointerInput(this@DrawerDrag, visible, choosing, source) {
            if (!visible || choosing) return@pointerInput
            shelfDrag(
                lift = { local ->
                    val hit = source.lift(listBounds.topLeft + local, 96.dp.toPx(), zones.values, visibleKeys)
                    if (hit != null) {
                        current.dialogs.movingId = null
                        item = hit
                        current.window.onDragActiveChange(true)
                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    }
                    hit != null
                },
                move = { local -> item = item?.copy(pointer = listBounds.topLeft + local) },
                release = {
                    try {
                        release(current)
                    } finally {
                        clear(current)
                    }
                },
                cancel = { clear(current) },
            )
        }
    }

    @Composable
    fun FollowPointer(scope: DrawerScope, position: DrawerPosition, drop: DrawerDrop?) {
        val view = LocalView.current
        val density = LocalDensity.current
        val management = scope.actions.managementOnly
        LaunchedEffect(this, item?.id, density, management) {
            val edge = with(density) { 60.dp.toPx() }
            while (item?.canMove == true) {
                val pointer = item?.pointer ?: break
                val speed = scrollSpeed(edge, pointer, management)
                if (speed != 0f && listBounds.height > 0f) list.scrollBy(speed)
                delay(16)
            }
        }
        LaunchedEffect(this, drop?.targetKey) {
            if (item != null && drop != null) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            val folder = scope.groups.firstOrNull { drop?.targetKey == "group:${it.id}" }
            if (folder != null && folder.id !in position.expandedGroups && item != null) {
                delay(600)
                if (item != null) position.expandedGroups = position.expandedGroups + folder.id
            }
        }
    }

    private fun scrollSpeed(edge: Float, pointer: Offset, management: Boolean): Float = when {
        !management && dockBounds.contains(pointer) -> 0f
        pointer.y < listBounds.top + edge -> -((listBounds.top + edge - pointer.y) / edge).coerceIn(0f, 1f) * 22f
        pointer.y > listBounds.bottom - edge -> ((pointer.y - listBounds.bottom + edge) / edge).coerceIn(0f, 1f) * 22f
        else -> 0f
    }
}

private fun DrawerScope.dock(source: ProfileDrag) {
    if (source.folder) {
        if (groups.none { it.id == source.id && it.profileIds.isNotEmpty() }) return
        search.finishSearch()
        actions.folders.onSelectFolder(source.id)
    } else {
        if (profiles.none { it.id == source.id }) return
        search.finishSearch()
        actions.profiles.onSelect(source.id)
    }
}

private fun DrawerScope.moveIfChanged(id: String, target: DrawerDrop) {
    val source = groups.firstOrNull { id in it.profileIds }
    val current = if (source != null) {
        source.profileIds.indexOf(id)
    } else {
        val grouped = groups.flatMapTo(mutableSetOf()) { it.profileIds }
        profiles.filterNot { it.id in grouped }.indexOfFirst { it.id == id }
    }
    if (target.groupId != source?.id || target.index != current) {
        actions.profiles.onMoveProfile(id, target.groupId, target.index)
    }
}
