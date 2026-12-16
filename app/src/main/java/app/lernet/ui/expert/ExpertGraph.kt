package app.lernet.ui.expert

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.lernet.config.transfer.TransferBundle
import app.lernet.engine.text.SchemaWords
import app.lernet.routing.BoardShift
import app.lernet.routing.RouteBoardLayout
import app.lernet.routing.RouteLayoutNode
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyExit
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.PcbBranchKey
import app.lernet.ui.controls.PcbDirectory
import app.lernet.ui.controls.PcbFrame
import app.lernet.ui.controls.PcbLocatorDialog
import app.lernet.ui.controls.PcbRulePanel
import app.lernet.ui.controls.PcbSocket
import app.lernet.ui.controls.RoutePcbModule
import app.lernet.ui.controls.RoutePcbTerminal
import app.lernet.ui.controls.clampPcbMount
import app.lernet.ui.controls.pcbContextMenu
import app.lernet.ui.controls.pcbRuleReadout
import app.lernet.ui.controls.rememberBoardAlignment
import app.lernet.ui.controls.rememberPcbPanelHeight
import app.lernet.ui.motion.rememberReduceMotion
import app.lernet.ui.routes.BoardOverview
import app.lernet.ui.routes.PcbBoardEdge
import app.lernet.ui.routes.PcbBoardLayer
import app.lernet.ui.routes.PcbWorkspaceActions
import app.lernet.ui.routes.SchemaCanvas
import app.lernet.ui.routes.SchemaCanvasControls
import app.lernet.ui.routes.arrangeAndroidPcb
import app.lernet.ui.routes.boardZoomAnchor
import app.lernet.ui.routes.branchRuleTitle
import app.lernet.ui.routes.pcbLaneHeaders
import app.lernet.ui.routes.pcbPositionActions
import app.lernet.ui.routes.project
import app.lernet.ui.routes.rememberAndroidPcbNavigation
import app.lernet.ui.routes.rememberBoardCopper
import app.lernet.ui.routes.rememberSchemaCanvasState
import app.lernet.ui.routes.worldRect
import app.lernet.ui.theme.LerNetDimens
import io.github.xingray.compose.infinitecanvas.CanvasNode
import io.github.xingray.compose.infinitecanvas.CanvasNodeState

@Composable
internal fun ExpertGraph(
    sourceTree: PolicyTree,
    bundle: TransferBundle,
    policy: NetworkPolicy,
    inactive: Set<String>,
    onEdit: (PolicyNode) -> Unit,
    onChannel: (String) -> Unit,
    onRoot: () -> Unit,
    onPosition: (String, PolicyCanvasPoint) -> Unit,
    onAlign: () -> Unit,
    modifier: Modifier,
    selectedKey: String? = null,
    focusBranch: String? = null,
    onSelect: ((String) -> Unit)? = null,
    highlightedNodes: Set<String> = emptySet(),
    highlightedChannels: Set<String> = emptySet(),
    highlightRoot: Boolean = false,
    playbackRun: Int? = null,
    packetExit: PolicyExit? = null,
    readOnly: Boolean = false,
    workspace: PcbWorkspaceActions? = null,
) {
    val tree = remember(sourceTree) { PolicyBranchEditing.displayTree(sourceTree) }
    val root = PolicyCanvasKeys.ROOT
    val canvas = rememberSchemaCanvasState(tree.scope)
    val density = LocalDensity.current.density
    val ordered = remember(tree.nodes) {
        tree.nodes.distinctBy(PolicyNode::id).sortedWith(compareBy(PolicyNode::sortIndex, PolicyNode::id))
    }
    val byId = remember(ordered) { ordered.associateBy(PolicyNode::id) }
    val children = remember(ordered) { ordered.filterNot(PolicyNode::detached).groupBy(PolicyNode::parentId) }
    val channels = remember(policy.channels, tree.scope) { policy.channels.filter { it.owner == tree.scope } }
    val channelKeys = channels.associate { it.id to PolicyCanvasKeys.channel(it.id) }
    val terminalTargets = remember(ordered, children, channelKeys) {
        ordered.filter { !it.detached && it.id !in children && (it.target as? PolicyTarget.Channel)?.id !in channelKeys }
            .groupBy(PolicyNode::target).entries.sortedBy { PcbSocket.forTarget(it.key).ordinal }
    }
    val terminalKeys = terminalTargets.mapIndexed { index, _ ->
        var id = "outlet:$index"
        while (id in byId) id += ":"
        id
    }
    val socketKeys = terminalKeys + channelKeys.values
    val order = remember(ordered) {
        ordered.map { node ->
            RouteLayoutNode(node.id, node.parentId?.takeIf { it in byId && it != node.id && !node.detached })
        }
    }
    val titles = ordered.associate { node -> node.id to branchRuleTitle(node) }
    val panels = remember(ordered, children, titles) {
        ordered.associate { node ->
            node.id to PcbRulePanel(
                titles.getValue(node.id),
                pcbRuleReadout(
                    node.conditions, PolicyOtherwise.isOtherwise(node),
                    children[node.id].orEmpty().map { titles.getValue(it.id) }
                )
            )
        }
    }
    val legacy = remember(order, socketKeys.size) { RouteBoardLayout.legacyPlacement(order, null, socketKeys.size, compact = true) }
    val ruleMounts = remember(legacy, tree.positions) {
        legacy.rules.mapNotNull { (id, part) ->
            tree.positions[PolicyCanvasKeys.node(id)]?.takeIf(PolicyCanvasPoint::isValid)?.let {
                id to it.displacement(part.x, part.y)
            }
        }.toMap()
    }
    val panelHeight = rememberPcbPanelHeight()
    val layout = remember(order, panels, socketKeys.size, panelHeight, ruleMounts) {
        arrangeAndroidPcb(order, socketKeys.size, ruleMounts) { id, width ->
            panelHeight(panels.getValue(id), width)
        }
    }
    val lanes = remember(layout) {
        layout.rules.keys.mapNotNull { id -> layout.laneFor(id)?.let { PolicyCanvasKeys.node(id) to it } }.toMap()
    }
    val branchKeys = remember(layout, panels, byId) {
        layout.lanes.mapIndexed { index, lane ->
            PcbBranchKey(
                lane.rootId, panels.getValue(lane.rootId).title,
                if (PolicyOtherwise.isOtherwise(byId.getValue(lane.rootId))) "—" else (index + 1).toString()
            )
        }
    }
    val parts = remember(layout, socketKeys) {
        buildMap {
            put(root, layout.input)
            layout.rules.forEach { (id, part) -> put(PolicyCanvasKeys.node(id), part) }
            socketKeys.zip(layout.outputs).forEach { (key, part) -> put(key, part) }
        }
    }
    fun baseline(key: String): Offset {
        val part = when {
            key == root -> legacy.input
            key in socketKeys -> legacy.outputs.getOrNull(socketKeys.indexOf(key))
            else -> legacy.rules[PolicyCanvasKeys.nodeId(key)]
        } ?: parts.getValue(key)
        return Offset(part.x, part.y)
    }
    val positions = parts.mapValues { (key, part) ->
        val saved = tree.positions[key]?.takeIf { it.isValid() && key !in lanes }
        Offset(part.x, part.y) + (
            saved?.let {
                val base = baseline(key)
                val delta = it.displacement(base.x, base.y)
                clampPcbMount(Offset(delta.x, delta.y))
            } ?: Offset.Zero
            )
    }
    val holders = remember(tree.scope) { mutableMapOf<String, CanvasNodeState>() }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var centerAfterAlign by remember { mutableStateOf(false) }
    val shownHighlight = if (highlightRoot && playbackRun == null && ordered.none { it.id in highlightedNodes }) {
        children[null].orEmpty().filter(PolicyOtherwise::isOtherwise).mapTo(mutableSetOf(), PolicyNode::id)
    } else {
        highlightedNodes
    }
    val matchedKeys = shownHighlight.map(PolicyCanvasKeys::node).toSet()
    val edges = remember(ordered, terminalTargets, channels, parts) {
        buildList {
            ordered.filterNot(PolicyNode::detached).forEach { node ->
                val key = PolicyCanvasKeys.node(node.id)
                val from = node.parentId?.let(PolicyCanvasKeys::node)?.takeIf(parts::containsKey) ?: root
                if (key in parts && from != key) add(PcbBoardEdge(from, key))
                (node.target as? PolicyTarget.Channel)?.id?.let(channelKeys::get)?.let { add(PcbBoardEdge(key, it)) }
            }
            terminalTargets.forEachIndexed { index, (_, sources) ->
                sources.forEach { add(PcbBoardEdge(PolicyCanvasKeys.node(it.id), terminalKeys[index])) }
            }
            channels.forEach { channel ->
                (channel.target as? PolicyTarget.Channel)?.id?.let(channelKeys::get)?.let {
                    if (it != channelKeys.getValue(channel.id)) add(PcbBoardEdge(channelKeys.getValue(channel.id), it))
                }
            }
        }
    }
    val ancestors = remember(selectedKey, edges) {
        val parents = edges.filter { it.to !in socketKeys }.associateBy { it.to }
        generateSequence(selectedKey) { parents[it]?.from }.take(ordered.size + 1).toSet()
    }
    val verifiedOutlets = terminalTargets.mapIndexedNotNull { i, (target, sources) ->
        terminalKeys[i].takeIf {
            sources.any { node -> node.id in shownHighlight } &&
                (
                    packetExit == null ||
                        packetExit.channelId == null &&
                        PcbSocket.forTarget(packetExit.target) == PcbSocket.forTarget(target)
                    )
        }
    }.toSet()
    val realMatch = remember(edges, matchedKeys, highlightedChannels, verifiedOutlets) {
        val channelHits = highlightedChannels.mapNotNull(channelKeys::get).toSet()
        edges.filter { edge ->
            (edge.to in matchedKeys && (edge.from == root || edge.from in matchedKeys)) ||
                (edge.to in verifiedOutlets && edge.from in matchedKeys) ||
                (edge.to in channelHits && (edge.from in matchedKeys || edge.from in channelHits))
        }
    }
    val playback = remember(realMatch) {
        buildList {
            val candidates = realMatch.groupBy(PcbBoardEdge::from)
            val seen = mutableSetOf(root)
            var next = root
            while (true) {
                val line = candidates[next].orEmpty().firstOrNull { it.to !in seen } ?: break
                add(line)
                next = line.to
                seen.add(next)
            }
        }
    }
    val lit = realMatch.toSet() + edges.filter { edge ->
        (edge.to in ancestors && edge.from in ancestors) || (edge.from == selectedKey && edge.to in socketKeys)
    }
    val reducedMotion = rememberReduceMotion()
    val progress = remember { Animatable(1f) }
    LaunchedEffect(playback, reducedMotion, highlightRoot, playbackRun) {
        if (reducedMotion || playback.isEmpty() || !highlightRoot) {
            progress.snapTo(1f)
        } else {
            progress.snapTo(0f)
            progress.animateTo(1f, tween((playback.size * 410).coerceIn(750, 2400), easing = LinearEasing))
        }
    }
    val cards = parts.mapValues { (key, part) -> part.worldRect(positions.getValue(key)) }
    val copper = rememberBoardCopper(cards, edges, root, socketKeys.toSet(), layout, lanes)
    val plate = layout.plate.worldRect()
    val navigation = rememberAndroidPcbNavigation(
        tree.scope, focusBranch, layout, plate, viewportSize, density, canvas,
        onBranch = {
            workspace?.clear?.invoke()
            if (!readOnly) onSelect?.invoke(PolicyCanvasKeys.node(it))
        }
    )
    val (headers, headerBounds) = pcbLaneHeaders(layout, branchKeys, navigation, density, cards.keys)
    LaunchedEffect(viewportSize, playbackRun, readOnly, highlightRoot, realMatch) {
        if (viewportSize.width == 0 || !highlightRoot || (!readOnly && playbackRun == null)) return@LaunchedEffect
        val chosen = realMatch.asReversed().firstNotNullOfOrNull { lanes[it.to] ?: lanes[it.from] }
        if (chosen != null) navigation.show(chosen.rootId, whole = true)
    }
    val alignBoard = rememberBoardAlignment(tree.scope, tree.positions, !readOnly) {
        workspace?.clear?.invoke()
        if (tree.positions.isNotEmpty()) {
            centerAfterAlign = true
            onAlign()
        } else {
            navigation.show(navigation.active)
        }
    }
    LaunchedEffect(tree.positions, centerAfterAlign) {
        if (centerAfterAlign && tree.positions.isEmpty()) {
            navigation.show(navigation.active)
            centerAfterAlign = false
        }
    }
    fun component(
        key: String,
        tag: String,
        action: (() -> Unit)? = null,
        onMenu: (() -> Unit)? = null,
        content: @Composable (PcbFrame) -> Unit
    ): CanvasNode {
        val part = parts.getValue(key)
        val position = cards.getValue(key).topLeft * density
        val holder = holders.getOrPut(key) { CanvasNodeState(position.x, position.y, fixed = true) }
        return CanvasNode(key, state = holder, content = {
            var surface = Modifier.testTag(tag)
            if (action != null && !readOnly) {
                surface = surface.pcbContextMenu(onMenu).clickable(onClick = action)
            }
            content(PcbFrame(part.width, part.height, surface))
        })
    }
    val nodes = buildList {
        add(
            component(
                root, "branch-map-root",
                { if (workspace != null) workspace.pick(null, false) else onSelect?.invoke(root) ?: onRoot() },
                workspace?.let { { it.pick(null, true) } }
            ) { surface ->
                RoutePcbTerminal(SchemaWords.ROOT_TITLE, null, enabled = true, selectedKey == root, highlightRoot, surface.sized)
            }
        )
        for (node in ordered) {
            val key = PolicyCanvasKeys.node(node.id)
            if (key !in parts) continue
            add(
                component(
                    key, "branch-map-node:" + node.id,
                    { if (workspace != null) workspace.pick(node.id, false) else onSelect?.invoke(key) ?: onEdit(node) },
                    workspace?.let { { it.pick(node.id, true) } }
                ) { surface ->
                    val otherwise = PolicyOtherwise.isOtherwise(node)
                    val kids = children[node.id].orEmpty().size
                    val rank = if (otherwise) "↳" else (node.sortIndex + 1).toString()
                    RoutePcbModule(
                        panels.getValue(node.id),
                        if (kids == 0) PcbSocket.forTarget(node.target).mark else "ВЕТКИ", rank,
                        node.enabled && !node.detached && node.id !in inactive, selectedKey == key,
                        key in matchedKeys, surface
                    )
                }
            )
        }
        terminalTargets.forEachIndexed { index, (target, _) ->
            val key = terminalKeys[index]
            add(
                component(key, "board-outlet:" + index) { surface ->
                    RoutePcbTerminal(
                        targetTitle(target, bundle, policy), PcbSocket.forTarget(target), enabled = true,
                        selected = false, key in verifiedOutlets, surface.sized, target
                    )
                }
            )
        }
        channels.forEach { channel ->
            val key = channelKeys.getValue(channel.id)
            add(
                component(key, "branch-map-channel:" + channel.id, {
                    workspace?.clear?.invoke()
                    onChannel(channel.id)
                }) { surface ->
                    RoutePcbTerminal(
                        channel.name, PcbSocket.CHANNEL, enabled = true, selectedKey == key,
                        channel.id in highlightedChannels, surface.sized
                    )
                }
            )
        }
    }
    LaunchedEffect(cards, density) {
        holders.keys.retainAll(cards.keys)
        cards.forEach { (key, rect) ->
            holders[key]?.let {
                it.x = rect.left * density
                it.y = rect.top * density
            }
        }
    }
    Column(modifier.padding(horizontal = LerNetDimens.screenPadding), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds().onSizeChanged { viewportSize = it }) {
            PcbBoardLayer(canvas, density, plate, layout, navigation.active, copper, lit, playback) { progress.value }
            SchemaCanvas(
                canvas, nodes + headers, Modifier.fillMaxSize().testTag("expert-branch-map"), navigation,
                cards.mapValues { (_, card) -> card.project(density) } + headerBounds,
                onEmptyTap = workspace?.let {
                    {
                        it.clear()
                        onSelect?.invoke(root)
                        Unit
                    }
                }
            )
            if (layout.rules.isNotEmpty() && navigation.active == null && viewportSize.height > 180f * density) {
                BoardOverview(
                    canvas, cards.values.map { it.project(density) }, viewportSize, navigation,
                    Modifier.align(Alignment.BottomStart).padding(6.dp).size(95.dp, 57.dp)
                )
            }
            if (!readOnly && workspace != null && selectedKey != null) {
                cards[selectedKey]?.let { part ->
                    val factor = density * canvas.viewport.scale
                    val origin = canvas.viewport.offset
                    val placement = if (selectedKey in lanes) {
                        val anchor = baseline(selectedKey)
                        val shift = tree.positions[selectedKey]?.takeIf(PolicyCanvasPoint::isValid)
                            ?.displacement(anchor.x, anchor.y) ?: BoardShift.ZERO
                        pcbPositionActions(Offset.Zero, Offset(shift.x, shift.y)) { next ->
                            onPosition(selectedKey, PolicyCanvasPoint.mounted(anchor.x, anchor.y, next.x, next.y))
                        }
                    } else {
                        emptyMap()
                    }
                    workspace.selectionKeys(
                        part.project(factor, origin), viewportSize,
                        cards.values.filter { it != part }.map { it.project(factor, origin) }, placement
                    )
                }
            }
            SchemaCanvasControls(
                canvas, onCenter = {
                    workspace?.clear?.invoke()
                    navigation.show(null)
                }, frameLabel = "Вся плата",
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                zoomAnchor = boardZoomAnchor(canvas, viewportSize, selectedKey?.let(cards::get), density),
                afterZoom = navigation::constrain,
                onAlign = alignBoard.takeUnless { readOnly }, workspace = workspace, viewportWidth = viewportSize.width / density,
                locator = if (layout.rules.isEmpty() && socketKeys.isEmpty()) {
                    null
                } else {
                    (
                        { close ->
                            val titles =
                                terminalTargets.map { (target, _) -> targetTitle(target, bundle, policy) } + channels.map { it.name }
                            PcbLocatorDialog(
                                layout, branchKeys,
                                PcbDirectory(
                                    panels, order.associate { it.id to it.parentId }, titles,
                                ),
                                onPart = { address ->
                                    navigation.locate(address)
                                    if (!readOnly) {
                                        if (address.input || address.rule != null) {
                                            if (workspace != null) {
                                                workspace.pick(address.rule, false)
                                            } else {
                                                onSelect?.invoke(address.rule?.let(PolicyCanvasKeys::node) ?: root)
                                            }
                                        } else {
                                            workspace?.clear?.invoke()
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
