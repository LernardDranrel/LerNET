package app.lernet.ui.routes

/** Legacy auto-placement uses pixels. Persisted manual offsets live in board coordinates. */
internal class LayoutCapture {
    var latest: Map<String, CanvasPoint> = emptyMap()
        private set

    fun record(board: AndroidPcbBoard, density: Float) {
        latest = buildMap {
            put(CanvasIds.AXIS, CanvasPoint(1f, 0f))
            put(CanvasIds.SYSTEM, CanvasPoint(40f, 8f))
            board.cards.filterKeys { !it.startsWith("socket:") }.forEach { (id, rect) ->
                put(id, CanvasPoint(rect.left * density, rect.top * density))
            }
        }
    }
}

/** Keep the original storage keys for the compare-and-clear operation. Layout uses part keys only. */
internal class RoutePins(layout: Map<String, CanvasPoint>) {
    private val prefix = CanvasIds.pin("")
    val stored = layout.filterKeys { it.startsWith(prefix) }
    val mounts = stored.mapKeys { it.key.removePrefix(prefix) }
}
