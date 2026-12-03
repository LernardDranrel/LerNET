package app.lernet.ui.routes

import app.lernet.ui.controls.InstrumentIconKey

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.ui.icons.LerNetSymbols
import app.lernet.ui.theme.LerNetAccent
import app.lernet.ui.theme.LerNetDimens
import app.lernet.ui.theme.LerNetWarn
import io.github.xingray.compose.infinitecanvas.AnchorPosition
import io.github.xingray.compose.infinitecanvas.CanvasMode
import io.github.xingray.compose.infinitecanvas.CanvasNode
import io.github.xingray.compose.infinitecanvas.CanvasNodeState
import io.github.xingray.compose.infinitecanvas.Connection
import io.github.xingray.compose.infinitecanvas.InfiniteCanvasState
import kotlin.math.roundToInt

internal class LayoutCapture {
    var latest: Map<String, CanvasPoint> = emptyMap()
}


@Composable
internal fun RouteCanvas(
    state: RouteEditorUiState,
    capture: LayoutCapture,
    onIntent: (RouteEditorIntent) -> Unit,
    modifier: Modifier = Modifier,
    focusBranch: String? = null, initialSelection: String? = null,
) {
    val canvasState = rememberSchemaCanvasState(state.ownerId)
    var centerRequest by remember { mutableStateOf(0) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val holders = remember { mutableMapOf<String, CanvasNodeState>() }
    val visible = remember(state.nodes) { RouteFolders.attached(state.nodes) }
    val pipes = remember(visible, state.extraPipes) { CanvasGraph.pipeNames(visible, state.extraPipes) }
    val density = LocalDensity.current
    val column = with(density) { 246.dp.toPx() }
    val row = with(density) { 300.dp.toPx() }
    val ruleWidth = with(density) { 210.dp.toPx() }
    val pipeWidth = with(density) { 180.dp.toPx() }
    val points = remember(visible, pipes, state.layout, column, row, ruleWidth, pipeWidth, density.density) {
        CanvasGraph.layout(visible, pipes, state.layout, column, row, ruleWidth, pipeWidth, density.density)
    }
    val board = remember { AnchorBoard() }
    LaunchedEffect(state.ownerId, focusBranch) { initialSelection?.let { onIntent(RouteEditorIntent.SelectCanvas(CanvasIds.rule(it))) } }
    var openChannel by remember(state.ownerId) { mutableStateOf<String?>(null) }
    val freePipes = state.extraPipes.filter { name -> state.nodes.none { it.pipeName == name } }.toSet()
    val nodes = canvasNodes(
        visible, pipes, freePipes, points, holders, board, state.canvasSelection,
        state.routesLocked || state.saving, onIntent,
        onOpenChannel = { name ->
            onIntent(RouteEditorIntent.SelectCanvas(CanvasIds.pipe(name)))
            openChannel = name
        }
    )
    SyncCanvasLinks(
        canvasState,
        state.nodes,
        CanvasGraph.isVertical(state.layout),
        state.linkEpoch,
        onIntent,
    )
    LaunchedEffect(canvasState) {
        snapshotFlow { canvasState.selectedNodeIds.firstOrNull() }.collect { id ->
            onIntent(RouteEditorIntent.SelectCanvas(id))
        }
    }
    val knownEdges = remember(visible) { SchemaEdges.edges(visible) }
    LaunchedEffect(knownEdges, state.selectedEdge) {
        val selected = state.selectedEdge ?: return@LaunchedEffect
        if (knownEdges.none { it == selected }) onIntent(RouteEditorIntent.SelectEdge(null))
    }
    capture.latest = points
    LaunchedEffect(points) {
        points.forEach { (id, point) ->
            holders[id]?.let { node ->
                node.x = point.x
                node.y = point.y
            }
        }
    }
    Column(modifier.fillMaxSize()) {
        SchemaCanvasControls(canvasState, onCenter = { centerRequest++ },
            overview = { BoardOverview(canvasState, nodes.map { node ->
                Rect(Offset(node.state.x,node.state.y), Size((if (CanvasIds.isPipe(node.id)) 180f else 210f)*density.density,
                    (board.sizes[node.id]?.second ?: (104f*density.density))))
            },canvasSize) },
            onAlign = if (state.layout.keys.any { it.startsWith("pin:") }) ({ onIntent(RouteEditorIntent.ClearPins); centerRequest++ }) else null,
            modifier = Modifier.padding(horizontal = LerNetDimens.screenPadding),
            zoomAnchor = Offset(canvasSize.width / 2f, canvasSize.height / 2f))
        CanvasNotices(state, onIntent)
        CanvasBoard(canvasState, nodes, board, points, visible, canvasState.canvasMode == CanvasMode.Pan, state, centerRequest, canvasSize, { canvasSize = it }, onIntent, focusBranch)
    }
    openChannel?.let { name ->
        ChannelDetailsDialog(name, state.nodes) {
            openChannel = null
            onIntent(RouteEditorIntent.SelectCanvas(null))
        }
    }
}

@Composable
private fun ColumnScope.CanvasBoard(
    canvasState: InfiniteCanvasState,
    nodes: List<CanvasNode>,
    board: AnchorBoard,
    points: Map<String, CanvasPoint>,
    visible: List<RuleNodeRecord>,
    panning: Boolean,
    state: RouteEditorUiState,
    centerRequest: Int,
    canvasSize: IntSize,
    onSize: (IntSize) -> Unit,
    onIntent: (RouteEditorIntent) -> Unit, focusBranch: String?,
) {
    val vertical = CanvasGraph.isVertical(state.layout)
    val viewport = canvasState.viewport
    val scale = viewport.scale
    val offset = viewport.offset
    val rects = canvasScreenRects(board, scale, offset.x, offset.y)
    var handledCenterRequest by remember { mutableStateOf(0) }
    var centered by remember(state.ownerId, focusBranch) { mutableStateOf(false) }
    val density = LocalDensity.current
    LaunchedEffect(canvasSize, state.loading, focusBranch, centerRequest) {
        if (!state.loading && (!centered || centerRequest != handledCenterRequest)) {
            val keys = listOf(focusBranch?.let(CanvasIds::rule) ?: CanvasIds.ROOT) +
                visible.filter { it.parentId == focusBranch }.map { CanvasIds.rule(it.id) }
            val cards = keys.mapNotNull { key -> points[key]?.let {
                Rect(Offset(it.x,it.y), Size(210f*density.density, 160f*density.density))
            } }
            centered = frameBranch(canvasState, canvasSize, cards, 12f*density.density)
            handledCenterRequest = centerRequest
        }
    }
    Box(
        Modifier
            .weight(1f)
            .fillMaxWidth()
            .clipToBounds()
            .onSizeChanged(onSize)
            .schemaEdgeInput(
                rects = rects,
                nodes = visible,
                vertical = vertical,
                scale = scale,
                panning = panning,
                selected = state.selectedEdge,
                onSelect = { edge -> onIntent(RouteEditorIntent.SelectEdge(edge)) },
            ),
    ) {
        SchemaCanvas(
            modifier = Modifier.fillMaxSize().testTag("expert-branch-map"),
            state = canvasState,
            nodes = nodes,
        )
        SchemaEdgeLayer(
            rects = rects,
            nodes = visible,
            vertical = vertical,
            scale = scale,
            selected = state.selectedEdge,
            selectedChannel = state.canvasSelection?.takeIf(CanvasIds::isPipe),
            canBreak = !state.routesLocked,
            onBreak = { edge -> onIntent(RouteEditorIntent.RequestBreakEdge(edge)) },
        )
        val selectedNode = visible.firstOrNull { CanvasIds.rule(it.id) == state.canvasSelection }
        val selectedRect = state.canvasSelection?.let { rects[it] }
        val buttonSize = with(density) { LerNetDimens.iconButtonSize.toPx() }
        val buttonGap = with(density) { 12.dp.toPx() }
        val edgeGap = with(density) { 12.dp.toPx() }
        LaunchedEffect(state.canvasSelection, selectedRect != null, canvasSize.height) {
            if (selectedNode != null && selectedRect != null && canvasSize.height > 0) {
                val overflow = selectedRect.bottom + buttonGap + buttonSize + edgeGap - canvasSize.height
                if (overflow > 0f) {
                    viewport.offset = Offset(viewport.offset.x, viewport.offset.y - overflow)
                }
            }
        }
        if (!state.routesLocked && selectedNode != null && selectedRect != null) {
            val buttonTop = selectedRect.bottom + buttonGap
            if (selectedRect.bottom > 0f &&
                selectedRect.right > 0f &&
                selectedRect.left < canvasSize.width &&
                buttonTop + buttonSize <= canvasSize.height
            ) {
                InstrumentIconKey(
                    onClick = { onIntent(RouteEditorIntent.AddChild(selectedNode.id)) },
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                ((selectedRect.left + selectedRect.right - buttonSize) / 2f)
                                    .coerceIn(0f, (canvasSize.width - buttonSize).coerceAtLeast(0f)).roundToInt(),
                                buttonTop.roundToInt(),
                            )
                        }
                        .size(LerNetDimens.iconButtonSize)
                        .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                ) {
                    Icon(
                        LerNetSymbols.add(), contentDescription = stringResource(R.string.route_add_child),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }
    }
}

private fun canvasScreenRects(
    board: AnchorBoard,
    scale: Float,
    offsetX: Float,
    offsetY: Float,
): Map<String, NodeRect> {
    val world = mutableMapOf<String, NodeRect>()
    board.sizes.forEach { (id, size) ->
        val node = board.states[id] ?: return@forEach
        world[id] = SchemaEdges.worldRect(node.x, node.y, size.first, size.second)
    }
    return SchemaEdges.screenRects(world, scale, offsetX, offsetY)
}

@Composable
private fun CanvasNotices(state: RouteEditorUiState, onIntent: (RouteEditorIntent) -> Unit) {
    val pad = Modifier.padding(horizontal = LerNetDimens.screenPadding)
    ElseRepairNotice(state.fieldErrors, onIntent, pad)
    if (state.cycleRejected) {
        Text(stringResource(R.string.route_cycle), color = MaterialTheme.colorScheme.error, modifier = pad)
    }
    if (state.terminalRejected || RouteFolders.hasNested(state.nodes)) {
        Text(stringResource(R.string.route_terminal), color = MaterialTheme.colorScheme.error, modifier = pad)
    }
}

@Composable
private fun canvasNodes(
    nodes: List<RuleNodeRecord>,
    pipes: List<String>,
    freePipes: Set<String>,
    points: Map<String, CanvasPoint>,
    holders: MutableMap<String, CanvasNodeState>,
    board: AnchorBoard,
    selectedId: String?,
    locked: Boolean,
    onIntent: (RouteEditorIntent) -> Unit,
    onOpenChannel: (String) -> Unit,
): List<CanvasNode> {
    val inactive = androidInactiveRuleIds(nodes)
    val rootState = holder(holders, CanvasIds.ROOT, points, fixed = true)
    board.bind(CanvasIds.ROOT, rootState)
    val root = CanvasNode(
        id = CanvasIds.ROOT,
        modifier = Modifier
            .width(210.dp).boardDrag(CanvasIds.ROOT, rootState, locked, onIntent).testTag("branch-map-root")
            .then(selectionBorder(selectedId == CanvasIds.ROOT))
            .clickable { onIntent(RouteEditorIntent.SelectCanvas(CanvasIds.ROOT)) }
            .trackNode(board, CanvasIds.ROOT),
        state = rootState,
        content = { RootNode() },
    )
    val rules = nodes.map { node ->
        ruleNode(
            node,
            node.id in inactive,
            RouteFolders.priorityRank(nodes, node),
            nodes.any { it.parentId == node.id },
            board,
            holder(holders, CanvasIds.rule(node.id), points, fixed = true),
            onIntent,
            selected = selectedId == CanvasIds.rule(node.id),
            locked = locked,
        )
    }
    val pipeNodes = pipes.map { name ->
        val sourceCount = channelSources(nodes, name).size
        val pipeState = holder(holders, CanvasIds.pipe(name), points, fixed = true)
        board.bind(CanvasIds.pipe(name), pipeState)
        CanvasNode(
            id = CanvasIds.pipe(name),
            modifier = Modifier
                .width(180.dp).boardDrag(CanvasIds.pipe(name), pipeState, locked, onIntent)
                .border(2.dp, LerNetWarn, RoundedCornerShape(8.dp))
                .then(selectionBorder(selectedId == CanvasIds.pipe(name)))
                .trackNode(board, CanvasIds.pipe(name)),
            state = pipeState,
            content = {
                SchemaNodeSurface(modifier = Modifier.clickable { onOpenChannel(name) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            name.ifBlank { stringResource(R.string.route_pipe_default) },
                            color = MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (sourceCount > 1) ChannelPortalMark(sourceCount, Modifier.padding(start = 6.dp))
                        if (name in freePipes) {
                            InstrumentIconKey(onClick = { onIntent(RouteEditorIntent.RemovePipe(name)) }) {
                                Icon(
                                    LerNetSymbols.delete(),
                                    contentDescription = stringResource(R.string.route_pipe_delete),
                                )
                            }
                        }
                    }
                    Text(
                        stringResource(R.string.route_channel_sources, sourceCount),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            },
        )
    }
    return listOf(root) + rules + pipeNodes
}

@Composable
private fun RootNode() {
    // The same face as on Windows. The yellow «переопределено системой» badge and «Служебные правила LerNET»
    // looked like a warning on every screen; Windows never showed them.
    val words = app.lernet.engine.text.SchemaWords
    SchemaNodeSurface {
        Text(words.ROOT_TITLE, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium)
        Text(words.ROOT_SUBTITLE, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Text(words.VPN_ROOT_TARGET, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
    }
}

private fun selectionBorder(selected: Boolean): Modifier {
    if (!selected) return Modifier
    return Modifier.border(3.dp, LerNetAccent, RoundedCornerShape(8.dp))
}

@Composable
private fun ruleNode(
    node: RuleNodeRecord,
    unavailable: Boolean,
    rank: Int,
    branching: Boolean,
    board: AnchorBoard,
    nodeState: CanvasNodeState,
    onIntent: (RouteEditorIntent) -> Unit,
    selected: Boolean,
    locked: Boolean,
): CanvasNode {
    board.bind(CanvasIds.rule(node.id), nodeState)
    return CanvasNode(
        id = CanvasIds.rule(node.id),
        modifier = Modifier
            .width(210.dp).testTag("branch-map-node:" + node.id)
            .border(
                2.dp,
                if (unavailable ||
                    !node.enabled
                ) {
                    MaterialTheme.colorScheme.outline
                } else if (branching) {
                    LerNetAccent
                } else {
                    routeTone(node.action, node.pipeName).ink()
                },
                RoundedCornerShape(8.dp)
            )
            .then(selectionBorder(selected))
            .boardDrag(CanvasIds.rule(node.id), nodeState, locked, onIntent)
            .clickable { onIntent(RouteEditorIntent.SelectCanvas(CanvasIds.rule(node.id))) }
            .trackNode(board, CanvasIds.rule(node.id)),
        state = nodeState,
        content = {
            RuleNodeContent(node, rank, branching, unavailable)
        },
    )
}

@Composable
private fun RuleNodeContent(
    node: RuleNodeRecord,
    rank: Int,
    branching: Boolean,
    unavailable: Boolean = false
) {
    SchemaNodeSurface {
        Row(verticalAlignment = Alignment.Top) {
            Text(
                ruleHeadline(node),
                color = if (unavailable ||
                    !node.enabled
                ) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!node.isElseRule()) {
                Text(
                    rank.toString(),
                    color = if (unavailable) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
        if (node.isElseRule() && node.title.isNotBlank()) {
            Text(
                node.title.trim(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        RulePreviewLines(node, MaterialTheme.colorScheme.onSurfaceVariant)
        if (unavailable) {
            Text(
                stringResource(R.string.route_windows_only),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
            )
        } else {
            OutcomeStub(node.action, node.pipeName, branching)
        }

    }
}

private fun holder(
    holders: MutableMap<String, CanvasNodeState>,
    id: String,
    points: Map<String, CanvasPoint>,
    fixed: Boolean,
): CanvasNodeState {
    val point = points[id] ?: CanvasPoint(80f, 80f)
    return holders.getOrPut(id) { CanvasNodeState(point.x, point.y, fixed) }
}

@Composable
private fun SyncCanvasLinks(
    canvasState: InfiniteCanvasState,
    nodes: List<RuleNodeRecord>,
    vertical: Boolean,
    linkEpoch: Int,
    onIntent: (RouteEditorIntent) -> Unit,
) {
    val latest by rememberUpdatedState(nodes)
    val desired = remember(nodes) { CanvasGraph.links(nodes) }
    var seeded by remember { mutableStateOf(false) }
    var seededVertical by remember { mutableStateOf(vertical) }
    LaunchedEffect(desired, vertical, linkEpoch) {
        val current = canvasState.connections.map { CanvasLink(it.fromElementId, it.toElementId) }.toSet()
        if (seeded && current == desired && seededVertical == vertical) return@LaunchedEffect
        seeded = false
        canvasState.connections.toList().forEach { canvasState.removeConnection(it.id) }
        desired.forEach { link ->
            val toPipe = CanvasIds.isPipe(link.toId)
            val parentChild = vertical && !toPipe
            canvasState.addConnection(
                Connection(
                    fromElementId = link.fromId,
                    fromAnchor = if (parentChild) AnchorPosition.Bottom else AnchorPosition.Right,
                    toElementId = link.toId,
                    toAnchor = if (parentChild) AnchorPosition.Top else AnchorPosition.Left,
                ),
            )
        }
        seededVertical = vertical
        seeded = true
    }
    LaunchedEffect(canvasState) {
        snapshotFlow { canvasState.connections.map { CanvasLink(it.fromElementId, it.toElementId) }.toSet() }
            .collect { links ->
                if (!seeded || links.isEmpty()) return@collect
                val applied = CanvasGraph.applyLinks(latest, links)
                val rejected = applied.rejectedCycle || applied.rejectedTerminal
                if (applied.nodes != latest || rejected) {
                    onIntent(
                        RouteEditorIntent.ApplyGraph(
                            applied.nodes,
                            applied.rejectedCycle,
                            applied.rejectedTerminal,
                        ),
                    )
                }
            }
    }
}

/** Deliberate node movement edits its position only. The list owns rule priority. */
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
            node.x = (node.x + amount.x).coerceIn(-100000f*density, 100000f*density)
            node.y = (node.y + amount.y).coerceIn(-100000f*density, 100000f*density)
        }
    }
}
