package app.lernet.ui.controls
import androidx.compose.ui.input.key.Key

internal class ChartReadout(val tag: String, val name: String, val state: String? = null) {
    fun target(key: Key, index: Int, last: Int): Int? = when (key) {
        Key.DirectionLeft -> index - 1
        Key.DirectionRight -> index + 1
        Key.MoveHome -> 0
        Key.MoveEnd -> last
        else -> null
    }?.coerceIn(0, last)
}
