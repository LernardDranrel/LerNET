package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import kotlin.math.roundToInt

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.routing.policy.DnsIpv4PartIssue
import app.lernet.routing.policy.PolicyDnsSettings

/** Four editable numbers with native caret, selection and paste. The form keeps the value as one address. */
@Composable
internal fun DnsIpv4Field(server: String, onChange: (String) -> Unit, enabled: Boolean) {
    val split = server.split('.', limit = 4)
    val parts = List(4) { split.getOrNull(it).orEmpty() }
    val errors = parts.mapIndexed { index, part ->
        PolicyDnsSettings.serverPartIssue(part, first = index == 0)?.message(index)
    }
    val requesters = remember { List(4) { FocusRequester() } }
    val focusManager = LocalFocusManager.current
    val visibleError = errors.withIndex().firstOrNull { (index, error) -> parts[index].isNotEmpty() && error != null }
    val frame = RoundedCornerShape(13.dp)
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Адрес DNS-сервера", Modifier.weight(1f), color = LightGuide.ink, style = MaterialTheme.typography.labelLarge)
            Text("IPv4", color = LightGuide.accent, fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                modifier = Modifier.background(LightGuide.well, RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 3.dp))
        }
        Row(
            Modifier.fillMaxWidth().background(LightGuide.well, frame).border(1.dp, LightGuide.rim, frame).padding(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            parts.forEachIndexed { index, part ->
                if (index != 0) Text("·", Modifier.padding(horizontal = 3.dp), color = LightGuide.muted, fontSize = 18.sp)
                val next = requesters.getOrNull(index + 1)
                val previous = requesters.getOrNull(index - 1)
                Ipv4Part(
                    part, errors[index].takeIf { part.isNotEmpty() }, index, enabled, requesters[index],
                    next = { if (next != null) next.requestFocus() else focusManager.clearFocus() },
                    previous = previous?.let { { it.requestFocus(); Unit } },
                    onPartChange = { value -> onChange(parts.mapIndexed { i, current -> if (i == index) value else current }.joinToString(".")) },
                    onAddressPaste = onChange,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Text(
            visibleError?.value ?: "Поверните кольцо вверх или вниз. Нажмите на число для ввода или вставки адреса.",
            color = if (visibleError == null) LightGuide.muted else LightGuide.problem,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag("dns_ipv4_hint"),
        )
    }
}

@Composable
private fun Ipv4Part(
    part: String,
    problem: String?,
    index: Int,
    enabled: Boolean,
    requester: FocusRequester,
    next: () -> Unit,
    previous: (() -> Unit)?,
    onPartChange: (String) -> Unit,
    onAddressPaste: (String) -> Unit,
    modifier: Modifier,
) {
    var remembered by remember { mutableStateOf(TextFieldValue(part, TextRange(part.length))) }
    val value = remembered.takeIf { it.text == part } ?: TextFieldValue(part, TextRange(part.length))
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = CircleShape
    val rim = when {
        problem != null -> LightGuide.problem
        focused -> LightGuide.accent
        else -> LightGuide.rim
    }
    val finish = when {
        problem != null -> listOf(LightGuide.well, LightGuide.errorContainer.copy(alpha = .30f))
        focused -> listOf(LightGuide.well, LightGuide.selection)
        else -> listOf(LightGuide.well, LightGuide.surface)
    }
    val ink = if (problem != null) LightGuide.problem else LightGuide.ink
    val currentPart by rememberUpdatedState(part.toIntOrNull()?.coerceIn(0, 255) ?: 0)
    val changePart by rememberUpdatedState(onPartChange)
    var dialValue by remember { mutableStateOf(0) }
    var remainder by remember { mutableStateOf(0f) }
    val stepPx = with(LocalDensity.current) { 7.dp.toPx() }
    val drag = rememberDraggableState { delta ->
        remainder -= delta
        val steps = (remainder / stepPx).toInt()
        if (steps != 0) {
            remainder -= steps * stepPx
            dialValue = (dialValue + steps).coerceIn(0, 255)
            changePart(dialValue.toString())
        }
    }
    BasicTextField(
        value = value,
        onValueChange = { edit ->
            if (value.text == edit.text) {
                remembered = edit
            } else {
                val inserted = insertedText(value, edit).trim()
                when {
                    inserted == "." && index < 3 -> next()
                    inserted.contains('.') && inserted != "." -> {
                        val address = if (inserted.startsWith('.') || inserted.endsWith('.')) edit.text.trim() else inserted
                        onAddressPaste(address)
                    }
                    else -> {
                        remembered = edit
                        onPartChange(edit.text)
                    }
                }
            }
        },
        modifier = modifier.heightIn(min = 62.dp).focusRequester(requester)
            .draggable(drag, Orientation.Vertical, enabled = enabled, onDragStarted = { dialValue = currentPart; remainder = 0f })
            .testTag("dns_ipv4_$index").semantics {
                contentDescription = "Часть IPv4 ${index + 1} из 4"
                progressBarRangeInfo = ProgressBarRangeInfo(currentPart.toFloat(), 0f..255f, 254)
                if (enabled) setProgress { requested -> changePart(requested.roundToInt().coerceIn(0, 255).toString()); true }
                if (problem != null) error(problem)
            }
            .onPreviewKeyEvent { event ->
                if (enabled && event.type == KeyEventType.KeyDown && event.key == Key.Backspace && part.isEmpty() && previous != null) {
                    previous()
                    true
                } else if (enabled && event.type == KeyEventType.KeyDown && event.key in listOf(Key.DirectionUp, Key.DirectionDown)) {
                    changePart((currentPart + if (event.key == Key.DirectionUp) 1 else -1).coerceIn(0, 255).toString())
                    true
                } else false
            },
        enabled = enabled,
        singleLine = true,
        interactionSource = interaction,
        textStyle = TextStyle(
            color = ink.copy(alpha = if (enabled) 1f else .62f),
            fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, fontSize = 22.sp, textAlign = TextAlign.Center,
        ),
        cursorBrush = SolidColor(LightGuide.accent),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Number,
            imeAction = if (index == 3) ImeAction.Done else ImeAction.Next,
        ),
        keyboardActions = KeyboardActions(onNext = { next() }, onDone = { next() }),
        decorationBox = { inner ->
            BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 62.dp), contentAlignment = Alignment.Center) {
                val diameter = minOf(maxWidth, 82.dp)
                Box(Modifier.size(diameter).background(Brush.verticalGradient(listOf(LightGuide.metal, LightGuide.rim)), shape)
                    .border(if (focused) 2.dp else 1.dp, rim, shape), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.matchParentSize()) {
                        val radius = size.minDimension / 2f
                        repeat(40) { tick -> rotate(9f * tick + currentPart % 9) {
                            drawLine(LightGuide.well, Offset(center.x, center.y - radius * .94f),
                                Offset(center.x, center.y - radius * .83f), 1.dp.toPx())
                        } }
                    }
                    Column(Modifier.size(diameter * .78f).background(Brush.verticalGradient(finish), CircleShape),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        if (diameter >= 50.dp) DialFacet((currentPart + 1).takeIf { it <= 255 && part.isNotBlank() })
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            if (part.isEmpty()) Text("–", color = LightGuide.muted, fontSize = 18.sp)
                            inner()
                        }
                        if (diameter >= 50.dp) DialFacet((currentPart - 1).takeIf { it >= 0 && part.isNotBlank() })
                    }
                }
            }
        },
    )
}

@Composable
private fun DialFacet(value: Int?) {
    Text(value?.toString() ?: " ", color = LightGuide.muted, fontFamily = FontFamily.Monospace,
        fontSize = 9.sp, lineHeight = 10.sp, maxLines = 1)
}

/** Use the inserted range so pasting after a digit still replaces the whole address. */
private fun insertedText(before: TextFieldValue, after: TextFieldValue): String {
    val prefix = before.text.substring(0, before.selection.min)
    val suffix = before.text.substring(before.selection.max)
    if (after.text.length < prefix.length + suffix.length || !after.text.startsWith(prefix) || !after.text.endsWith(suffix)) {
        return after.text
    }
    return after.text.substring(prefix.length, after.text.length - suffix.length)
}

private fun DnsIpv4PartIssue.message(index: Int): String {
    val part = index + 1
    return when (this) {
        DnsIpv4PartIssue.MISSING -> "Заполни все четыре части адреса."
        DnsIpv4PartIssue.DIGITS -> "В части $part нужны только цифры."
        DnsIpv4PartIssue.LEADING_ZERO -> "Убери ведущий ноль в части $part."
        DnsIpv4PartIssue.RANGE -> if (index == 0) "Первая часть должна быть от 1 до 223." else "Часть $part должна быть от 0 до 255."
    }
}
