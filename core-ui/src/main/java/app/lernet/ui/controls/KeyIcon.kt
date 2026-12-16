package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Marks are centred on the moving cap, independently of the surrounding font and its baseline. */
@Composable
fun KeyIcon(glyph: KeyGlyph, modifier: Modifier = Modifier, description: String? = null, tint: Color = LocalContentColor.current) {
    val accessible = if (description == null) Modifier else Modifier.semantics { contentDescription = description }
    Canvas(modifier.size(18.dp).then(accessible)) {
        glyph.draw(this, tint, size.minDimension / 18f)
    }
}
