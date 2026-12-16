package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Printed field legend, recessed entry well and an independent space for validation details. */
@Composable
fun InstrumentField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    input: FieldInput = FieldInput(),
    content: FieldContent = FieldContent(),
    feedback: FieldFeedback = FieldFeedback(),
    well: FieldWell = FieldWell(),
) {
    val enabled = input.enabled
    val readOnly = input.readOnly
    val isError = feedback.isError
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    if (focused && enabled && !readOnly) PauseAnnouncements()
    val ink = if (enabled) LightGuide.ink else LightGuide.muted
    val type = MaterialTheme.typography.bodyMedium
    val validation = if (isError) Modifier.semantics { error(feedback.validationMessage ?: "Проверьте значение") } else Modifier
    BasicTextField(
        value, onValueChange, modifier.then(validation),
        enabled = enabled, readOnly = readOnly, singleLine = input.singleLine, minLines = input.minLines, maxLines = input.maxLines,
        textStyle = if (well.fraction != null) {
            type.copy(color = ink, fontFamily = FontFamily.Monospace)
        } else {
            type.copy(color = ink)
        },
        visualTransformation = input.visualTransformation,
        keyboardOptions = input.keyboardOptions, keyboardActions = input.keyboardActions, interactionSource = interaction,
        cursorBrush = SolidColor(LightGuide.accent),
        decorationBox = { editor ->
            FieldDecoration(value.isEmpty(), focused, input, content, feedback, well, editor)
        },
    )
}

@Composable
private fun FieldDecoration(
    empty: Boolean,
    focused: Boolean,
    input: FieldInput,
    content: FieldContent,
    feedback: FieldFeedback,
    well: FieldWell,
    editor: @Composable () -> Unit,
) {
    val shape = InstrumentShapes.small
    val isError = feedback.isError
    val rim = when {
        isError -> LightGuide.problem
        focused -> LightGuide.accent
        else -> LightGuide.rim
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        content.label?.let {
            CompositionLocalProvider(LocalContentColor provides LightGuide.muted) {
                ProvideTextStyle(MaterialTheme.typography.labelMedium, it)
            }
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = well.height)
                .border(if (focused || isError) 2.dp else 1.dp, rim, shape).clip(shape)
                .entryWell(input.enabled, input.readOnly, focused, isError, well.fraction)
                .padding(well.padding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            content.leadingIcon?.invoke()
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (empty && content.placeholder != null) {
                    CompositionLocalProvider(LocalContentColor provides LightGuide.muted) {
                        ProvideTextStyle(MaterialTheme.typography.bodyMedium, content.placeholder)
                    }
                }
                editor()
            }
            content.suffix?.invoke()
            content.trailingIcon?.invoke()
        }
        feedback.supportingText?.let {
            CompositionLocalProvider(
                LocalContentColor provides if (isError) LightGuide.problem else LightGuide.muted
            ) {
                ProvideTextStyle(MaterialTheme.typography.bodySmall, it)
            }
        }
    }
}

/** The clear key is a sibling. A text editor may claim the first tap on a
 * decoration after restoration, which would focus the IME instead of clearing. */
@Composable
fun InstrumentSearch(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    wellHeight: Dp = 38.dp,
    inputModifier: Modifier = Modifier
) {
    KeepSearchPosition()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val key = (wellHeight - 2.dp).coerceIn(36.dp, 44.dp)
    Box(modifier, contentAlignment = Alignment.CenterEnd) {
        InstrumentField(
            value,
            onValueChange,
            inputModifier.fillMaxWidth().semantics { contentDescription = hint },
            input = FieldInput(
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    focus.clearFocus()
                    keyboard?.hide()
                }),
                singleLine = true,
            ),
            content = FieldContent(
                placeholder = { CompactLabel(hint, "Поиск", style = MaterialTheme.typography.bodySmall) },
                leadingIcon = {
                    Canvas(Modifier.size(15.dp)) {
                        val stroke = 1.5.dp.toPx()
                        drawCircle(
                            LightGuide.muted, size.width * .28f,
                            Offset(size.width * .40f, size.height * .40f), style = Stroke(stroke)
                        )
                        drawLine(
                            LightGuide.muted, Offset(size.width * .60f, size.height * .60f),
                            Offset(size.width * .89f, size.height * .89f), stroke, cap = StrokeCap.Round
                        )
                    }
                },
            ),
            well = FieldWell(
                height = wellHeight,
                padding = PaddingValues(start = 11.dp, end = key + 3.dp, top = 2.dp, bottom = 2.dp),
            ),
        )
        if (value.isNotEmpty()) {
            Box(
                Modifier.size(key).clip(InstrumentShapes.small)
                    .clickable(role = Role.Button, onClickLabel = "Очистить поиск") { onValueChange("") }
                    .semantics { contentDescription = "Очистить поиск" },
                contentAlignment = Alignment.Center
            ) {
                KeyIcon(KeyGlyph.Close, Modifier.size(14.dp), tint = LightGuide.ink)
            }
        }
    }
}
