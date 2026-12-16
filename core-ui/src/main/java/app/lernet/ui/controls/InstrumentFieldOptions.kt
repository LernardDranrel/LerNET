package app.lernet.ui.controls

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

class FieldInput(
    val enabled: Boolean = true,
    val readOnly: Boolean = false,
    val visualTransformation: VisualTransformation = VisualTransformation.None,
    val keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    val keyboardActions: KeyboardActions = KeyboardActions.Default,
    val singleLine: Boolean = false,
    val maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    val minLines: Int = 1,
)

class FieldContent(
    val label: (@Composable () -> Unit)? = null,
    val placeholder: (@Composable () -> Unit)? = null,
    val leadingIcon: (@Composable () -> Unit)? = null,
    val suffix: (@Composable () -> Unit)? = null,
    val trailingIcon: (@Composable () -> Unit)? = null,
)

class FieldFeedback(
    val isError: Boolean = false,
    val validationMessage: String? = null,
    val supportingText: (@Composable () -> Unit)? = null,
)

class FieldWell(
    val height: Dp = 40.dp,
    val padding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
    val fraction: Float? = null,
)
