package app.lernet.ui.routes

import androidx.compose.ui.geometry.Offset
import app.lernet.ui.controls.PcbProbeResult
import app.lernet.ui.controls.PcbSocket

/** The current wire, a selected branch and an actual packet have different precedence. */
internal class RouteBoardPath(
    board: AndroidPcbBoard,
    shape: RouteTopology,
    state: RouteEditorUiState,
    packet: PcbProbeResult?,
    wiring: Boolean,
    copper: Map<PcbBoardEdge, List<Offset>>,
) {
    private val edges = shape.edges
    private val selected = state.canvasSelection
    val inspecting = state.selectedEdge?.takeIf { wiring && PcbBoardEdge(it.fromId, it.toId, it) in copper }
    private val selectedTracks = if (inspecting != null) {
        edges.filterTo(mutableSetOf()) { it.editable == inspecting }
    } else {
        board.selectedTracks(edges, selected, shape.ancestors(selected))
    }
    private val result = packet?.preview?.takeUnless { wiring }
    val hitRules = result?.nodeIds.orEmpty().toSet()
    val hitExit = result?.target
    private val packetNodes = result?.nodeIds.orEmpty().map(CanvasIds::rule).filter(board.cards::containsKey)
    private val packetExit = result?.target?.let { exit ->
        exit.channelId?.let(CanvasIds::pipe) ?: socketKey(PcbSocket.forTarget(exit.target))
    }
    private val path = (listOf(CanvasIds.ROOT) + packetNodes + listOfNotNull(packetExit)).zipWithNext()
    private val playback = path.mapNotNull { (from, to) ->
        edges.firstOrNull { it.from == from && it.to == to && it in copper }
    }
    private val lit = if (result?.selected != null) playback.toSet() else selectedTracks
    val signals = PcbSignals(copper, lit, playback, packet?.run)
    val lastBranch = packetNodes.lastOrNull()?.let(board.lanes::get)?.rootId
}
