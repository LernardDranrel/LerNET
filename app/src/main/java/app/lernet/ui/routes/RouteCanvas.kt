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
import app.lernet.routing.BoardShift
import app.lernet.routing.RouteBoardLayout
import app.lernet.routing.RouteLayoutNode
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.PcbProbeResult
import app.lernet.ui.controls.PcbBranchKey
import app.lernet.ui.controls.PcbRulePanel
import app.lernet.ui.controls.PcbSocket
import app.lernet.ui.controls.RoutePcbModule
import app.lernet.ui.controls.RoutePcbTerminal
import app.lernet.ui.controls.RoutePcbBranchRack
import app.lernet.ui.controls.clampPcbMount
import app.lernet.ui.controls.pcbRuleReadout
import app.lernet.ui.controls.rememberPcbPanelHeight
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
    val order = remember(visible) {
        visible.sortedWith(compareBy({ it.sortIndex }, { it.id })).map { RouteLayoutNode(it.id, it.parentId) }
    }
    val titles = visible.associate { node -> node.id to ruleHeadline(node) }
    val panels = remember(visible, children, titles) {
        visible.associate { node ->
            node.id to PcbRulePanel(titles.getValue(node.id), pcbRuleReadout(node.shownConditions(), node.isElseRule(),
                children[node.id].orEmpty().map { titles.getValue(it.id) }))
        }
    }
    val legacy = remember(order, socketKeys.size) { RouteBoardLayout.legacyPlacement(order, null, socketKeys.size, compact = true) }
    val ruleMounts = remember(legacy, state.layout) {
        legacy.rules.mapNotNull { (id, part) ->
            state.layout[CanvasIds.pin(CanvasIds.rule(id))]?.takeIf(CanvasPoint::isValid)?.let {
                id to BoardShift(it.x - part.x, it.y - part.y)
            }
        }.toMap()
    }
    val height = rememberPcbPanelHeight()
    val layout = remember(order, panels, socketKeys.size, height, ruleMounts) {
        RouteBoardLayout.arrange(order, null, socketKeys.size, compact = true, mounted = ruleMounts) { id, width ->
            height(panels.getValue(id), width)
        }
    }
    val lanes = remember(layout) {
        layout.rules.keys.mapNotNull { id -> layout.laneFor(id)?.let { CanvasIds.rule(id) to it } }.toMap()
    }
    val branchKeys = remember(layout, visible, panels) {
        val byId = visible.associateBy { it.id }
        layout.lanes.mapIndexed { index, lane ->
            val rule = byId.getValue(lane.rootId)
            PcbBranchKey(lane.rootId, panels.getValue(lane.rootId).title, if (rule.isElseRule()) "—" else (index + 1).toString())
        }
    }
    val parts = remember(layout, socketKeys) {
        buildMap {
            put(CanvasIds.ROOT, layout.input)
            layout.rules.forEach { (id, part) -> put(CanvasIds.rule(id), part) }
            socketKeys.zip(layout.outputs).forEach { (key, part) -> put(key, part) }
        }
    }
    fun baseline(key: String, part: BoardPart): Offset {
        val old = when {
            key == CanvasIds.ROOT -> legacy.input
            CanvasIds.isRule(key) -> legacy.rules[CanvasIds.ruleKey(key)]
            else -> legacy.outputs.getOrNull(socketKeys.indexOf(key))
        } ?: part
        return Offset(old.x, old.y)
    }
    fun storedPosition(key: String, part: BoardPart): Offset {
        val anchor = Offset(part.x, part.y)
        if (CanvasIds.isRule(key)) return anchor
        val saved = state.layout[CanvasIds.pin(key)]?.takeIf(CanvasPoint::isValid) ?: return anchor
        return anchor + clampPcbMount(Offset(saved.x, saved.y) - baseline(key, part))
    }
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
                val pin = state.layout[CanvasIds.pin(key)]?.takeIf(CanvasPoint::isValid)
                val stored = pin?.let { Offset(it.x, it.y) } ?: baseline(key, part)
                face = face.boardDrag(key, model, stored,
                    { canvas.viewport.scale }, state.routesLocked || state.saving, onIntent).clickable(onClick = onClick)
            }
            content(face)
        })
    }
    val nodes = buildList {
        add(card(CanvasIds.ROOT, "branch-map-root", { onIntent(RouteEditorIntent.SelectCanvas(CanvasIds.ROOT)) }) { face ->
            RoutePcbTerminal(SchemaWords.ROOT_TITLE, null, enabled = true, state.canvasSelection == CanvasIds.ROOT,
                matched = false, face)
        })
        visible.forEach { node ->
            val id = CanvasIds.rule(node.id)
            if (id !in parts) return@forEach
            add(card(id, "branch-map-node:" + node.id, { onIntent(RouteEditorIntent.SelectCanvas(id)) }) { face ->
                val otherwise = node.isElseRule()
                val branching = node.id in children
                RoutePcbModule(panels.getValue(node.id),
                    if (branching) "ВЕТКИ" else routeTone(node.action, node.pipeName).socket.mark,
                    if (otherwise) "↳" else RouteFolders.priorityRank(visible, node).toString(),
                    node.enabled && node.id !in inactive, state.canvasSelection == id, node.id in hitRules, face)
            })
        }
        sockets.keys.forEach { socket ->
            add(card(socketKey(socket), "board-outlet:" + socket.name) { face ->
                RoutePcbTerminal(socket.caption, socket, enabled = true, selected = false,
                    hitExit?.let { it.channelId == null && PcbSocket.forTarget(it.target) == socket } == true, face)
            })
        }
        pipes.forEach { name ->
            val id = CanvasIds.pipe(name)
            add(card(id, "branch-map-channel:" + name, {
                onIntent(RouteEditorIntent.SelectCanvas(id))
                openChannel = name
            }) { face ->
                RoutePcbTerminal(name, PcbSocket.CHANNEL, enabled = true, state.canvasSelection == id,
                    hitExit?.channelId == name, face)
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
    val bounds = layout.plate.worldRect()
    val openingBranch by rememberSaveable(state.ownerId, focusBranch) { mutableStateOf(focusBranch ?: initialSelection) }
    val navigation = rememberAndroidPcbNavigation(state.ownerId, openingBranch, layout,
        bounds, viewportSize, density, canvas, ready = !state.loading,
        onBranch = { onIntent(RouteEditorIntent.SelectCanvas(CanvasIds.rule(it))) })
    val (headers, headerBounds) = pcbLaneHeaders(layout, branchKeys, navigation, density)
    val edges = remember(visible, sockets) {
        SchemaEdges.edges(visible).map { PcbBoardEdge(it.fromId, it.toId, it) } + sockets.flatMap { (socket, rules) ->
            rules.map { PcbBoardEdge(CanvasIds.rule(it.id), socketKey(socket)) }
        }
    }
    val copper = rememberBoardCopper(cards, edges, CanvasIds.ROOT, socketKeys.toSet(), layout, lanes)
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
    LaunchedEffect(packet?.run) {
        val chosen = packetNodes.lastOrNull()?.let(lanes::get)?.rootId
        if (chosen != null) navigation.show(chosen, whole = true)
    }
    val selectedRule = selected?.takeIf(CanvasIds::isRule)?.let(CanvasIds::ruleKey)?.let { id -> visible.firstOrNull { it.id == id } }
    val screenFactor = canvas.viewport.scale * density
    val origin = canvas.viewport.offset
    val screenCards = cards.mapValues { (_, card) -> card.project(screenFactor, origin) }
    val screenEdges = copper.mapNotNull { (edge, path) -> edge.editable?.let { it to path.map { p -> p * screenFactor + origin } } }.toMap()
    val wiring = canvas.canvasMode == CanvasMode.Select && !state.routesLocked && !state.saving
    Column(modifier.fillMaxSize()) {
        SchemaCanvasControls(canvas, onCenter = { navigation.show(null) }, frameLabel = "Вся плата",
            onAlign = if (state.routesLocked || state.saving) null else ({
                if (state.layout.keys.any { it.startsWith("pin:") }) onIntent(RouteEditorIntent.ClearPins)
                navigation.show(navigation.active)
            }), modifier = Modifier.padding(horizontal = LerNetDimens.screenPadding),
            zoomAnchor = boardZoomAnchor(canvas, viewportSize, selected?.let(cards::get), density),
            wiring = !state.routesLocked, afterZoom = navigation::constrain)
        RoutePcbBranchRack(branchKeys, navigation.active, { navigation.pick(it) })
        if (state.cycleRejected) Text(stringResource(R.string.route_cycle), color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = LerNetDimens.screenPadding))
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().onSizeChanged { viewportSize = it }
            .pcbEdgeInput(screenCards.values.toList(), screenEdges, !wiring, state.selectedEdge) {
                onIntent(RouteEditorIntent.SelectEdge(it))
            }) {
            PcbBoardLayer(canvas, density, bounds, layout, navigation.active, copper, lit, playback) { progress.value }
            SchemaCanvas(canvas, nodes + headers, Modifier.fillMaxSize().testTag("expert-branch-map"), navigation,
                cards.mapValues { (_, card) -> card.project(density) } + headerBounds)
            if (wiring) PcbWirePorts(screenCards, selected, viewportSize) {
                val applied = CanvasGraph.applyLinks(state.nodes, setOf(it))
                if (applied.nodes != state.nodes || applied.rejectedCycle || applied.rejectedTerminal) {
                    onIntent(RouteEditorIntent.ApplyGraph(applied.nodes, applied.rejectedCycle, applied.rejectedTerminal))
                }
            }
            if (navigation.active == null && viewportSize.height > 180f * density) {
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
private fun Modifier.boardDrag(
    key: String, node: CanvasNodeState, storage: Offset, zoom: () -> Float,
    locked: Boolean, onIntent: (RouteEditorIntent) -> Unit,
): Modifier {
    val send by rememberUpdatedState(onIntent)
    val scale by rememberUpdatedState(zoom)
    if (locked) return this
    return pointerInput(key, node, storage) {
        var start = Offset.Zero
        detectDragGesturesAfterLongPress(
            onDragStart = { start = Offset(node.x, node.y); send(RouteEditorIntent.SelectCanvas(key)) },
            onDragCancel = { node.x = start.x; node.y = start.y },
            onDragEnd = {
                if (node.x != start.x || node.y != start.y) {
                    val saved = storage + (Offset(node.x, node.y) - start) / density
                    send(RouteEditorIntent.PinNode(key, CanvasPoint(saved.x.coerceIn(-100000f, 100000f),
                        saved.y.coerceIn(-100000f, 100000f))))
                }
            }
        ) { change, amount ->
            change.consume()
            val next = Offset(node.x, node.y) + amount / scale()
            node.x = next.x
            node.y = next.y
        }
    }
}
