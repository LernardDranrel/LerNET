package app.lernet.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Only visible rows ask for icons. A new process must not borrow the previous row's icon. */
@Composable
internal fun ProcessMark(executable: String?, label: String, edge: Dp = 32.dp) {
    val path = executable?.takeIf { it.endsWith(".exe", ignoreCase = true) }
    val image by key(path) {
        produceState(WindowsProcessIdentity.cachedObservationIcon(path)) {
            if (value == null && path != null) {
                value = withContext(Dispatchers.IO) {
                    try {
                        WindowsProcessIdentity.resolveObservation(path)?.icon
                    } catch (_: RuntimeException) {
                        null
                    }
                }
            }
        }
    }
    val tint = MaterialTheme.colorScheme.primary
    Box(
        Modifier.size(edge).clearAndSetSemantics {}
            .background(tint.copy(alpha = .12f), RoundedCornerShape(edge * .24f)),
        contentAlignment = Alignment.Center
    ) {
        val icon = image
        if (icon != null) {
            Image(icon, null, Modifier.fillMaxSize())
        } else {
            Text(
                label.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "·",
                color = tint, fontWeight = FontWeight.SemiBold, fontSize = (edge.value * .46f).sp, maxLines = 1
            )
        }
    }
}
