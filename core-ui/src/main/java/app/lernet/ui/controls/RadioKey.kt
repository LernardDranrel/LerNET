package app.lernet.ui.controls

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private val idleSteel = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            .31f, 0f, 0f, 0f, 5f,
            0f, .34f, 0f, 0f, 8f,
            0f, 0f, .36f, 0f, 10f,
            0f, 0f, 0f, 1f, 0f,
        )
    )
)
private val warmBrass = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            1.07f, 0f, 0f, 0f, 2f,
            0f, .99f, 0f, 0f, 0f,
            0f, 0f, .89f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
    )
)

@Composable
internal fun RadioKey(
    legend: RadioLegend,
    latched: Boolean,
    enabled: Boolean,
    reducedMotion: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val pressing by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val keyFocus = focused && LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val depth by animateFloatAsState(
        if (latched || pressing) 1f else 0f,
        tween(
            if (reducedMotion) {
                0
            } else if (latched || pressing) {
                100
            } else {
                145
            }
        ),
        label = "radio-key-travel"
    )
    val strip = instrumentPlate("radio-keys")
    val ink = when {
        !enabled -> LightGuide.muted
        depth >= .58f -> Color(0xff292722)
        else -> LightGuide.ink
    }
    Box(
        modifier.selectable(latched, source, indication = null, enabled = enabled, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.matchParentSize().padding(1.dp)) { drawRadioFrame(strip, depth) }
        if (keyFocus) {
            Canvas(Modifier.align(Alignment.BottomCenter).padding(bottom = 1.dp).size(28.dp, 2.dp)) {
                drawRoundRect(LightGuide.accent, cornerRadius = CornerRadius(size.height / 2))
            }
        }
        KeyLegend(legend, ink, depth, Modifier.matchParentSize().padding(horizontal = 6.dp))
        Canvas(Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp).size(width = 10.dp, height = 3.dp)) {
            drawRoundRect(Color(0xff101b1c), cornerRadius = CornerRadius(size.height / 2))
            drawRoundRect(
                if (latched) Color(0xffffcc83) else Color(0xff516057),
                Offset(1.dp.toPx(), .7.dp.toPx()),
                Size(
                    (size.width - 2.dp.toPx()).coerceAtLeast(0f),
                    (size.height - 1.dp.toPx()).coerceAtLeast(0f)
                ),
                CornerRadius(size.height / 2)
            )
        }
    }
}

private fun DrawScope.drawRadioFrame(strip: ImageBitmap, depth: Float) {
    val frameHeight = strip.height / 7
    val frame = (depth * 6).roundToInt()
    val w = size.width.roundToInt()
    val h = size.height.roundToInt()
    if (h < 1 || w < 3) return
    // Only the middle stretches: the machined sides retain their radius at every window width.
    val edge = 20
    val side = (edge * h.toFloat() / frameHeight).roundToInt().coerceIn(1, w / 2)
    fun slice(src: Int, sw: Int, dst: Int, dw: Int) {
        if (dw <= 0) return
        val origin = IntOffset(src, frame * frameHeight)
        val portion = IntSize(sw, frameHeight)
        val offset = IntOffset(dst, 0)
        val face = IntSize(dw, h)
        drawImage(strip, origin, portion, offset, face, colorFilter = idleSteel, filterQuality = FilterQuality.Medium)
        if (depth > 0f) {
            drawImage(
                strip, origin, portion, offset, face, alpha = depth,
                colorFilter = warmBrass, filterQuality = FilterQuality.Medium
            )
        }
    }
    slice(0, edge, 0, side)
    slice(edge, strip.width - edge * 2, side, w - side * 2)
    slice(strip.width - edge, edge, w - side, side)
}

@Composable
private fun KeyLegend(legend: RadioLegend, ink: Color, depth: Float, modifier: Modifier) {
    val label = legend.label
    val glyph = legend.glyph
    val style = legend.style
    val height = legend.height
    val wrap = ' ' in label
    Layout(modifier = modifier, content = {
        Text(label, color = ink, style = style, softWrap = wrap, maxLines = if (wrap) 2 else 1, textAlign = TextAlign.Center)
        if (glyph != null) KeyIcon(glyph, Modifier.size(14.dp), tint = ink)
    }) { children, face ->
        // Measure the actual platform glyphs before centring the engraving. A single word stays intact.
        val type = children.first()
        val icon = children.getOrNull(1)?.measure(Constraints(maxWidth = face.maxWidth, maxHeight = face.maxHeight))
        val iconSpace = if (icon != null) icon.width + 5.dp.roundToPx() else 0
        val available = (face.maxWidth - iconSpace).coerceAtLeast(1)
        val printWidth = if (wrap) available else type.maxIntrinsicWidth(Constraints.Infinity).coerceAtLeast(1)
        val printed = type.measure(Constraints.fixedWidth(printWidth))
        val inkWidth = (available - 2.dp.roundToPx()).coerceAtLeast(1)
        val occupied = minOf(printed.width, inkWidth)
        val start = (face.maxWidth - occupied - iconSpace) / 2
        val drop = height.toPx() * (-.155f + .115f * depth)
        layout(face.maxWidth, face.maxHeight) {
            icon?.placeWithLayer(start, (face.maxHeight - icon.height) / 2) { translationY = drop }
            printed.placeWithLayer(start + iconSpace + (occupied - printed.width) / 2, (face.maxHeight - printed.height) / 2) {
                scaleX = minOf(1f, inkWidth.toFloat() / printed.width.coerceAtLeast(1))
                translationY = drop
            }
        }
    }
}
