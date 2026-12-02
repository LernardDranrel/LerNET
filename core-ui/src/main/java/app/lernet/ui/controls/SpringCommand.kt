package app.lernet.ui.controls

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Tap either legend or pull the spring-loaded grip to an engraved end stop, then release. */
@Composable
fun SpringCommand(cancelLabel: String, confirmLabel: String, enabled: Boolean, cancel: () -> Unit, confirm: () -> Unit) {
    val left by rememberUpdatedState(cancel)
    val right by rememberUpdatedState(confirm)
    val canCommit by rememberUpdatedState(enabled)
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .background(LightGuide.well, InstrumentShapes.small).border(1.dp, LightGuide.rim, InstrumentShapes.small)
        .padding(3.dp), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val reach = with(density) { ((maxWidth - 38.dp)/2).toPx().coerceAtLeast(1f) }
        var position by remember { mutableFloatStateOf(0f) }
        var held by remember { mutableStateOf(false) }
        val resting by animateFloatAsState(position, spring(dampingRatio = .72f, stiffness = 520f), label = "spring-return")
        val offset = if (held || LocalInstrumentMotionReduced.current) position else resting
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(37.dp)) {
            InstrumentAuxKey({ left() }, Modifier.weight(1f)) { Text(cancelLabel, textAlign = TextAlign.Center) }
            InstrumentCommand({ right() }, Modifier.weight(1f), enabled = enabled) { Text(confirmLabel, textAlign = TextAlign.Center) }
        }
        Box(Modifier.offset { IntOffset((offset * reach).roundToInt(), 0) }.size(37.dp, 39.dp)
            .background(Brush.verticalGradient(listOf(Color(0xff9aa79d),Color(0xff596960),Color(0xff353f3a))),InstrumentShapes.small)
            .border(1.dp, LightGuide.metal, InstrumentShapes.small)
            .semantics { contentDescription = "$cancelLabel / $confirmLabel" }
            .pointerInput(reach) {
                detectHorizontalDragGestures(onDragStart = { held = true }, onDragCancel = {
                    position = 0f
                    held = false
                }, onDragEnd = {
                    val released = position
                    position = 0f
                    held = false
                    if (released <= -.82f) left() else if (released >= .82f && canCommit) right()
                }) { change, distance ->
                    change.consume()
                    position = (position + distance / reach).coerceIn(-1f, if (canCommit) 1f else .62f)
                }
            }, contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(18.dp, 21.dp)) {
                repeat(4) { i ->
                    val x = size.width*(i+1)/5
                    drawLine(Color(0xff334139), Offset(x,1f), Offset(x,size.height-1f), 1.4.dp.toPx())
                    drawLine(Color(0xffb6c1b4), Offset(x+1.dp.toPx(),1f), Offset(x+1.dp.toPx(),size.height-1f), .7.dp.toPx())
                }
            }
        }
    }
}

@Composable
fun NameplateDialog(title: String, initial: String, confirmLabel: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember(initial) { mutableStateOf(initial) }
    InstrumentDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = {
        InstrumentField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Название") }, singleLine = true)
    }, confirmButton = {
        SpringCommand("Отмена", confirmLabel, name.isNotBlank(), onDismiss) { onSave(name.trim()) }
    })
}
