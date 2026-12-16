package app.lernet.ui.controls

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

private val LocalSearchArea = staticCompositionLocalOf<SearchArea?> { null }

private class SearchArea {
    var fields by mutableIntStateOf(0)
    private var height = 0

    // Only read or update during measurement. Let the keyboard shrink the window without
    // permanently moving the field when the keyboard closes again.
    fun space(panel: Int, available: Int): Int {
        height = if (fields == 0) panel else maxOf(panel, height)
        return height.coerceAtMost(available) - panel
    }
}

@Composable
internal fun KeepSearchPosition() {
    val area = LocalSearchArea.current ?: return
    DisposableEffect(area) {
        area.fields++
        onDispose { area.fields-- }
    }
}

/** A shorter result list must not move the search field under the pointer.
 * Keep the original top edge, shrink the plate itself, and leave the exposed backdrop dismissible.
 */
@Composable
internal fun DialogSurface(
    onDismiss: () -> Unit,
    content: @Composable BoxWithConstraintsScope.() -> Unit,
) {
    val dismiss by rememberUpdatedState(onDismiss)
    BoxWithConstraints(Modifier.padding(12.dp).widthIn(max = 680.dp), contentAlignment = Alignment.Center) {
        val search = remember(maxWidth, LocalDensity.current) { SearchArea() }
        Layout(content = {
            CompositionLocalProvider(LocalSearchArea provides search) { content() }
            Spacer(Modifier.pointerInput(Unit) { detectTapGestures { dismiss() } })
        }) { children, constraints ->
            val panel = children.first().measure(constraints)
            val extra = search.space(panel.height, constraints.maxHeight)
            val backdrop = if (extra > 0) children.last().measure(Constraints.fixed(panel.width, extra)) else null
            layout(panel.width, panel.height + extra) {
                backdrop?.place(0, panel.height)
                panel.place(0, 0)
            }
        }
    }
}
