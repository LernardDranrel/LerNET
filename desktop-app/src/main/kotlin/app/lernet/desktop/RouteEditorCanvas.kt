package app.lernet.desktop

import app.lernet.ui.controls.PcbCamera
import app.lernet.ui.controls.RoutePcbBranchHeader
import app.lernet.ui.controls.RoutePcbBranchRack
import app.lernet.ui.controls.branchFrame
import app.lernet.ui.controls.canStepPcbLane
import app.lernet.ui.controls.constrainPcbCamera
import app.lernet.ui.controls.drawPcbLanes
import app.lernet.ui.controls.fitPcbCamera

import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon

import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentIconKey

import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.drawRoutePcb

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import kotlin.math.abs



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
        fun fit(bounds: Rect, viewport: IntSize, density: Float, minimum: Float = .35f): RouteCanvasTransform {
            if (viewport.width <= 0 || viewport.height <= 0) return RouteCanvasTransform()
            val padding = 24f * density
            val toolbarSpace = 64f * density
            val width = (viewport.width - padding * 2).coerceAtLeast(1f)
            val height = (viewport.height - toolbarSpace - padding).coerceAtLeast(1f)
            val zoom = minOf(
                1f, width / (bounds.width.coerceAtLeast(1f) * density),
                height / (bounds.height.coerceAtLeast(1f) * density)
            ).coerceIn(minimum, 1.5f)
            return RouteCanvasTransform(
                zoom,
                Offset(viewport.width / 2f, toolbarSpace) -
                    Offset(bounds.center.x, bounds.top) * (density * zoom)
            )
        }
    }
}

@Composable
internal fun RouteEditorCanvas(
    owner: Any,
    bounds: Rect,
    modifier: Modifier = Modifier,
    onArrange: (() -> Unit)? = null,
    overview: RouteMapOverview? = null,
    reveal: Rect? = null,
    onRevealed: () -> Unit = {},
    connections: DrawScope.(RouteCanvasTransform) -> Unit,
    content: @Composable BoxScope.(RouteCanvasTransform) -> Unit,
) = BoxWithConstraints(modifier) {
    val density = LocalDensity.current.density
    val toolbar = if (overview == null) 0.dp else if (overview.branches.isEmpty()) 44.dp else 92.dp
    val toolbarPx = with(LocalDensity.current) { toolbar.roundToPx() }
    val viewport = IntSize(constraints.maxWidth, (constraints.maxHeight - toolbarPx).coerceAtLeast(0))
    val viewportSize = Size(viewport.width.toFloat(), viewport.height.toFloat())
    var activeBranch by rememberSaveable(owner) {
        mutableStateOf(overview?.initialBranch ?: overview?.branches?.firstOrNull()?.id)
    }
    fun branchFrame(id: String?): Rect? {
        val layout = overview?.layout ?: return null
        val lane = layout.lanes.firstOrNull { it.rootId == id } ?: return null
        return layout.branchFrame(lane)
    }
    fun fit(id: String?, whole: Boolean = false): RouteCanvasTransform {
        if (viewport.width <= 0 || viewport.height <= 0) return RouteCanvasTransform()
        if (overview == null) return RouteCanvasTransform.fit(bounds, viewport, density)
        val frame = fitPcbCamera(bounds, branchFrame(id), viewportSize, density, whole)
        return RouteCanvasTransform(frame.scale, frame.offset)
    }
    val transformSaver = remember {
        listSaver<RouteCanvasTransform, Float>(
            save = { listOf(it.zoom, it.pan.x, it.pan.y) },
            restore = { RouteCanvasTransform(it[0], Offset(it[1], it[2])) },
        )
    }
    var transform by rememberSaveable(owner, stateSaver = transformSaver) { mutableStateOf(fit(activeBranch)) }
    var fitted by rememberSaveable(owner) { mutableStateOf(false) }
    val focus = remember(owner) { FocusRequester() }
    fun update(next: RouteCanvasTransform) {
        transform = if (overview == null) next else {
            val fitted = constrainPcbCamera(PcbCamera(next.zoom, next.pan), bounds, branchFrame(activeBranch),
                viewportSize, density)
            RouteCanvasTransform(fitted.scale, fitted.offset)
        }
    }
    fun focusBranch(id: String?, whole: Boolean = false) {
        activeBranch = id
        transform = fit(id, whole)
        fitted = true
    }
    fun canStep() = canStepPcbLane(branchFrame(activeBranch), PcbCamera(transform.zoom, transform.pan), viewportSize, density)
    fun pickBranch(id: String, whole: Boolean = false) {
        focusBranch(id, whole)
        overview?.onBranch?.invoke(id)
    }
    fun step(direction: Int) {
        val branches = overview?.branches ?: return
        val current = branches.indexOfFirst { it.id == activeBranch }
        if (current >= 0) branches.getOrNull(current + direction)?.let { pickBranch(it.id) }
    }
    LaunchedEffect(owner) { focus.requestFocus() }
    LaunchedEffect(owner, viewport, bounds, overview?.branches, overview?.dragging, reveal) {
        if (overview?.dragging == true) fitted = true
        if (viewport.width <= 0 || viewport.height <= 0) return@LaunchedEffect
        if (reveal != null) {
            update(transform.reveal(reveal, viewport, density))
            fitted = true
            onRevealed()
        } else if (!fitted) {
            focusBranch(activeBranch, whole = viewport.height >= 380f * density)
        } else if (activeBranch != null && overview?.branches?.none { it.id == activeBranch } == true) {
            focusBranch(overview.branches.firstOrNull()?.id)
        } else update(transform)
    }
    LaunchedEffect(overview?.probeRun, viewport) {
        val run = overview?.probeRun
        val branch = overview?.probeBranch
        if (run != null && branch != null && viewport.width > 0) focusBranch(branch, whole = true)
    }
    fun zoom(requested: Float, anchor: Offset = Offset(viewport.width / 2f, viewport.height / 2f)) {
        val next = if (overview == null) transform.zoomAt(requested, anchor)
        else transform.zoomAt(requested, anchor, minOf(.25f, fit(null).zoom), 2.2f)
        update(next)
        fitted = true
    }
    fun fitAll() {
        focusBranch(null, whole = true)
    }
    val wheel by rememberUpdatedState<(Offset, Offset, Boolean) -> Unit> { delta, at, control ->
        if (overview == null || control) zoom(transform.zoom - delta.y * .08f, at)
        else update(transform.copy(pan = transform.pan - delta * (52f * density)))
    }
    val dragBoard by rememberUpdatedState<(Offset) -> Unit> { amount ->
        fitted = true
        update(transform.copy(pan = transform.pan + amount))
    }
    val stepBoard by rememberUpdatedState<(Int) -> Unit> { step(it) }
    val laneFits by rememberUpdatedState<() -> Boolean> { canStep() }
    Box(
        Modifier.fillMaxSize().padding(top = toolbar).clipToBounds().background(if (overview == null) LightGuide.background else LightGuide.surface)
            .focusRequester(focus)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) {
                    false
                } else if (!event.isCtrlPressed && overview != null && event.key in listOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)) {
                    val delta = when (event.key) {
                        Key.DirectionLeft -> Offset(48f, 0f)
                        Key.DirectionRight -> Offset(-48f, 0f)
                        Key.DirectionUp -> Offset(0f, 48f)
                        else -> Offset(0f, -48f)
                    }
                    if (delta.x != 0f && canStep()) step(if (delta.x < 0f) 1 else -1)
                    else update(transform.copy(pan = transform.pan + delta * density))
                    fitted = true
                    true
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
                            event.changes.firstOrNull()?.let { wheel(it.scrollDelta, it.position, event.keyboardModifiers.isCtrlPressed) }
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
            }
    ) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(owner) {
                var traveled = Offset.Zero
                var lateral: Boolean? = null
                detectDragGestures(onDragStart = {
                    traveled = Offset.Zero
                    lateral = null
                }, onDragEnd = {
                    if (lateral == true && abs(traveled.x) >= 55.dp.toPx() && abs(traveled.x) > abs(traveled.y) * 1.4f) {
                        stepBoard(if (traveled.x < 0f) 1 else -1)
                    }
                }) { change, amount ->
                    change.consume()
                    traveled += amount
                    if (lateral == null && traveled.getDistance() >= 5.dp.toPx()) {
                        lateral = laneFits() && abs(traveled.x) > abs(traveled.y) * 1.4f
                    }
                    if (lateral != true) dragBoard(amount)
                }
            }
        ) {
            val grid = 28.dp.toPx() * transform.zoom
            if (overview != null) {
                drawRoutePcb(Rect(transform.project(bounds.topLeft, density), transform.project(bounds.bottomRight, density)),
                    transform.zoom * density)
                drawPcbLanes(overview.layout, activeBranch, transform.zoom * density, transform.pan)
            } else if (grid > 12f) {
                var x = transform.pan.x % grid
                while (x < size.width) {
                    drawLine(LightGuide.outline.copy(alpha = .22f), Offset(x, 0f), Offset(x, size.height), 1f)
                    x += grid
                }
                var y = transform.pan.y % grid
                while (y < size.height) {
                    drawLine(LightGuide.outline.copy(alpha = .22f), Offset(0f, y), Offset(size.width, y), 1f)
                    y += grid
                }
            }
            connections(transform)
        }
        content(transform)
        if (overview != null) {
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
            if (activeBranch == null) RouteMapMiniature(overview, bounds, viewport, transform) { point ->
                val center = Offset(viewport.width / 2f, viewport.height / 2f)
                update(transform.copy(pan = center - point * (density * transform.zoom)))
                fitted = true
            }
        } else Surface(Modifier.align(Alignment.TopEnd).padding(10.dp), color = LightGuide.panel, shape = RoundedCornerShape(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                InstrumentIconKey(onClick = { zoom(transform.zoom - .15f) }) { KeyIcon(KeyGlyph.Remove, description = "Уменьшить масштаб") }
                Text("${(transform.zoom * 100).roundToInt()}%", color = LightGuide.muted, fontSize = 12.sp)
                InstrumentIconKey(onClick = { zoom(transform.zoom + .15f) }) { KeyIcon(KeyGlyph.Add, description = "Увеличить масштаб") }
                InstrumentAuxKey(onClick = {
                    transform = RouteCanvasTransform.fit(bounds, viewport, density)
                    fitted = true
                }) {
                    Text("Вписать")
                }
                onArrange?.let { arrange ->
                    InstrumentAuxKey(onClick = {
                        arrange()
                        fitted = false
                    }) { Text(app.lernet.engine.text.SchemaWords.ALIGN) }
                }
            }
        }
    }
    if (overview != null) {
        Column {
            RouteMapToolbar(transform.zoom, onZoom = { zoom(transform.zoom * it) }, onFit = ::fitAll, onArrange)
            RoutePcbBranchRack(overview.branches, activeBranch, { pickBranch(it) })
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
        }.zIndex(z).graphicsLayer(scaleX = transform.zoom, scaleY = transform.zoom, transformOrigin = TransformOrigin(0f, 0f))
    ) {
        content()
    }
}

/** The child action is below the card, outside its drag surface; hovering either keeps it visible. */
@Composable
internal fun RouteEditorNodeActions(selected: Boolean, onAdd: (() -> Unit)?, content: @Composable () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(Modifier.width(210.dp).height(126.dp).hoverable(interaction)) {
        content()
        if (onAdd != null && (selected || hovered)) {
            InstrumentIconKey(
                onClick = onAdd,
                modifier = Modifier.offset(x = 83.dp, y = 82.dp).size(44.dp)
                    .semantics { contentDescription = "Добавить дочернее правило" },
            ) { KeyIcon(KeyGlyph.Add) }
        }
    }
}

/** Drag callbacks use viewport pixels, including when a node is scaled. Cancellation never commits a drop. */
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

@Composable
internal fun RouteEditorNodeFace(
    title: String,
    description: String,
    target: String,
    tone: Color,
    selected: Boolean,
    modifier: Modifier = Modifier,
    muted: Boolean = false,
    highlighted: Boolean = false,
    channel: Boolean = false,
    ordinal: String? = null,
    highlightTone: Color = LightGuide.accent,
) {
    Surface(
        modifier.width(210.dp).height(76.dp),
        color = if (muted) {
            LightGuide.surface
        } else if (selected) {
            LightGuide.selection
        } else if (channel) {
            LightGuide.scheme.tertiaryContainer
        } else {
            LightGuide.panel
        },
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            if (selected || highlighted) 2.dp else 1.dp,
            if (selected) {
                LightGuide.accent
            } else if (highlighted) {
                highlightTone
            } else if (channel && !muted) {
                LightGuide.warning.copy(alpha = .7f)
            } else {
                LightGuide.outline
            }
        )
    ) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title, color = if (muted) LightGuide.muted else LightGuide.ink, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp
                )
                Text(description, color = LightGuide.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
                Text(target, color = tone, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
            }
            ordinal?.let { Text(it, color = tone, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp)) }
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
    content: @Composable () -> Unit,
) {
    val scroll = rememberScrollState()
    app.lernet.ui.controls.InstrumentDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.onPreviewKeyEvent { event ->
            when {
                event.type != KeyEventType.KeyDown -> false
                event.key == Key.Escape -> {
                    onDismiss()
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
                Column(Modifier.fillMaxWidth().padding(end = 14.dp).verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
                Box(Modifier.matchParentSize()) {
                    VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                }
            }
        },
        dismissButton = if (showCancel) ({ InstrumentAuxKey(onDismiss) { Text("Отмена · Esc") } }) else null,
        confirmButton = { InstrumentCommand(onSave, enabled = canSave) { Text("$saveText · Ctrl+Enter") } },
    )
}
