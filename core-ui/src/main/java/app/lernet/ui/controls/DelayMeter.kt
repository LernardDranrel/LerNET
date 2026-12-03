package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/** The face and needle share an orthographic Blender camera; only the TCP sample drives the moving part. */
@Composable
internal fun DelayMeter(millis: Long?, inspect: (() -> Unit)?) {
    val face = instrumentPlate("meter-face")
    val scale = 10.0.pow(ceil(log10(maxOf(100.0, millis?.toDouble() ?: 0.0))))
    val angle = androidx.compose.animation.core.animateFloatAsState(
        if (millis == null || millis < 0) -55f else -53f + (millis / scale).toFloat().coerceIn(0f, 1f) * 106f,
        androidx.compose.animation.core.tween(if (LocalInstrumentMotionReduced.current) 0 else 240), label = "meter needle")
    val action = if (inspect == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "Подробнее о замере", onClick = inspect)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 180.dp).fillMaxWidth().then(action).semantics(mergeDescendants = true) {
            contentDescription = if (millis == null) "Задержка до сервера. Нет измерения" else "Задержка до сервера. $millis мс"
        }) {
            Canvas(Modifier.fillMaxWidth().aspectRatio(face.width.toFloat() / face.height)) {
                val dest = IntSize(size.width.roundToInt(), size.height.roundToInt())
                drawImage(face, dstSize = dest)
                // Pivot and scale are measured on the photographed instrument, inside its bezel.
                val pivot = Offset(size.width * .515f, size.height * .755f)
                val tip = pivot - Offset(0f, size.height * .572f)
                rotate(angle.value, pivot) {
                    val shadow = Offset(1.dp.toPx(), 1.dp.toPx())
                    drawLine(androidx.compose.ui.graphics.Color(0x51502f20), pivot + shadow, tip + shadow, 2.dp.toPx())
                    drawLine(androidx.compose.ui.graphics.Color(0xffa4422e), pivot, tip, 1.4.dp.toPx())
                }
                drawCircle(androidx.compose.ui.graphics.Color(0xff424a46), size.height * .042f, pivot)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("0", style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
                Text("${scale.toLong()} мс", style = MaterialTheme.typography.labelSmall, color = LightGuide.muted)
            }
            if (inspect != null) Text("Подробнее о замере ›", Modifier.align(Alignment.CenterHorizontally).padding(vertical = 3.dp),
                style = MaterialTheme.typography.labelMedium, color = LightGuide.accent)
        }
    }
}
