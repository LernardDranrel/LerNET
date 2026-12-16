package app.lernet.ui.controls

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Fixed cabinet from the atlas, engraved scale and needle driven only by the measured sample. */
@Composable
internal fun DelayMeter(millis: Long?, inspect: (() -> Unit)?) {
    val face = instrumentPlate("signal-face")
    val sample = millis?.takeIf { it >= 0L }
    val scale = 10.0.pow(ceil(log10(maxOf(100.0, sample?.toDouble() ?: 0.0))))
    val fraction = animateFloatAsState(
        ((sample ?: 0L) / scale).toFloat().coerceIn(0f, 1f),
        tween(if (LocalInstrumentMotionReduced.current) 0 else 240), label = "meter needle"
    )
    val textMeasurer = rememberTextMeasurer()
    val action = if (inspect == null) {
        Modifier
    } else {
        Modifier.clickable(
            role = Role.Button,
            onClickLabel = "Подробнее о замере",
            onClick = inspect
        )
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 248.dp).fillMaxWidth().then(action).semantics(mergeDescendants = true) {
                contentDescription = if (sample == null) "Задержка до сервера. Нет измерения" else "Задержка до сервера. $sample мс"
            }
        ) {
            Canvas(Modifier.fillMaxWidth().aspectRatio(face.width.toFloat() / face.height)) {
                drawImage(face, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
                val unit = size.width / 720f
                val pivot = Offset(360f, 329f) * unit
                drawScale(textMeasurer, scale, unit, pivot)
                drawNeedle(fraction.value, sample != null, unit, pivot)
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    sample?.toString() ?: "—", style = MaterialTheme.typography.titleLarge,
                    fontFamily = FontFamily.Monospace, color = if (sample == null) LightGuide.muted else LightGuide.phosphor
                )
                Text("мс до сервера", style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
            }
            if (inspect != null) {
                Text(
                    "Подробнее о замере ›", Modifier.padding(start = 6.dp, bottom = 5.dp),
                    style = MaterialTheme.typography.labelMedium, color = LightGuide.accent
                )
            }
        }
    }
}

private fun DrawScope.drawScale(textMeasurer: TextMeasurer, scale: Double, unit: Float, pivot: Offset) {
    val type = TextStyle(
        color = Color(0xffe6e3d3), fontFamily = FontFamily.Monospace,
        fontSize = (size.width.toSp().value * .034f).sp
    )
    for (i in 0..20) {
        val spoke = meterDirection(i / 20f) * unit
        val major = i % 5 == 0
        drawLine(
            if (major) Color(0xffe1d3ac) else Color(0xffa1aaa5),
            pivot + spoke * (if (major) 197f else 211f), pivot + spoke * 224f,
            (if (major) 3f else 1.55f) * unit
        )
        if (major) {
            val mark = textMeasurer.measure((i / 20.0 * scale).toLong().toString(), type)
            val center = pivot + spoke * 168f
            drawText(mark, topLeft = center - Offset(mark.size.width / 2f, mark.size.height / 2f))
        }
    }
    val mark = textMeasurer.measure("ms", type.copy(color = LightGuide.muted))
    drawText(mark, topLeft = Offset(pivot.x - mark.size.width / 2f, 250f * unit))
}

private fun DrawScope.drawNeedle(fraction: Float, measured: Boolean, unit: Float, pivot: Offset) {
    val tip = pivot + meterDirection(fraction) * (224f * unit)
    val shadow = Offset(4f, 5f) * unit
    drawLine(Color(0xa0142222), pivot + shadow, tip + shadow, 8f * unit, StrokeCap.Round)
    drawLine(if (!measured) Color(0xff98a6a0) else Color(0xffeec786), pivot, tip, 5f * unit, StrokeCap.Round)
    drawCircle(Color(0xffb49e79), 12f * unit, pivot)
    drawCircle(Color(0xff566c61), 7f * unit, pivot)
}

private fun meterDirection(progress: Float): Offset {
    val angle = Math.PI * (1.165 + .67 * progress)
    return Offset(cos(angle).toFloat(), sin(angle).toFloat())
}
