package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Show a recorded exit next to the route badge. Never infer it from today's selected profile. */
@Composable
fun JournalRequestLabel(
    title: String,
    host: String,
    status: String?,
    observedExit: String?,
    modifier: Modifier = Modifier,
    badge: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val exit = observedExit?.takeIf(String::isNotBlank)
        val compact = maxWidth < 214.dp * scale
        val exitLimit = maxWidth * .38f
        val caption = listOfNotNull(host, status).joinToString(" · ")
        if (maxWidth >= 372.dp * scale) {
            Row(
                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    JournalTitle(title)
                    JournalCaption(caption)
                }
                Column(Modifier.widthIn(max = exitLimit), horizontalAlignment = Alignment.End) {
                    badge()
                    if (exit != null) JournalExit(exit)
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (exit != null || compact) {
                    JournalTitle(title)
                    JournalCaption(if (exit == null) host else caption)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        badge()
                        if (exit != null) {
                            JournalExit(exit)
                        } else if (status != null) {
                            JournalCaption(status)
                        }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        JournalTitle(title, Modifier.weight(1f))
                        badge()
                    }
                    JournalCaption(caption)
                }
            }
        }
    }
}

@Composable
private fun JournalTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun JournalCaption(text: String) {
    Text(
        text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 3, overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun JournalExit(name: String) {
    Text(
        name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
        maxLines = 3, overflow = TextOverflow.Ellipsis
    )
}
