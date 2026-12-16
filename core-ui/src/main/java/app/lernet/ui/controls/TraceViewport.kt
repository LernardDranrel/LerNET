package app.lernet.ui.controls

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import app.lernet.ui.routes.MapPosition
import app.lernet.ui.routes.RouteMapHop
import app.lernet.ui.routes.mapSegments
import kotlin.math.min

internal data class RouteMapCamera(val zoom: Float = 1f, val focus: Offset = Offset(.5f, .5f)) {
    fun zoomBy(factor: Float) = copy(zoom = (zoom * factor).coerceIn(1f, MAX_ZOOM))

    fun pan(delta: Offset, world: Size) = copy(
        focus = Offset(
            (focus.x - delta.x / world.width).coerceIn(0f, 1f),
            (focus.y - delta.y / world.height).coerceIn(0f, 1f),
        )
    )

    fun project(view: Size): RouteMapProjection {
        val width = min(view.width, view.height * 2f) * zoom
        val world = Size(width, width / 2f)
        fun edge(centre: Float, whole: Float, part: Float) =
            if (part > whole) (whole / 2f - part * centre).coerceIn(whole - part, 0f) else (whole - part) / 2f
        return RouteMapProjection(world, Offset(edge(focus.x, view.width, world.width), edge(focus.y, view.height, world.height)))
    }

    companion object {
        const val MAX_ZOOM = 9f
        fun fit(hops: List<RouteMapHop>): RouteMapCamera {
            val positions = hops.mapNotNull { it.position }
            if (positions.isEmpty()) return RouteMapCamera()
            val start = positions.minOf { it.x }
            val end = positions.maxOf { it.x }
            val north = positions.minOf { it.y }
            val south = positions.maxOf { it.y }
            val extent = maxOf(end - start, south - north)
            val zoom = (.67f / extent.coerceAtLeast(.12f)).coerceIn(1f, MAX_ZOOM)
            return RouteMapCamera(zoom, Offset((start + end) / 2f, (north + south) / 2f))
        }
    }
}

internal data class RouteMapProjection(val world: Size, val origin: Offset) {
    fun pixel(point: MapPosition) = origin + Offset(point.x * world.width, point.y * world.height)
}

internal data class TraceLeg(
    val from: RouteMapHop,
    val to: RouteMapHop,
    val segments: List<Pair<MapPosition, MapPosition>>,
    /** Index in the measured points. Repeated locations advance the clock without adding a fake line. */
    val step: Int,
) {
    val hasGap get() = to.number != from.number + 1
}

/** Connect the observed map points in trace order. A gap carries no measured intermediate position. */
internal fun mappedLegs(hops: List<RouteMapHop>): List<TraceLeg> = hops.filter { it.position != null }
    .zipWithNext().mapIndexedNotNull { step, (from, to) ->
        val start = requireNotNull(from.position)
        val end = requireNotNull(to.position)
        if (start == end) null else TraceLeg(from, to, mapSegments(start, end), step)
    }
