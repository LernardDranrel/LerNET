package app.lernet.desktop.expert

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import app.lernet.desktop.RouteCameraTools
import app.lernet.desktop.RouteEditorCanvas
import app.lernet.ui.controls.drawPcbCopper
import app.lernet.ui.controls.drawPcbPulse

@Composable
internal fun RuleBranchMap(
    model: BranchMapModel,
    view: BranchMapView,
    actions: BranchMapActions,
    preview: BranchMapPreview,
    tools: BranchMapTools,
    modifier: Modifier = Modifier,
) {
    val movement = rememberMovement(model.tree, view)
    val geometry = rememberBoardGeometry(model, view, movement.dragging.value, movement.dragDelta.value)
    val paths = geometry.tracks()
    val wire = rememberBoardWires(model, view, tools, view.selectedKey, paths)
    val frame = BranchMapFrame(model, view, actions, preview, tools, movement, geometry, wire, paths)
    LaunchedEffect(view.selectedKey, tools.layoutEnabled) {
        if (frame.placement != view.selectedKey || !tools.layoutEnabled) frame.placement = null
    }
    wire.Dialogs(tools.onWiring)
    frame.Board(modifier)
}

@Composable
private fun BranchMapFrame.Board(modifier: Modifier) {
    val progress = pulse.rememberProgress(preview.packet)
    RouteEditorCanvas(
        owner = Triple(tree.scope, focusId, view.cameraRequest),
        bounds = geometry.bounds,
        modifier = modifier.testTag("expert-branch-map"),
        overview = overview(),
        tools = RouteCameraTools(
            onArrange = actions.arrange.takeIf { layoutEnabled },
            reveal = geometry.cards[revealChild],
            onRevealed = { revealChild = null },
            toolsOpen = tools.toolsOpen,
            closeTools = tools.closeTools,
        ),
        connections = { transform ->
            for (edge in geometry.edges.sortedBy { lit(it) }) {
                drawPcbCopper(
                    paths.getValue(edge).map { transform.project(it, density) }, density * transform.zoom,
                    lit(edge), preview.tentative
                )
            }
            if (wire.selectedWire == null && pulse.packetMatched && progress() < 1f) {
                val along = progress() * pulse.packetEdges.size
                val index = along.toInt()
                pulse.packetEdges.getOrNull(index)?.let { edge ->
                    drawPcbPulse(
                        paths.getValue(edge).map { transform.project(it, density) }, density * transform.zoom, along - index,
                    )
                }
            }
        },
    ) { transform ->
        val screen = BoardProjection(this@Board, transform)
        val wireInput = screen.wireInput()
        BoxWithConstraints(Modifier.fillMaxSize().then(wireInput)) {
            val upper = -transform.pan / (density * transform.zoom)
            val viewport = Rect(upper, Size(maxWidth.value / transform.zoom, maxHeight.value / transform.zoom))
            for ((key, rect) in geometry.cards) {
                if (key == dragging || rect.overlaps(viewport)) {
                    key(key) { Part(key, rect, transform) }
                }
            }
            screen.Controls(IntSize(constraints.maxWidth, constraints.maxHeight))
        }
    }
}
