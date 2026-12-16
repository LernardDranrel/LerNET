package app.lernet.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.PcbCamera
import app.lernet.ui.controls.PcbLocatorDialog
import app.lernet.ui.controls.RoutePcbBranchHeader
import app.lernet.ui.controls.SelectedWireBar
import app.lernet.ui.controls.branchFrame
import app.lernet.ui.controls.constrainPcbCamera
import app.lernet.ui.controls.drawPcbLanes
import app.lernet.ui.controls.drawRoutePcb
import app.lernet.ui.controls.openingPcbCamera
import app.lernet.ui.controls.pcbOverviewScale
import app.lernet.ui.controls.pcbRect
import app.lernet.ui.controls.readablePcbCamera
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun RouteEditorCanvas(
    owner: Any,
    bounds: Rect,
    modifier: Modifier = Modifier,
    overview: RouteMapOverview,
    tools: RouteCameraTools = RouteCameraTools(),
    connections: DrawScope.(RouteCanvasTransform) -> Unit,
    content: @Composable BoxScope.(RouteCanvasTransform) -> Unit,
) = BoxWithConstraints(modifier) {
    val density = LocalDensity.current.density
    val viewport = IntSize(constraints.maxWidth, constraints.maxHeight)
    val activeBranch = rememberSaveable(owner) {
        mutableStateOf(overview.initialBranch ?: overview.branches.firstOrNull()?.id?.takeIf { maxWidth < 580.dp })
    }
    val transformSaver = remember {
        listSaver<RouteCanvasTransform, Float>(
            save = { listOf(it.zoom, it.pan.x, it.pan.y) },
            restore = { RouteCanvasTransform(it[0], Offset(it[1], it[2])) },
        )
    }
    val frame = RouteFrame(bounds, viewport, density, overview)
    val session = RouteCamera(
        frame, owner, tools,
        activeBranch,
        rememberSaveable(owner, stateSaver = transformSaver) { mutableStateOf(frame.fit(activeBranch.value)) },
        rememberSaveable(owner) { mutableStateOf(false) },
        remember(owner) { FocusRequester() },
        remember(owner) { mutableStateOf(false) },
    )
    session.Board(connections, content)
}

private class RouteFrame(val bounds: Rect, val viewport: IntSize, val density: Float, val overview: RouteMapOverview) {
    val viewportSize = Size(viewport.width.toFloat(), viewport.height.toFloat())
    fun branchFrame(id: String?): Rect? {
        val layout = overview.layout
        val lane = layout.lanes.firstOrNull { it.rootId == id } ?: return null
        return layout.branchFrame(lane)
    }
    fun fit(id: String?, whole: Boolean = false) =
        RouteCanvasTransform.fit(bounds, viewport, density, branchFrame(id), whole)
}

private class RouteCamera(
    private val frame: RouteFrame,
    private val owner: Any,
    private val tools: RouteCameraTools,
    active: MutableState<String?>,
    position: MutableState<RouteCanvasTransform>,
    positioned: MutableState<Boolean>,
    private val focus: FocusRequester,
    locator: MutableState<Boolean>,
) {
    private val viewport = frame.viewport
    private val viewportSize = frame.viewportSize
    private val density = frame.density
    private val overview = frame.overview
    private val bounds = frame.bounds
    private var activeBranch by active
    private var transform by position
    private var fitted by positioned
    private var locating by locator
    private val openLocator: (() -> Unit)? = if (overview.directory == null) null else ({ locating = true })

    private fun update(next: RouteCanvasTransform) {
        val camera = constrainPcbCamera(PcbCamera(next.zoom, next.pan), bounds, viewportSize, density, clearControls = true)
        transform = RouteCanvasTransform(camera.scale, camera.offset)
    }
    private fun focusBranch(id: String?, whole: Boolean = false) {
        activeBranch = id
        transform = frame.fit(id, whole)
        fitted = true
    }
    private fun pickBranch(id: String, whole: Boolean = false) {
        focusBranch(id, whole)
        overview.onBranch(id)
    }
    private fun zoom(requested: Float, anchor: Offset = Offset(viewport.width / 2f, viewport.height / 2f)) {
        val next = transform.zoomAt(requested, anchor, minOf(.25f, frame.fit(null).zoom), 2.2f)
        update(next)
        fitted = true
    }
    private fun fitAll() {
        focusBranch(null, whole = true)
    }

    @Composable
    private fun FollowSelection() {
        val reveal = tools.reveal
        LaunchedEffect(owner) { focus.requestFocus() }
        LaunchedEffect(overview.wires?.selected?.label, overview.wires?.dialogOpen) {
            if (overview.wires?.dialogOpen == false) focus.requestFocus()
        }
        LaunchedEffect(owner, viewport, bounds, overview.branches, overview.dragging, reveal) {
            if (overview.dragging) fitted = true
            if (viewport.width <= 0 || viewport.height <= 0) return@LaunchedEffect
            if (reveal != null) {
                update(transform.reveal(reveal, viewport, density))
                fitted = true
                tools.onRevealed()
            } else if (!fitted) {
                val part = overview.layout.rules[PolicyCanvasKeys.nodeId(overview.selected)]
                    ?: overview.layout.rules[activeBranch] ?: overview.layout.rules.values.firstOrNull()
                val pose = openingPcbCamera(bounds, frame.branchFrame(activeBranch), part?.pcbRect(), viewportSize, density)
                transform = RouteCanvasTransform(pose.scale, pose.offset)
                fitted = true
            } else {
                if (activeBranch != null && overview.branches.none { it.id == activeBranch }) activeBranch = null
                update(transform)
            }
        }
        LaunchedEffect(overview.probeRun, viewport) {
            val run = overview.probeRun
            val branch = overview.probeBranch
            if (run != null && branch != null && viewport.width > 0) focusBranch(branch, whole = true)
        }
    }

    private fun pan(event: KeyEvent): Boolean {
        val direction = when (event.key) {
            Key.DirectionLeft -> Offset(-1f, 0f)
            Key.DirectionRight -> Offset(1f, 0f)
            Key.DirectionUp -> Offset(0f, -1f)
            else -> Offset(0f, 1f)
        }
        return if (event.isCtrlPressed) {
            overview.moveSelected?.invoke(direction * 8f)
            overview.moveSelected != null
        } else {
            update(transform.copy(pan = transform.pan - direction * (48f * density)))
            fitted = true
            true
        }
    }

    private fun zoomKey(event: KeyEvent): Boolean = when (event.key) {
        Key.Plus, Key.Equals, Key.NumPadAdd -> {
            zoom(transform.zoom + .15f)
            true
        }
        Key.Minus, Key.NumPadSubtract -> {
            zoom(transform.zoom - .15f)
            true
        }
        Key.Zero, Key.NumPad0 -> {
            fitAll()
            true
        }
        else -> false
    }

    private fun handleWireKey(key: Key): Boolean {
        val wires = overview.wires ?: return false
        return when (key) {
            Key.Escape -> {
                wires.selected?.clear?.invoke() ?: wires.finish()
                true
            }
            Key.Delete, Key.Backspace -> {
                if (key == Key.Delete) wires.selected?.disconnect?.invoke()
                true
            }
            else -> false
        }
    }

    private fun handleKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown || locating || overview.wires?.dialogOpen == true) return false
        if (handleWireKey(event.key)) return true
        return when {
            event.isCtrlPressed && event.key == Key.G && openLocator != null -> {
                openLocator()
                true
            }
            event.key in listOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight) -> pan(event)
            event.isCtrlPressed -> zoomKey(event)
            else -> false
        }
    }

    @Composable
    private fun gestures(): Modifier {
        val wheel by rememberUpdatedState<(Offset, Offset, Boolean) -> Unit> { delta, at, shift ->
            if (shift || abs(delta.x) > abs(delta.y)) {
                // Shift+wheel may arrive as a vertical wheel event or already translated by the OS.
                val x = if (delta.x != 0f) delta.x else delta.y
                update(transform.copy(pan = transform.pan - Offset(x * 52f * density, 0f)))
                fitted = true
            } else if (delta.y != 0f) {
                zoom(transform.zoom - delta.y * .08f, at)
            }
        }
        val navigate by rememberUpdatedState<(Offset, Offset, Float) -> Unit> { anchor, delta, ratio ->
            if (!overview.dragging) {
                val next = if (ratio == 1f) {
                    transform
                } else {
                    transform.zoomAt(transform.zoom * ratio, anchor, minOf(.25f, frame.fit(null).zoom), 2.2f)
                }
                update(next.copy(pan = next.pan + delta))
                fitted = true
            }
        }
        return Modifier.onPreviewKeyEvent(::handleKey).focusable().pointerInput(owner) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type == PointerEventType.Scroll) {
                        event.changes.firstOrNull()?.let { wheel(it.scrollDelta, it.position, event.keyboardModifiers.isShiftPressed) }
                        event.changes.forEach { it.consume() }
                    }
                }
            }
        }.pointerInput(owner) {
            // A gesture begun on a plate is still navigation. A deliberate mouse move
            // consumes changes below this handler before they reach the board.
            detectTransformGestures { at, delta, ratio, _ -> navigate(at, delta, ratio) }
        }
    }

    @Composable
    fun Board(
        connections: DrawScope.(RouteCanvasTransform) -> Unit,
        content: @Composable BoxScope.(RouteCanvasTransform) -> Unit,
    ) {
        FollowSelection()
        Box(Modifier.fillMaxSize().clipToBounds().background(LightGuide.surface).focusRequester(focus).then(gestures())) {
            Canvas(Modifier.fillMaxSize()) {
                drawRoutePcb(
                    Rect(transform.project(bounds.topLeft, density), transform.project(bounds.bottomRight, density)),
                    transform.zoom * density
                )
                drawPcbLanes(overview.layout, activeBranch, transform.zoom * density, transform.pan)
                connections(transform)
            }
            content(transform)
            Headers()
            Controls()
            Locate()
        }
    }

    @Composable
    private fun Headers() {
        val factor = transform.zoom * density
        val screen = Rect(Offset.Zero, viewportSize)
        overview.layout.lanes.zip(overview.branches).forEach { (lane, key) ->
            val origin = Offset(lane.plate.x + 14f, lane.plate.y + 4f)
            val body = Size(lane.plate.width - 22f, 33f)
            if (screen.overlaps(Rect(transform.project(origin, density), body * factor))) {
                RouteEditorPositioned(origin, transform) {
                    RoutePcbBranchHeader(key, { pickBranch(key.id, whole = true) }, Modifier.size(body.width.dp, body.height.dp))
                }
            }
        }
    }

    @Composable
    private fun BoxScope.Controls() {
        if (overview.wires == null && activeBranch == null && overview.layout.rules.isNotEmpty()) {
            RouteMapMiniature(
                overview, bounds, viewport, transform, ::fitAll
            ) { point ->
                val center = Offset(viewport.width / 2f, viewport.height / 2f)
                val zoom = pcbOverviewScale(transform.zoom, viewport.width / density)
                update(RouteCanvasTransform(zoom, center - point * (density * zoom)))
                fitted = true
            }
        }
        val inspected = overview.wires?.selected
        if (inspected != null) {
            SelectedWireBar(
                inspected.label, inspected.disconnect, inspected.clear,
                Modifier.align(Alignment.BottomCenter).padding(8.dp)
            )
        } else {
            RouteMapToolbar(
                MapCamera(transform.zoom, { zoom(transform.zoom * it) }, ::fitAll, tools.onArrange),
                Modifier.align(Alignment.BottomEnd).padding(8.dp),
                menu = tools,
                locate = openLocator,
                addFirst = overview.addFirst,
                compact = viewportSize.width < (if (overview.wires == null) 300f else 440f) * density * LocalDensity.current.fontScale
                    .coerceAtLeast(1f),
                wires = overview.wires
            )
        }
    }

    @Composable
    private fun Locate() {
        if (locating && overview.directory != null) {
            PcbLocatorDialog(
                overview.layout, overview.branches, overview.directory.invoke(),
                onPart = { address ->
                    activeBranch = address.rule?.let(overview.layout::laneFor)?.rootId
                    val pose = readablePcbCamera(bounds, address.bounds, viewportSize, density, address.focus)
                    transform = RouteCanvasTransform(pose.scale, pose.offset)
                    fitted = true
                    overview.onLocate(address)
                },
                onFit = { pickBranch(it, whole = true) },
                onDismiss = {
                    locating = false
                    focus.requestFocus()
                }
            )
        }
    }
}

@Composable
internal fun RouteEditorPositioned(
    point: Offset,
    transform: RouteCanvasTransform,
    z: Float = 0f,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current.density
    Box(
        Modifier.offset {
            val screen = transform.project(point, density)
            IntOffset(screen.x.roundToInt(), screen.y.roundToInt())
        }.zIndex(z)
            // Measure the physical module before applying the camera. The viewport clips only after zoom.
            .wrapContentSize(Alignment.TopStart, unbounded = true)
            .graphicsLayer(scaleX = transform.zoom, scaleY = transform.zoom, transformOrigin = TransformOrigin(0f, 0f))
    ) {
        content()
    }
}
