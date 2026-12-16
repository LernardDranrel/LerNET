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
    format: NumberFormatSpec,
    modifier: Modifier = Modifier,
    presentation: NumberPresentation = NumberPresentation(),
    onCommit: ((String) -> Unit)? = null,
) {
    val draft = NumberDraft(value, format, presentation, commitOnEdit = onCommit != null)
    fun step(direction: Int) {
        val raw = draft.step(direction) ?: return
        set(raw)
        onCommit?.invoke(raw)
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = LightGuide.muted)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            val decrease: @Composable () -> Unit = {
                InstrumentIconKey(
                    { step(-1) },
                    Modifier.semantics { contentDescription = "Уменьшить — $label" },
                    enabled = draft.canDecrease
                ) {
                    KeyIcon(KeyGlyph.Remove)
                }
            }
            if (!presentation.trailingKeys) decrease()
            NumberEditor(label, draft, set, onCommit, ::step, Modifier.weight(1f))
            if (presentation.trailingKeys) decrease()
            InstrumentIconKey(
                { step(1) },
                Modifier.semantics { contentDescription = "Увеличить — $label" },
                enabled = draft.canIncrease
            ) {
                KeyIcon(KeyGlyph.Add)
            }
        }
        draft.caption?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = if (draft.error == null) LightGuide.muted else LightGuide.problem)
        }
    }
}

@Composable
private fun NumberEditor(
    label: String,
    draft: NumberDraft,
    set: (String) -> Unit,
    onCommit: ((String) -> Unit)?,
    step: (Int) -> Unit,
    modifier: Modifier,
) {
    val value = draft.value
    val enabled = draft.presentation.enabled
    val feedback = draft.error
    val focus = rememberNumberFocus(draft, onCommit)
    InstrumentField(
        value,
        { next ->
            // Keep an extra digit visible and invalid. Pasting 100000 must not silently leave a valid 10000.
            val entered = next.trim()
            if (entered.length <= 16 && entered.all { it in '0'..'9' }) set(entered)
        },
        modifier.then(focus).numberKeys(draft, step).semantics {
            contentDescription = label
            stateDescription = draft.description
        },
        input = FieldInput(
            enabled = enabled,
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
            },
            singleLine = true,
        ),
        content = FieldContent(
            placeholder = draft.placeholder?.let { label -> { Text(label) } },
            suffix = draft.format.unit.takeIf { it.isNotEmpty() }?.let { unit -> { Text(unit) } },
        ),
        feedback = FieldFeedback(isError = feedback != null, validationMessage = feedback),
        well = FieldWell(fraction = draft.fraction),
    )
}

@Composable
private fun rememberNumberFocus(draft: NumberDraft, onCommit: ((String) -> Unit)?): Modifier {
    if (onCommit == null) return Modifier
    var editing by remember { mutableStateOf(false) }
    return Modifier.onFocusChanged { state ->
        if (draft.presentation.enabled && editing && !state.isFocused && draft.error == null) onCommit(draft.value)
        editing = state.isFocused
    }
}

private fun Modifier.numberKeys(draft: NumberDraft, step: (Int) -> Unit) =
    onPreviewKeyEvent { key ->
        if (!draft.presentation.enabled || key.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (key.key) {
            Key.DirectionUp -> if (draft.canIncrease) step(1)
            Key.DirectionDown -> if (draft.canDecrease) step(-1)
            else -> return@onPreviewKeyEvent false
        }
        true
    }
