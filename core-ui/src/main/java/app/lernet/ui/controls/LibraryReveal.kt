package app.lernet.ui.controls

import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos

/** Keys in the current shelf only. Search and manual scrolling must not inherit a pending reveal. */
class LibraryReveal(private val folder: String, private val preview: String) {
    internal fun distance(list: LazyListState): Int {
        val layout = list.layoutInfo
        val header = layout.visibleItemsInfo.firstOrNull { it.key == folder } ?: return 0
        val last = layout.visibleItemsInfo.firstOrNull { it.key == preview }
        val room = (header.offset - layout.viewportStartOffset).coerceAtLeast(0)
        return if (last == null) room else (last.offset + last.size - layout.viewportEndOffset).coerceIn(0, room)
    }
}

@Composable
fun RevealExpandedFolder(list: LazyListState, request: LibraryReveal?, handled: () -> Unit) {
    val reduced = LocalInstrumentMotionReduced.current
    LaunchedEffect(list, request) {
        if (request == null) return@LaunchedEffect
        // New rows and the old header may share a layout pass. Move by the visible overflow, bounded by the header.
        withFrameNanos { }
        val amount = request.distance(list)
        if (amount > 0) {
            if (reduced) list.scrollBy(amount.toFloat()) else list.animateScrollBy(amount.toFloat(), tween(220))
        }
        handled()
    }
}
