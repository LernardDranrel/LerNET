package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
fun InstrumentNumberField(
    label: String,
    value: String,
    set: (String) -> Unit,
    range: IntRange,
    modifier: Modifier = Modifier,
    unit: String = "",
    error: String? = null,
    hint: String? = null,
    initial: Int = range.first,
    trailingKeys: Boolean = false,
    blankUsesDefault: Boolean = false,
    blankIsUnknown: Boolean = false,
    emptyPrompt: String? = null,
    enabled: Boolean = true,
    onCommit: ((String) -> Unit)? = null
) {
    val number = value.toIntOrNull()
    val bounded = (number ?: initial).coerceIn(range)
    val valid = number != null && number in range
    val inherited = (blankUsesDefault || blankIsUnknown) && value.isEmpty()
    val prompt = emptyPrompt?.takeIf { value.isEmpty() && onCommit == null && !inherited }
    val feedback = error ?: if (valid || inherited || prompt != null) null else "Введите число от " + range.first + " до " + range.last
    val fraction = (bounded.toLong() - range.first).toFloat() / (range.last.toLong() - range.first).coerceAtLeast(1L)
    fun step(direction: Int) {
        if (!enabled) return
        val next = if (!valid && (!inherited || blankIsUnknown)) {
            bounded
        } else {
            (bounded.toLong() + direction).coerceIn(range.first.toLong(), range.last.toLong()).toInt()
        }
        val raw = next.toString()
        if (raw == value) return
        set(raw)
        onCommit?.invoke(raw)
    }
    val focus = if (onCommit == null) {
        Modifier
    } else {
        var editing by remember { mutableStateOf(false) }
        Modifier.onFocusChanged { state ->
            if (enabled && editing && !state.isFocused && feedback == null) onCommit(value)
            editing = state.isFocused
        }
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = LightGuide.muted)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            val decrease: @Composable () -> Unit = {
                InstrumentIconKey(
                    { step(-1) },
                    Modifier.semantics { contentDescription = "Уменьшить — $label" },
                    enabled = enabled && (number == null || number > range.first)
                ) {
                    KeyIcon(KeyGlyph.Remove)
                }
            }
            if (!trailingKeys) decrease()
            InstrumentField(
                value, { next ->
                    // Keep an extra digit visible and invalid. Pasting 100000 must not silently leave a valid 10000.
                    val entered = next.trim()
                    if (entered.length <= 16 && entered.all { it in '0'..'9' }) set(entered)
                },
                Modifier.weight(1f).then(focus).onPreviewKeyEvent { key ->
                    if (!enabled || key.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (key.key) {
                        Key.DirectionUp -> if (number == null || number < range.last) step(1)
                        Key.DirectionDown -> if (number == null || number > range.first) step(-1)
                        else -> return@onPreviewKeyEvent false
                    }
                    true
                }.semantics {
                    contentDescription = label
                    stateDescription = if (inherited && blankIsUnknown) {
                        "Неизвестно"
                    } else if (inherited) {
                        "По умолчанию " + initial
                    } else {
                        "От " + range.first + " до " + range.last + if (unit.isBlank()) "" else " " + unit
                    }
                },
                singleLine = true, enabled = enabled,
                placeholder = if (blankIsUnknown) {
                    ({ Text("Неизвестно") })
                } else if (blankUsesDefault) {
                    (
                        { Text(initial.toString()) }
                        )
                } else {
                    null
                },
                suffix = if (unit.isEmpty()) {
                    null
                } else {
                    { Text(unit) }
                },
                isError = feedback != null,
                validationMessage = feedback, fraction = fraction.takeIf { valid },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = if (onCommit == null) ImeAction.Default else ImeAction.Done
                ),
                keyboardActions = if (onCommit == null) {
                    KeyboardActions.Default
                } else {
                    KeyboardActions(onDone = {
                        if (enabled && feedback == null) onCommit(value)
                    })
                }
            )
            if (trailingKeys) decrease()
            InstrumentIconKey(
                { step(1) },
                Modifier.semantics { contentDescription = "Увеличить — $label" },
                enabled = enabled && (number == null || number < range.last)
            ) {
                KeyIcon(KeyGlyph.Add)
            }
        }
        (feedback ?: prompt ?: hint)?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = if (feedback == null) LightGuide.muted else LightGuide.problem)
        }
    }
}
