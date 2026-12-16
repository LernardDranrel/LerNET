package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

// Project adjacent numbered flats around a horizontal axle. The same angle locates the ink,
// the bevel between flats and the three grip cuts per detent.
private const val FACET_ANGLE = 0.84f
private val Horizon = (PI / 2).toFloat()
private const val RADIUS_FRACTION = .46f
internal val drumInk = Color(0xfff0f2dc)

@Composable
internal fun Ipv4Drum(
    position: Float,
    moving: Boolean,
    showNeighbors: Boolean,
    empty: Boolean,
    focused: Boolean,
    invalid: Boolean,
    enabled: Boolean,
    numeral: TextStyle,
    editor: @Composable () -> Unit,
) {
    val nearest = floor(position).toInt()
    val visible = nearest - 2..nearest + 3
    val trim = when {
        invalid -> LightGuide.problem
        focused || moving -> LightGuide.accent
        else -> LightGuide.bevel
    }
    Box(Modifier.fillMaxSize().clip(InstrumentShapes.small), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val pixel = 1.dp.toPx()
            val radius = size.height * RADIUS_FRACTION
            fun project(angle: Float) = center.y + radius * sin(angle.coerceIn(-Horizon, Horizon))
            val shoulder = 3.dp.toPx()
            val flange = 4.dp.toPx()
            val faceX = shoulder + flange
            val faceWidth = size.width - 2 * faceX
            val socket = CornerRadius(4.dp.toPx())
            drawRoundRect(Color(0xff0c1315), cornerRadius = socket)
            for (face in visible) {
                val angle = (position - face) * FACET_ANGLE
                val top = project(angle - FACET_ANGLE / 2)
                val bottom = project(angle + FACET_ANGLE / 2)
                if (bottom <= top) continue
                val reflection = abs(sin(angle - .05f))
                val metal = lerp(Color(0xff263a40), Color(0xff738780), reflection)
                drawRect(
                    Brush.verticalGradient(
                        listOf(
                            lerp(metal, Color.White, .10f), metal,
                            lerp(metal, Color.Black, .15f)
                        ),
                        top, bottom
                    ),
                    Offset(faceX, top), Size(faceWidth, bottom - top)
                )
                drawLine(Color(0x70687565), Offset(faceX, top), Offset(size.width - faceX, top), pixel)
            }
            val grip = Brush.verticalGradient(
                listOf(
                    Color(0xff35413f), Color(0xff9aa79e),
                    Color(0xff71817a), Color(0xff697871), Color(0xff273330)
                )
            )
            for (x in listOf(shoulder, size.width - faceX)) {
                drawRect(grip, Offset(x, center.y - radius), Size(flange, 2 * radius))
                val middleCut = floor(position * 3f).toInt()
                for (cut in middleCut - 6..middleCut + 6) {
                    val angle = (position - cut / 3f) * FACET_ANGLE
                    if (abs(angle) >= Horizon) continue
                    val y = project(angle)
                    drawLine(Color(0xff35433e), Offset(x, y), Offset(x + flange, y), pixel)
                    drawLine(Color(0xffbcc2ae), Offset(x, y + pixel), Offset(x + flange, y + pixel), .65f * pixel)
                }
            }
            // These fixed shadows and index marks belong to the housing.
            drawRect(
                Brush.horizontalGradient(
                    0f to Color(0x37172220), .09f to Color.Transparent,
                    .32f to Color(0x0cffffff), .78f to Color.Transparent, 1f to Color(0x4514211d),
                    startX = faceX, endX = size.width - faceX
                ),
                Offset(faceX, center.y - radius), Size(faceWidth, 2 * radius)
            )
            drawRect(
                Brush.verticalGradient(
                    0f to Color(0xcc101716), .13f to Color.Transparent,
                    .84f to Color.Transparent, 1f to Color(0xcc101716)
                ),
                Offset(shoulder, center.y - radius),
                Size(size.width - 2 * shoulder, 2 * radius)
            )
            val outline = if (focused || moving || invalid) 1.5f * pixel else pixel
            drawRoundRect(
                trim, Offset(outline / 2, outline / 2), Size(size.width - outline, size.height - outline),
                socket, style = Stroke(outline)
            )
            val indexColor = if (focused || moving || invalid) trim else LightGuide.paperShade
            drawLine(indexColor, Offset(0f, center.y), Offset(shoulder + pixel, center.y), 2f * pixel)
            drawLine(indexColor, Offset(size.width - shoulder - pixel, center.y), Offset(size.width, center.y), 2f * pixel)
            if (focused || moving || invalid) {
                drawLine(
                    trim, Offset(size.width * .28f, size.height - 2 * pixel),
                    Offset(size.width * .72f, size.height - 2 * pixel), 2 * pixel
                )
            }
        }
        if (showNeighbors || moving) {
            for (face in visible) {
                if (face !in -1..256 || (!moving && face == nearest)) continue
                val angle = (position - face) * FACET_ANGLE
                if (abs(angle) >= Horizon) continue
                val depth = cos(angle)
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        translationY = size.height * RADIUS_FRACTION * sin(angle)
                        scaleX = .88f + .12f * depth
                        scaleY = depth
                        alpha = (.48f + .52f * depth * depth) * if (enabled) 1f else .68f
                    }.clearAndSetSemantics { },
                    contentAlignment = Alignment.Center
                ) {
                    BasicText(if (face in 0..255) face.toString() else "–", style = numeral.copy(color = drumInk), maxLines = 1)
                }
            }
        }
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp).graphicsLayer { alpha = if (moving) 0f else 1f },
            contentAlignment = Alignment.Center
        ) {
            if (empty) BasicText("–", Modifier.clearAndSetSemantics { }, style = numeral.copy(color = drumInk.copy(alpha = .65f)))
            editor()
        }
    }
}
