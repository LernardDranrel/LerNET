package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
fun DestinationRedirectEditor(
    draft: DestinationEdit,
    change: (DestinationEdit) -> Unit,
    editable: Boolean = true,
) {
    Column(Modifier.fillMaxWidth().testTag("redirect_editor"), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        InstrumentCheckLine(
            "Перенаправить назначение",
            draft.enabled,
            Modifier.testTag("redirect_enabled"),
            enabled = editable,
        ) { change(draft.copy(enabled = it)) }
        if (draft.enabled) {
            Text(
                "После проверки условий выход подключится к новому адресу или порту. Пустое поле оставляет исходное значение.",
                style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
            )
            NetworkHostField(
                "Новый адрес или имя",
                draft.address,
                { if (editable) change(draft.copy(address = it)) },
                options = HostOptions(emptyHint = "Исходный адрес"),
            )
            InstrumentNumberField(
                "Новый порт",
                draft.port,
                { if (editable) change(draft.copy(port = it)) },
                NumberFormatSpec(1..65535, initial = 443),
                modifier = Modifier.testTag("redirect_port"),
                presentation = NumberPresentation(emptyPrompt = "Исходный порт"),
            )
            if (draft.address.isBlank() && draft.port.isBlank()) {
                Text(
                    requireNotNull(draft.error),
                    color = LightGuide.warning, style = MaterialTheme.typography.bodySmall
                )
            }
            if (draft.address.isNotBlank() || draft.port.isNotEmpty()) {
                InstrumentAuxKey(
                    { change(DestinationEdit(false, "", "")) },
                    Modifier.fillMaxWidth()
                        .testTag("redirect_reset"),
                    enabled = editable
                ) { Text("Вернуть исходное назначение") }
            }
        }
    }
}
