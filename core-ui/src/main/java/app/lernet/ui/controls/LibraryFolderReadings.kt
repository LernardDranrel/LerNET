package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.lernet.engine.text.ConfigListWords
import app.lernet.engine.text.ShelfReadings

/** Measure whole captions at the actual font scale. The full count stays available to assistive technology. */
@Composable
fun LibraryFolderReadings(readings: ShelfReadings, automatic: Boolean) {
    Column {
        FolderCount(readings.total, automatic)
        readings.folder?.let { label ->
            val accent = when {
                readings.pending > 0 -> LightGuide.muted
                readings.answered == 0 -> LightGuide.problem
                readings.answered < readings.checked -> LightGuide.warning
                else -> LightGuide.success
            }
            CompactLabel(label, readings.compact.orEmpty(), MaterialTheme.typography.labelSmall, accent, maxLines = 2)
        }
    }
}

@Composable
private fun FolderCount(total: Int, automatic: Boolean) {
    val title = ConfigListWords.configCount(total)
    val caption = MaterialTheme.typography.bodySmall
    val badge = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
    val measurer = rememberTextMeasurer()
    val mode: @Composable () -> Unit = {
        Text(
            ConfigListWords.AUTO, color = LightGuide.success, style = badge,
            modifier = Modifier.background(LightGuide.success.copy(alpha = .12f), RoundedCornerShape(4.dp))
                .padding(horizontal = 4.dp, vertical = 1.dp)
                .semantics { contentDescription = ConfigListWords.AUTO_DESCRIPTION }
        )
    }
    BoxWithConstraints {
        fun width(value: String) = measurer.measure(value, style = caption, softWrap = false).size.width
        val number = total.toString()
        val required = if (!automatic) {
            0
        } else {
            with(LocalDensity.current) {
                measurer.measure(ConfigListWords.AUTO, style = badge, softWrap = false).size.width + 3 * 4.dp.roundToPx()
            }
        }
        val stack = automatic && width(number) + required > constraints.maxWidth
        val room = if (stack) constraints.maxWidth else constraints.maxWidth - required
        val short = "$total шт."
        val visible = when {
            width(title) <= room -> title
            width(short) <= room -> short
            else -> number
        }
        val label = if (visible == title) Modifier else Modifier.clearAndSetSemantics { text = AnnotatedString(title) }
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(visible, label, style = caption, color = LightGuide.muted)
                if (automatic && !stack) mode()
            }
            if (stack) mode()
        }
    }
}
