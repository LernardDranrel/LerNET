@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.lernet.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.ui.controls.InstrumentIconKey
import app.lernet.ui.controls.LibraryMediaGlyph
import app.lernet.ui.controls.LightGuide

internal fun Modifier.insertionEdge(after: Boolean?): Modifier = if (after == null) {
    this
} else {
    drawWithContent {
        drawContent()
        val y = if (after) size.height - 2.dp.toPx() else 2.dp.toPx()
        drawLine(LightGuide.accent, Offset(3.dp.toPx(), y), Offset(size.width - 3.dp.toPx(), y), 2.dp.toPx())
        drawCircle(LightGuide.accent, 3.dp.toPx(), Offset(4.dp.toPx(), y))
    }
}

@Composable
internal fun GroupActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: @Composable (Color) -> Unit
) {
    TooltipArea(tooltip = { HoverHint(label) }) {
        InstrumentIconKey(
            onClick,
            modifier.size(32.dp).semantics { contentDescription = label },
            enabled = enabled
        ) { icon(LightGuide.ink) }
    }
}

@Composable
internal fun HoverHint(text: String) {
    Surface(color = LightGuide.elevated, shape = RoundedCornerShape(6.dp), shadowElevation = 4.dp) {
        Text(text, color = desktopColors.onSurface, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp))
    }
}

@Composable
internal fun PingGlyph(color: Color) {
    // Audit A3: a pulse line means «check», unlike ⇅ which reads as «sort».
    Canvas(Modifier.size(18.dp)) {
        val stroke = 1.7.dp.toPx()
        val y = size.height * .55f
        val points = listOf(
            Offset(size.width * .06f, y), Offset(size.width * .30f, y), Offset(size.width * .40f, size.height * .25f),
            Offset(size.width * .52f, size.height * .85f), Offset(size.width * .62f, size.height * .40f),
            Offset(size.width * .70f, y), Offset(size.width * .94f, y),
        )
        points.zipWithNext().forEach { (a, b) -> drawLine(color, a, b, stroke, cap = StrokeCap.Round) }
    }
}

@Composable
internal fun FolderGlyph() = LibraryMediaGlyph(folder = true)

@Composable
internal fun ProfileGlyph() = LibraryMediaGlyph(folder = false)
