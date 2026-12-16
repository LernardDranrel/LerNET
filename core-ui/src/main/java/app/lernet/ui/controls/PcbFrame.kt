package app.lernet.ui.controls

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class PcbFrame(val width: Float, val height: Float, val controls: Modifier) {
    val sized get() = Modifier.size(width.dp, height.dp).then(controls)
}
