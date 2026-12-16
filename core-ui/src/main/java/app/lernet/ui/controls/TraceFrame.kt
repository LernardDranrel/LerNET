package app.lernet.ui.controls

import app.lernet.ui.routes.RouteMapHop

/** Inspecting one hop leaves the complete path visible. Seeking shows only the part already played. */
internal class TraceFrame(
    hops: List<RouteMapHop>,
    val mapped: List<RouteMapHop>,
    position: Float,
    userChoice: Int?,
) {
    val maximum = mapped.lastIndex.coerceAtLeast(0).toFloat()
    val cursor = position.coerceIn(0f, maximum)
    val inTransit = position.isFinite() && cursor < maximum
    val reached = mapped.getOrNull(cursor.toInt())
    val active: RouteMapHop? = userChoice?.let { number -> hops.find { it.number == number } }
        ?: if (position.isFinite()) reached else mapped.firstOrNull() ?: hops.firstOrNull()

    // The full path stays visible while inspecting a hop. Its end is not the playback position.
    val playhead = if (position.isFinite()) {
        cursor
    } else {
        val number = active?.number ?: 0
        mapped.indexOfLast { it.number <= number }.coerceAtLeast(0).toFloat()
    }
}
