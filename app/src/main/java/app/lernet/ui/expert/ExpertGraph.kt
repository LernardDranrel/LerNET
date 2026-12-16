package app.lernet.ui.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.rememberBoardAlignment
import app.lernet.ui.routes.AndroidPcbNavigation
import app.lernet.ui.routes.PcbControlActions
import app.lernet.ui.routes.PcbScene
import app.lernet.ui.routes.PcbSignals
import app.lernet.ui.routes.PcbViewport
import app.lernet.ui.routes.PcbWorkspaceActions
import app.lernet.ui.routes.SchemaCanvasControls
import app.lernet.ui.routes.branchRuleTitle
import app.lernet.ui.routes.project
import app.lernet.ui.routes.rememberAndroidBoard
import app.lernet.ui.routes.rememberAndroidPcbNavigation
import app.lernet.ui.routes.rememberBoardCopper
import app.lernet.ui.routes.rememberPcbViewport
import app.lernet.ui.theme.LerNetDimens

@Composable
internal fun ExpertGraph(
    source: ExpertGraphSource,
    actions: ExpertGraphActions,
    modifier: Modifier,
    selection: ExpertGraphSelection = ExpertGraphSelection(),
    trace: ExpertGraphTrace = ExpertGraphTrace(),
    readOnly: Boolean = false,
    workspace: PcbWorkspaceActions? = null,
) {
    val shape = remember(source.sourceTree, source.policy.channels) {
        ExpertTopology(PolicyBranchEditing.displayTree(source.sourceTree), source.policy)
    }
    val titles = shape.ordered.associate { node -> node.id to branchRuleTitle(node) }
    val plan = remember(shape, titles) { shape.plan(titles) }
    val board = rememberAndroidBoard(plan, shape.tree.positions)
    val view = rememberPcbViewport(shape.tree.scope, board)
    val edges = remember(shape, board.parts) { shape.edges(board.parts.keys) }
    val path = remember(shape, board, edges, selection.selectedKey, trace) {
        ExpertGraphPath(shape, board, edges, selection.selectedKey, trace)
    }
    val copper = rememberBoardCopper(board.cards, edges, plan.root, plan.sockets.toSet(), board.layout, board.lanes)
    val signals = PcbSignals(copper, path.lit, path.playback, trace.playbackRun, trace.highlightRoot)
    val navigation = rememberAndroidPcbNavigation(shape.tree.scope, selection.focusBranch, view) {
        workspace?.clear?.invoke()
        if (!readOnly) selection.onSelect?.invoke(PolicyCanvasKeys.node(it))
    }
    FollowPacket(view, navigation, path, trace, readOnly)
    val controls = expertBoardControls(shape.tree, navigation, selection, actions, workspace, readOnly)
    val nodes = ExpertGraphNodes(view, shape, source, actions, selection, trace, path, workspace, readOnly).nodes()
    Column(modifier.padding(horizontal = LerNetDimens.screenPadding), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds().onSizeChanged { view.size = it }) {
            PcbScene(
                view, navigation, signals, nodes, overview = true,
                onEmptyTap = workspace?.let {
                    {
                        it.clear()
                        selection.onSelect?.invoke(plan.root)
                        Unit
                    }
                }
            )
            if (!readOnly && workspace != null && selection.selectedKey != null) {
                ExpertBoardSelection(view, selection.selectedKey, workspace, actions)
            }
            SchemaCanvasControls(view, navigation, selection.selectedKey, controls) {
                shape.terminalTargets.map { (target, _) -> targetTitle(target, source.bundle, source.policy) } +
                    shape.channels.map { it.name }
            }
        }
    }
}

@Composable
private fun FollowPacket(
    view: PcbViewport,
    navigation: AndroidPcbNavigation,
    path: ExpertGraphPath,
    trace: ExpertGraphTrace,
    readOnly: Boolean,
) {
    val viewportSize = view.size
    val lanes = view.board.lanes
    val realMatch = path.realMatch
    LaunchedEffect(viewportSize, trace.playbackRun, readOnly, trace.highlightRoot, realMatch) {
        if (viewportSize.width == 0 || !trace.highlightRoot || (!readOnly && trace.playbackRun == null)) return@LaunchedEffect
        val chosen = realMatch.asReversed().firstNotNullOfOrNull { lanes[it.to] ?: lanes[it.from] }
        if (chosen != null) navigation.show(chosen.rootId, whole = true)
    }
}

@Composable
private fun expertBoardControls(
    tree: PolicyTree,
    navigation: AndroidPcbNavigation,
    selection: ExpertGraphSelection,
    actions: ExpertGraphActions,
    workspace: PcbWorkspaceActions?,
    readOnly: Boolean,
): PcbControlActions {
    var centerAfterAlign by remember { mutableStateOf(false) }
    val alignBoard = rememberBoardAlignment(tree.scope, tree.positions, !readOnly) {
        workspace?.clear?.invoke()
        if (tree.positions.isNotEmpty()) {
            centerAfterAlign = true
            actions.onAlign()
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
    return PcbControlActions(workspace, alignBoard.takeUnless { readOnly }) { address ->
        if (readOnly) return@PcbControlActions
        when {
            !address.input && address.rule == null -> workspace?.clear?.invoke()
            workspace != null -> workspace.pick(address.rule, false)
            else -> selection.onSelect?.invoke(address.rule?.let(PolicyCanvasKeys::node) ?: PolicyCanvasKeys.ROOT)
        }
    }
}

@Composable
private fun ExpertBoardSelection(
    view: PcbViewport,
    key: String,
    workspace: PcbWorkspaceActions,
    actions: ExpertGraphActions,
) {
    val board = view.board
    val card = board.cards[key] ?: return
    val placement = if (key in board.lanes) board.placement(key) { actions.onPosition(key, it) } else emptyMap()
    workspace.selectionKeys(
        card.project(view.factor, view.origin), view.size,
        board.cards.values.filter { it != card }.map { it.project(view.factor, view.origin) }, placement
    )
}
