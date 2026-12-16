package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot

/** The dialog provides the rail margin. The visible page owns what scrolls in that margin. */
internal class DialogListSlot {
    var active by mutableStateOf<DialogListAnchor?>(null)
}

internal class DialogListAnchor(val state: LazyListState) {
    var top by mutableFloatStateOf(0f)
    var body by mutableFloatStateOf(0f)
}

internal val LocalDialogList = staticCompositionLocalOf<DialogListSlot?> { null }

/** Retain LazyColumn semantics and native wheel, touch and accessibility scrolling. */
@Composable
fun DialogList(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: LazyListScope.() -> Unit,
) {
    val slot = LocalDialogList.current
    val anchor = remember(state) { DialogListAnchor(state) }
    if (slot != null) {
        DisposableEffect(slot, anchor) {
            slot.active = anchor
            onDispose { if (slot.active === anchor) slot.active = null }
        }
    }
    LazyColumn(
        modifier.onGloballyPositioned { anchor.top = it.positionInRoot().y },
        state = state, verticalArrangement = verticalArrangement, content = content,
    )
}
