package app.lernet.desktop.expert

import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.PcbPartControls

import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.LocalInstrumentMotionReduced
import app.lernet.ui.controls.PcbBranchKey
import app.lernet.ui.controls.PcbRulePanel
import app.lernet.ui.controls.PcbProbeResult
import app.lernet.ui.controls.PcbSocket
import app.lernet.ui.controls.RoutePcbModule
import app.lernet.ui.controls.RoutePcbTerminal
import app.lernet.ui.controls.drawPcbCopper
import app.lernet.ui.controls.drawPcbPulse
import app.lernet.ui.controls.clampPcbMount
import app.lernet.ui.controls.pcbBoardTrack
import app.lernet.ui.controls.pcbContextMenu
import app.lernet.ui.controls.pcbRect
import app.lernet.ui.controls.pcbRuleReadout
import app.lernet.ui.controls.rememberPcbPanelHeight

import androidx.compose.foundation.background
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.lernet.desktop.RouteEditorCanvas
import app.lernet.desktop.inspectorOrigin
import app.lernet.desktop.RouteEditorPositioned
import app.lernet.desktop.RouteMapOverview
import app.lernet.desktop.routeEditorDrag
import app.lernet.routing.BoardPart
import app.lernet.routing.BoardShift
import app.lernet.routing.RouteBoardLayout
import app.lernet.routing.RouteLayoutNode
import app.lernet.routing.RouteTreeLayout
import app.lernet.routing.policy.*

internal class DesktopRuleBranches(tree: PolicyTree) {
    val ordered = tree.nodes.distinctBy { it.id }.sortedWith(compareBy<PolicyNode> { it.sortIndex }.thenBy { it.id })
    val byId = ordered.associateBy { it.id }
    val children = ordered.groupBy { it.parentId?.takeIf(byId::containsKey) }

    fun path(id: String?): List<PolicyNode> {
        val trail = mutableListOf<PolicyNode>()
        val visited = mutableSetOf<String>()
        var node = byId[id]
        while (node != null && visited.add(node.id)) {
            trail += node
            node = byId[node.parentId]
        }
        return trail.asReversed()
    }

    fun visible(origin: String?, expanded: Set<String>): List<PolicyNode> = buildList {
        fun appendChildren(id: String?) {
            for (child in children[id].orEmpty()) {
                add(child)
                if (child.id in expanded) appendChildren(child.id)
            }
        }
        appendChildren(origin)
    }
}

internal data class BoardChannel(val id: String, val name: String, val destination: String,
    val sources: List<String>, val nextChannel: String? = null)

private data class BoardOutlet(val id: String, val label: String, val socket: PcbSocket, val sources: List<String>)

@Composable
internal fun RuleBranchMap(
    tree: PolicyTree,
    branches: DesktopRuleBranches,
    targetName: (PolicyNode) -> String,
    inactiveReason: (PolicyNode) -> String?,
    focusId: String?,
    selectedId: String?,
    expanded: Set<String>,
    collapsedOrigin: Boolean,
    cameraRequest: Int,
    select: (PolicyNode?) -> Unit,
    fold: (String?) -> Unit,
    move: (String, PolicyCanvasPoint) -> Unit,
    channels: List<BoardChannel>, selectedChannel: String?, openChannel: (String) -> Unit,
    highlighted: Set<String>, packet: PcbProbeResult?, layoutEnabled: Boolean,
    arrange: () -> Unit,
    modifier: Modifier = Modifier,
    highlightInput: Boolean = false,
    tentative: Boolean = false,
    foldEnabled: Boolean = true,
    onBranch: (PolicyNode) -> Unit = {},
    toolsOpen: Boolean? = null,
    closeTools: () -> Unit = {},
    selectionActions: (@Composable (PolicyNode?, close: () -> Unit) -> Unit)? = null,
    onEditPart: ((PolicyNode?) -> Unit)? = null,
    onAddPart: (PolicyNode?) -> (() -> Unit)? = { null },
) {
    val density = LocalDensity.current.density
    val rootKey = focusId?.let(PolicyCanvasKeys::node) ?: PolicyCanvasKeys.ROOT
    val visible = remember(branches, focusId, expanded, collapsedOrigin) {
        if (collapsedOrigin) emptyList() else branches.visible(focusId, expanded)
    }
    // Keep saved coordinates relative to the complete tree even when a branch is folded.
    val original = remember(branches) {
        RouteTreeLayout.vertical(branches.ordered.map { RouteLayoutNode(it.id, it.parentId) }, 274f, 146f)
    }
    val ruleMounts = remember(tree.positions, original) {
        original.nodes.mapNotNull { (id, point) ->
            tree.positions[PolicyCanvasKeys.node(id)]?.takeIf(PolicyCanvasPoint::isValid)?.let {
                id to BoardShift(it.y - point.y, it.x - point.x)
            }
        }.toMap()
    }
    var dragging by remember(tree.scope, focusId) { mutableStateOf<String?>(null) }
    var actionKey by remember(tree.scope, focusId) { mutableStateOf<String?>(null) }
    var menuOpen by remember(tree.scope, focusId) { mutableStateOf(false) }
    var revealChild by remember(tree.scope, focusId) { mutableStateOf<String?>(null) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) }
    val channelByKey = channels.associateBy { PolicyCanvasKeys.channel(it.id) }
    val visibleIds = visible.mapTo(mutableSetOf(), PolicyNode::id)
    val outlets = remember(visible, channels, targetName, branches, focusId, collapsedOrigin) {
        val roots = if (collapsedOrigin) emptyList() else channels.filter { c ->
            focusId == null || c.sources.any { it in visibleIds || it == focusId }
        }
        val channelsById = channels.associateBy(BoardChannel::id)
        val attached = linkedSetOf<BoardChannel>()
        roots.forEach { first ->
            var next: BoardChannel? = first
            while (next != null && attached.add(next)) next = channelsById[next.nextChannel]
        }
        val leaves = visible.filter { !it.detached && branches.children[it.id].orEmpty().none { child -> !child.detached } }
        val endPoints = leaves.filter { node -> (node.target as? PolicyTarget.Channel)?.id !in attached.map { it.id } }
            .groupBy(PolicyNode::target).entries.sortedBy { PcbSocket.forTarget(it.key).ordinal }.mapIndexed { index, (_, sources) ->
                val node = sources.first()
                var key = "outlet:$index"
                while (key in branches.byId) key += ":"
                val socket = PcbSocket.forTarget(node.target)
                val label = when (node.target) {
                    PolicyTarget.Direct, PolicyTarget.Block, PolicyTarget.CurrentExit -> socket.caption
                    else -> targetName(node)
                }
                BoardOutlet(key, label, socket, sources.map { PolicyCanvasKeys.node(it.id) })
            }
        endPoints + attached.map { c ->
            BoardOutlet(PolicyCanvasKeys.channel(c.id), c.name, PcbSocket.CHANNEL, c.sources.map(PolicyCanvasKeys::node))
        }
    }
    val outletByKey = outlets.associateBy(BoardOutlet::id)
    val panels = remember(visible, branches) {
        visible.associate { node ->
            node.id to PcbRulePanel(policyNodeTitle(node), pcbRuleReadout(node.conditions, PolicyOtherwise.isOtherwise(node),
                branches.children[node.id].orEmpty().filterNot(PolicyNode::detached).map(::policyNodeTitle)))
        }
    }
    val panelHeight = rememberPcbPanelHeight()
    val layout = remember(visible, focusId, outlets.size, panels, panelHeight, ruleMounts) {
        RouteBoardLayout.arrange(visible.map { node -> RouteLayoutNode(node.id, node.parentId.takeUnless { node.detached }) },
            focusId, outlets.size, compact = false, mounted = ruleMounts) { id, width ->
            panelHeight(panels.getValue(id), width)
        }
    }
    val boardLanes = remember(layout) {
        layout.rules.keys.mapNotNull { id -> layout.laneFor(id)?.let { PolicyCanvasKeys.node(id) to it } }.toMap()
    }
    val branchKeys = remember(layout, panels, branches) {
        layout.lanes.mapIndexed { index, lane -> PcbBranchKey(lane.rootId, panels.getValue(lane.rootId).title,
            if (PolicyOtherwise.isOtherwise(branches.byId.getValue(lane.rootId))) "—" else (index + 1).toString()) }
    }
    val outletRow = (original.nodes.values.maxOfOrNull { it.y } ?: original.root.y) + 146f
    val channelBaselines = channels.mapIndexed { i, c -> PolicyCanvasKeys.channel(c.id) to Offset(40f+i*274f, outletRow) }.toMap()
    fun baseline(key: String): Offset {
        channelBaselines[key]?.let { return it }
        val p = if (key == PolicyCanvasKeys.ROOT) original.root else original.nodes.getValue(PolicyCanvasKeys.nodeId(key))
        return Offset(p.x, p.y)
    }
    fun storedOffset(key: String): Offset {
        val old = tree.positions[key]?.takeIf { it.isValid() } ?: return Offset.Zero
        val base = baseline(key)
        return Offset(old.y - base.y, old.x - base.x)
    }
    val cards = buildMap<String, Rect> {
        fun card(key: String, part: BoardPart) {
            val staticShift = if (key in boardLanes) Offset.Zero else clampPcbMount(storedOffset(key))
            val shift = staticShift + if (key == dragging) dragDelta else Offset.Zero
            put(key, Rect(Offset(part.x, part.y) + shift, Size(part.width, part.height)))
        }
        card(rootKey, layout.input)
        layout.rules.forEach { (id, part) -> card(PolicyCanvasKeys.node(id), part) }
        outlets.zip(layout.outputs).forEach { (outlet, part) -> card(outlet.id, part) }
    }
    val edges = buildList {
        addAll(visible.mapNotNull { node ->
            if (node.detached || (node.parentId != null && node.parentId !in branches.byId)) return@mapNotNull null
            val parent = node.parentId?.takeIf { it in branches.byId }?.let(PolicyCanvasKeys::node) ?: rootKey
            (parent to PolicyCanvasKeys.node(node.id)).takeIf { (from, to) -> from in cards && to in cards }
        })
        for (outlet in outlets) outlet.sources.filter(cards::containsKey).forEach { add(it to outlet.id) }
        for ((key, c) in channelByKey) {
            if (key !in cards) continue
            c.nextChannel?.let(PolicyCanvasKeys::channel)?.takeIf(cards::containsKey)?.let { add(key to it) }
        }
    }
    val bounds = layout.plate.pcbRect()
    val selectedKey = selectedChannel?.let(PolicyCanvasKeys::channel) ?: selectedId?.let(PolicyCanvasKeys::node) ?: PolicyCanvasKeys.ROOT
    val trail = remember(branches, selectedId) { branches.path(selectedId).mapTo(mutableSetOf()) { PolicyCanvasKeys.node(it.id) } }
    val paths = remember(cards, edges, rootKey, outletByKey.keys, layout, boardLanes) {
        val obstacles = cards.values.toList()
        edges.associateWith { (from, to) ->
            pcbBoardTrack(layout, cards.getValue(from), cards.getValue(to), boardLanes[from], boardLanes[to],
                from == rootKey, to in outletByKey, obstacles)
        }
    }
    val packetNodes = packet?.preview?.nodeIds.orEmpty().filter(branches.byId::containsKey).map(PolicyCanvasKeys::node)
    val packetChannels = packet?.preview?.target?.channelPath.orEmpty().map(PolicyCanvasKeys::channel)
    val packetEnd = packet?.preview?.target?.let { exit ->
        if (packetChannels.isEmpty()) outlets.firstOrNull {
            packetNodes.lastOrNull() in it.sources && it.socket == PcbSocket.forTarget(exit.target)
        }?.id else null
    }
    val packetEdges = (listOf(rootKey) + packetNodes + packetChannels + listOfNotNull(packetEnd)).zipWithNext().filter(paths::containsKey)
    val packetMatched = packet?.preview?.selected != null
    val progress = remember { Animatable(1f) }
    val reducedMotion = LocalInstrumentMotionReduced.current
    LaunchedEffect(packet?.run, reducedMotion, packetEdges.isEmpty()) {
        if (reducedMotion || packetEdges.isEmpty()) progress.snapTo(1f) else {
            progress.snapTo(0f)
            progress.animateTo(1f, tween((packetEdges.size * 410).coerceIn(750, 2400), easing = LinearEasing))
        }
    }
    fun lit(edge: Pair<String, String>): Boolean {
        if (packetMatched) return edge in packetEdges
        val (from, to) = edge
        return to in trail || PolicyCanvasKeys.nodeId(to) in highlighted ||
            (to in outletByKey && (from == selectedKey || PolicyCanvasKeys.nodeId(from) in highlighted))
    }
    val initiallyHighlighted = visible.firstOrNull { it.id in highlighted }?.id?.let(layout::laneFor)?.rootId
    val overview = RouteMapOverview(cards, edges, selectedKey, dragging != null, layout,
        branchKeys, boardLanes[selectedKey]?.rootId ?: initiallyHighlighted, packet?.run,
        packetNodes.lastOrNull()?.let(boardLanes::get)?.rootId, { id ->
            actionKey = null
            menuOpen = false
            branches.byId[id]?.let(onBranch)
        })
    fun pick(key: String, node: PolicyNode?, menu: Boolean) {
        actionKey = key
        menuOpen = menu
        select(node)
    }
    RouteEditorCanvas(
        owner = Triple(tree.scope, focusId, cameraRequest), bounds = bounds,
        modifier = modifier.testTag("expert-branch-map"), overview = overview,
        onArrange = arrange.takeIf { layoutEnabled },
        reveal = cards[revealChild], onRevealed = { revealChild = null },
        toolsOpen = toolsOpen, closeTools = closeTools,
        connections = { transform ->
            for (edge in edges.sortedBy { lit(it) }) {
                drawPcbCopper(paths.getValue(edge).map { transform.project(it, density) }, density * transform.zoom, lit(edge), tentative)
            }
            if (packetMatched && progress.value < 1f) {
                val along = progress.value * packetEdges.size
                val index = along.toInt()
                packetEdges.getOrNull(index)?.let { edge -> drawPcbPulse(
                    paths.getValue(edge).map { transform.project(it, density) }, density * transform.zoom, along - index,
                ) }
            }
        },
    ) { transform ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val upper = -transform.pan / (density * transform.zoom)
            val viewport = Rect(upper, Size(maxWidth.value / transform.zoom, maxHeight.value / transform.zoom))
            for ((key, rect) in cards) {
                if (key != dragging && !rect.overlaps(viewport)) continue
                val outlet = outletByKey[key]
                val channel = channelByKey[key]
                val node = if (outlet == null && key != PolicyCanvasKeys.ROOT) branches.byId[PolicyCanvasKeys.nodeId(key)] else null
                val id = node?.id
                key(key) {
                    val kids = if (outlet == null) branches.children[id].orEmpty() else emptyList()
                    val title = outlet?.label ?: node?.let(::policyNodeTitle) ?: "Весь трафик"
                    val selected = key == selectedKey
                    val matched = if (packetMatched) key in packetNodes || key in packetChannels || key == packetEnd
                        else id in highlighted || outlet?.sources?.any { PolicyCanvasKeys.nodeId(it) in highlighted } == true
                    val open = if (key == rootKey) !collapsedOrigin else id in expanded
                    RouteEditorPositioned(rect.topLeft, transform, if (key == dragging || selected) 1f else 0f) {
                        val drag = if (!layoutEnabled || (outlet != null && channel == null)) Modifier
                            else Modifier.routeEditorDrag(key, transform.zoom,
                                onStart = { actionKey = null; menuOpen = false; dragging = key; dragDelta = Offset.Zero },
                                onDrag = { dragDelta += transform.canvasDelta(it, density) },
                                onEnd = {
                                    val shift = storedOffset(key) + dragDelta
                                    val base = baseline(key)
                                    val limit = PolicyCanvasPoint.MAX_COORDINATE
                                    move(key, PolicyCanvasPoint((base.x + shift.y).coerceIn(-limit, limit),
                                        (base.y + shift.x).coerceIn(-limit, limit)))
                                    dragging = null
                                },
                                onCancel = { dragging = null },
                            )
                        val interact = when {
                            !foldEnabled -> Modifier
                            channel != null -> Modifier.inspectorOrigin().selectable(selected, role = Role.Button) {
                                actionKey = null
                                menuOpen = false
                                openChannel(channel.id)
                            }
                            outlet == null -> Modifier.inspectorOrigin().pcbContextMenu(
                                selectionActions?.let { { pick(key, node, true) } },
                            ).selectable(selected, role = Role.Button) { pick(key, node, false) }
                            else -> Modifier
                        }
                        val part = Modifier.size(rect.width.dp, rect.height.dp)
                            .testTag(if (key == rootKey) "branch-map-root" else "branch-map-node:${id ?: key}")
                            .then(drag).then(interact)
                        if (outlet != null || key == rootKey || node == null) {
                            RoutePcbTerminal(title, outlet?.socket, true, selected, matched || key == rootKey && highlightInput, part)
                        } else {
                            val otherwise = PolicyOtherwise.isOtherwise(node)
                            val rank = if (otherwise) "↳" else branches.path(id).joinToString(".") { (it.sortIndex + 1).toString() }
                            RoutePcbModule(panels.getValue(node.id),
                                if (kids.isEmpty()) PcbSocket.forTarget(node.target).mark else "ВЕТКИ",
                                rank, node.enabled && inactiveReason(node) == null, selected, matched, part,
                                fold = if (kids.isEmpty() || !foldEnabled || !selected) null else ({
                                    Box(Modifier.size(24.dp).clip(RoundedCornerShape(4.dp)).background(LightGuide.elevated)
                                        .clickable(role = Role.Button) {
                                            revealChild = if (open) null else PolicyCanvasKeys.node(kids.first().id)
                                            fold(id)
                                        }.semantics { contentDescription = (if (open) "Свернуть" else "Раскрыть") + " · " + title },
                                        contentAlignment = Alignment.Center) {
                                        KeyIcon(if (open) KeyGlyph.Remove else KeyGlyph.Add, tint = ExpertColors.blue)
                                    }
                                }))
                        }
                    }
                }
            }
            val active = actionKey
            if (active != null && active == selectedKey && selectionActions != null) {
                cards[active]?.let { box ->
                    val node = branches.byId[PolicyCanvasKeys.nodeId(active)]
                    val addPart = onAddPart(node)
                    val close = { menuOpen = false }
                    fun project(rect: Rect) = Rect(transform.project(rect.topLeft, density), rect.size * (density * transform.zoom))
                    PcbPartControls(project(box),
                        IntSize(constraints.maxWidth, constraints.maxHeight),
                        1 + (if (onEditPart != null) 1 else 0) + (if (addPart != null) 1 else 0), menuOpen,
                        Modifier.testTag("branch-map-selection"), cards.values.filter { it != box }.map(::project)) {
                        if (onEditPart != null) InstrumentIconKey({ onEditPart(node) },
                            Modifier.size(42.dp).testTag("branch-map-edit").semantics { contentDescription = "Редактировать" }) {
                            Text("✎")
                        }
                        if (addPart != null) InstrumentIconKey(addPart, Modifier.size(42.dp).testTag("branch-map-add")) {
                            KeyIcon(KeyGlyph.Add, description = "Добавить дочернее правило")
                        }
                        Box {
                            InstrumentIconKey({ menuOpen = true }, Modifier.size(42.dp).testTag("branch-map-actions")) {
                                KeyIcon(KeyGlyph.MoreHorizontal, description = "Команды платы")
                            }
                            InstrumentMenu(menuOpen, close) { selectionActions(node, close) }
                        }
                    }
                }
            }
        }
    }
}
