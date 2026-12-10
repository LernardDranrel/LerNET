package app.lernet.ui.controls

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun CassetteMechanismButton(modifier: Modifier = Modifier, compact: Boolean = false) {
    var open by rememberSaveable { mutableStateOf(false) }
    val key = modifier.testTag("cassette_cutaway")
    if (compact) InstrumentIconKey({ open = true }, key) { KeyIcon(KeyGlyph.Deck, description = "Разрез гнезда") }
    else InstrumentAuxKey({ open = true }, key) { Text("Разрез гнезда") }
    if (open) CassetteMechanism { open = false }
}

@Composable
internal fun CassetteMechanism(onClose: () -> Unit) {
    var split by rememberSaveable { mutableStateOf(false) }
    var yaw by rememberSaveable { mutableFloatStateOf(-.15f) }
    var pitch by rememberSaveable { mutableFloatStateOf(-.55f) }
    val reduced = LocalInstrumentMotionReduced.current
    val spread by animateFloatAsState(if (split) 1f else 0f, tween(if (reduced) 0 else 300), label = "cassette separation")
    val mesh = instrumentMechanism()
    fun turn(horizontal: Float, vertical: Float) {
        yaw = (yaw + horizontal).coerceIn(-1.05f, 1.05f)
        pitch = (pitch + vertical).coerceIn(-1.20f, .91f)
    }
    InstrumentDialog(onDismissRequest = onClose, title = { Text("Разрез механизма") }, text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
            Canvas(Modifier.fillMaxWidth().height((maxWidth / 1.78f).coerceIn(142.dp, 310.dp))
                .phosphorDisplay().testTag("cassette_mesh").semantics {
                    contentDescription = "Кассетное гнездо. Поверните перетаскиванием или клавишами со стрелками."
                }.onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (event.key) {
                        Key.DirectionLeft -> turn(-.12f, 0f)
                        Key.DirectionRight -> turn(.12f, 0f)
                        Key.DirectionUp -> turn(0f, -.10f)
                        Key.DirectionDown -> turn(0f, .10f)
                        Key.MoveHome -> { yaw = -.15f; pitch = -.55f }
                        else -> return@onKeyEvent false
                    }
                    true
                }.focusable().pointerInput(Unit) {
                    detectDragGestures { event, movement ->
                        event.consume()
                        turn(movement.x.toDp().value * .012f, movement.y.toDp().value * .009f)
                    }
                }) {
                if (size.width < 1f || size.height < 1f) return@Canvas
                val factor = minOf(1.5f, 780f / size.width)
                val width = (size.width * factor).roundToInt().coerceAtLeast(1)
                val height = (size.height * factor).roundToInt().coerceAtLeast(1)
                val pixels = mesh.pixels(yaw, pitch, spread, width, height)
                drawImage(mechanismFrame(pixels, width, height),
                    dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Medium)
            }
            }
            InstrumentTabs(listOf(false, true), split, { if (it) "Разрез" else "В сборе" }, { split = it },
                tag = { "cassette_explode_${it}" })
            Text("Поверните гнездо пальцем, мышью или клавишами со стрелками.", style = MaterialTheme.typography.bodySmall,
                color = LightGuide.muted)
        }
    }, confirmButton = { InstrumentAuxKey(onClose) { Text("Закрыть") } })
}
