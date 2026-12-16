package app.lernet.ui.layout

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lernet.ui.theme.LerNetDimens

data class CompactMetrics(
    val gutter: Dp,
    val compact: Boolean,
)

@Composable
fun rememberCompactMetrics(): CompactMetrics {
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    return remember(size, density) {
        val compact = with(density) { size.width.toDp() < 400.dp || size.height.toDp() < 680.dp }
        CompactMetrics(gutter = LerNetDimens.screenPadding, compact = compact)
    }
}
