package app.lernet.desktop.expert

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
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
import app.lernet.desktop.DesktopWirePlan
import app.lernet.desktop.DesktopWireTools
import app.lernet.desktop.ExistingWire
import app.lernet.desktop.ExistingWirePicker
import app.lernet.desktop.InspectedWire
import app.lernet.desktop.RouteEditorCanvas
import app.lernet.desktop.RouteEditorPositioned
import app.lernet.desktop.RouteMapOverview
import app.lernet.desktop.WireInputPicker
import app.lernet.desktop.WireToolbar
import app.lernet.desktop.inspectorOrigin
import app.lernet.desktop.mountDrag
import app.lernet.routing.BoardPart
import app.lernet.routing.BoardShift
import app.lernet.routing.RouteBoardLayout
import app.lernet.routing.RouteLayoutNode
import app.lernet.routing.RouteTreeLayout
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.BoardWirePorts
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.LocalInstrumentMotionReduced
import app.lernet.ui.controls.PcbBranchKey
import app.lernet.ui.controls.PcbConnectionBreak
import app.lernet.ui.controls.PcbDirectory
import app.lernet.ui.controls.PcbFrame
import app.lernet.ui.controls.PcbPartControls
import app.lernet.ui.controls.PcbProbeResult
import app.lernet.ui.controls.PcbRulePanel
import app.lernet.ui.controls.PcbSocket
import app.lernet.ui.controls.RoutePcbModule
import app.lernet.ui.controls.RoutePcbTerminal
import app.lernet.ui.controls.clampPcbMount
import app.lernet.ui.controls.drawPcbCopper
import app.lernet.ui.controls.drawPcbPulse
import app.lernet.ui.controls.pcbBoardTrack
import app.lernet.ui.controls.pcbContextMenu
import app.lernet.ui.controls.pcbEdgeInput
import app.lernet.ui.controls.pcbRect
import app.lernet.ui.controls.pcbRuleReadout
import app.lernet.ui.controls.rememberPcbPanelHeight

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

internal data class BoardChannel(
    val id: String,
    val name: String,
    val destination: String,
    val sources: List<String>,
    val nextChannel: String? = null
)

private data class BoardOutlet(
    val id: String,
    val label: String,
    val socket: PcbSocket,
    val sources: List<String>,
    val target: PolicyTarget? = null,
)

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
    channels: List<BoardChannel>,
    selectedChannel: String?,
    openChannel: (String) -> Unit,
    highlighted: Set<String>,
    packet: PcbProbeResult?,
    layoutEnabled: Boolean,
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
    wireTools: DesktopWireTools? = null,
    onWiring: (Boolean, InspectedWire?) -> Unit = { _, _ -> },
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
                id to it.displacement(point.x, point.y, swapped = true)
            }
        }.toMap()
    }
    var dragging by remember(tree.scope, focusId) { mutableStateOf<String?>(null) }
    var actionKey by remember(tree.scope, focusId) { mutableStateOf<String?>(null) }
    var menuOpen by remember(tree.scope, focusId) { mutableStateOf(false) }
    var placement by remember(tree.scope, focusId) { mutableStateOf<String?>(null) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) }
    val channelByKey = channels.associateBy { PolicyCanvasKeys.channel(it.id) }
    val visibleIds = visible.mapTo(mutableSetOf(), PolicyNode::id)
    val outlets = remember(visible, channels, targetName, branches, focusId, collapsedOrigin) {
        val roots = if (collapsedOrigin) {
            emptyList()
        } else {
            channels.filter { c ->
                focusId == null || c.sources.any { it in visibleIds || it == focusId }
            }
        }
        val channelsById = channels.associateBy(BoardChannel::id)
        val attached = linkedSetOf<BoardChannel>()
        roots.forEach { first ->
            var next: BoardChannel? = first
            while (next != null && attached.add(next)) next = channelsById[next.nextChannel]
        }
        val leaves = visible.filter { !it.detached && branches.children[it.id].orEmpty().none { child -> !child.detached } }
        val attachedIds = attached.mapTo(hashSetOf(), BoardChannel::id)
        val endPoints = leaves.filter { node -> (node.target as? PolicyTarget.Channel)?.id !in attachedIds }
            .groupBy(PolicyNode::target).entries.sortedBy { PcbSocket.forTarget(it.key).ordinal }.mapIndexed { index, (_, sources) ->
                val node = sources.first()
                var key = "outlet:$index"
                while (key in branches.byId) key += ":"
                val socket = PcbSocket.forTarget(node.target)
                val label = when (node.target) {
                    PolicyTarget.Direct, PolicyTarget.Block, PolicyTarget.CurrentExit -> socket.caption
                    else -> targetName(node)
                }
                BoardOutlet(key, label, socket, sources.map { PolicyCanvasKeys.node(it.id) }, node.target)
            }
        endPoints + attached.map { c ->
            BoardOutlet(PolicyCanvasKeys.channel(c.id), c.name, PcbSocket.CHANNEL, c.sources.map(PolicyCanvasKeys::node))
        }
    }
    val outletByKey = outlets.associateBy(BoardOutlet::id)
    val panels = remember(visible, branches) {
        visible.associate { node ->
            node.id to PcbRulePanel(
                policyNodeTitle(node),
                pcbRuleReadout(
                    node.conditions, PolicyOtherwise.isOtherwise(node),
                    branches.children[node.id].orEmpty().filterNot(PolicyNode::detached).map(::policyNodeTitle)
                )
            )
        }
    }
    val panelHeight = rememberPcbPanelHeight()
    val layout = remember(visible, focusId, outlets.size, panels, panelHeight, ruleMounts) {
        RouteBoardLayout.withMounts(
            visible.map { node -> RouteLayoutNode(node.id, node.parentId.takeUnless { node.detached }) },
            focusId, outlets.size, compact = false, mounted = ruleMounts
        ) { id, width ->
            panelHeight(panels.getValue(id), width)
        }
    }
    val boardLanes = remember(layout) {
        layout.rules.keys.mapNotNull { id -> layout.laneFor(id)?.let { PolicyCanvasKeys.node(id) to it } }.toMap()
    }
    val branchKeys = remember(layout, panels, branches) {
        layout.lanes.mapIndexed { index, lane ->
            PcbBranchKey(
                lane.rootId, panels.getValue(lane.rootId).title,
                if (PolicyOtherwise.isOtherwise(branches.byId.getValue(lane.rootId))) "—" else (index + 1).toString()
            )
        }
    }
    val outletRow = (original.nodes.values.maxOfOrNull { it.y } ?: original.root.y) + 146f
    val channelBaselines = channels.mapIndexed { i, c -> PolicyCanvasKeys.channel(c.id) to Offset(40f + i * 274f, outletRow) }.toMap()
    fun baseline(key: String): Offset {
        channelBaselines[key]?.let { return it }
        val p = if (key == PolicyCanvasKeys.ROOT) original.root else original.nodes.getValue(PolicyCanvasKeys.nodeId(key))
        return Offset(p.x, p.y)
    }
    fun storedOffset(key: String): Offset {
        val old = tree.positions[key]?.takeIf { it.isValid() } ?: return Offset.Zero
        val base = baseline(key)
        val delta = old.displacement(base.x, base.y, swapped = true)
        return Offset(delta.x, delta.y)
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
        addAll(
            visible.mapNotNull { node ->
                if (node.detached || (node.parentId != null && node.parentId !in branches.byId)) return@mapNotNull null
                val parent = node.parentId?.takeIf { it in branches.byId }?.let(PolicyCanvasKeys::node) ?: rootKey
                (parent to PolicyCanvasKeys.node(node.id)).takeIf { (from, to) -> from in cards && to in cards }
            }
        )
        for (outlet in outlets) outlet.sources.filter(cards::containsKey).forEach { add(it to outlet.id) }
        for ((key, c) in channelByKey) {
            if (key !in cards) continue
            c.nextChannel?.let(PolicyCanvasKeys::channel)?.takeIf(cards::containsKey)?.let { add(key to it) }
        }
    }
    val bounds = layout.plate.pcbRect()
    val selectedKey = selectedChannel?.let(PolicyCanvasKeys::channel) ?: selectedId?.let(PolicyCanvasKeys::node) ?: PolicyCanvasKeys.ROOT
    // The list and the board keep separate viewports. On return, pan just enough
    // to show a choice made in the list. Never reset zoom during an ordinary click.
    var lastSelection by rememberSaveable(tree.scope, focusId) { mutableStateOf(selectedKey) }
    var revealChild by remember(tree.scope, focusId) { mutableStateOf(selectedKey.takeIf { it != lastSelection }) }
    SideEffect { lastSelection = selectedKey }
    var wiring by remember(tree.scope, focusId, selectedKey, wireTools?.draft, wireTools?.channels, layoutEnabled) {
        mutableStateOf<DesktopWirePlan?>(null)
    }
    val plan = wiring
    val currentPlan by rememberUpdatedState(plan)
    val reviewWire by rememberUpdatedState(wireTools?.review)
    fun join(key: String) {
        val change = plan?.request(key) ?: return
        if (wiring === plan && currentPlan === plan) reviewWire?.invoke(change)
    }
    val adjusting = placement?.takeIf { layoutEnabled && it == selectedKey && it in cards }
    LaunchedEffect(selectedKey, layoutEnabled) {
        if (placement != selectedKey || !layoutEnabled) placement = null
    }
    fun writeShift(key: String, delta: Offset) {
        val base = baseline(key)
        move(key, PolicyCanvasPoint.mounted(base.x, base.y, delta.x, delta.y, swapped = true))
    }
    fun step(key: String, delta: Offset): Offset {
        val stored = storedOffset(key)
        val next = BoardShift(stored.x, stored.y).step(delta.x, delta.y)
        return Offset(next.x, next.y)
    }
    fun nudge(key: String, delta: Offset) {
        val next = step(key, delta)
        if (next != storedOffset(key)) writeShift(key, next)
    }
    val trail = remember(branches, selectedId) { branches.path(selectedId).mapTo(mutableSetOf()) { PolicyCanvasKeys.node(it.id) } }
    val paths = remember(cards, edges, rootKey, outletByKey.keys, layout, boardLanes) {
        val obstacles = cards.values.toList()
        edges.associateWith { (from, to) ->
            pcbBoardTrack(
                layout, cards.getValue(from), cards.getValue(to), boardLanes[from], boardLanes[to],
                from == rootKey, to in outletByKey, obstacles
            )
        }
    }
    val connected = remember(plan, paths.keys) { plan?.existing?.filterKeys { it in paths }.orEmpty() }
    var chooseInput by remember(plan) { mutableStateOf(plan?.choices?.isEmpty() == true) }
    var candidates by remember(plan, connected) { mutableStateOf<List<ExistingWire>?>(null) }
    var inspecting by remember(plan, connected) { mutableStateOf<ExistingWire?>(null) }
    val selectedWire = inspecting
    val inspection = if (plan == null || selectedWire == null) {
        null
    } else {
        InspectedWire(
            selectedWire,
            clear = { if (inspecting === selectedWire) inspecting = null },
            disconnect = {
                if (inspecting === selectedWire && currentPlan === plan && wiring === plan) {
                    plan.disconnect(selectedWire)?.let { reviewWire?.invoke(it) }
                }
            },
        )
    }
    if (plan != null) {
        DisposableEffect(plan, selectedWire) {
            onWiring(true, inspection)
            onDispose { onWiring(false, null) }
        }
    }
    if (chooseInput && plan != null) {
        WireInputPicker(
            plan, { join(it) },
            if (connected.isEmpty()) {
                null
            } else {
                (
                    {
                        chooseInput = false
                        candidates = connected.values.toList()
                    }
                    )
            }
        ) {
            chooseInput = false
            if (plan.choices.isEmpty()) wiring = null
        }
    }
    candidates?.let { options ->
        ExistingWirePicker(options, { wire ->
            if (candidates === options && currentPlan === plan) {
                candidates = null
                inspecting = wire
            }
        }, { if (candidates === options) candidates = null })
    }
    val packetNodes = packet?.preview?.nodeIds.orEmpty().filter(branches.byId::containsKey).map(PolicyCanvasKeys::node)
    val packetChannels = packet?.preview?.target?.channelPath.orEmpty().map(PolicyCanvasKeys::channel)
    val packetEnd = packet?.preview?.target?.let { exit ->
        if (packetChannels.isEmpty()) {
            outlets.firstOrNull {
                packetNodes.lastOrNull() in it.sources && it.socket == PcbSocket.forTarget(exit.target)
            }?.id
        } else {
            null
        }
    }
    val packetEdges = (listOf(rootKey) + packetNodes + packetChannels + listOfNotNull(packetEnd)).zipWithNext().filter(paths::containsKey)
    val packetMatched = packet?.preview?.selected != null
    val progress = remember { Animatable(1f) }
    val reducedMotion = LocalInstrumentMotionReduced.current
    LaunchedEffect(packet?.run, reducedMotion, packetEdges.isEmpty()) {
        if (reducedMotion || packetEdges.isEmpty()) {
            progress.snapTo(1f)
        } else {
            progress.snapTo(0f)
            progress.animateTo(1f, tween((packetEdges.size * 410).coerceIn(750, 2400), easing = LinearEasing))
        }
    }
    fun lit(edge: Pair<String, String>): Boolean {
        if (selectedWire != null) return edge == selectedWire.ends
        if (packetMatched) return edge in packetEdges
        val (from, to) = edge
        return to in trail ||
            PolicyCanvasKeys.nodeId(to) in highlighted ||
            (to in outletByKey && (from == selectedKey || PolicyCanvasKeys.nodeId(from) in highlighted))
    }
    val initiallyHighlighted = visible.firstOrNull { it.id in highlighted }?.id?.let(layout::laneFor)?.rootId
    fun pick(key: String, node: PolicyNode?, menu: Boolean) {
        wiring = null
        actionKey = key
        placement = null
        menuOpen = menu
        select(node)
    }
    val overview = RouteMapOverview(
        cards, edges, selectedKey, dragging != null, layout,
        branchKeys, boardLanes[selectedKey]?.rootId ?: initiallyHighlighted, packet?.run,
        packetNodes.lastOrNull()?.let(boardLanes::get)?.rootId, { id ->
            actionKey = null
            menuOpen = false
            branches.byId[id]?.let(onBranch)
        },
        directory = if (layout.rules.isEmpty() && outlets.isEmpty()) {
            null
        } else {
            (
                {
                    PcbDirectory(
                        panels, visible.associate { it.id to it.parentId },
                        outlets.map { it.label }, branches.byId[focusId]?.let(::policyNodeTitle) ?: "Весь трафик"
                    )
                }
                )
        },
        onLocate = { address ->
            if (foldEnabled) {
                val node = branches.byId[address.rule]
                when {
                    node != null -> pick(PolicyCanvasKeys.node(node.id), node, false)
                    address.input -> pick(rootKey, branches.byId[focusId], false)
                    else -> {
                        actionKey = null
                        menuOpen = false
                    }
                }
            }
        },
        addFirst = if (branches.byId.isEmpty() && layoutEnabled) onAddPart(null) else null,
        moveSelected = if (plan != null ||
            !layoutEnabled ||
            selectedKey !in cards ||
            dragging != null ||
            (actionKey != selectedKey && selectedChannel == null)
        ) {
            null
        } else {
            ({ delta -> nudge(selectedKey, delta) })
        },
        wires = if (plan == null) {
            null
        } else {
            WireToolbar(
                { chooseInput = true }, { wiring = null }, inspection, chooseInput || candidates != null,
            )
        },
    )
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
            if (selectedWire == null && packetMatched && progress.value < 1f) {
                val along = progress.value * packetEdges.size
                val index = along.toInt()
                packetEdges.getOrNull(index)?.let { edge ->
                    drawPcbPulse(
                        paths.getValue(edge).map { transform.project(it, density) }, density * transform.zoom, along - index,
                    )
                }
            }
        },
    ) { transform ->
        val screenCards = if (plan == null) {
            emptyMap()
        } else {
            cards.mapValues { (_, box) ->
                Rect(transform.project(box.topLeft, density), box.size * (density * transform.zoom))
            }
        }
        val screenWires = if (plan == null) {
            emptyMap()
        } else {
            connected.values.associateWith { edge ->
                paths.getValue(edge.ends).map { transform.project(it, density) }
            }
        }
        val wireInput = if (plan == null) {
            Modifier
        } else {
            Modifier.pcbEdgeInput(
                screenCards.values.toList(), screenWires, chooseInput || candidates != null, selectedWire, 42.dp, plan,
            ) { hits ->
                if (hits.size > 1) candidates = hits else inspecting = hits.singleOrNull()
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize().then(wireInput)) {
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
                    val matched = if (packetMatched) {
                        key in packetNodes || key in packetChannels || key == packetEnd
                    } else {
                        id in highlighted || outlet?.sources?.any { PolicyCanvasKeys.nodeId(it) in highlighted } == true
                    }
                    val open = if (key == rootKey) !collapsedOrigin else id in expanded
                    RouteEditorPositioned(rect.topLeft, transform, if (key == dragging || selected) 1f else 0f) {
                        val drag = if (key != adjusting) {
                            Modifier
                        } else {
                            Modifier.mountDrag(
                                key, transform.zoom,
                                start = {
                                    menuOpen = false
                                    dragging = key
                                    dragDelta = Offset.Zero
                                },
                                move = { raw ->
                                    val next = storedOffset(key) + dragDelta + transform.canvasDelta(raw, density)
                                    // Only rule lanes can expand. The input and channel sockets have fixed gutters.
                                    dragDelta = (if (key in boardLanes) next else clampPcbMount(next)) - storedOffset(key)
                                },
                                finish = { commit ->
                                    if (commit && dragDelta != Offset.Zero) writeShift(key, storedOffset(key) + dragDelta)
                                    dragging = null
                                },
                            )
                        }
                        val interact = when {
                            !foldEnabled -> Modifier
                            channel != null -> Modifier.inspectorOrigin().pcbContextMenu(
                                if (!layoutEnabled) {
                                    null
                                } else {
                                    (
                                        {
                                            openChannel(channel.id)
                                            placement = key
                                        }
                                        )
                                },
                            ).selectable(selected, role = Role.Button) {
                                actionKey = null
                                placement = null
                                menuOpen = false
                                openChannel(channel.id)
                            }
                            outlet == null -> Modifier.inspectorOrigin().pcbContextMenu(
                                selectionActions?.let { { pick(key, node, true) } },
                            ).selectable(selected, role = Role.Button) { pick(key, node, false) }
                            else -> Modifier
                        }
                        val tag = if (key == rootKey) "branch-map-root" else "branch-map-node:${id ?: key}"
                        val part = PcbFrame(rect.width, rect.height, Modifier.testTag(tag).then(drag).then(interact))
                        if (outlet != null || key == rootKey || node == null) {
                            RoutePcbTerminal(
                                title, outlet?.socket, true, selected,
                                matched ||
                                    key == rootKey &&
                                    highlightInput,
                                part.sized, outlet?.target
                            )
                        } else {
                            val otherwise = PolicyOtherwise.isOtherwise(node)
                            val rank = if (otherwise) "↳" else branches.path(id).joinToString(".") { (it.sortIndex + 1).toString() }
                            RoutePcbModule(
                                panels.getValue(node.id),
                                if (kids.isEmpty()) PcbSocket.forTarget(node.target).mark else "ВЕТКИ",
                                rank, node.enabled && inactiveReason(node) == null, selected, matched, part,
                                fold = if (kids.isEmpty() || !foldEnabled || !selected) {
                                    null
                                } else {
                                    (
                                        {
                                            Box(
                                                Modifier.size(24.dp).clip(RoundedCornerShape(4.dp)).background(LightGuide.elevated)
                                                    .clickable(role = Role.Button) {
                                                        revealChild = if (open) null else PolicyCanvasKeys.node(kids.first().id)
                                                        fold(id)
                                                    }.semantics {
                                                        contentDescription =
                                                            (if (open) "Свернуть" else "Раскрыть") + " · " + title
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                KeyIcon(if (open) KeyGlyph.Remove else KeyGlyph.Add, tint = ExpertColors.blue)
                                            }
                                        }
                                        )
                                }
                            )
                        }
                    }
                }
            }
            val active = actionKey
            fun project(rect: Rect) = Rect(transform.project(rect.topLeft, density), rect.size * (density * transform.zoom))
            if (plan != null) {
                if (inspection != null && selectedWire != null) {
                    screenWires[selectedWire]?.let { path ->
                        PcbConnectionBreak(path, 42.dp, inspection.disconnect) {
                            KeyIcon(KeyGlyph.Close, description = "Отсоединить", tint = LightGuide.problem)
                        }
                    }
                } else {
                    BoardWirePorts(
                        screenCards, plan.key, plan.label, plan.inputs,
                        IntSize(constraints.maxWidth, constraints.maxHeight), { join(it) }
                    )
                }
            } else if (adjusting != null && dragging == null) {
                val box = cards.getValue(adjusting)
                PcbPartControls(
                    project(box), IntSize(constraints.maxWidth, constraints.maxHeight), 5, false,
                    Modifier.testTag("pcb-position-keys"), cards.values.filter { it != box }.map(::project)
                ) {
                    for (arrow in MountArrow.entries) {
                        InstrumentIconKey(
                            { nudge(adjusting, arrow.delta) },
                            Modifier.size(42.dp).testTag("pcb-position-" + arrow.name.lowercase()),
                            enabled = step(adjusting, arrow.delta) != storedOffset(adjusting)
                        ) {
                            KeyIcon(KeyGlyph.Next, Modifier.rotate(arrow.rotation), arrow.title)
                        }
                    }
                    InstrumentIconKey({ placement = null }, Modifier.size(42.dp).testTag("pcb-position-close")) {
                        KeyIcon(KeyGlyph.Close, description = "Закрыть настройку положения")
                    }
                }
            } else if (adjusting == null && active != null && active == selectedKey && selectionActions != null) {
                cards[active]?.let { box ->
                    val node = if (active == PolicyCanvasKeys.ROOT) null else branches.byId[PolicyCanvasKeys.nodeId(active)]
                    val addPart = onAddPart(node)
                    val close = { menuOpen = false }
                    PcbPartControls(
                        project(box),
                        IntSize(constraints.maxWidth, constraints.maxHeight),
                        1 + (if (onEditPart != null) 1 else 0) + (if (addPart != null) 1 else 0), menuOpen,
                        Modifier.testTag("branch-map-selection"), cards.values.filter { it != box }.map(::project)
                    ) {
                        if (onEditPart != null) {
                            InstrumentIconKey(
                                { onEditPart(node) },
                                Modifier.size(42.dp).testTag("branch-map-edit").semantics { contentDescription = "Редактировать" }
                            ) {
                                Text("✎")
                            }
                        }
                        if (addPart != null) {
                            InstrumentIconKey(addPart, Modifier.size(42.dp).testTag("branch-map-add")) {
                                KeyIcon(KeyGlyph.Add, description = "Добавить дочернее правило")
                            }
                        }
                        Box {
                            InstrumentIconKey({ menuOpen = true }, Modifier.size(42.dp).testTag("branch-map-actions")) {
                                KeyIcon(KeyGlyph.MoreHorizontal, description = "Команды платы")
                            }
                            InstrumentMenu(menuOpen, close) {
                                if (layoutEnabled) {
                                    InstrumentMenuItem(
                                        { Text("Положение на плате · Ctrl + стрелки") },
                                        {
                                            close()
                                            placement = active
                                        }, Modifier.testTag("pcb-position-open"),
                                    )
                                }
                                if (wireTools != null && layoutEnabled) {
                                    InstrumentMenuItem(
                                        { Text("Соединить…") },
                                        {
                                            close()
                                            placement = null
                                            wiring = DesktopWirePlan(wireTools.draft, wireTools.channels, node?.id)
                                        }, Modifier.testTag("pcb-wire-mode"),
                                    )
                                }
                                selectionActions(node, close)
                            }
                        }
                    }
                }
            }
        }
    }
}

private enum class MountArrow(val title: String, val rotation: Float, val delta: Offset) {
    LEFT("Сдвинуть влево", 180f, Offset(-8f, 0f)),
    UP("Сдвинуть вверх", -90f, Offset(0f, -8f)),
    DOWN("Сдвинуть вниз", 90f, Offset(0f, 8f)),
    RIGHT("Сдвинуть вправо", 0f, Offset(8f, 0f)),
}
