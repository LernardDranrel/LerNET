package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** The entire key is the focused, pressed and accessible surface, including its value and detail. */
@Composable
fun ReadingKey(
    title: String,
    value: String,
    modifier: Modifier,
    asRow: Boolean = false,
    ink: Color = LightGuide.ink,
    detail: String? = null,
    onClick: () -> Unit
) {
    InstrumentAuxKey(
        onClick, modifier.heightIn(min = if (asRow) 52.dp else 68.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp)
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val label: @Composable (Modifier) -> Unit = {
                Text(title, it, color = LightGuide.ink, style = MaterialTheme.typography.labelMedium)
            }
            val reading: @Composable (Modifier) -> Unit = {
                Text(value + " ›", it, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = ink)
            }
            if (asRow) {
                Row(
                    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    label(Modifier.weight(1f))
                    reading(Modifier.weight(1.1f))
                }
            } else {
                label(Modifier)
                reading(Modifier)
            }
            if (detail != null) Text(detail, color = LightGuide.muted, style = MaterialTheme.typography.labelSmall)
        }
    }
}
