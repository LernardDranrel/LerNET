package app.lernet.ui.routes

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import app.lernet.routing.BoardPart
import app.lernet.ui.controls.drawPcbCopper
import app.lernet.ui.controls.drawPcbPulse
import app.lernet.ui.controls.drawRoutePcb
import app.lernet.ui.controls.routePcbCopper
import io.github.xingray.compose.infinitecanvas.InfiniteCanvasState

internal data class PcbBoardEdge(val from: String, val to: String, val editable: SchemaEdge? = null)

internal fun BoardPart.worldRect(position: Offset = Offset(x, y)): Rect = Rect(position, Size(width, height))

internal fun pcbBounds(cards: Collection<Rect>, plate: BoardPart? = null): Rect {
    val bounds = Rect(cards.minOf(Rect::left), cards.minOf(Rect::top), cards.maxOf(Rect::right), cards.maxOf(Rect::bottom))
        .inflate(if (plate == null) 31f else 24f)
    if (plate == null) return bounds
    val shape = plate.worldRect()
    return Rect(minOf(shape.left, bounds.left), minOf(shape.top, bounds.top), maxOf(shape.right, bounds.right), maxOf(shape.bottom, bounds.bottom))
}

internal fun Rect.project(scale: Float, offset: Offset = Offset.Zero): Rect = Rect(topLeft * scale + offset, bottomRight * scale + offset)

@Composable
internal fun rememberBoardCopper(
    cards: Map<String, Rect>, edges: List<PcbBoardEdge>, input: String, sockets: Set<String>,
): Map<PcbBoardEdge, List<Offset>> = remember(cards, edges, input, sockets) {
    val walls = cards.values.toList()
    edges.mapNotNull { edge ->
        val from = cards[edge.from] ?: return@mapNotNull null
        val to = cards[edge.to] ?: return@mapNotNull null
        edge to routePcbCopper(from, to, walls, edge.from == input, edge.to in sockets)
    }.toMap()
}

@Composable
internal fun PcbBoardLayer(
    canvas: InfiniteCanvasState, density: Float, bounds: Rect,
    copper: Map<PcbBoardEdge, List<Offset>>, lit: Set<PcbBoardEdge>,
    playback: List<PcbBoardEdge> = emptyList(), progress: () -> Float = { 1f },
) {
    Canvas(Modifier.fillMaxSize()) {
        val factor = canvas.viewport.scale * density
        val origin = canvas.viewport.offset
        drawRoutePcb(bounds.project(factor, origin), factor)
        copper.entries.sortedBy { it.key in lit }.forEach { (edge, points) ->
            drawPcbCopper(points.map { it * factor + origin }, factor, edge in lit)
        }
        val at = progress()
        if (at < 1f) {
            val along = at * playback.size
            val index = along.toInt()
            val line = playback.getOrNull(index)?.let(copper::get)
            if (line != null) drawPcbPulse(line.map { it * factor + origin }, factor, along - index)
        }
    }
}
