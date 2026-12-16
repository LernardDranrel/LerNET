package app.lernet.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.PcbCamera
import app.lernet.ui.controls.PcbLocatorDialog
import app.lernet.ui.controls.RoutePcbBranchHeader
import app.lernet.ui.controls.SelectedWireBar
import app.lernet.ui.controls.branchFrame
import app.lernet.ui.controls.constrainPcbCamera
import app.lernet.ui.controls.drawPcbLanes
import app.lernet.ui.controls.drawRoutePcb
import app.lernet.ui.controls.fitPcbCamera
import app.lernet.ui.controls.openingPcbCamera
import app.lernet.ui.controls.pcbOverviewScale
import app.lernet.ui.controls.pcbRect
import app.lernet.ui.controls.readablePcbCamera
import app.lernet.ui.controls.rememberDialogDecision
import kotlin.math.abs
import kotlin.math.roundToInt

/** A viewport transform only: it never changes rules, targets or saved node positions. */
internal data class RouteCanvasTransform(val zoom: Float = 1f, val pan: Offset = Offset.Zero) {
    fun project(point: Offset, density: Float): Offset = point * (density * zoom) + pan

    fun canvasDelta(screenDelta: Offset, density: Float): Offset = screenDelta / (density * zoom)

    fun zoomAt(requested: Float, anchor: Offset, minimum: Float = .35f, maximum: Float = 1.5f): RouteCanvasTransform {
        val next = requested.coerceIn(minimum, maximum)
        return copy(zoom = next, pan = anchor - (anchor - pan) * (next / zoom))
    }

    fun reveal(card: Rect, viewport: IntSize, density: Float): RouteCanvasTransform {
        if (viewport.width <= 0 || viewport.height <= 0) return this
        val start = project(card.topLeft, density)
        val end = project(card.bottomRight, density)
        val margin = 16f * density
        fun shift(start: Float, end: Float, limit: Float): Float = when {
            end - start > limit - margin -> (margin + limit - start - end) / 2f
            start < margin -> margin - start
            end > limit -> limit - end
            else -> 0f
        }
        val dx = shift(start.x, end.x, viewport.width - margin)
        val dy = shift(start.y, end.y, viewport.height - 64f * density)
        return copy(pan = pan + Offset(dx, dy))
    }

    companion object {
        fun fit(bounds: Rect, viewport: IntSize, density: Float, lane: Rect? = null, whole: Boolean = true): RouteCanvasTransform {
            val size = Size(viewport.width.toFloat(), viewport.height.toFloat())
            val camera = fitPcbCamera(bounds, lane, size, density, fitHeight = whole)
            return RouteCanvasTransform(camera.scale, camera.offset)
        }
    }
}

@Composable
internal fun RouteEditorCanvas(
    owner: Any,
    bounds: Rect,
    modifier: Modifier = Modifier,
    onArrange: (() -> Unit)? = null,
    overview: RouteMapOverview,
    reveal: Rect? = null,
    onRevealed: () -> Unit = {},
    toolsOpen: Boolean? = null,
    closeTools: () -> Unit = {},
    connections: DrawScope.(RouteCanvasTransform) -> Unit,
    content: @Composable BoxScope.(RouteCanvasTransform) -> Unit,
) = BoxWithConstraints(modifier) {
    val density = LocalDensity.current.density
    val viewport = IntSize(constraints.maxWidth, constraints.maxHeight)
    val viewportSize = Size(viewport.width.toFloat(), viewport.height.toFloat())
    var activeBranch by rememberSaveable(owner) {
        mutableStateOf(overview.initialBranch ?: overview.branches.firstOrNull()?.id?.takeIf { maxWidth < 580.dp })
    }
    fun branchFrame(id: String?): Rect? {
        val layout = overview.layout
        val lane = layout.lanes.firstOrNull { it.rootId == id } ?: return null
        return layout.branchFrame(lane)
    }
    fun fit(id: String?, whole: Boolean = false) =
        RouteCanvasTransform.fit(bounds, viewport, density, branchFrame(id), whole)
    val transformSaver = remember {
        listSaver<RouteCanvasTransform, Float>(
            save = { listOf(it.zoom, it.pan.x, it.pan.y) },
            restore = { RouteCanvasTransform(it[0], Offset(it[1], it[2])) },
        )
    }
    var transform by rememberSaveable(owner, stateSaver = transformSaver) { mutableStateOf(fit(activeBranch)) }
    var fitted by rememberSaveable(owner) { mutableStateOf(false) }
    val focus = remember(owner) { FocusRequester() }
    var locating by remember(owner) { mutableStateOf(false) }
    val openLocator: (() -> Unit)? = if (overview.directory == null) null else ({ locating = true })
    fun update(next: RouteCanvasTransform) {
        val camera = constrainPcbCamera(PcbCamera(next.zoom, next.pan), bounds, viewportSize, density, clearControls = true)
        transform = RouteCanvasTransform(camera.scale, camera.offset)
    }
    fun focusBranch(id: String?, whole: Boolean = false) {
        activeBranch = id
        transform = fit(id, whole)
        fitted = true
    }
    fun pickBranch(id: String, whole: Boolean = false) {
        focusBranch(id, whole)
        overview.onBranch(id)
    }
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
            onRevealed()
        } else if (!fitted) {
            val part = overview.layout.rules[PolicyCanvasKeys.nodeId(overview.selected)]
                ?: overview.layout.rules[activeBranch] ?: overview.layout.rules.values.firstOrNull()
            val pose = openingPcbCamera(bounds, branchFrame(activeBranch), part?.pcbRect(), viewportSize, density)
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
    fun zoom(requested: Float, anchor: Offset = Offset(viewport.width / 2f, viewport.height / 2f)) {
        val next = transform.zoomAt(requested, anchor, minOf(.25f, fit(null).zoom), 2.2f)
        update(next)
        fitted = true
    }
    fun fitAll() {
        focusBranch(null, whole = true)
    }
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
                transform.zoomAt(transform.zoom * ratio, anchor, minOf(.25f, fit(null).zoom), 2.2f)
            }
            update(next.copy(pan = next.pan + delta))
            fitted = true
        }
    }
    Box(
        Modifier.fillMaxSize().clipToBounds().background(LightGuide.surface)
            .focusRequester(focus)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || locating || overview.wires?.dialogOpen == true) {
                    false
                } else if (event.key == Key.Escape && overview.wires != null) {
                    overview.wires.selected?.clear?.invoke() ?: overview.wires.finish()
                    true
                } else if (overview.wires != null && (event.key == Key.Delete || event.key == Key.Backspace)) {
                    if (event.key == Key.Delete) overview.wires.selected?.disconnect?.invoke()
                    true
                } else if (event.isCtrlPressed && event.key == Key.G && openLocator != null) {
                    openLocator()
                    true
                } else if (event.key in listOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)) {
                    val direction = when (event.key) {
                        Key.DirectionLeft -> Offset(-1f, 0f)
                        Key.DirectionRight -> Offset(1f, 0f)
                        Key.DirectionUp -> Offset(0f, -1f)
                        else -> Offset(0f, 1f)
                    }
                    if (event.isCtrlPressed) {
                        overview.moveSelected?.invoke(direction * 8f)
                        overview.moveSelected != null
                    } else {
                        update(transform.copy(pan = transform.pan - direction * (48f * density)))
                        fitted = true
                        true
                    }
                } else if (!event.isCtrlPressed) {
                    false
                } else {
                    when (event.key) {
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
                }
            }.focusable().pointerInput(owner) {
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
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawRoutePcb(
                Rect(transform.project(bounds.topLeft, density), transform.project(bounds.bottomRight, density)),
                transform.zoom * density
            )
            drawPcbLanes(overview.layout, activeBranch, transform.zoom * density, transform.pan)
            connections(transform)
        }
        content(transform)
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
                transform.zoom, onZoom = { zoom(transform.zoom * it) }, onFit = ::fitAll,
                onArrange, Modifier.align(Alignment.BottomEnd).padding(8.dp), toolsOpen, closeTools,
                openLocator, overview.addFirst,
                compact = viewportSize.width < (if (overview.wires == null) 300f else 440f) * density * LocalDensity.current.fontScale
                    .coerceAtLeast(1f),
                wires = overview.wires
            )
        }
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

/** Drag callbacks use viewport pixels, including when a node is scaled. Cancellation never commits a drop. */
/** Touch, pen, trackpad scroll and a normal drag always stay with the board. */
@Composable
internal fun Modifier.mountDrag(
    key: String,
    zoom: Float,
    start: () -> Unit,
    move: (Offset) -> Unit,
    finish: (Boolean) -> Unit,
): Modifier {
    val begin by rememberUpdatedState(start)
    val adjust by rememberUpdatedState(move)
    val stop by rememberUpdatedState(finish)
    val scale by rememberUpdatedState(zoom)
    return pointerInput(key) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.type != PointerType.Mouse || !currentEvent.buttons.isPrimaryPressed || down.isConsumed) {
                return@awaitEachGesture
            }
            var moved = false
            var complete = false
            var pending = Offset.Zero
            try {
                while (true) {
                    // Stay on the same pass. Main would give us this press again, already consumed by selectable.
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pointer = event.changes.singleOrNull { it.id == down.id } ?: break
                    if (pointer.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                    if (!pointer.pressed) {
                        if (moved) pointer.consume()
                        complete = true
                        break
                    }
                    if (!event.buttons.isPrimaryPressed) break
                    pending += (pointer.position - pointer.previousPosition) * scale
                    if (!moved && pending.getDistance() < 4.dp.toPx()) continue
                    pointer.consume()
                    if (!moved) {
                        begin()
                        moved = true
                    }
                    adjust(pending)
                    pending = Offset.Zero
                }
            } finally {
                if (moved) stop(complete)
            }
        }
    }
}

@Composable
internal fun Modifier.routeEditorDrag(
    key: Any,
    zoom: Float = 1f,
    onStart: (Offset) -> Unit = {},
    onDrag: (Offset) -> Unit,
    onEnd: () -> Unit = {},
    onCancel: () -> Unit = {},
): Modifier {
    val start by rememberUpdatedState(onStart)
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onEnd)
    val cancel by rememberUpdatedState(onCancel)
    val scale by rememberUpdatedState(zoom)
    return pointerInput(key) {
        detectDragGestures(onDragStart = { start(it * scale) }, onDragEnd = { end() }, onDragCancel = { cancel() }) { change, delta ->
            change.consume()
            drag(delta * scale)
        }
    }
}

internal fun LayoutCoordinates.routeEditorBounds(): Rect = Rect(
    localToWindow(Offset.Zero),
    localToWindow(Offset(size.width.toFloat(), size.height.toFloat())),
)

@Composable
internal fun RouteEditorModal(
    title: String,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    canSave: Boolean,
    saveText: String = "Готово",
    showCancel: Boolean = true,
    modified: Boolean = false,
    pending: Boolean = false,
    content: @Composable () -> Unit,
) {
    val scroll = rememberScrollState()
    var leave by rememberSaveable { mutableStateOf(false) }
    fun requestClose() {
        if (pending) return
        if (modified) leave = true else onDismiss()
    }
    InstrumentDialog(
        onDismissRequest = ::requestClose,
        modifier = Modifier.onPreviewKeyEvent { event ->
            when {
                pending -> true
                event.type != KeyEventType.KeyDown -> false
                event.key == Key.Escape -> {
                    requestClose()
                    true
                }
                event.key == Key.Enter && event.isCtrlPressed && canSave -> {
                    onSave()
                    true
                }
                else -> false
            }
        },
        title = { Text(title) },
        text = {
            Box(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(end = 14.dp).verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) { content() }
                if (pending) {
                    Box(
                        Modifier.matchParentSize().pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                            }
                        }
                    )
                }
                Box(Modifier.matchParentSize()) {
                    VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                }
            }
        },
        dismissButton = if (showCancel) {
            (
                {
                    InstrumentAuxKey(::requestClose, Modifier.testTag("route-modal-cancel"), enabled = !pending) { Text("Отмена · Esc") }
                }
                )
        } else {
            null
        },
        confirmButton = {
            InstrumentCommand(
                onSave, Modifier.testTag("route-modal-save"),
                enabled = canSave &&
                    !pending
            ) { Text(if (pending) "Сохраняем…" else "$saveText · Ctrl+Enter") }
        },
    )
    if (leave) {
        DiscardRouteChanges(
            "Закрыть без сохранения?",
            "Изменения в этом окне будут потеряны. Вы можете остаться и закончить редактирование.",
            stay = { leave = false }, discard = {
                leave = false
                onDismiss()
            }
        )
    }
}

@Composable
internal fun DiscardRouteChanges(
    title: String,
    description: String,
    stay: () -> Unit,
    discard: () -> Unit,
) {
    val decision = rememberDialogDecision(title to description)
    val cancel = decision.once(stay)
    key(decision) {
        InstrumentDialog(cancel, title = { Text(title) }, scroll = rememberScrollState(), text = {
            Text(description)
        }, confirmButton = {
            InstrumentAuxKey(decision.once(discard), Modifier.testTag("route-modal-discard")) {
                Text("Не сохранять", color = LightGuide.problem)
            }
        }, dismissButton = {
            InstrumentAuxKey(cancel, Modifier.testTag("route-modal-stay")) { Text("Остаться") }
        })
    }
}
