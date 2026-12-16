package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** The four drums edit a single address. Keyboard editing, selection and paste stay native. */
@Composable
fun DnsIpv4Field(
    server: String,
    onChange: (String) -> Unit,
    enabled: Boolean,
    options: Ipv4FieldOptions = Ipv4FieldOptions(),
) {
    val draft = remember(server, options.unicastOnly) { Ipv4Draft(server, options.unicastOnly) }
    val error = draft.firstError ?: options.fieldError
    val scale = LocalDensity.current.fontScale
    val rackWidth = options.maxRackWidth + 64.dp * (scale - 1f).coerceIn(0f, 1f)
    val label = options.label
    Column(Modifier.widthIn(max = rackWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(label, Modifier.weight(1f, fill = false), color = LightGuide.ink, style = MaterialTheme.typography.labelLarge)
                Text("IPv4", color = LightGuide.accent, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
            }
        }
        DrumRack(draft, enabled, onChange)
        if (error != null || options.showGestureHint) {
            Text(
                error ?: "Потяните барабан вверх или вниз. Нажмите на число для ввода или вставки.",
                color = if (error == null) LightGuide.muted else LightGuide.problem,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("dns_ipv4_hint")
            )
        }
    }
}

@Composable
private fun DrumRack(draft: Ipv4Draft, enabled: Boolean, onChange: (String) -> Unit) {
    val density = LocalDensity.current
    val requesters = remember { List(4) { FocusRequester() } }
    val focusManager = LocalFocusManager.current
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
            draft.parts.forEachIndexed { index, part ->
                if (index != 0) Canvas(Modifier.size(separator, 8.dp)) { drawCircle(LightGuide.metal, 1.25.dp.toPx()) }
                val previous = requesters.getOrNull(index - 1)
                val space = when {
                    overflow -> Modifier.width(minimum)
                    width > maximum -> Modifier.width(maximum)
                    else -> Modifier.weight(1f)
                }
                val input = OctetInput(
                    index, part, draft.errors[index], enabled, requesters[index],
                    next = { requesters.getOrNull(index + 1)?.requestFocus() ?: focusManager.clearFocus() },
                    previous = previous?.let { focus ->
                        {
                            focus.requestFocus()
                            Unit
                        }
                    },
                    onPartChange = { onChange(draft.replace(index, it)) },
                    onAddressPaste = onChange,
                )
                input.Field(space.height(height), fontSize, detentPx = with(density) { (height * .38f).toPx() })
            }
        }
    }
}

private class OctetInput(
    val index: Int,
    val part: String,
    val problem: String?,
    val enabled: Boolean,
    val requester: FocusRequester,
    val next: () -> Unit,
    val previous: (() -> Unit)?,
    val onPartChange: (String) -> Unit,
    val onAddressPaste: (String) -> Unit,
)

@Composable
private fun OctetInput.Field(modifier: Modifier, fontSize: TextUnit, detentPx: Float) {
    var remembered by remember { mutableStateOf(TextFieldValue(part, TextRange(part.length))) }
    val value = remembered.takeIf { it.text == part } ?: TextFieldValue(part, TextRange(part.length))
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val keyboard = LocalSoftwareKeyboardController.current
    val parsed = part.toIntOrNull()
    val motion = remember { DrumMotion() }
    val reading = motion.reading(part, enabled, onPartChange)
    val numeral = TextStyle(
        color = if (problem != null) LightGuide.problem else drumInk.copy(alpha = if (enabled) 1f else .68f),
        fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = fontSize,
        lineHeight = fontSize * 1.12f, textAlign = TextAlign.Center
    )
    Box(modifier.drumGestures(enabled, part, detentPx, motion, reading)) {
        BasicTextField(
            value = value,
            onValueChange = { edit ->
                val change = octetEdit(index, value, edit)
                if (change != OctetEdit.Selection) motion.turn = null
                when (change) {
                    OctetEdit.Selection -> remembered = edit
                    OctetEdit.Next -> next()
                    is OctetEdit.Paste -> onAddressPaste(change.address)
                    OctetEdit.Replace -> {
                        remembered = edit
                        onPartChange(edit.text)
                    }
                }
            },
            modifier = Modifier.octetEditor(this@Field, reading),
            enabled = enabled, singleLine = true, interactionSource = interaction,
            textStyle = numeral, cursorBrush = SolidColor(drumInk),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = if (index == 3) ImeAction.Done else ImeAction.Next
            ),
            keyboardActions = KeyboardActions(onNext = { next() }, onDone = { next() }),
            decorationBox = { editor ->
                val face = DrumFace(
                    reading.position, reading.moving, parsed != null && parsed in 0..255, part.isEmpty(), focused,
                    invalid = problem != null, enabled = enabled,
                )
                Ipv4Drum(face, numeral, editor)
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

private fun Modifier.octetEditor(input: OctetInput, reading: DrumPosition): Modifier =
    fillMaxSize().focusRequester(input.requester).testTag("dns_ipv4_${input.index}").semantics {
        contentDescription = "Часть IPv4 " + (input.index + 1) + " из 4"
        progressBarRangeInfo = ProgressBarRangeInfo(reading.number.toFloat(), 0f..255f, 254)
        if (input.enabled) {
            setProgress { requested ->
                if (requested.isFinite()) {
                    reading.land(reading.position, requested.coerceIn(0f, 255f).roundToInt())
                    true
                } else {
                    false
                }
            }
        }
        if (input.problem != null) error(input.problem)
    }
        .onPreviewKeyEvent { event ->
            if (!input.enabled || event.type != KeyEventType.KeyDown) {
                false
            } else {
                when {
                    event.key == Key.Backspace && input.part.isEmpty() && input.previous != null -> {
                        input.previous()
                        true
                    }
                    event.key == Key.DirectionUp -> {
                        reading.step(1)
                        true
                    }
                    event.key == Key.DirectionDown -> {
                        reading.step(-1)
                        true
                    }
                    else -> false
                }
            }
        }
