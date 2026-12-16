package app.lernet.ui.routes

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.PcbDirectory
import app.lernet.ui.controls.PcbLocatorDialog
import app.lernet.ui.controls.PcbLocatorKey
import app.lernet.ui.controls.pcbZoomLabel
import io.github.xingray.compose.infinitecanvas.CanvasMode
import io.github.xingray.compose.infinitecanvas.CanvasNode
import io.github.xingray.compose.infinitecanvas.InfiniteCanvasState
import kotlin.math.roundToInt

internal val BoardPixelsPerUnit = SemanticsPropertyKey<Float>("BoardPixelsPerUnit")

/** One viewport, grid and touch engine for VPN, Expert and simulator graphs. */
@Composable
internal fun rememberSchemaCanvasState(key: Any): InfiniteCanvasState {
    var savedScale by rememberSaveable(key) { mutableFloatStateOf(1f) }
    var savedX by rememberSaveable(key) { mutableFloatStateOf(0f) }
    var savedY by rememberSaveable(key) { mutableFloatStateOf(0f) }
    var savedPan by rememberSaveable(key) { mutableStateOf(true) }
    val state = remember(key) {
        InfiniteCanvasState().also {
            it.switchMode(if (savedPan) CanvasMode.Pan else CanvasMode.Select)
            it.viewport.scale = savedScale
            it.viewport.offset = Offset(savedX, savedY)
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { Triple(state.viewport.scale, state.viewport.offset.x, state.viewport.offset.y) }.collect {
            savedScale = it.first
            savedX = it.second
            savedY = it.third
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.canvasMode == CanvasMode.Pan }.collect { savedPan = it }
    }
    return state
}

@Composable
internal fun SchemaCanvas(
    state: InfiniteCanvasState,
    nodes: List<CanvasNode>,
    modifier: Modifier = Modifier,
    navigation: AndroidPcbNavigation? = null,
    pixelBounds: Map<String, Rect> = emptyMap(),
    onEmptyTap: (() -> Unit)? = null,
) {
    val current by rememberUpdatedState(navigation)
    val emptyTap by rememberUpdatedState(onEmptyTap)
    val blank = if (onEmptyTap != null) {
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Final)
                if (!currentEvent.buttons.isSecondaryPressed && waitForUpOrCancellation(PointerEventPass.Final) != null) {
                    emptyTap?.invoke()
                }
            }
        }
    } else {
        Modifier
    }
    val pinch = Modifier.pointerInput(state) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.count { it.pressed && it.previousPressed } >= 2) {
                    val anchor = event.calculateCentroid(useCurrent = false)
                    zoomBoard(state, event.calculateZoom(), anchor)
                    state.viewport.offset += event.calculatePan()
                    current?.constrain()
                    event.changes.forEach { it.consume() }
                }
            } while (event.changes.any { it.pressed })
        }
    }
    val pan = Modifier.pointerInput(state) {
        detectDragGestures { pointer, distance ->
            pointer.consume()
            state.viewport.offset += distance
            current?.constrain()
        }
    }
    val unit = LocalDensity.current.density * state.viewport.scale
    BoxWithConstraints(modifier.then(pinch).then(pan).then(blank).semantics { this[BoardPixelsPerUnit] = unit }) {
        val viewport = state.viewport
        val density = LocalDensity.current
        val screen = Rect(Offset.Zero, Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()))
        // Keep a margin for the board captions and the largest full-size plate.
        val nearby = screen.inflate(with(density) { 240.dp.toPx() } * viewport.scale)
        nodes.forEach { node ->
            val at = viewport.worldToScreen(Offset(node.state.x, node.state.y))
            val visible = pixelBounds[node.id]?.let { screen.overlaps(it.project(viewport.scale, viewport.offset)) }
                ?: nearby.contains(at)
            if (visible) {
                key(node.id) {
                    Box(
                        Modifier.offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }
                            // A tall LCD can be much larger than the viewport before zoom.
                            .wrapContentSize(Alignment.TopStart, unbounded = true)
                            .graphicsLayer {
                                scaleX = viewport.scale
                                scaleY = viewport.scale
                                transformOrigin = TransformOrigin(0f, 0f)
                            }.then(node.modifier)
                    ) { node.content() }
                }
            }
        }
    }
}

@Composable
internal fun BoxScope.SchemaCanvasControls(
    view: PcbViewport,
    navigation: AndroidPcbNavigation,
    selectedKey: String?,
    controls: PcbControlActions,
    outletTitles: @Composable () -> List<String>,
) {
    val board = view.board
    val plan = board.plan
    val workspace = controls.workspace
    val state = view.canvas
    var locating by rememberSaveable { mutableStateOf(false) }
    val hasLocator = board.layout.rules.isNotEmpty() || plan.sockets.isNotEmpty()
    if (locating && hasLocator) {
        PcbLocatorDialog(
            board.layout, board.branchKeys, PcbDirectory(plan.panels, plan.parents, outletTitles()),
            onPart = {
                navigation.locate(it)
                controls.onLocate(it)
            },
            onFit = { navigation.pick(it, whole = true) },
            onDismiss = { locating = false },
        )
    }
    var localMenu by remember { mutableStateOf(false) }
    val wireActive = controls.wiring && state.canvasMode == CanvasMode.Select
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val fitsKey = !wireActive && view.width >= (if (workspace == null) 302 else 254) + 32 * (scale - 1f)
    val close = { if (workspace != null) workspace.closeCameraMenu() else localMenu = false }
    val onCenter = {
        workspace?.clear?.invoke()
        navigation.show(null)
    }
    val dock = Modifier.align(Alignment.BottomEnd).padding(6.dp)
    Row(dock, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        BoardEditKeys(view, scale, wireActive, controls, fitsKey && hasLocator) { locating = true }
        Box {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                InstrumentAuxKey(onCenter, Modifier.testTag("branch-map-fit").semantics { contentDescription = "Вся плата" }) {
                    KeyIcon(KeyGlyph.FitView)
                    Text(pcbZoomLabel(state.viewport.scale), style = MaterialTheme.typography.labelLarge)
                }
                if (workspace == null) {
                    InstrumentIconKey({ localMenu = true }) {
                        KeyIcon(KeyGlyph.MoreHorizontal, description = "Масштаб и положение")
                    }
                }
            }
            InstrumentMenu(workspace?.cameraMenuOpen ?: localMenu, close) {
                val locate = hasLocator && (!fitsKey || workspace?.addFirst != null)
                CameraMenu(state, controls, wireActive, locate, { locating = true }, close) {
                    zoomBoard(state, it, view.zoomAnchor(selectedKey))
                    navigation.constrain()
                }
            }
        }
    }
}

@Composable
private fun BoardEditKeys(
    view: PcbViewport,
    scale: Float,
    wireActive: Boolean,
    controls: PcbControlActions,
    showLocator: Boolean,
    locate: () -> Unit,
) {
    val viewportWidth = view.width
    val workspace = controls.workspace
    val wireInputs = controls.wireInputs
    if (wireActive) {
        if (wireInputs != null) {
            InstrumentIconKey(wireInputs, Modifier.testTag("wire_inputs")) {
                KeyIcon(KeyGlyph.Branch, description = stringResource(R.string.wire_inputs))
            }
        }
        InstrumentAuxKey(
            { view.canvas.switchMode(CanvasMode.Pan) },
            Modifier.testTag("pcb-end-wire")
                .semantics { contentDescription = "Завершить соединение" }
        ) {
            if (viewportWidth < 271 * scale) {
                KeyIcon(KeyGlyph.Close)
            } else {
                Text(if (viewportWidth < 465 * scale) "Завершить" else "Завершить соединение")
            }
        }
    } else if (workspace?.addFirst != null) {
        InstrumentCommand(workspace.addFirst, Modifier.testTag("pcb-first-rule")) {
            KeyIcon(KeyGlyph.Add, description = if (viewportWidth < 236 * scale) "Добавить правило" else null)
            if (viewportWidth >= 236 * scale) Text(if (viewportWidth > 420 * scale) "Добавить первое правило" else "Правило")
        }
    } else if (showLocator) {
        PcbLocatorKey(locate)
    }
}

@Composable
private fun CameraMenu(
    state: InfiniteCanvasState,
    controls: PcbControlActions,
    wireActive: Boolean,
    showLocator: Boolean,
    locate: () -> Unit,
    close: () -> Unit,
    zoom: (Float) -> Unit,
) {
    val onAlign = controls.onAlign
    if (showLocator) {
        InstrumentMenuItem({ Text("Найти на плате") }, {
            close()
            locate()
        }, Modifier.testTag("pcb-locate"))
    }
    InstrumentMenuItem(
        { Text(stringResource(R.string.expert_graph_zoom_in)) },
        {
            zoom(1.25f)
            close()
        },
        Modifier.testTag("branch-map-zoom-in"), enabled = state.viewport.scale < 2.65f
    )
    InstrumentMenuItem(
        { Text(stringResource(R.string.expert_graph_zoom_out)) },
        {
            zoom(.8f)
            close()
        },
        Modifier.testTag("branch-map-zoom-out"), enabled = state.viewport.scale > BOARD_MIN_ZOOM
    )
    if (controls.wiring && controls.workspace?.addFirst == null) {
        InstrumentMenuItem({
            Text(if (wireActive) "Завершить соединение" else "Соединить платы")
        }, {
            state.switchMode(if (wireActive) CanvasMode.Pan else CanvasMode.Select)
            close()
        }, Modifier.testTag("pcb-wire-mode"))
    }
    if (onAlign != null) {
        InstrumentMenuItem(
            { Text(stringResource(R.string.expert_align_graph)) }, {
                close()
                onAlign()
            },
            Modifier.testTag("branch-map-arrange")
        )
    }
}

/** Reframe the existing board around one branch. Moving the camera never edits a rule. */
internal fun frameBranch(state: InfiniteCanvasState, size: IntSize, cards: List<Rect>, margin: Float, bottom: Float = 0f): Boolean {
    if (size.width <= 0 || size.height <= 0 || cards.isEmpty()) return false
    val bounds = Rect(cards.minOf { it.left }, cards.minOf { it.top }, cards.maxOf { it.right }, cards.maxOf { it.bottom })
    val height = (size.height - bottom).coerceAtLeast(1f)
    val fit = minOf(
        (size.width - 2 * margin).coerceAtLeast(1f) / bounds.width.coerceAtLeast(1f),
        (height - 2 * margin).coerceAtLeast(1f) / bounds.height.coerceAtLeast(1f), 1.25f
    ).coerceAtLeast(BOARD_MIN_ZOOM)
    state.viewport.scale = fit
    state.viewport.offset = Offset(size.width / 2f, height / 2f) - bounds.center * fit
    return true
}

private const val BOARD_MIN_ZOOM = .00001f

internal fun boardZoomAnchor(state: InfiniteCanvasState, size: IntSize, selected: Rect?, density: Float): Offset {
    val window = Rect(0f, 0f, size.width.toFloat(), size.height.toFloat())
    return selected?.let { state.viewport.worldToScreen(it.center * density) }?.takeIf(window::contains) ?: window.center
}

private fun zoomBoard(state: InfiniteCanvasState, factor: Float, anchor: Offset) {
    val viewport = state.viewport
    val previous = viewport.scale
    val next = (previous * factor).coerceIn(BOARD_MIN_ZOOM, 2.65f)
    viewport.offset = anchor - (anchor - viewport.offset) * (next / previous)
    viewport.scale = next
}
