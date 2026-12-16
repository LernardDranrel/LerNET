package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser

/** Design coordinates are shared with Android's native WindowManager drawable. The edge has no vertical seam. */
object EdgeGlass {
    const val body = "M0,1 C5,1 9,5 18,6 C35,8 46,15 46,29 C46,43 35,50 18,52 C9,53 5,57 0,57"
    const val highlight = "M1,3 C8,3 10,7 19,8 C29,9 36,12 40,17"
    const val inner = "M8,50 C19,49 33,46 38,39"
    val colors = intArrayOf(0xB85D797A.toInt(), 0xDD263B40.toInt(), 0xE8112026.toInt(), 0xBB668079.toInt())
}

@Composable
fun GlassLens(modifier: Modifier) {
    val rim = remember { PathParser().parsePathString(EdgeGlass.body).toPath() }
    val body = remember {
        Path().apply {
            addPath(rim)
            close()
        }
    }
    val glint = remember { PathParser().parsePathString(EdgeGlass.highlight).toPath() }
    val lower = remember { PathParser().parsePathString(EdgeGlass.inner).toPath() }
    Canvas(modifier) {
        withTransform({ scale(size.width / 48, size.height / 58, Offset.Zero) }) {
            drawPath(body, Brush.linearGradient(EdgeGlass.colors.map(::Color), Offset(1f, 4f), Offset(43f, 52f)))
            drawPath(rim, LightGuide.metal.copy(alpha = .8f), style = Stroke(1.15f))
            drawPath(glint, Color.White.copy(alpha = .65f), style = Stroke(1.15f, cap = StrokeCap.Round))
            drawPath(lower, LightGuide.accent.copy(alpha = .32f), style = Stroke(.9f, cap = StrokeCap.Round))
        }
    }
}
