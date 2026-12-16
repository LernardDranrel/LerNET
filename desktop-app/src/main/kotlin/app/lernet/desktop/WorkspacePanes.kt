package app.lernet.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.LightGuide
import java.awt.Cursor

internal class WorkspacePaneSettings {
    var libraryWidth by mutableStateOf<Dp?>(null)
    var inspectorWidth by mutableStateOf<Dp?>(null)
    var libraryHidden by mutableStateOf(false)
    var inspectorHidden by mutableStateOf(false)
}

internal val LocalWorkspacePanes = staticCompositionLocalOf<WorkspacePaneSettings?> { null }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PanelToggle(left: Boolean, docked: Boolean, activate: () -> Unit) {
    val label = when {
        left && docked -> "Свернуть библиотеку"
        left -> "Открыть библиотеку"
        docked -> "Свернуть инспектор"
        else -> "Сведения о сеансе"
    }
    TooltipArea(tooltip = {
        Surface {
            Text(
                label, Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall
            )
        }
    }) {
        InstrumentIconKey(
            activate,
            Modifier.size(36.dp).testTag(if (left) "library_open" else "inspector_toggle")
                .semantics { contentDescription = label }
        ) {
            Canvas(Modifier.size(19.dp, 16.dp)) {
                val rim = 1.2.dp.toPx()
                drawRoundRect(
                    LightGuide.ink, Offset(rim, rim), Size(size.width - 2 * rim, size.height - 2 * rim),
                    CornerRadius(2.dp.toPx()), style = Stroke(rim)
                )
                val split = size.width * if (left) .34f else .66f
                drawLine(
                    if (docked) LightGuide.accent else LightGuide.rim,
                    Offset(split, 2 * rim), Offset(split, size.height - 2 * rim), rim
                )
                val mid = size.width * if (left) .65f else .35f
                val tip = (if (left == docked) -1 else 1) * 2.dp.toPx()
                drawLine(LightGuide.ink, Offset(mid - tip, center.y - 2.8.dp.toPx()), Offset(mid + tip, center.y), rim)
                drawLine(LightGuide.ink, Offset(mid + tip, center.y), Offset(mid - tip, center.y + 2.8.dp.toPx()), rim)
            }
        }
    }
}

internal class DesktopPaneWidths(private val width: Dp, private val state: WorkspacePaneSettings = WorkspacePaneSettings()) {
    val contentPadding = if (width > 760.dp) (width * .022f).coerceIn(16.dp, 34.dp) else 16.dp
    val canDockLibrary = width > 760.dp
    val canDockInspector = width >= 1140.dp
    val dockLibrary = canDockLibrary && !state.libraryHidden
    val dockInspector = canDockInspector && !state.inspectorHidden
    private val centerReserve = 414.dp

    // Leave room for a nested cassette name, probe and menu. A hand-set width still wins.
    private val preferredLibrary = state.libraryWidth ?: (width * .1745f).coerceIn(254.dp, 260.dp)
    private val preferredInspector = state.inspectorWidth ?: (width * .19f).coerceIn(228.dp, 280.dp)
    private val maximumLibrary = (width - centerReserve - if (dockInspector) 212.dp else 0.dp).coerceIn(218.dp, 540.dp)
    val library = if (canDockLibrary) preferredLibrary.coerceIn(218.dp, maximumLibrary) else minOf(width * .88f, 348.dp)
    private val maximumInspector = (width - centerReserve - if (dockLibrary) library else 0.dp).coerceIn(212.dp, 540.dp)
    val inspector = if (canDockInspector) preferredInspector.coerceIn(212.dp, maximumInspector) else minOf(width * .88f, 380.dp)

    fun resize(left: Boolean, proposed: Dp) {
        if (left) {
            val available = width - centerReserve - if (dockInspector) inspector else 0.dp
            state.libraryWidth = proposed.coerceIn(218.dp, minOf(maximumLibrary, available).coerceAtLeast(218.dp))
        } else {
            state.inspectorWidth = proposed.coerceIn(212.dp, maximumInspector)
        }
    }
}

/** Separate from the row content so resizing cannot select a profile or start a library drag. */
@Composable
internal fun PaneGrip(left: Boolean, panes: DesktopPaneWidths) {
    val current by rememberUpdatedState(panes)
    val density = LocalDensity.current
    val label = if (left) "Ширина библиотеки" else "Ширина инспектора"
    fun width() = if (left) current.library else current.inspector
    fun nudge(step: Dp) = current.resize(left, width() + if (left) step else -step)
    Box(
        Modifier.width(10.dp).fillMaxHeight().background(LightGuide.well)
            .testTag(if (left) "library_grip" else "inspector_grip")
            .semantics {
                contentDescription = label
                stateDescription = "${width().value.toInt()} dp"
                customActions = listOf(
                    CustomAccessibilityAction("Увеличить") {
                        current.resize(left, width() + 16.dp)
                        true
                    },
                    CustomAccessibilityAction("Уменьшить") {
                        current.resize(left, width() - 16.dp)
                        true
                    }
                )
            }
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) {
                    false
                } else {
                    when (e.key) {
                        Key.DirectionLeft -> {
                            nudge((-16).dp)
                            true
                        }
                        Key.DirectionRight -> {
                            nudge(16.dp)
                            true
                        }
                        else -> false
                    }
                }
            }.focusable().pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)))
            .pointerInput(left, density) {
                var origin = 0.dp
                var dragged = 0f
                detectHorizontalDragGestures(onDragStart = {
                    origin = width()
                    dragged = 0f
                }) { change, delta ->
                    change.consume()
                    dragged += if (left) delta else -delta
                    current.resize(left, origin + with(density) { dragged.toDp() })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(7.dp, 40.dp)) {
            for (i in 0..4) {
                val y = center.y + (i - 2) * 5.dp.toPx()
                drawLine(LightGuide.rim, Offset(1.dp.toPx(), y), Offset(size.width - 1.dp.toPx(), y), 1.dp.toPx())
            }
        }
    }
}
