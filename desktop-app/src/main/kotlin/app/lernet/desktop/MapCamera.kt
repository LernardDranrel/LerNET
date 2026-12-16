package app.lernet.desktop

internal class MapCamera(
    val zoom: Float,
    val onZoom: (Float) -> Unit,
    val onFit: () -> Unit,
    val onArrange: (() -> Unit)?,
)
