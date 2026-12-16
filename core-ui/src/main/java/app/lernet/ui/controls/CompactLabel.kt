package app.lernet.ui.controls

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints

/** When the full caption would truncate the reading, use its short, meaningful form. */
@Composable
fun CompactLabel(
    full: String,
    short: String,
    style: TextStyle = LocalTextStyle.current,
    color: Color = LocalContentColor.current,
    maxLines: Int = 1
) {
    if (full == short) {
        Text(full, style = style, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
        return
    }
    val measure = rememberTextMeasurer()
    BoxWithConstraints {
        val compact = measure.measure(
            full, style = style, maxLines = maxLines,
            constraints = Constraints(maxWidth = constraints.maxWidth)
        ).hasVisualOverflow
        val mark = if (compact) Modifier.clearAndSetSemantics { text = AnnotatedString(full) } else Modifier
        Text(if (compact) short else full, mark, style = style, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}
