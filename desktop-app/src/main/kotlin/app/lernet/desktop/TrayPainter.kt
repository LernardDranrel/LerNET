package app.lernet.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import org.jetbrains.skia.Image

internal enum class TrayMark { OFF, PENDING, RUNNING, FAILED }

private fun packagedImage(path: String): ImageBitmap {
    val source = requireNotNull(TrayMark::class.java.getResourceAsStream("/$path")) { "Missing desktop artwork" }
    return source.use { stream ->
        Image.makeFromEncoded(stream.readBytes()).use { it.toComposeImageBitmap() }
    }
}

@Composable
internal fun desktopBitmap(path: String): BitmapPainter = remember(path) { BitmapPainter(packagedImage(path)) }

/** One silhouette for the title bar and tray. Distinct signs also work without colour. */
internal class TrayPainter(private val mark: TrayMark) : Painter() {
    override val intrinsicSize get() = Size(brand.width.toFloat(), brand.height.toFloat())

    override fun DrawScope.onDraw() {
        val width = size.width.roundToInt()
        val height = size.height.roundToInt()
        if (width <= 0 || height <= 0) return
        drawImage(brand, dstSize = IntSize(width, height), filterQuality = FilterQuality.High)
        if (mark == TrayMark.OFF) return
        val unit = size.minDimension
        val x = .79f * width
        val y = .79f * height
        val center = Offset(x, y)
        val radius = .157f * unit
        drawCircle(panel, radius * 1.18f, center)
        when (mark) {
            TrayMark.OFF -> Unit
            TrayMark.PENDING -> {
                val arc = radius * .73f
                drawArc(
                    amber, startAngle = 0f, sweepAngle = 270f, useCenter = false,
                    topLeft = Offset(x - arc, y - arc), size = Size(2 * arc, 2 * arc),
                    style = Stroke(width = radius * .52f, cap = StrokeCap.Round)
                )
            }
            TrayMark.RUNNING -> drawCircle(green, radius * .93f, center)
            TrayMark.FAILED -> {
                val d = radius * .63f
                val weight = radius * .58f
                drawLine(red, Offset(x - d, y - d), Offset(x + d, y + d), weight, StrokeCap.Round)
                drawLine(red, Offset(x - d, y + d), Offset(x + d, y - d), weight, StrokeCap.Round)
            }
        }
    }

    private companion object {
        val brand by lazy { packagedImage("lernet-icon.png") }
        val panel = Color(0xff0f141c)
        val amber = Color(0xffffc568)
        val green = Color(0xff76dfa7)
        val red = Color(0xffff8888)
    }
}
