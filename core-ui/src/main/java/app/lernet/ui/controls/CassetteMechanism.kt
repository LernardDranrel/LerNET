package app.lernet.ui.controls

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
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
    if (compact) {
        InstrumentIconKey({ open = true }, key) { KeyIcon(KeyGlyph.Deck, description = "Разрез гнезда") }
    } else {
        InstrumentAuxKey({ open = true }, key) { Text("Разрез гнезда") }
    }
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
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val wanted = (maxWidth / 1.78f).coerceIn(142.dp, 310.dp)
            val sideBySide = maxWidth >= 294.dp && maxHeight < wanted + 125.dp * scale
            val deck: @Composable (Modifier) -> Unit = { bounds ->
                Box(
                    bounds
                        .phosphorDisplay().testTag("cassette_mesh").semantics {
                            contentDescription = "Кассетное гнездо. Поверните перетаскиванием или клавишами со стрелками."
                        }.onKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                            when (event.key) {
                                Key.DirectionLeft -> turn(-.12f, 0f)
                                Key.DirectionRight -> turn(.12f, 0f)
                                Key.DirectionUp -> turn(0f, -.10f)
                                Key.DirectionDown -> turn(0f, .10f)
                                Key.MoveHome -> {
                                    yaw = -.15f
                                    pitch = -.55f
                                }
                                else -> return@onKeyEvent false
                            }
                            true
                        }.focusable().pointerInput(Unit) {
                            detectDragGestures { event, movement ->
                                event.consume()
                                turn(movement.x.toDp().value * .012f, movement.y.toDp().value * .009f)
                            }
                        }.drawWithCache {
                            if (size.width < 1f || size.height < 1f) return@drawWithCache onDrawBehind {}
                            val factor = minOf(1.5f, 780f / maxOf(size.width, size.height))
                            val width = (size.width * factor).roundToInt().coerceAtLeast(1)
                            val height = (size.height * factor).roundToInt().coerceAtLeast(1)
                            val image = mechanismFrame(mesh.pixels(yaw, pitch, spread, width, height), width, height)
                            val target = IntSize(size.width.roundToInt(), size.height.roundToInt())
                            onDrawBehind { drawImage(image, dstSize = target, filterQuality = FilterQuality.Medium) }
                        }
                )
            }
            val controls: @Composable () -> Unit = {
                InstrumentTabs(
                    listOf(false, true), split, { if (it) "Разрез" else "В сборе" }, { split = it },
                    tag = { "cassette_explode_$it" }
                )
                Text(
                    "Поверните гнездо пальцем, мышью или клавишами со стрелками.", style = MaterialTheme.typography.bodySmall,
                    color = LightGuide.muted
                )
            }
            if (sideBySide) {
                val keys = (164.dp * scale).coerceAtMost(maxWidth * .52f)
                Row(
                    Modifier.fillMaxWidth().height(maxHeight.coerceAtMost(wanted)),
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    deck(Modifier.weight(1f).fillMaxHeight())
                    Column(
                        Modifier.width(keys).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) { controls() }
                }
            } else {
                val available = (maxHeight - 80.dp * scale).coerceAtLeast(88.dp)
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    deck(Modifier.fillMaxWidth().height(wanted.coerceAtMost(available)))
                    controls()
                }
            }
        }
    }, confirmButton = { InstrumentAuxKey(onClose) { Text("Закрыть") } })
}
