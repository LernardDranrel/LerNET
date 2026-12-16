package app.lernet.ui.controls

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Null keeps the platform convention of a leading checkbox and a trailing switch. */
class ToggleLayout(
    val indicatorFirst: Boolean? = null,
    val gap: Dp = 10.dp,
    val padding: PaddingValues = PaddingValues(0.dp),
)
