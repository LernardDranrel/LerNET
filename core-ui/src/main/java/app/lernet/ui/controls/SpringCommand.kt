package app.lernet.ui.controls

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Tap either legend or pull the spring-loaded grip to an engraved end stop, then release. */
@Composable
fun SpringCommand(cancelLabel: String, confirmLabel: String, enabled: Boolean, cancel: () -> Unit, confirm: () -> Unit) {
    BoxWithConstraints(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .background(LightGuide.well, InstrumentShapes.small).border(1.dp, LightGuide.rim, InstrumentShapes.small)
            .padding(3.dp),
        contentAlignment = Alignment.Center
    ) {
        val density = LocalDensity.current
        val reach = with(density) { ((maxWidth - 38.dp) / 2).toPx().coerceAtLeast(1f) }
        val scale = density.fontScale.coerceAtLeast(1f)
        if (maxWidth < 245.dp * scale) {
            Row(
                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                InstrumentAuxKey(cancel, Modifier.weight(1f)) { Text(cancelLabel, textAlign = TextAlign.Center) }
                InstrumentCommand(confirm, Modifier.weight(1.34f), enabled = enabled) {
                    Text(confirmLabel, textAlign = TextAlign.Center)
                }
            }
            return@BoxWithConstraints
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(37.dp)) {
            InstrumentAuxKey(cancel, Modifier.weight(1f)) { Text(cancelLabel, textAlign = TextAlign.Center) }
            InstrumentCommand(confirm, Modifier.weight(1f), enabled = enabled) { Text(confirmLabel, textAlign = TextAlign.Center) }
        }
        SpringHandle(reach, "$cancelLabel / $confirmLabel", enabled, cancel, confirm)
    }
}

@Composable
private fun SpringHandle(reach: Float, description: String, enabled: Boolean, cancel: () -> Unit, confirm: () -> Unit) {
    val left by rememberUpdatedState(cancel)
    val right by rememberUpdatedState(confirm)
    val canCommit by rememberUpdatedState(enabled)
    var position by remember { mutableFloatStateOf(0f) }
    var held by remember { mutableStateOf(false) }
    val resting by animateFloatAsState(position, spring(dampingRatio = .72f, stiffness = 520f), label = "spring-return")
    val offset = if (held || LocalInstrumentMotionReduced.current) position else resting
    Box(
        Modifier.offset { IntOffset((offset * reach).roundToInt(), 0) }.size(37.dp, 39.dp)
            .background(Brush.verticalGradient(listOf(Color(0xff9aa79d), Color(0xff596960), Color(0xff353f3a))), InstrumentShapes.small)
            .border(1.dp, LightGuide.metal, InstrumentShapes.small)
            .semantics { contentDescription = description }
            .pointerInput(reach) {
                var cancelDrag = left
                var commitDrag = right
                detectHorizontalDragGestures(onDragStart = {
                    cancelDrag = left
                    commitDrag = right
                    held = true
                }, onDragCancel = {
                    position = 0f
                    held = false
                }, onDragEnd = {
                    val released = position
                    position = 0f
                    held = false
                    if (released <= -.82f) {
                        cancelDrag()
                    } else if (released >= .82f && canCommit) {
                        commitDrag()
                    }
                }) { change, distance ->
                    change.consume()
                    position = (position + distance / reach).coerceIn(-1f, if (canCommit) 1f else .62f)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(18.dp, 21.dp)) {
            repeat(4) { i ->
                val x = size.width * (i + 1) / 5
                drawLine(Color(0xff334139), Offset(x, 1f), Offset(x, size.height - 1f), 1.4.dp.toPx())
                drawLine(Color(0xffb6c1b4), Offset(x + 1.dp.toPx(), 1f), Offset(x + 1.dp.toPx(), size.height - 1f), .7.dp.toPx())
            }
        }
    }
}

@Composable
fun NameplateDialog(title: String, initial: String, confirmLabel: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val decision = rememberDialogDecision(title to initial)
    val cancel = decision.once(onDismiss)
    var name by rememberSaveable(title, initial) { mutableStateOf(initial) }
    val issue = when {
        name.any(Char::isISOControl) -> "Уберите переносы строк и управляющие символы"
        name.isNotEmpty() && name.isBlank() -> "Введите название"
        else -> null
    }
    val valid = issue == null && name.isNotBlank()
    fun commit() {
        // Read the latest text also when Done follows the last input before the next frame.
        val current = name
        if (current.isNotBlank() && current.none(Char::isISOControl) && decision.close()) onSave(current.trim())
    }
    key(decision) {
        InstrumentDialog(onDismissRequest = cancel, title = { Text(title) }, scroll = rememberScrollState(), text = {
            Column(Modifier.fillMaxWidth()) {
                InstrumentField(
                    name,
                    { name = it },
                    Modifier.fillMaxWidth().testTag("library_rename_input"),
                    input = FieldInput(
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { commit() }),
                        singleLine = true,
                    ),
                    content = FieldContent(label = { Text("Название") }),
                    feedback = FieldFeedback(
                        isError = issue != null,
                        validationMessage = issue,
                        supportingText = if (issue == null) null else ({ Text(issue) }),
                    ),
                    well = FieldWell(height = 48.dp),
                )
            }
        }, confirmButton = {
            SpringCommand("Отмена", confirmLabel, valid, cancel) { commit() }
        })
    }
}
