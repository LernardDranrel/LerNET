package app.lernet.ui.routes

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import app.lernet.routing.BoardPart
import app.lernet.routing.RouteBoardLane
import app.lernet.routing.RouteBoardLayout
import app.lernet.ui.controls.PcbAddress
import app.lernet.ui.controls.PcbBranchKey
import app.lernet.ui.controls.PcbCamera
import app.lernet.ui.controls.PcbTrackEnd
import app.lernet.ui.controls.RoutePcbBranchHeader
import app.lernet.ui.controls.branchFrame
import app.lernet.ui.controls.constrainPcbCamera
import app.lernet.ui.controls.drawPcbCopper
import app.lernet.ui.controls.drawPcbLanes
import app.lernet.ui.controls.drawPcbPulse
import app.lernet.ui.controls.drawRoutePcb
import app.lernet.ui.controls.fitPcbCamera
import app.lernet.ui.controls.openingPcbCamera
import app.lernet.ui.controls.pcbBoardTrack
import app.lernet.ui.controls.pcbRect
import app.lernet.ui.controls.readablePcbCamera
import io.github.xingray.compose.infinitecanvas.CanvasNode
import io.github.xingray.compose.infinitecanvas.CanvasNodeState
import io.github.xingray.compose.infinitecanvas.InfiniteCanvasState

internal data class PcbBoardEdge(val from: String, val to: String, val editable: SchemaEdge? = null)

internal fun BoardPart.worldRect(position: Offset = Offset(x, y)): Rect = Rect(position, Size(width, height))

internal fun pcbBounds(cards: Collection<Rect>, plate: BoardPart? = null): Rect {
    val bounds = Rect(cards.minOf(Rect::left), cards.minOf(Rect::top), cards.maxOf(Rect::right), cards.maxOf(Rect::bottom))
        .inflate(if (plate == null) 31f else 24f)
    if (plate == null) return bounds
    val shape = plate.worldRect()
    return Rect(
        minOf(shape.left, bounds.left),
        minOf(shape.top, bounds.top),
        maxOf(shape.right, bounds.right),
        maxOf(shape.bottom, bounds.bottom)
    )
}

internal fun Rect.project(scale: Float, offset: Offset = Offset.Zero): Rect = Rect(topLeft * scale + offset, bottomRight * scale + offset)

@Composable
internal fun rememberBoardCopper(
    cards: Map<String, Rect>,
    edges: List<PcbBoardEdge>,
    input: String,
    sockets: Set<String>,
    layout: RouteBoardLayout,
    lanes: Map<String, RouteBoardLane>,
): Map<PcbBoardEdge, List<Offset>> = remember(cards, edges, input, sockets, layout, lanes) {
    val walls = cards.values.toList()
    edges.mapNotNull { edge ->
        val from = cards[edge.from] ?: return@mapNotNull null
        val to = cards[edge.to] ?: return@mapNotNull null
        edge to pcbBoardTrack(
            layout,
            PcbTrackEnd(from, lane = lanes[edge.from]),
            PcbTrackEnd(to, lane = lanes[edge.to]),
            edge.from == input,
            edge.to in sockets,
            walls,
        )
    }.toMap()
}

@Composable
internal fun PcbBoardLayer(
    view: PcbViewport,
    activeLane: String?,
    signals: PcbSignals,
    progress: () -> Float,
) {
    Canvas(Modifier.fillMaxSize()) {
        val factor = view.factor
        val origin = view.origin
        val layout = view.board.layout
        val copper = signals.copper
        val lit = signals.lit
        val playback = signals.playback
        drawRoutePcb(view.board.bounds.project(factor, origin), factor)
        drawPcbLanes(layout, activeLane, factor, origin)
        copper.entries.sortedBy { it.key in lit }.forEach { (edge, points) ->
            drawPcbCopper(points.map { it * factor + origin }, factor, edge in lit)
        }
        val at = progress()
        if (at < 1f) {
            val along = at * playback.size
            val index = along.toInt()
            val line = playback.getOrNull(index)?.let(copper::get)
            if (line != null) drawPcbPulse(line.map { it * factor + origin }, factor, along - index)
        }
    }
}

internal class AndroidPcbNavigation(
    val active: String?,
    private val layout: RouteBoardLayout,
    private val bounds: Rect,
    private val viewport: Size,
    private val density: Float,
    private val canvas: InfiniteCanvasState,
    private val setActive: (String?) -> Unit,
    private val onBranch: (String) -> Unit,
) {
    private fun set(pose: PcbCamera) {
        canvas.viewport.scale = pose.scale
        canvas.viewport.offset = pose.offset
    }

    fun open(selected: String?) {
        val lane = selected?.let(layout::laneFor) ?: layout.lanes.firstOrNull()
        val part = selected?.let(layout.rules::get) ?: lane?.rootId?.let(layout.rules::get)
        setActive(lane?.rootId)
        set(openingPcbCamera(bounds, lane?.let(layout::branchFrame), part?.pcbRect(), viewport, density))
    }

    fun locate(address: PcbAddress) {
        setActive(address.rule?.let(layout::laneFor)?.rootId)
        set(readablePcbCamera(bounds, address.bounds, viewport, density, address.focus))
    }

    fun show(id: String?, whole: Boolean = false) {
        val lane = layout.lanes.firstOrNull { it.rootId == id }
        setActive(lane?.rootId)
        set(fitPcbCamera(bounds, lane?.let(layout::branchFrame), viewport, density, whole))
    }

    fun constrain() {
        canvas.viewport.offset = constrainPcbCamera(
            PcbCamera(canvas.viewport.scale, canvas.viewport.offset),
            bounds, viewport, density, clearControls = true
        ).offset
    }

    fun pick(id: String, whole: Boolean = false) {
        show(id, whole)
        onBranch(id)
    }
}

@Composable
internal fun rememberAndroidPcbNavigation(
    owner: Any,
    initialRule: String?,
    view: PcbViewport,
    ready: Boolean = true,
    onBranch: (String) -> Unit = {},
): AndroidPcbNavigation {
    val layout = view.board.layout
    val viewport = view.size
    var active by rememberSaveable(owner, initialRule) { mutableStateOf<String?>(null) }
    var framed by rememberSaveable(owner, initialRule) { mutableStateOf(false) }
    val navigation = AndroidPcbNavigation(
        active, layout, view.board.bounds, Size(viewport.width.toFloat(), viewport.height.toFloat()),
        view.density, view.canvas, { active = it }, onBranch
    )
    LaunchedEffect(ready, viewport, layout, initialRule, active, framed) {
        if (!ready || viewport.width <= 0 || viewport.height <= 0) return@LaunchedEffect
        if (!framed) {
            navigation.open(initialRule)
            framed = true
        } else {
            if (active != null && layout.lanes.none { it.rootId == active }) active = null
            navigation.constrain()
        }
    }
    return navigation
}

@Composable
internal fun pcbLaneHeaders(
    layout: RouteBoardLayout,
    keys: List<PcbBranchKey>,
    navigation: AndroidPcbNavigation,
    density: Float,
    occupied: Set<String>,
): Pair<List<CanvasNode>, Map<String, Rect>> {
    // IDs in imported trees can contain any of our display prefixes.
    val headerIds = remember(layout, occupied) {
        val reserved = occupied.toMutableSet()
        layout.lanes.associate { lane ->
            var id = "lane:" + lane.rootId
            while (!reserved.add(id)) id += ":"
            lane.rootId to id
        }
    }
    val bounds = remember(layout, density, headerIds) {
        layout.lanes.associate { lane ->
            headerIds.getValue(lane.rootId) to Rect(
                Offset(lane.plate.x + 14f, lane.plate.y + 4f),
                Size(lane.plate.width - 22f, 33f),
            )
        }
    }
    val states = remember(bounds, density) {
        bounds.mapValues { (_, box) -> CanvasNodeState(box.left * density, box.top * density, fixed = true) }
    }
    return keys.map { key ->
        val id = headerIds.getValue(key.id)
        val box = bounds.getValue(id)
        CanvasNode(id, state = states.getValue(id), content = {
            RoutePcbBranchHeader(key, { navigation.pick(key.id, whole = true) }, Modifier.size(box.width.dp, box.height.dp))
        })
    } to bounds.mapValues { (_, box) -> box.project(density) }
}
