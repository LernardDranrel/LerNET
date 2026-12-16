package app.lernet.ui.routes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.ui.controls.PcbProbeResult
import app.lernet.ui.controls.PcbSocket
import app.lernet.ui.controls.pcbEdgeInput
import app.lernet.ui.controls.rememberBoardAlignment
import app.lernet.ui.theme.LerNetDimens
import io.github.xingray.compose.infinitecanvas.CanvasMode

@Composable
internal fun RouteCanvas(
    state: RouteEditorUiState,
    capture: LayoutCapture,
    onIntent: (RouteEditorIntent) -> Unit,
    modifier: Modifier = Modifier,
    opening: RouteCanvasOpening = RouteCanvasOpening(),
    packet: PcbProbeResult? = null,
    workspace: PcbWorkspaceActions,
) {
    val actions = rememberBoardActions(state.ownerId, workspace, onIntent)
    val shape = remember(state.nodes, state.extraPipes) { RouteTopology(state.nodes, state.extraPipes) }
    val titles = shape.visible.associate { node -> node.id to ruleHeadline(node) }
    val plan = remember(shape, titles) { shape.plan(titles) }
    val pins = remember(state.layout) { RoutePins(state.layout) }
    val board = rememberAndroidBoard(plan, pins.mounts)
    val view = rememberPcbViewport(state.ownerId, board)
    val wiring = view.canvas.canvasMode == CanvasMode.Select && !state.routesLocked && !state.saving
    val copper = rememberBoardCopper(board.cards, shape.edges, plan.root, plan.sockets.toSet(), board.layout, board.lanes)
    val path = RouteBoardPath(board, shape, state, packet, wiring, copper)
    val navigation = routeNavigation(view, actions, state, opening)
    LaunchedEffect(packet?.run) {
        path.lastBranch?.let { navigation.show(it, whole = true) }
    }
    SideEffect { capture.record(board, view.density) }
    val nodes = RouteBoardNodes(view, shape, state, path, actions).nodes()
    val wires = rememberRouteWiring(view, path, shape, state, titles, wiring)
    wires.Pickers(onIntent)
    wires.Observe(state, actions, view, shape.pipes)
    val controls = routeBoardControls(state, pins.stored, actions, navigation, wires)
    Column(modifier.fillMaxSize()) {
        if (state.cycleRejected) {
            Text(
                stringResource(R.string.route_cycle), color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = LerNetDimens.screenPadding)
            )
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().clipToBounds().onSizeChanged { view.size = it }
                .pcbEdgeInput(
                    wires.screenCards.values.toList(), wires.screenEdges, !wiring, wires.inspecting,
                    LerNetDimens.iconButtonSize, wires.plan
                ) { wires.pick(it, onIntent) }
        ) {
            PcbScene(
                view, navigation, path.signals, nodes, overview = !wiring,
                onEmptyTap = if (wiring) null else actions::clear
            )
            if (wires.plan != null && wires.inspecting == null) {
                PcbWirePorts(wires.screenCards, wires.plan, view.size) { onIntent(RouteEditorIntent.Join(it)) }
            }
            if (!state.routesLocked) RouteBoardSelection(view, state, actions, wires)
            if (wires.inspecting != null && wires.plan != null) {
                ActiveWire(wires.plan, wires.inspecting, onIntent)
            } else {
                SchemaCanvasControls(view, navigation, state.canvasSelection, controls) {
                    shape.sockets.keys.map(PcbSocket::caption) + shape.pipes
                }
            }
        }
    }
    actions.ChannelDetails(state, wiring)
}

@Composable
private fun routeNavigation(
    view: PcbViewport,
    actions: RouteBoardActions,
    state: RouteEditorUiState,
    opening: RouteCanvasOpening,
): AndroidPcbNavigation {
    val onIntent = actions.onIntent
    val (focusBranch, initialSelection) = opening
    LaunchedEffect(state.ownerId) { initialSelection?.let { onIntent(RouteEditorIntent.SelectCanvas(CanvasIds.rule(it))) } }
    val openingBranch by rememberSaveable(state.ownerId, focusBranch) { mutableStateOf(focusBranch ?: initialSelection) }
    return rememberAndroidPcbNavigation(state.ownerId, openingBranch, view, ready = !state.loading) {
        actions.workspace.clear()
        onIntent(RouteEditorIntent.SelectCanvas(CanvasIds.rule(it)))
    }
}

@Composable
private fun routeBoardControls(
    state: RouteEditorUiState,
    pins: Map<String, CanvasPoint>,
    actions: RouteBoardActions,
    navigation: AndroidPcbNavigation,
    wires: RouteWiring,
): PcbControlActions {
    val editable = !state.routesLocked && !state.saving
    val align = rememberBoardAlignment(state.ownerId, pins, editable) {
        if (pins.isNotEmpty()) actions.onIntent(RouteEditorIntent.ClearPins(state.ownerId, pins))
        actions.workspace.clear()
        navigation.show(navigation.active)
    }
    return PcbControlActions(
        actions.workspace, align.takeIf { editable }, wiring = editable,
        wireInputs = if (wires.enabled) ({ wires.chooseInput = true }) else null,
        onLocate = actions::locate,
    )
}

@Composable
private fun BoxScope.RouteBoardSelection(
    view: PcbViewport,
    state: RouteEditorUiState,
    actions: RouteBoardActions,
    wires: RouteWiring,
) {
    val onIntent = actions.onIntent
    fun positioning(key: String) = view.board.placement(key) { onIntent(RouteEditorIntent.PinNode(key, it)) }
    wires.inspecting?.let { edge ->
        wires.screenEdges[edge]?.let { path ->
            PcbEdgeBreakButton(edge, path) { onIntent(RouteEditorIntent.RequestBreakEdge(it, requireSelection = true)) }
        }
    }
    if (wires.enabled) return
    val moving = actions.movingChannel
    if (!state.saving && moving != null) {
        PcbPlacementKeys(positioning(CanvasIds.pipe(moving))) { actions.movingChannel = null }
    } else {
        val selected = state.canvasSelection ?: return
        val card = wires.screenCards[selected] ?: return
        val placement = if (CanvasIds.isRule(selected) && !state.saving) positioning(selected) else emptyMap()
        actions.workspace.selectionKeys(card, view.size, wires.screenCards.values.filter { it != card }, placement)
    }
}

@Composable
private fun BoxScope.ActiveWire(
    plan: PcbWirePlan,
    inspecting: SchemaEdge,
    onIntent: (RouteEditorIntent) -> Unit,
) {
    SelectedWireBar(
        remember(plan, inspecting) { plan.connection(inspecting).path },
        { onIntent(RouteEditorIntent.RequestBreakEdge(inspecting, requireSelection = true)) },
        { onIntent(RouteEditorIntent.SelectEdge(null)) },
        Modifier.align(Alignment.BottomCenter).padding(6.dp)
    )
}
