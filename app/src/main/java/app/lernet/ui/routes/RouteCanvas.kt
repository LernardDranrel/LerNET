package app.lernet.ui.routes

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.engine.text.SchemaWords
import app.lernet.routing.BoardPart
import app.lernet.routing.BoardShift
import app.lernet.routing.RouteBoardLayout
import app.lernet.routing.RouteLayoutNode
import app.lernet.ui.controls.PcbBranchKey
import app.lernet.ui.controls.PcbDirectory
import app.lernet.ui.controls.PcbFrame
import app.lernet.ui.controls.PcbLocatorDialog
import app.lernet.ui.controls.PcbProbeResult
import app.lernet.ui.controls.PcbRulePanel
import app.lernet.ui.controls.PcbSocket
import app.lernet.ui.controls.RoutePcbModule
import app.lernet.ui.controls.RoutePcbTerminal
import app.lernet.ui.controls.clampPcbMount
import app.lernet.ui.controls.pcbContextMenu
import app.lernet.ui.controls.pcbEdgeInput
import app.lernet.ui.controls.pcbRuleReadout
import app.lernet.ui.controls.rememberBoardAlignment
import app.lernet.ui.controls.rememberPcbPanelHeight
import app.lernet.ui.motion.rememberReduceMotion
import app.lernet.ui.theme.LerNetDimens
import io.github.xingray.compose.infinitecanvas.CanvasMode
import io.github.xingray.compose.infinitecanvas.CanvasNode
import io.github.xingray.compose.infinitecanvas.CanvasNodeState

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
    focusBranch: String? = null,
    initialSelection: String? = null,
    packet: PcbProbeResult? = null,
    workspace: PcbWorkspaceActions,
) {
    val canvas = rememberSchemaCanvasState(state.ownerId)
    val density = LocalDensity.current.density
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var openChannel by rememberSaveable(state.ownerId) { mutableStateOf<String?>(null) }
    var movingChannel by rememberSaveable(state.ownerId) { mutableStateOf<String?>(null) }
    val holders = remember(state.ownerId) { mutableMapOf<String, CanvasNodeState>() }
    val visible = remember(state.nodes) { RouteFolders.attached(state.nodes) }
    val children = remember(visible) { visible.groupBy { it.parentId } }
    val inactive = remember(visible) { androidInactiveRuleIds(visible) }
    val wiring = canvas.canvasMode == CanvasMode.Select && !state.routesLocked && !state.saving
    val match = packet?.preview?.takeUnless { wiring }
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
            node.id to PcbRulePanel(
                titles.getValue(node.id),
                pcbRuleReadout(
                    node.shownConditions(), node.isElseRule(),
                    children[node.id].orEmpty().map { titles.getValue(it.id) }
                )
            )
        }
    }
    val legacy = remember(order, socketKeys.size) { RouteBoardLayout.legacyPlacement(order, null, socketKeys.size, compact = true) }
    val ruleMounts = remember(legacy, state.layout) {
        legacy.rules.mapNotNull { (id, part) ->
            state.layout[CanvasIds.pin(CanvasIds.rule(id))]?.takeIf(CanvasPoint::isValid)?.let {
                id to it.displacement(part.x, part.y)
            }
        }.toMap()
    }
    val height = rememberPcbPanelHeight()
    val layout = remember(order, panels, socketKeys.size, height, ruleMounts) {
        arrangeAndroidPcb(order, socketKeys.size, ruleMounts) { id, width ->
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
        val base = baseline(key, part)
        val shift = saved.displacement(base.x, base.y)
        return anchor + clampPcbMount(Offset(shift.x, shift.y))
    }
    val positions = parts.mapValues { (id, part) -> storedPosition(id, part) }
    fun holder(key: String): CanvasNodeState {
        val point = positions.getValue(key) * density
        return holders.getOrPut(key) { CanvasNodeState(point.x, point.y, fixed = true) }
    }
    fun positioning(key: String): Map<PcbDirection, () -> Unit> {
        val origin = baseline(key, parts[key] ?: return emptyMap())
        val pin = state.layout[CanvasIds.pin(key)]?.takeIf(CanvasPoint::isValid)
        val shift = pin?.displacement(origin.x, origin.y) ?: BoardShift.ZERO
        val current = Offset(shift.x, shift.y)
        return pcbPositionActions(Offset.Zero, if (CanvasIds.isRule(key)) current else clampPcbMount(current)) { next ->
            onIntent(RouteEditorIntent.PinNode(key, CanvasPoint.mounted(origin.x, origin.y, next.x, next.y)))
        }
    }
    fun select(key: String, menu: Boolean) {
        movingChannel = null
        onIntent(RouteEditorIntent.SelectCanvas(key))
        workspace.pick(key.takeIf(CanvasIds::isRule)?.let(CanvasIds::ruleKey), menu)
    }
    fun card(
        key: String,
        tag: String,
        onClick: (() -> Unit)? = null,
        onMenu: (() -> Unit)? = null,
        content: @Composable (PcbFrame) -> Unit
    ): CanvasNode {
        val part = parts.getValue(key)
        val model = holder(key)
        return CanvasNode(key, state = model, content = {
            var face = Modifier.testTag(tag)
            if (onClick != null) {
                face = face.pcbContextMenu(onMenu).clickable(onClick = onClick)
            }
            content(PcbFrame(part.width, part.height, face))
        })
    }
    val nodes = buildList {
        add(
            card(CanvasIds.ROOT, "branch-map-root", { select(CanvasIds.ROOT, false) }, { select(CanvasIds.ROOT, true) }) { face ->
                RoutePcbTerminal(
                    SchemaWords.ROOT_TITLE, null, enabled = true, state.canvasSelection == CanvasIds.ROOT,
                    matched = false, face.sized
                )
            }
        )
        visible.forEach { node ->
            val id = CanvasIds.rule(node.id)
            if (id !in parts) return@forEach
            add(
                card(id, "branch-map-node:" + node.id, { select(id, false) }, { select(id, true) }) { face ->
                    val otherwise = node.isElseRule()
                    val branching = node.id in children
                    RoutePcbModule(
                        panels.getValue(node.id),
                        if (branching) "ВЕТКИ" else routeTone(node.action, node.pipeName).socket.mark,
                        if (otherwise) "↳" else RouteFolders.priorityRank(visible, node).toString(),
                        node.enabled && node.id !in inactive, state.canvasSelection == id, node.id in hitRules, face
                    )
                }
            )
        }
        sockets.keys.forEach { socket ->
            add(
                card(socketKey(socket), "board-outlet:" + socket.name) { face ->
                    RoutePcbTerminal(
                        socket.caption, socket, enabled = true, selected = false,
                        hitExit?.let { it.channelId == null && PcbSocket.forTarget(it.target) == socket } == true, face.sized
                    )
                }
            )
        }
        pipes.forEach { name ->
            val id = CanvasIds.pipe(name)
            add(
                card(
                    id, "branch-map-channel:" + name, {
                        movingChannel = null
                        workspace.clear()
                        onIntent(RouteEditorIntent.SelectCanvas(id))
                        openChannel = name
                    },
                    if (state.routesLocked || state.saving) {
                        null
                    } else {
                        (
                            {
                                workspace.clear()
                                onIntent(RouteEditorIntent.SelectCanvas(id))
                                movingChannel = name
                            }
                            )
                    }
                ) { face ->
                    RoutePcbTerminal(
                        name, PcbSocket.CHANNEL, enabled = true, state.canvasSelection == id,
                        hitExit?.channelId == name, face.sized
                    )
                }
            )
        }
    }
    LaunchedEffect(positions, density) {
        holders.keys.retainAll(parts.keys)
        positions.forEach { (id, p) ->
            holders[id]?.let { node ->
                node.x = p.x * density
                node.y = p.y * density
            }
        }
    }
    LaunchedEffect(state.ownerId) { initialSelection?.let { onIntent(RouteEditorIntent.SelectCanvas(CanvasIds.rule(it))) } }
    SideEffect {
        capture.latest = buildMap {
            put(CanvasIds.AXIS, CanvasPoint(1f, 0f))
            put(CanvasIds.SYSTEM, CanvasPoint(40f, 8f))
            positions.filterKeys { !it.startsWith("socket:") }.forEach { (id, p) ->
                put(id, CanvasPoint(p.x * density, p.y * density))
            }
        }
    }
    val cards = parts.mapValues { (id, part) -> part.worldRect(positions.getValue(id)) }
    val bounds = layout.plate.worldRect()
    val openingBranch by rememberSaveable(state.ownerId, focusBranch) { mutableStateOf(focusBranch ?: initialSelection) }
    val navigation = rememberAndroidPcbNavigation(
        state.ownerId, openingBranch, layout,
        bounds, viewportSize, density, canvas, ready = !state.loading,
        onBranch = {
            workspace.clear()
            onIntent(RouteEditorIntent.SelectCanvas(CanvasIds.rule(it)))
        }
    )
    val (headers, headerBounds) = pcbLaneHeaders(layout, branchKeys, navigation, density, cards.keys)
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
    val inspecting = state.selectedEdge?.takeIf { wiring && PcbBoardEdge(it.fromId, it.toId, it) in copper }
    val selectedTracks = edges.filterTo(mutableSetOf()) { edge ->
        if (inspecting != null) {
            edge.editable == inspecting
        } else {
            (edge.from in ancestors && edge.to in ancestors) || (edge.from == selected && edge.to in socketKeys)
        }
    }
    val result = match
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
        if (reducedMotion || playback.isEmpty()) {
            progress.snapTo(1f)
        } else {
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
    val screenFactor = canvas.viewport.scale * density
    val origin = canvas.viewport.offset
    val screenCards = cards.mapValues { (_, card) -> card.project(screenFactor, origin) }
    val screenEdges = copper.mapNotNull { (edge, path) -> edge.editable?.let { it to path.map { p -> p * screenFactor + origin } } }.toMap()
    val resources = LocalResources.current
    val plan = if (wiring) {
        remember(visible, selected, pipes, titles, resources, LocalConfiguration.current) {
            PcbWirePlan(visible, selected, pipes, titles, resources)
        }
    } else {
        null
    }
    val pins = remember(state.layout) { state.layout.filterKeys { it.startsWith("pin:") } }
    val alignBoard = rememberBoardAlignment(state.ownerId, pins, !state.routesLocked && !state.saving) {
        if (pins.isNotEmpty()) onIntent(RouteEditorIntent.ClearPins(state.ownerId, pins))
        workspace.clear()
        navigation.show(navigation.active)
    }
    var chooseInput by rememberSaveable(wiring, selected) { mutableStateOf(false) }
    var candidates by remember(state.ownerId, wiring, visible) { mutableStateOf<List<SchemaEdge>?>(null) }
    if (chooseInput && plan != null) {
        WireInputPicker(
            plan, { onIntent(RouteEditorIntent.Join(it)) },
            if (screenEdges.isEmpty()) {
                null
            } else {
                (
                    {
                        chooseInput = false
                        candidates = screenEdges.keys.toList()
                    }
                    )
            }
        ) { chooseInput = false }
    }
    if (plan != null) {
        candidates?.let { options ->
            ExistingWirePicker(plan, options, { edge ->
                candidates = null
                onIntent(RouteEditorIntent.SelectEdge(edge))
            }, { candidates = null })
        }
    }
    LaunchedEffect(wiring, selected, pipes) {
        if (!wiring && state.selectedEdge != null) onIntent(RouteEditorIntent.SelectEdge(null))
        if (wiring || movingChannel !in pipes || movingChannel?.let(CanvasIds::pipe) != selected) movingChannel = null
    }
    BackHandler(enabled = movingChannel != null || wiring) {
        when {
            movingChannel != null -> movingChannel = null
            chooseInput -> chooseInput = false
            candidates != null -> candidates = null
            inspecting != null -> onIntent(RouteEditorIntent.SelectEdge(null))
            else -> canvas.switchMode(CanvasMode.Pan)
        }
    }
    Column(modifier.fillMaxSize()) {
        if (state.cycleRejected) {
            Text(
                stringResource(R.string.route_cycle), color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = LerNetDimens.screenPadding)
            )
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().clipToBounds().onSizeChanged { viewportSize = it }
                .pcbEdgeInput(
                    screenCards.values.toList(), screenEdges, !wiring, inspecting,
                    LerNetDimens.iconButtonSize, plan
                ) { hits ->
                    if (hits.size > 1) {
                        candidates = hits
                    } else {
                        onIntent(RouteEditorIntent.SelectEdge(hits.singleOrNull()))
                    }
                }
        ) {
            PcbBoardLayer(canvas, density, bounds, layout, navigation.active, copper, lit, playback) { progress.value }
            SchemaCanvas(
                canvas, nodes + headers, Modifier.fillMaxSize().testTag("expert-branch-map"), navigation,
                cards.mapValues { (_, card) -> card.project(density) } + headerBounds,
                onEmptyTap = if (wiring) {
                    null
                } else {
                    (
                        {
                            movingChannel = null
                            workspace.clear()
                            onIntent(RouteEditorIntent.SelectCanvas(null))
                        }
                        )
                }
            )
            if (plan != null && inspecting == null) {
                PcbWirePorts(screenCards, plan, viewportSize) {
                    onIntent(RouteEditorIntent.Join(it))
                }
            }
            if (!wiring && layout.rules.isNotEmpty() && navigation.active == null && viewportSize.height > 180f * density) {
                BoardOverview(
                    canvas, cards.values.map { it.project(density) }, viewportSize, navigation,
                    Modifier.align(Alignment.BottomStart).padding(6.dp).size(95.dp, 57.dp)
                )
            }
            if (!state.routesLocked) {
                inspecting?.let { edge ->
                    screenEdges[edge]?.let { path ->
                        PcbEdgeBreakButton(edge, path) { onIntent(RouteEditorIntent.RequestBreakEdge(it, requireSelection = true)) }
                    }
                }
                if (!wiring && !state.saving && movingChannel != null) {
                    PcbPlacementKeys(positioning(CanvasIds.pipe(movingChannel.orEmpty()))) { movingChannel = null }
                } else if (!wiring) {
                    selected?.let(screenCards::get)?.let { card ->
                        val placement = selected.takeIf { CanvasIds.isRule(it) && !state.saving }?.let(::positioning).orEmpty()
                        workspace.selectionKeys(card, viewportSize, screenCards.values.filter { it != card }, placement)
                    }
                }
            }
            if (inspecting != null && plan != null) {
                SelectedWireBar(
                    remember(plan, inspecting) { plan.connection(inspecting).path },
                    { onIntent(RouteEditorIntent.RequestBreakEdge(inspecting, requireSelection = true)) },
                    { onIntent(RouteEditorIntent.SelectEdge(null)) },
                    Modifier.align(Alignment.BottomCenter).padding(6.dp)
                )
            } else {
                SchemaCanvasControls(
                    canvas, onCenter = {
                        workspace.clear()
                        navigation.show(null)
                    }, frameLabel = "Вся плата",
                    onAlign = alignBoard.takeUnless { state.routesLocked || state.saving },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                    zoomAnchor = boardZoomAnchor(canvas, viewportSize, selected?.let(cards::get), density),
                    wiring = !state.routesLocked && !state.saving, afterZoom = navigation::constrain, workspace = workspace,
                    wireInputs = if (plan == null) null else ({ chooseInput = true }),
                    viewportWidth = viewportSize.width / density,
                    locator = if (layout.rules.isEmpty() && socketKeys.isEmpty()) {
                        null
                    } else {
                        (
                            { close ->
                                PcbLocatorDialog(
                                    layout, branchKeys,
                                    PcbDirectory(
                                        panels, order.associate { it.id to it.parentId }, sockets.keys.map(PcbSocket::caption) + pipes,
                                    ),
                                    onPart = { address ->
                                        navigation.locate(address)
                                        when {
                                            address.rule != null -> select(CanvasIds.rule(requireNotNull(address.rule)), false)
                                            address.input -> select(CanvasIds.ROOT, false)
                                            else -> {
                                                workspace.clear()
                                                onIntent(RouteEditorIntent.SelectCanvas(null))
                                            }
                                        }
                                    }, onFit = { navigation.pick(it, whole = true) }, onDismiss = close
                                )
                            }
                            )
                    }
                )
            }
        }
    }
    openChannel?.let { name ->
        ChannelDetailsDialog(
            name, state.nodes, { onIntent(RouteEditorIntent.Edit(it)) },
            onMove = if (state.routesLocked || state.saving || wiring) {
                null
            } else {
                (
                    {
                        openChannel = null
                        movingChannel = name
                    }
                    )
            },
            onDelete = if (!state.routesLocked &&
                !state.saving &&
                name in state.extraPipes &&
                channelSources(state.nodes, name).isEmpty()
            ) {
                (
                    {
                        onIntent(RouteEditorIntent.RemovePipe(name))
                        openChannel = null
                    }
                    )
            } else {
                null
            }
        ) {
            openChannel = null
        }
    }
}

private fun socketKey(socket: PcbSocket): String = "socket:" + socket.name
