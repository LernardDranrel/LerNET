package app.lernet.ui.routes

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.lernet.ui.controls.PcbAddress
import app.lernet.ui.controls.PcbFrame
import app.lernet.ui.controls.pcbContextMenu
import app.lernet.ui.motion.rememberReduceMotion
import io.github.xingray.compose.infinitecanvas.CanvasNode
import io.github.xingray.compose.infinitecanvas.CanvasNodeState
import io.github.xingray.compose.infinitecanvas.InfiniteCanvasState

/** Layout uses board units. Canvas node positions use pixels before the viewport's pan and zoom. */
internal class PcbViewport(
    val board: AndroidPcbBoard,
    val canvas: InfiniteCanvasState,
    val density: Float,
    sizeState: MutableState<IntSize>,
    private val holders: MutableMap<String, CanvasNodeState>,
) {
    var size by sizeState
    val factor get() = canvas.viewport.scale * density
    val origin get() = canvas.viewport.offset
    val width get() = size.width / density

    fun node(
        key: String,
        tag: String,
        action: (() -> Unit)? = null,
        onMenu: (() -> Unit)? = null,
        content: @Composable (PcbFrame) -> Unit,
    ): CanvasNode {
        val part = board.parts.getValue(key)
        val position = board.cards.getValue(key).topLeft * density
        val holder = holders.getOrPut(key) { CanvasNodeState(position.x, position.y, fixed = true) }
        return CanvasNode(key, state = holder, content = {
            var surface = Modifier.testTag(tag)
            if (action != null) surface = surface.pcbContextMenu(onMenu).clickable(onClick = action)
            content(PcbFrame(part.width, part.height, surface))
        })
    }

    fun syncNodes() {
        holders.keys.retainAll(board.cards.keys)
        board.cards.forEach { (key, rect) ->
            holders[key]?.let {
                it.x = rect.left * density
                it.y = rect.top * density
            }
        }
    }

    fun zoomAnchor(selectedKey: String?) = boardZoomAnchor(canvas, size, selectedKey?.let(board.cards::get), density)
}

@Composable
internal fun rememberPcbViewport(owner: Any, board: AndroidPcbBoard): PcbViewport {
    val canvas = rememberSchemaCanvasState(owner)
    val size = remember { mutableStateOf(IntSize.Zero) }
    val holders = remember(owner) { mutableMapOf<String, CanvasNodeState>() }
    val view = PcbViewport(board, canvas, LocalDensity.current.density, size, holders)
    LaunchedEffect(owner, board.cards, view.density) { view.syncNodes() }
    return view
}

internal class PcbSignals(
    val copper: Map<PcbBoardEdge, List<Offset>>,
    val lit: Set<PcbBoardEdge>,
    val playback: List<PcbBoardEdge>,
    val run: Int?,
    val animate: Boolean = true,
)

@Composable
internal fun BoxScope.PcbScene(
    view: PcbViewport,
    navigation: AndroidPcbNavigation,
    signals: PcbSignals,
    nodes: List<CanvasNode>,
    overview: Boolean,
    onEmptyTap: (() -> Unit)?,
) {
    val board = view.board
    val reduced = rememberReduceMotion()
    val progress = remember { Animatable(1f) }
    LaunchedEffect(signals.playback, reduced, signals.animate, signals.run) {
        if (reduced || signals.playback.isEmpty() || !signals.animate) {
            progress.snapTo(1f)
        } else {
            progress.snapTo(0f)
            progress.animateTo(1f, tween((signals.playback.size * 410).coerceIn(750, 2400), easing = LinearEasing))
        }
    }
    val (headers, headerBounds) = pcbLaneHeaders(board.layout, board.branchKeys, navigation, view.density, board.cards.keys)
    PcbBoardLayer(view, navigation.active, signals) { progress.value }
    val pixelCards = board.cards.mapValues { (_, card) -> card.project(view.density) }
    SchemaCanvas(
        view.canvas, nodes + headers, Modifier.fillMaxSize().testTag("expert-branch-map"), navigation,
        pixelCards + headerBounds, onEmptyTap = onEmptyTap,
    )
    if (overview && board.layout.rules.isNotEmpty() && navigation.active == null && view.size.height > 180f * view.density) {
        BoardOverview(
            view.canvas, pixelCards.values.toList(), view.size, navigation,
            Modifier.align(Alignment.BottomStart).padding(6.dp).size(95.dp, 57.dp)
        )
    }
}

internal class PcbControlActions(
    val workspace: PcbWorkspaceActions?,
    val onAlign: (() -> Unit)?,
    val wiring: Boolean = false,
    val wireInputs: (() -> Unit)? = null,
    val onLocate: (PcbAddress) -> Unit,
)
