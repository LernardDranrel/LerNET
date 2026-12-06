package app.lernet.ui.routes

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.engine.text.SchemaWords
import app.lernet.routing.BoardPart
import app.lernet.routing.RouteBoardLayout
import app.lernet.routing.RouteLayoutNode
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.PcbProbeResult
import app.lernet.ui.controls.PcbSocket
import app.lernet.ui.controls.RoutePcbModule
import app.lernet.ui.controls.RoutePcbTerminal
import app.lernet.ui.controls.pcbRuleReadout
import app.lernet.ui.motion.rememberReduceMotion
import app.lernet.ui.theme.LerNetDimens
import io.github.xingray.compose.infinitecanvas.CanvasMode
import io.github.xingray.compose.infinitecanvas.CanvasNode
import io.github.xingray.compose.infinitecanvas.CanvasNodeState
import kotlin.math.roundToInt

internal class LayoutCapture {
    var latest: Map<String, CanvasPoint> = emptyMap()
}

private val RouteTone.socket: PcbSocket get() = when (this) {
    RouteTone.DIRECT -> PcbSocket.DIRECT
    RouteTone.BLOCK -> PcbSocket.BLOCK
    RouteTone.VIA -> PcbSocket.VPN
    RouteTone.NAMED -> PcbSocket.CHANNEL
}

@Composable
internal fun RouteCanvas(
    state: RouteEditorUiState,
    capture: LayoutCapture,
    onIntent: (RouteEditorIntent) -> Unit,
    modifier: Modifier = Modifier,
    focusBranch: String? = null, initialSelection: String? = null,
    packet: PcbProbeResult? = null,
) {
    val canvas = rememberSchemaCanvasState(state.ownerId)
    val density = LocalDensity.current.density
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var centerRequest by remember { mutableIntStateOf(0) }
    var handledCenterRequest by remember { mutableIntStateOf(0) }
    var centered by rememberSaveable(state.ownerId, focusBranch) { mutableStateOf(false) }
    var openChannel by remember(state.ownerId) { mutableStateOf<String?>(null) }
    val holders = remember(state.ownerId) { mutableMapOf<String, CanvasNodeState>() }
    val visible = remember(state.nodes) { RouteFolders.attached(state.nodes) }
    val children = remember(visible) { visible.groupBy { it.parentId } }
    val inactive = remember(visible) { androidInactiveRuleIds(visible) }
    val match = packet?.preview
    val hitRules = match?.nodeIds.orEmpty().toSet()
    val hitExit = match?.target
    val pipes = remember(visible, state.extraPipes) { CanvasGraph.pipeNames(visible, state.extraPipes) }
    val sockets = remember(visible, children) {
        visible.filter { it.id !in children && routeTone(it.action, it.pipeName) != RouteTone.NAMED }
            .groupBy { routeTone(it.action, it.pipeName).socket }.toSortedMap()
    }
    val socketKeys = sockets.keys.map(::socketKey) + pipes.map(CanvasIds::pipe)
    val layout = remember(visible, socketKeys.size) {
        val ordered = visible.sortedWith(compareBy({ it.sortIndex }, { it.id }))
        RouteBoardLayout.arrange(ordered.map { RouteLayoutNode(it.id, it.parentId) }, null, socketKeys.size, compact = true)
    }
    val parts = remember(layout, socketKeys) {
        buildMap {
            put(CanvasIds.ROOT, layout.input)
            layout.rules.forEach { (id, part) -> put(CanvasIds.rule(id), part) }
            socketKeys.zip(layout.outputs).forEach { (key, part) -> put(key, part) }
        }
    }
    fun storedPosition(key: String, part: BoardPart): Offset = state.layout[CanvasIds.pin(key)]?.takeIf(CanvasPoint::isValid)
        ?.let { Offset(it.x, it.y) } ?: Offset(part.x, part.y)
    val positions = parts.mapValues { (id, part) -> storedPosition(id, part) }
    fun holder(key: String): CanvasNodeState {
        val point = positions.getValue(key) * density
        return holders.getOrPut(key) { CanvasNodeState(point.x, point.y, fixed = true) }
    }
    fun card(key: String, tag: String, onClick: (() -> Unit)? = null, content: @Composable (Modifier) -> Unit): CanvasNode {
        val part = parts.getValue(key)
        val model = holder(key)
        return CanvasNode(key, state = model, content = {
            var face = Modifier.size(part.width.dp, part.height.dp).testTag(tag)
            if (onClick != null) {
                face = face.boardDrag(key, model, state.routesLocked || state.saving, onIntent).clickable(onClick = onClick)
            }
            content(face)
        })
    }
    val nodes = buildList {
        add(card(CanvasIds.ROOT, "branch-map-root", { onIntent(RouteEditorIntent.SelectCanvas(CanvasIds.ROOT)) }) { face ->
            RoutePcbTerminal(SchemaWords.ROOT_TITLE, null, enabled = true, state.canvasSelection == CanvasIds.ROOT,
                matched = false, canvas.viewport.scale, face)
        })
        visible.forEach { node ->
            val id = CanvasIds.rule(node.id)
            if (id !in parts) return@forEach
            add(card(id, "branch-map-node:" + node.id, { onIntent(RouteEditorIntent.SelectCanvas(id)) }) { face ->
                val otherwise = node.isElseRule()
                val branching = node.id in children
                val conditions = node.shownConditions()
                val block = conditions.blocks.firstOrNull()
                val readout = pcbRuleReadout(conditions, otherwise, children[node.id].orEmpty().size, block?.let { blockTitle(it.kind) })
                RoutePcbModule(ruleHeadline(node), readout.condition, readout.value,
                    if (branching) "" else routeTone(node.action, node.pipeName).socket.mark, readout.face,
                    if (otherwise) "↳" else RouteFolders.priorityRank(visible, node).toString(),
                    node.enabled && node.id !in inactive, state.canvasSelection == id, node.id in hitRules, canvas.viewport.scale, face)
            })
        }
        sockets.keys.forEach { socket ->
            add(card(socketKey(socket), "board-outlet:" + socket.name) { face ->
                RoutePcbTerminal(socket.caption, socket, enabled = true, selected = false,
                    hitExit?.let { it.channelId == null && PcbSocket.forTarget(it.target) == socket } == true, canvas.viewport.scale, face)
            })
        }
        pipes.forEach { name ->
            val id = CanvasIds.pipe(name)
            add(card(id, "branch-map-channel:" + name, {
                onIntent(RouteEditorIntent.SelectCanvas(id))
                openChannel = name
            }) { face ->
                RoutePcbTerminal(name, PcbSocket.CHANNEL, enabled = true, state.canvasSelection == id,
                    hitExit?.channelId == name, canvas.viewport.scale, face)
            })
        }
    }
    LaunchedEffect(positions, density) {
        holders.keys.retainAll(parts.keys)
        positions.forEach { (id, p) ->
            holders[id]?.let { node -> node.x = p.x * density; node.y = p.y * density }
        }
    }
    LaunchedEffect(state.ownerId) { initialSelection?.let { onIntent(RouteEditorIntent.SelectCanvas(CanvasIds.rule(it))) } }
    androidx.compose.runtime.SideEffect {
        capture.latest = buildMap {
            put(CanvasIds.AXIS, CanvasPoint(1f, 0f))
            put(CanvasIds.SYSTEM, CanvasPoint(40f, 8f))
            positions.filterKeys { !it.startsWith("socket:") }.forEach { (id, p) ->
                put(id, CanvasPoint(p.x * density, p.y * density))
            }
        }
    }
    val cards = parts.mapValues { (id, part) -> part.worldRect(holder(id).let { Offset(it.x / density, it.y / density) }) }
    val bounds = pcbBounds(cards.values, layout.plate)
    val edges = remember(visible, sockets) {
        SchemaEdges.edges(visible).map { PcbBoardEdge(it.fromId, it.toId, it) } + sockets.flatMap { (socket, rules) ->
            rules.map { PcbBoardEdge(CanvasIds.rule(it.id), socketKey(socket)) }
        }
    }
    val copper = rememberBoardCopper(cards, edges, CanvasIds.ROOT, socketKeys.toSet())
    val selected = state.canvasSelection
    val ancestors = remember(selected, edges) {
        val parent = edges.filter { it.editable?.kind == SchemaEdgeKind.TREE }.associateBy { it.to }
        generateSequence(selected) { parent[it]?.from }.take(visible.size + 1).toSet()
    }
    val selectedTracks = edges.filterTo(mutableSetOf()) { edge ->
        (edge.editable != null && edge.editable == state.selectedEdge) ||
            (edge.from in ancestors && edge.to in ancestors) || (edge.from == selected && edge.to in socketKeys)
    }
    val result = packet?.preview
    val packetNodes = result?.nodeIds.orEmpty().map(CanvasIds::rule).filter(cards::containsKey)
    val packetExit = result?.target?.let { exit ->
        exit.channelId?.let(CanvasIds::pipe) ?: socketKey(PcbSocket.forTarget(exit.target))
    }
    val path = (listOf(CanvasIds.ROOT) + packetNodes + listOfNotNull(packetExit)).zipWithNext()
    val playback = path.mapNotNull { (from, to) -> edges.firstOrNull { it.from == from && it.to == to && it in copper } }
    val lit = if (result?.selected != null) playback.toSet() else selectedTracks
    val reducedMotion = rememberReduceMotion()
    val progress = remember { Animatable(1f) }
    LaunchedEffect(packet?.run, reducedMotion, playback.isEmpty()) {
        if (reducedMotion || playback.isEmpty()) progress.snapTo(1f) else {
            progress.snapTo(0f)
            progress.animateTo(1f, tween((playback.size * 410).coerceIn(750, 2400), easing = LinearEasing))
        }
    }
    LaunchedEffect(copper.keys, state.selectedEdge) {
        if (state.selectedEdge != null && copper.keys.none { it.editable == state.selectedEdge }) {
            onIntent(RouteEditorIntent.SelectEdge(null))
        }
    }
    LaunchedEffect(viewportSize, state.loading, focusBranch, centerRequest) {
        if (state.loading || (centered && centerRequest == handledCenterRequest)) return@LaunchedEffect
        val focus = focusBranch?.let(CanvasIds::rule)?.let(cards::get)
        val fit = if (focus != null && centerRequest == 0) {
            val directChildren = children[focusBranch].orEmpty().mapNotNull { cards[CanvasIds.rule(it.id)] }
            pcbBounds(directChildren + focus)
        } else bounds
        val reserve = if (viewportSize.height > 180f * density) 51f * density else 0f
        centered = frameBranch(canvas, viewportSize, listOf(fit.project(density)), 9f * density, bottom = reserve)
        handledCenterRequest = centerRequest
    }
    val selectedRule = selected?.takeIf(CanvasIds::isRule)?.let(CanvasIds::ruleKey)?.let { id -> visible.firstOrNull { it.id == id } }
    val screenFactor = canvas.viewport.scale * density
    val origin = canvas.viewport.offset
    val screenCards = cards.mapValues { (_, card) -> card.project(screenFactor, origin) }
    val screenEdges = copper.mapNotNull { (edge, path) -> edge.editable?.let { it to path.map { p -> p * screenFactor + origin } } }.toMap()
    val wiring = canvas.canvasMode == CanvasMode.Select && !state.routesLocked && !state.saving
    Column(modifier.fillMaxSize()) {
        SchemaCanvasControls(canvas, onCenter = { centerRequest++ },
            onAlign = if (state.routesLocked || state.saving) null else ({
                if (state.layout.keys.any { it.startsWith("pin:") }) onIntent(RouteEditorIntent.ClearPins)
                centerRequest++
            }), modifier = Modifier.padding(horizontal = LerNetDimens.screenPadding),
            zoomAnchor = boardZoomAnchor(canvas, viewportSize, selected?.let(cards::get), density), wiring = !state.routesLocked)
        if (state.cycleRejected) Text(stringResource(R.string.route_cycle), color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = LerNetDimens.screenPadding))
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().onSizeChanged { viewportSize = it }
            .pcbEdgeInput(screenCards.values.toList(), screenEdges, !wiring, state.selectedEdge) {
                onIntent(RouteEditorIntent.SelectEdge(it))
            }) {
            PcbBoardLayer(canvas, density, bounds, copper, lit, playback) { progress.value }
            SchemaCanvas(canvas, nodes, Modifier.fillMaxSize().testTag("expert-branch-map"))
            if (wiring) PcbWirePorts(screenCards, selected, viewportSize) {
                val applied = CanvasGraph.applyLinks(state.nodes, setOf(it))
                if (applied.nodes != state.nodes || applied.rejectedCycle || applied.rejectedTerminal) {
                    onIntent(RouteEditorIntent.ApplyGraph(applied.nodes, applied.rejectedCycle, applied.rejectedTerminal))
                }
            }
            if (viewportSize.height > 180f * density) {
                BoardOverview(canvas, cards.values.map { it.project(density) }, viewportSize,
                    Modifier.align(Alignment.BottomEnd).padding(6.dp).size(95.dp, 57.dp))
            }
            if (!state.routesLocked) {
                state.selectedEdge?.let { edge -> screenEdges[edge]?.let { path ->
                    PcbEdgeBreakButton(edge, path) { onIntent(RouteEditorIntent.RequestBreakEdge(it)) }
                } }
                val selectedCard = selected?.let(cards::get)
                if (!wiring && selectedRule != null && selectedRule.canAdoptChild() && selectedCard != null) {
                    val below = selectedCard.project(screenFactor, origin).let { Offset(it.center.x, it.bottom) }
                    val side = 44f * density
                    if (below.x in side..(viewportSize.width - side) && below.y in 0f..(viewportSize.height - side - 8f * density)) {
                        InstrumentIconKey({ onIntent(RouteEditorIntent.AddChild(selectedRule.id)) }, Modifier.offset {
                            IntOffset((below.x - side / 2f).roundToInt(), (below.y + 6f * density).roundToInt())
                        }) { KeyIcon(KeyGlyph.Add, description = stringResource(R.string.route_add_child)) }
                    }
                }
            }
        }
    }
    openChannel?.let { name ->
        ChannelDetailsDialog(name, state.nodes, onDelete = if (name in state.extraPipes && state.nodes.none { it.pipeName == name }) ({
            onIntent(RouteEditorIntent.RemovePipe(name))
            openChannel = null
        }) else null) {
            openChannel = null
        }
    }
}

private fun socketKey(socket: PcbSocket): String = "socket:" + socket.name

/** A deliberate long press moves the part without changing traffic precedence. */
@Composable
private fun Modifier.boardDrag(key: String, node: CanvasNodeState, locked: Boolean, onIntent: (RouteEditorIntent) -> Unit): Modifier {
    val send by rememberUpdatedState(onIntent)
    if (locked) return this
    return pointerInput(key, node) {
        var start = Offset.Zero
        detectDragGesturesAfterLongPress(
            onDragStart = { start = Offset(node.x, node.y); send(RouteEditorIntent.SelectCanvas(key)) },
            onDragCancel = { node.x = start.x; node.y = start.y },
            onDragEnd = {
                if (node.x != start.x || node.y != start.y) send(RouteEditorIntent.PinNode(key, CanvasPoint(node.x / density, node.y / density)))
            }
        ) { change, amount ->
            change.consume()
            node.x = (node.x + amount.x).coerceIn(-100000f * density, 100000f * density)
            node.y = (node.y + amount.y).coerceIn(-100000f * density, 100000f * density)
        }
    }
}
