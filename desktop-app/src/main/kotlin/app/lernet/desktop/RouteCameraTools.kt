package app.lernet.desktop

import androidx.compose.ui.geometry.Rect

internal class RouteCameraTools(
    val onArrange: (() -> Unit)? = null,
    val reveal: Rect? = null,
    val onRevealed: () -> Unit = {},
    val toolsOpen: Boolean? = null,
    val closeTools: () -> Unit = {},
)
