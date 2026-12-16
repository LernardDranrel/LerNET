package app.lernet.ui.controls

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.routing.policy.DnsIpv4PartIssue
import app.lernet.routing.policy.PolicyDnsSettings
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/** The four drums edit a single address. Keyboard editing, selection and paste stay native. */
@Composable
fun DnsIpv4Field(
    server: String,
    onChange: (String) -> Unit,
    enabled: Boolean,
    label: String? = "Адрес DNS-сервера",
    unicastOnly: Boolean = false,
    fieldError: String? = null,
    maxRackWidth: Dp = 316.dp,
    showGestureHint: Boolean = true,
) {
    val split = server.split('.', limit = 4)
    val parts = List(4) { split.getOrNull(it).orEmpty() }
    val errors = parts.mapIndexed { index, part ->
        val restricted = unicastOnly && index == 0
        PolicyDnsSettings.serverPartIssue(part, first = restricted)?.message(index, restricted)
    }
    val requesters = remember { List(4) { FocusRequester() } }
    val focusManager = LocalFocusManager.current
    val error = errors.withIndex().firstOrNull { (index, issue) -> parts[index].isNotEmpty() && issue != null }?.value ?: fieldError
    val density = LocalDensity.current
    val rackWidth = maxRackWidth + 64.dp * (density.fontScale - 1f).coerceIn(0f, 1f)
    Column(Modifier.widthIn(max = rackWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(label, Modifier.weight(1f, fill = false), color = LightGuide.ink, style = MaterialTheme.typography.labelLarge)
                Text("IPv4", color = LightGuide.accent, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
            }
        }
        BoxWithConstraints(
            Modifier.fillMaxWidth().background(LightGuide.well, InstrumentShapes.medium)
                .border(1.dp, LightGuide.rim, InstrumentShapes.medium).padding(5.dp)
        ) {
            val separator = 7.dp
            val minimum = 48.dp
            val width = maxOf(minimum, (maxWidth - separator * 3) / 4)
            val fontSize = with(density) { minOf(22.sp.toPx(), ((width - 16.dp) / 1.92f).toPx()).toSp() }
            val height = maxOf(80.dp, with(density) { fontSize.toDp() } * 3.35f + 6.dp)
            val scroll = rememberScrollState()
            val overflow = minimum * 4 + separator * 3 > maxWidth
            val maximum = 77.dp * density.fontScale.coerceAtLeast(1f)
            val axle = Modifier.drawBehind {
                drawLine(LightGuide.bevel, Offset(0f, center.y), Offset(size.width, center.y), 3.dp.toPx())
            }
            Row(
                (if (overflow) Modifier.horizontalScroll(scroll) else Modifier.fillMaxWidth()).then(axle),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                parts.forEachIndexed { index, part ->
                    if (index != 0) Canvas(Modifier.size(separator, 8.dp)) { drawCircle(LightGuide.metal, 1.25.dp.toPx()) }
                    val previous = requesters.getOrNull(index - 1)
                    Ipv4Part(
                        part, errors[index].takeIf { part.isNotEmpty() }, index, enabled, requesters[index],
                        fontSize = fontSize, detentPx = with(density) { (height * .38f).toPx() },
                        next = { requesters.getOrNull(index + 1)?.requestFocus() ?: focusManager.clearFocus() },
                        previous = previous?.let {
                            {
                                it.requestFocus()
                                Unit
                            }
                        },
                        onPartChange = { value ->
                            onChange(parts.mapIndexed { i, current -> if (i == index) value else current }.joinToString("."))
                        },
                        onAddressPaste = onChange,
                        modifier = (
                            when {
                                overflow -> Modifier.width(minimum)
                                width > maximum -> Modifier.width(maximum)
                                else -> Modifier.weight(1f)
                            }
                            ).height(height)
                    )
                }
            }
        }
        if (error != null || showGestureHint) {
            Text(
                error ?: "Потяните барабан вверх или вниз. Нажмите на число для ввода или вставки.",
                color = if (error == null) LightGuide.muted else LightGuide.problem,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("dns_ipv4_hint")
            )
        }
    }
}

private data class Detent(val from: Float, val to: Int)

@Composable
private fun Ipv4Part(
    part: String,
    problem: String?,
    index: Int,
    enabled: Boolean,
    requester: FocusRequester,
    fontSize: TextUnit,
    detentPx: Float,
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
    val keyboard = LocalSoftwareKeyboardController.current
    val parsed = part.toIntOrNull()
    val number = (parsed ?: 0).coerceIn(0, 255)
    val reduced = LocalInstrumentMotionReduced.current
    var drag by remember { mutableStateOf<Float?>(null) }
    var turn by remember { mutableStateOf<Detent?>(null) }
    val reel = remember(turn) { Animatable(turn?.from ?: number.toFloat()) }
    LaunchedEffect(turn, part, enabled, reduced) {
        val detent = turn ?: return@LaunchedEffect
        if (enabled && !reduced && detent.to.toString() == part) reel.animateTo(detent.to.toFloat(), tween(145))
        turn = null
    }
    val landing = enabled && !reduced && turn?.to?.toString() == part
    val position = drag ?: if (landing) reel.value else number.toFloat()
    val moving = drag != null || (landing && abs(position - number) > .001f)
    fun land(from: Float, target: Int) {
        val stop = target.coerceIn(0, 255)
        turn = if (!reduced && abs(from - stop) in .001f..2f) Detent(from, stop) else null
        if (stop.toString() != part) onPartChange(stop.toString())
    }
    val step by rememberUpdatedState<(Int) -> Unit> { delta -> land(position, (turn?.to ?: number) + delta) }
    val latestPosition by rememberUpdatedState(position)
    val release by rememberUpdatedState<(Float) -> Unit> { from -> land(from, from.roundToInt()) }
    val numeral = TextStyle(
        color = if (problem != null) LightGuide.problem else drumInk.copy(alpha = if (enabled) 1f else .68f),
        fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = fontSize,
        lineHeight = fontSize * 1.12f, textAlign = TextAlign.Center
    )
    Box(
        modifier
            .pointerInput(enabled, part, detentPx) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                    val slop = if (down.type == PointerType.Mouse) 2.dp.toPx() else viewConfiguration.touchSlop
                    var previousY = down.position.y
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pointer = event.changes.singleOrNull { it.id == down.id } ?: break
                            if (pointer.isConsumed || event.changes.count { it.pressed } > 1) break
                            if (!pointer.pressed) {
                                drag?.let {
                                    pointer.consume()
                                    release(it)
                                }
                                break
                            }
                            if (drag == null) {
                                val distance = pointer.position - down.position
                                if (abs(distance.x) > slop && abs(distance.x) >= abs(distance.y)) break
                                if (abs(distance.y) <= slop) continue
                                drag = latestPosition
                                turn = null
                                previousY = down.position.y + slop * sign(distance.y)
                            }
                            drag = (requireNotNull(drag) + (pointer.position.y - previousY) / detentPx).coerceIn(0f, 255f)
                            previousY = pointer.position.y
                            pointer.consume()
                        }
                    } finally {
                        drag = null
                    }
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                var remainder = 0f
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pointer = event.changes.first()
                        if (event.type == PointerEventType.Exit) remainder = 0f
                        if (event.type != PointerEventType.Scroll || pointer.isConsumed || pointer.scrollDelta.y == 0f) continue
                        remainder -= pointer.scrollDelta.y
                        val count = remainder.toInt()
                        if (count != 0) {
                            remainder -= count
                            step(count)
                        }
                        pointer.consume()
                    }
                }
            }
    ) {
        BasicTextField(
            value = value,
            onValueChange = { edit ->
                if (value.text == edit.text) {
                    remembered = edit
                } else {
                    turn = null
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
            modifier = Modifier.fillMaxSize().focusRequester(requester).testTag("dns_ipv4_$index").semantics {
                contentDescription = "Часть IPv4 " + (index + 1) + " из 4"
                progressBarRangeInfo = ProgressBarRangeInfo(number.toFloat(), 0f..255f, 254)
                if (enabled) {
                    setProgress { requested ->
                        if (requested.isFinite()) {
                            land(position, requested.coerceIn(0f, 255f).roundToInt())
                            true
                        } else {
                            false
                        }
                    }
                }
                if (problem != null) error(problem)
            }
                .onPreviewKeyEvent { event ->
                    if (!enabled || event.type != KeyEventType.KeyDown) {
                        false
                    } else {
                        when {
                            event.key == Key.Backspace && part.isEmpty() && previous != null -> {
                                previous()
                                true
                            }
                            event.key == Key.DirectionUp -> {
                                step(1)
                                true
                            }
                            event.key == Key.DirectionDown -> {
                                step(-1)
                                true
                            }
                            else -> false
                        }
                    }
                },
            enabled = enabled, singleLine = true, interactionSource = interaction,
            textStyle = numeral, cursorBrush = SolidColor(drumInk),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = if (index == 3) ImeAction.Done else ImeAction.Next
            ),
            keyboardActions = KeyboardActions(onNext = { next() }, onDone = { next() }),
            decorationBox = { editor ->
                Ipv4Drum(
                    position, moving, parsed != null && parsed in 0..255, part.isEmpty(), focused,
                    invalid = problem != null, enabled = enabled, numeral = numeral, editor = editor
                )
            },
        )
        // A roll from rest must never summon the IME or start selecting text. A tap hands
        // the front face to the native editor for normal caret, selection and clipboard gestures.
        if (enabled && !focused) {
            Box(
                Modifier.matchParentSize().pointerInput(requester, part) {
                    detectTapGestures {
                        remembered = TextFieldValue(part, TextRange(0, part.length))
                        requester.requestFocus()
                        keyboard?.show()
                    }
                }
            )
        }
    }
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

private fun DnsIpv4PartIssue.message(index: Int, restricted: Boolean): String {
    val part = index + 1
    return when (this) {
        DnsIpv4PartIssue.MISSING -> "Заполни все четыре части адреса."
        DnsIpv4PartIssue.DIGITS -> "В части $part нужны только цифры."
        DnsIpv4PartIssue.LEADING_ZERO -> "Убери ведущий ноль в части $part."
        DnsIpv4PartIssue.RANGE -> if (restricted) "Первая часть должна быть от 1 до 223." else "Часть $part должна быть от 0 до 255."
    }
}
