package app.lernet.ui.routes

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentChoice
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.icons.LerNetSymbols
import io.github.xingray.compose.infinitecanvas.CanvasMode
import io.github.xingray.compose.infinitecanvas.CanvasNode
import io.github.xingray.compose.infinitecanvas.InfiniteCanvas
import io.github.xingray.compose.infinitecanvas.InfiniteCanvasConfig
import io.github.xingray.compose.infinitecanvas.InfiniteCanvasState

/** One viewport, grid and touch engine for VPN, Expert and simulator graphs. */
@Composable
internal fun rememberSchemaCanvasState(key: Any): InfiniteCanvasState {
    var savedScale by rememberSaveable(key) { mutableStateOf(1f) }
    var savedX by rememberSaveable(key) { mutableStateOf(0f) }
    var savedY by rememberSaveable(key) { mutableStateOf(0f) }
    var savedPan by rememberSaveable(key) { mutableStateOf(true) }
    val state = remember(key) { InfiniteCanvasState().also {
        it.switchMode(if (savedPan) CanvasMode.Pan else CanvasMode.Select)
        it.viewport.scale = savedScale
        it.viewport.offset = Offset(savedX, savedY)
    } }
    LaunchedEffect(state) {
        snapshotFlow { Triple(state.viewport.scale, state.viewport.offset.x, state.viewport.offset.y) }.collect {
            savedScale = it.first; savedX = it.second; savedY = it.third
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.canvasMode == CanvasMode.Pan }.collect { savedPan = it }
    }
    return state
}

@Composable
internal fun SchemaCanvas(state: InfiniteCanvasState, nodes: List<CanvasNode>, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val pinch = Modifier.pointerInput(state) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.count { it.pressed && it.previousPressed } >= 2) {
                    val anchor = event.calculateCentroid(useCurrent = false)
                    state.viewport.zoomBy(event.calculateZoom(), anchor)
                    state.viewport.offset += event.calculatePan()
                    event.changes.forEach { it.consume() }
                }
            } while (event.changes.any { it.pressed })
        }
    }
    InfiniteCanvas(modifier = modifier.then(pinch), state = state, nodes = nodes, config = InfiniteCanvasConfig(
        showGrid = true, showBottomControls = false, backgroundColor = scheme.surface,
        gridColor = scheme.outline.copy(alpha = 0.35f),
    ))
}

@Composable
internal fun SchemaCanvasControls(
    state: InfiniteCanvasState, onCenter: () -> Unit,
    frameLabel: String = stringResource(R.string.branch_map_fit),
    onAlign: (() -> Unit)? = null, onHelp: (() -> Unit)? = null, zoomAnchor: Offset = Offset.Zero,
    modifier: Modifier = Modifier,
    overview: @Composable () -> Unit = {},
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val compact = maxWidth < 480.dp || LocalDensity.current.fontScale > 1.3f
        val showPercentage = maxWidth >= 310.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            overview()
            val hand = state.canvasMode == CanvasMode.Pan
            InstrumentChoice(hand, { state.switchMode(if (hand) CanvasMode.Select else CanvasMode.Pan) },
                label = { Icon(LerNetSymbols.pan(), contentDescription = stringResource(R.string.canvas_pan)) })
            val zoomOutLabel = stringResource(R.string.expert_graph_zoom_out)
            InstrumentIconKey({ state.viewport.zoomBy(0.8f, zoomAnchor) }, enabled = state.viewport.scale > 0.1f,
                modifier = Modifier.testTag("branch-map-zoom-out").semantics { contentDescription = zoomOutLabel }) {
                KeyIcon(KeyGlyph.Remove)
            }
            if (showPercentage) Text("${state.viewport.scalePercent}%", style = MaterialTheme.typography.labelLarge)
            InstrumentIconKey({ state.viewport.zoomBy(1.25f, zoomAnchor) }, modifier = Modifier.testTag("branch-map-zoom-in"), enabled = state.viewport.scale < 5f) {
                KeyIcon(KeyGlyph.Add, description = stringResource(R.string.expert_graph_zoom_in))
            }
            if (compact) {
                InstrumentIconKey(onCenter, Modifier.testTag("branch-map-fit")) { KeyIcon(KeyGlyph.FitView, description = frameLabel) }
                if (onHelp != null || onAlign != null) {
                    var expanded by remember { mutableStateOf(false) }
                    Box {
                        InstrumentIconKey({ expanded = true }) { KeyIcon(KeyGlyph.MoreHorizontal, description = stringResource(R.string.expert_more)) }
                        InstrumentMenu(expanded, { expanded = false }) {
                            onAlign?.let { InstrumentMenuItem({ Text(stringResource(R.string.expert_align_graph)) }, { expanded = false; it() }) }
                            onHelp?.let { InstrumentMenuItem({ Text(stringResource(R.string.canvas_help)) }, { expanded = false; it() }) }
                        }
                    }
                }
            } else {
                InstrumentAuxKey(onCenter, Modifier.testTag("branch-map-fit")) { Text(frameLabel) }
                onAlign?.let { InstrumentAuxKey(it) { Text(stringResource(R.string.expert_align_graph)) } }
                onHelp?.let { InstrumentIconKey(it) { Icon(LerNetSymbols.help(), contentDescription = stringResource(R.string.canvas_help)) } }
            }
        }
    }
}

/** Reframe the existing board around one branch. Moving the camera never edits a rule. */
internal fun frameBranch(state: InfiniteCanvasState, size: IntSize, cards: List<Rect>, margin: Float): Boolean {
    if (size.width <= 0 || size.height <= 0 || cards.isEmpty()) return false
    val bounds = Rect(cards.minOf { it.left }, cards.minOf { it.top }, cards.maxOf { it.right }, cards.maxOf { it.bottom })
    val fit = minOf((size.width - 2*margin).coerceAtLeast(1f) / bounds.width.coerceAtLeast(1f),
        (size.height - 2*margin).coerceAtLeast(1f) / bounds.height.coerceAtLeast(1f), 1f).coerceAtLeast(.1f)
    state.viewport.scale = fit
    state.viewport.offset = Offset(size.width / 2f, size.height / 2f) - bounds.center * fit
    return true
}
