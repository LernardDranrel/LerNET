package app.lernet.ui.expert

import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.ui.controls.PcbSocket
import app.lernet.ui.routes.AndroidPcbBoard
import app.lernet.ui.routes.PcbBoardEdge

/** A selection can highlight a wire. Only a confirmed route can animate a packet on that wire. */
internal class ExpertGraphPath(
    shape: ExpertTopology,
    board: AndroidPcbBoard,
    edges: List<PcbBoardEdge>,
    selected: String?,
    trace: ExpertGraphTrace,
) {
    private val root = shape.root
    private val automatic = trace.highlightRoot && trace.playbackRun == null && shape.ordered.none { it.id in trace.highlightedNodes }
    private val shownHighlight = if (automatic) {
        shape.children[null].orEmpty().filter(PolicyOtherwise::isOtherwise).mapTo(mutableSetOf(), PolicyNode::id)
    } else {
        trace.highlightedNodes
    }
    val matchedKeys = shownHighlight.map(PolicyCanvasKeys::node).toSet()
    val verifiedOutlets = shape.terminalTargets.mapIndexedNotNull { i, (target, sources) ->
        shape.terminalKeys[i].takeIf {
            sources.any { node -> node.id in shownHighlight } &&
                (
                    trace.packetExit == null ||
                        trace.packetExit.channelId == null &&
                        PcbSocket.forTarget(trace.packetExit.target) == PcbSocket.forTarget(target)
                    )
        }
    }.toSet()
    private val channelHits = trace.highlightedChannels.mapNotNull(shape.channelKeys::get).toSet()
    val realMatch = edges.filter { edge ->
        (edge.to in matchedKeys && (edge.from == root || edge.from in matchedKeys)) ||
            (edge.to in verifiedOutlets && edge.from in matchedKeys) ||
            (edge.to in channelHits && (edge.from in matchedKeys || edge.from in channelHits))
    }
    val playback = playbackChain()
    val lit = realMatch.toSet() + board.selectedTracks(edges, selected, shape.ancestors(selected, edges))

    private fun playbackChain(): List<PcbBoardEdge> = buildList {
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
