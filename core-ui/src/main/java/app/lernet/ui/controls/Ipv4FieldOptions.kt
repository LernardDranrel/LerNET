package app.lernet.ui.controls

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

class Ipv4FieldOptions(
    val label: String? = "Адрес DNS-сервера",
    val unicastOnly: Boolean = false,
    val fieldError: String? = null,
    val maxRackWidth: Dp = 316.dp,
    val showGestureHint: Boolean = true,
)
