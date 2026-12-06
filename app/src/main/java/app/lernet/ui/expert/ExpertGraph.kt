package app.lernet.ui.expert

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import app.lernet.config.transfer.TransferBundle
import app.lernet.engine.text.SchemaWords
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
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.KeyGlyph
import app.lernet.ui.controls.KeyIcon
import app.lernet.ui.controls.PcbSocket
import app.lernet.ui.controls.RoutePcbModule
import app.lernet.ui.controls.RoutePcbTerminal
import app.lernet.ui.controls.pcbRuleReadout
import app.lernet.ui.motion.rememberReduceMotion
import app.lernet.ui.routes.BoardOverview
import app.lernet.ui.routes.PcbBoardEdge
import app.lernet.ui.routes.PcbBoardLayer
import app.lernet.ui.routes.SchemaCanvas
import app.lernet.ui.routes.SchemaCanvasControls
import app.lernet.ui.routes.blockTitle
import app.lernet.ui.routes.boardZoomAnchor
import app.lernet.ui.routes.branchRuleTitle
import app.lernet.ui.routes.frameBranch
import app.lernet.ui.routes.pcbBounds
import app.lernet.ui.routes.project
import app.lernet.ui.routes.rememberBoardCopper
import app.lernet.ui.routes.rememberSchemaCanvasState
import app.lernet.ui.routes.worldRect
import app.lernet.ui.theme.LerNetDimens
import io.github.xingray.compose.infinitecanvas.CanvasNode
import io.github.xingray.compose.infinitecanvas.CanvasNodeState
import kotlin.math.roundToInt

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
    modifier: Modifier = Modifier.height(460.dp),
    selectedKey: String? = null,
    focusBranch: String? = null,
    onSelect: ((String) -> Unit)? = null,
    onAdd: ((PolicyNode?) -> Unit)? = null,
    highlightedNodes: Set<String> = emptySet(),
    highlightedChannels: Set<String> = emptySet(),
    highlightRoot: Boolean = false,
    playbackRun: Int? = null,
    packetExit: PolicyExit? = null,
    readOnly: Boolean = false,
) {
    val tree = remember(sourceTree) { PolicyBranchEditing.displayTree(sourceTree) }
    val root = PolicyCanvasKeys.ROOT
    val canvas = rememberSchemaCanvasState(tree.scope)
    val density = LocalDensity.current.density
    val ordered = remember(tree.nodes) { tree.nodes.distinctBy(PolicyNode::id).sortedWith(compareBy(PolicyNode::sortIndex, PolicyNode::id)) }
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
    val layout = remember(ordered, socketKeys.size) {
        RouteBoardLayout.arrange(ordered.map { node ->
            RouteLayoutNode(node.id, node.parentId?.takeIf { it in byId && it != node.id && !node.detached })
        }, null, socketKeys.size, compact = true)
    }
    val parts = remember(layout, socketKeys) {
        buildMap {
            put(root, layout.input)
            layout.rules.forEach { (id, part) -> put(PolicyCanvasKeys.node(id), part) }
            socketKeys.zip(layout.outputs).forEach { (key, part) -> put(key, part) }
        }
    }
    val positions = parts.mapValues { (id, part) ->
        tree.positions[id]?.takeIf(PolicyCanvasPoint::isValid)?.let { Offset(it.x, it.y) } ?: Offset(part.x, part.y)
    }
    val moved = remember(tree.scope) { mutableStateMapOf<String, Offset>() }
    val holders = remember(tree.scope) { mutableMapOf<String, CanvasNodeState>() }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var centered by rememberSaveable(tree.scope, focusBranch) { mutableStateOf(false) }
    var centerAfterAlign by remember { mutableStateOf(false) }
    val latestCommit by rememberUpdatedState(onPosition)
    val shownHighlight = if (highlightRoot && playbackRun == null && ordered.none { it.id in highlightedNodes }) {
        children[null].orEmpty().filter(PolicyOtherwise::isOtherwise).mapTo(mutableSetOf(), PolicyNode::id)
    } else highlightedNodes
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
                (packetExit == null || packetExit.channelId == null && PcbSocket.forTarget(packetExit.target) == PcbSocket.forTarget(target))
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
        if (reducedMotion || playback.isEmpty() || !highlightRoot) progress.snapTo(1f) else {
            progress.snapTo(0f)
            progress.animateTo(1f, tween((playback.size * 410).coerceIn(750, 2400), easing = LinearEasing))
        }
    }
    val cards = parts.mapValues { (key, part) -> part.worldRect(moved[key] ?: positions.getValue(key)) }
    val copper = rememberBoardCopper(cards, edges, root, socketKeys.toSet())
    val plate = pcbBounds(cards.values, layout.plate)
    val frameKeys = if (readOnly && highlightRoot) setOf(root) + realMatch.flatMap { listOf(it.from, it.to) } else emptySet()
    fun fit(whole: Boolean) {
        val focusKey = focusBranch?.let(PolicyCanvasKeys::node)
        val focusCards = when {
            frameKeys.size > 1 && !whole -> frameKeys.mapNotNull(cards::get)
            focusKey != null && focusKey in cards && !whole ->
                listOf(cards.getValue(focusKey)) + children[focusBranch].orEmpty().mapNotNull { cards[PolicyCanvasKeys.node(it.id)] }
            else -> emptyList()
        }
        val bounds = if (focusCards.isEmpty()) plate else pcbBounds(focusCards)
        val reserve = if (viewportSize.height > 180f * density) 51f * density else 0f
        centered = frameBranch(canvas, viewportSize, listOf(bounds.project(density)), 9f * density, bottom = reserve)
    }
    LaunchedEffect(viewportSize, tree.scope, focusBranch, frameKeys) { if (!centered || frameKeys.isNotEmpty()) fit(whole = false) }
    LaunchedEffect(tree.positions, centerAfterAlign) {
        for ((key, point) in tree.positions) if (moved[key] == Offset(point.x, point.y)) moved.remove(key)
        if (centerAfterAlign && tree.positions.isEmpty()) {
            fit(whole = true)
            centerAfterAlign = false
        }
    }
    fun component(key: String, tag: String, action: (() -> Unit)? = null, content: @Composable (Modifier) -> Unit): CanvasNode {
        val part = parts.getValue(key)
        val position = cards.getValue(key).topLeft * density
        val holder = holders.getOrPut(key) { CanvasNodeState(position.x, position.y, fixed = true) }
        return CanvasNode(key, state = holder, content = {
            var surface = Modifier.size(part.width.dp, part.height.dp).testTag(tag)
            if (action != null && !readOnly) {
                surface = surface.pointerInput(key, density) {
                    var start = Offset.Zero
                    detectDragGesturesAfterLongPress(
                        onDragStart = { start = Offset(holder.x, holder.y) / density },
                        onDragEnd = { moved[key]?.let { latestCommit(key, PolicyCanvasPoint(it.x, it.y)) } },
                        onDragCancel = { moved.remove(key) },
                    ) { change, delta ->
                        change.consume()
                        val next = (moved[key] ?: start) + delta / density
                        if (PolicyCanvasPoint(next.x, next.y).isValid()) moved[key] = next
                    }
                }.clickable(onClick = action)
            }
            content(surface)
        })
    }
    val nodes = buildList {
        add(component(root, "branch-map-root", { onSelect?.invoke(root) ?: onRoot() }) { surface ->
            RoutePcbTerminal(SchemaWords.ROOT_TITLE, null, enabled = true, selectedKey == root, highlightRoot, canvas.viewport.scale, surface)
        })
        for (node in ordered) {
            val key = PolicyCanvasKeys.node(node.id)
            if (key !in parts) continue
            add(component(key, "branch-map-node:" + node.id, { onSelect?.invoke(key) ?: onEdit(node) }) { surface ->
                val otherwise = PolicyOtherwise.isOtherwise(node)
                val kids = children[node.id].orEmpty().size
                val type = node.conditions.blocks.firstOrNull()?.let { blockTitle(it.kind) }
                val readout = pcbRuleReadout(node.conditions, otherwise, kids, type)
                val rank = if (otherwise) "↳" else (node.sortIndex + 1).toString()
                RoutePcbModule(branchRuleTitle(node), readout.condition, readout.value,
                    if (kids == 0) PcbSocket.forTarget(node.target).mark else "", readout.face, rank,
                    node.enabled && !node.detached && node.id !in inactive, selectedKey == key,
                    key in matchedKeys, canvas.viewport.scale, surface)
            })
        }
        terminalTargets.forEachIndexed { index, (target, _) ->
            val key = terminalKeys[index]
            add(component(key, "board-outlet:" + index) { surface ->
                RoutePcbTerminal(targetTitle(target, bundle, policy), PcbSocket.forTarget(target), enabled = true,
                    selected = false, key in verifiedOutlets, canvas.viewport.scale, surface)
            })
        }
        channels.forEach { channel ->
            val key = channelKeys.getValue(channel.id)
            add(component(key, "branch-map-channel:" + channel.id, { onChannel(channel.id) }) { surface ->
                RoutePcbTerminal(channel.name, PcbSocket.CHANNEL, enabled = true, selectedKey == key,
                    channel.id in highlightedChannels, canvas.viewport.scale, surface)
            })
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
        SchemaCanvasControls(canvas, onCenter = { fit(whole = true) },
            zoomAnchor = boardZoomAnchor(canvas, viewportSize, selectedKey?.let(cards::get), density),
            onAlign = if (readOnly) null else ({
                moved.clear()
                if (tree.positions.isNotEmpty()) { centerAfterAlign = true; onAlign() } else fit(whole = true)
            }))
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds().onSizeChanged { viewportSize = it }) {
            PcbBoardLayer(canvas, density, plate, copper, lit, playback) { progress.value }
            SchemaCanvas(canvas, nodes, Modifier.fillMaxSize().testTag("expert-branch-map"))
            if (viewportSize.height > 180f * density) {
                BoardOverview(canvas, cards.values.map { it.project(density) }, viewportSize,
                    Modifier.align(Alignment.BottomEnd).padding(6.dp).size(95.dp, 57.dp))
            }
            if (!readOnly && onAdd != null && selectedKey != null && selectedKey in cards) {
                val selected = byId[PolicyCanvasKeys.nodeId(selectedKey)].takeIf { selectedKey != root }
                if (selectedKey == root || selected != null && ExpertEdits.canAddChild(selected)) {
                    val screenCard = cards.getValue(selectedKey).project(density * canvas.viewport.scale, canvas.viewport.offset)
                    val side = 44f * density
                    if (screenCard.center.x in side..(viewportSize.width - side) &&
                        screenCard.bottom in 0f..(viewportSize.height - side - 8f * density)) {
                        InstrumentIconKey({ onAdd(selected) }, Modifier.offset {
                            IntOffset((screenCard.center.x - side / 2f).roundToInt(), (screenCard.bottom + 6f * density).roundToInt())
                        }) { KeyIcon(KeyGlyph.Add, description = stringResource(R.string.expert_add_child)) }
                    }
                }
            }
        }
    }
}
