package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
fun InstrumentNumberField(label: String, value: String, set: (String) -> Unit, range: IntRange,
    modifier: Modifier = Modifier, unit: String = "", error: String? = null, hint: String? = null,
    initial: Int = range.first, trailingKeys: Boolean = false, onCommit: ((String) -> Unit)? = null) {
    val number = value.toIntOrNull()
    val bounded = (number ?: initial).coerceIn(range)
    fun step(next: Int) {
        val raw = next.toString()
        set(raw)
        onCommit?.invoke(raw)
    }
    val focus = if (onCommit == null) Modifier else {
        var editing by remember { mutableStateOf(false) }
        Modifier.onFocusChanged { state ->
            if (editing && !state.isFocused) onCommit(value)
            editing = state.isFocused
        }
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = LightGuide.muted)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            val decrease: @Composable () -> Unit = {
                InstrumentIconKey({ step(if (number != null && number > range.last) range.last else (bounded - 1).coerceIn(range)) },
                    Modifier.semantics { contentDescription = "Уменьшить — $label" }, enabled = (number ?: initial) > range.first) { KeyIcon(KeyGlyph.Remove) }
            }
            if (!trailingKeys) decrease()
            InstrumentField(value, { next -> if (next.length <= range.last.toString().length && next.all { it in '0'..'9' }) set(next) },
                Modifier.weight(1f).then(focus).semantics { contentDescription = label }, singleLine = true,
                suffix = if (unit.isEmpty()) null else { { Text(unit) } }, isError = error != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = if (onCommit == null) ImeAction.Default else ImeAction.Done),
                keyboardActions = if (onCommit == null) KeyboardActions.Default else KeyboardActions(onDone = { onCommit(value) }))
            if (trailingKeys) decrease()
            InstrumentIconKey({ step(if (number != null && number < range.first) range.first else (bounded + 1).coerceIn(range)) },
                Modifier.semantics { contentDescription = "Увеличить — $label" }, enabled = (number ?: initial) < range.last) { KeyIcon(KeyGlyph.Add) }
        }
        (error ?: hint)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (error == null) LightGuide.muted else LightGuide.problem) }
    }
}
