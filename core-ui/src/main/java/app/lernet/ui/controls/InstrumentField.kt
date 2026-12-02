package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/** Printed field legend, recessed entry well and an independent space for validation details. */
@Composable
fun InstrumentField(value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, readOnly: Boolean = false, label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null, trailingIcon: (@Composable () -> Unit)? = null,
    suffix: (@Composable () -> Unit)? = null, supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false, visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default, keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false, maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE, minLines: Int = 1) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val rim = when { isError -> LightGuide.problem; focused -> LightGuide.accent; else -> LightGuide.rim }
    val ink = if (enabled) LightGuide.ink else LightGuide.muted
    val shape = InstrumentShapes.extraSmall
    BasicTextField(value, onValueChange, modifier.then(if (isError) Modifier.semantics { error("Проверьте значение") } else Modifier),
        enabled = enabled, readOnly = readOnly, singleLine = singleLine, minLines = minLines, maxLines = maxLines,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = ink), visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions, keyboardActions = keyboardActions, interactionSource = interaction,
        cursorBrush = SolidColor(LightGuide.accent), decorationBox = { input ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                label?.let { CompositionLocalProvider(LocalContentColor provides LightGuide.muted) {
                    ProvideTextStyle(MaterialTheme.typography.labelMedium, it)
                } }
                Row(Modifier.fillMaxWidth().heightIn(min = 40.dp)
                    .background(Brush.verticalGradient(listOf(Color(0xff0f191c), Color(0xff172226))), shape)
                    .border(if (focused || isError) 1.5.dp else 1.dp, rim, shape)
                    .padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty() && placeholder != null) CompositionLocalProvider(LocalContentColor provides LightGuide.muted) {
                            ProvideTextStyle(MaterialTheme.typography.bodyMedium, placeholder)
                        }
                        input()
                    }
                    suffix?.invoke()
                    trailingIcon?.invoke()
                }
                supportingText?.let { CompositionLocalProvider(LocalContentColor provides if (isError) LightGuide.problem else LightGuide.muted) {
                    ProvideTextStyle(MaterialTheme.typography.bodySmall, it)
                } }
            }
        })
}
