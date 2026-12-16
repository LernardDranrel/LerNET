package app.lernet.desktop

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import app.lernet.ui.controls.fitPcbCamera

/** A viewport transform only: it never changes rules, targets or saved node positions. */
internal data class RouteCanvasTransform(val zoom: Float = 1f, val pan: Offset = Offset.Zero) {
    fun project(point: Offset, density: Float): Offset = point * (density * zoom) + pan

    fun canvasDelta(screenDelta: Offset, density: Float): Offset = screenDelta / (density * zoom)

    fun zoomAt(requested: Float, anchor: Offset, minimum: Float = .35f, maximum: Float = 1.5f): RouteCanvasTransform {
        val next = requested.coerceIn(minimum, maximum)
        return copy(zoom = next, pan = anchor - (anchor - pan) * (next / zoom))
    }

    fun reveal(card: Rect, viewport: IntSize, density: Float): RouteCanvasTransform {
        if (viewport.width <= 0 || viewport.height <= 0) return this
        val start = project(card.topLeft, density)
        val end = project(card.bottomRight, density)
        val margin = 16f * density
        fun shift(start: Float, end: Float, limit: Float): Float = when {
            end - start > limit - margin -> (margin + limit - start - end) / 2f
            start < margin -> margin - start
            end > limit -> limit - end
            else -> 0f
        }
        val dx = shift(start.x, end.x, viewport.width - margin)
        val dy = shift(start.y, end.y, viewport.height - 64f * density)
        return copy(pan = pan + Offset(dx, dy))
    }

    companion object {
        fun fit(bounds: Rect, viewport: IntSize, density: Float, lane: Rect? = null, whole: Boolean = true): RouteCanvasTransform {
            val size = Size(viewport.width.toFloat(), viewport.height.toFloat())
            val camera = fitPcbCamera(bounds, lane, size, density, fitHeight = whole)
            return RouteCanvasTransform(camera.scale, camera.offset)
        }
    }
}
