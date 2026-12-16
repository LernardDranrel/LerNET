package app.lernet.ui.controls

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/** The saved value can arrive asynchronously while the user is still turning the control. */
@Composable
fun RecoveryNumber(label: String, value: Int, range: IntRange, help: String, onChange: (Int) -> Unit) {
    var draft by remember(label) { mutableStateOf(value.toString()) }
    var requested by remember(label) { mutableStateOf<Int?>(null) }
    var acknowledged by remember(label) { mutableIntStateOf(value) }
    LaunchedEffect(value) {
        if (requested == value) requested = null
        if (requested == null && draft == acknowledged.toString()) draft = value.toString()
        acknowledged = value
    }
    InstrumentNumberField(
        label,
        draft,
        { draft = it },
        NumberFormatSpec(range, initial = value),
        presentation = NumberPresentation(trailingKeys = true, hint = help),
        onCommit = { raw ->
            val next = raw.toIntOrNull()?.takeIf { it in range }
            if (next != null) {
                draft = next.toString()
                if (next != (requested ?: value)) {
                    requested = next
                    onChange(next)
                }
            }
        },
    )
}
