package app.lernet.ui.controls

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

/** Complex forms use bounded regular measurement, without AlertDialog text-slot intrinsic sizing. */
@Composable
fun ExpertFormDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
) {
    InstrumentDialog(onDismissRequest, confirmButton, dismissButton = dismissButton, title = title, text = text)
}
