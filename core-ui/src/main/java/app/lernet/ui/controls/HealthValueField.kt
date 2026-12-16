package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
fun HealthValueField(label: String, value: String, maximum: Int, seconds: Boolean, enabled: Boolean, change: (String) -> Unit) {
    val draft = remember(value, maximum, seconds) { HealthValueDraft(value, maximum, seconds) }
    val issue = draft.issue
    fun step(direction: Int) {
        if (enabled) change(draft.step(direction))
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = LightGuide.muted)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            InstrumentIconKey(
                { step(-1) }, Modifier.semantics { contentDescription = "Уменьшить — $label" },
                enabled = enabled && draft.canDecrease
            ) { KeyIcon(KeyGlyph.Remove) }
            InstrumentField(
                value,
                { draft.accept(it)?.let(change) },
                Modifier.weight(1f)
                    .semantics { contentDescription = label }.stepOnArrow(enabled, ::step),
                input = FieldInput(
                    enabled = enabled,
                    keyboardOptions = KeyboardOptions(keyboardType = if (seconds) KeyboardType.Decimal else KeyboardType.Number),
                    singleLine = true,
                ),
                feedback = FieldFeedback(isError = issue != null, validationMessage = issue),
                well = FieldWell(fraction = draft.progress),
            )
            InstrumentIconKey(
                { step(1) }, Modifier.semantics { contentDescription = "Увеличить — $label" },
                enabled = enabled && draft.canIncrease
            ) { KeyIcon(KeyGlyph.Add) }
        }
        if (issue != null) Text(issue, color = LightGuide.problem, style = MaterialTheme.typography.bodySmall)
    }
}

private fun Modifier.stepOnArrow(enabled: Boolean, step: (Int) -> Unit): Modifier = onPreviewKeyEvent { event ->
    if (!enabled || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
    when (event.key) {
        Key.DirectionUp -> step(1)
        Key.DirectionDown -> step(-1)
        else -> return@onPreviewKeyEvent false
    }
    true
}
