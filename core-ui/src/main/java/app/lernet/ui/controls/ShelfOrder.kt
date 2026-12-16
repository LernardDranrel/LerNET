package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Missing neighbors disable their own direction. Closing the bench precedes each move. */
class ShelfOrder(val earlier: (() -> Unit)?, val later: (() -> Unit)?) {
    @Composable
    internal fun Keys(close: () -> Unit) {
        fun move(shift: (() -> Unit)?) {
            if (shift == null) return
            close()
            shift()
        }
        if (earlier == null && later == null) return
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            InstrumentAuxKey({ move(earlier) }, Modifier.weight(1f), enabled = earlier != null) { Text("↑ Выше") }
            InstrumentAuxKey({ move(later) }, Modifier.weight(1f), enabled = later != null) { Text("↓ Ниже") }
        }
    }
}
