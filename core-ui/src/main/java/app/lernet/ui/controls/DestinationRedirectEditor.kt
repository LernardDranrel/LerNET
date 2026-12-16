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
import app.lernet.routing.policy.DestinationRedirect
import app.lernet.routing.policy.PolicyDestinationAddress

/** An unchecked redirect never runs. Keep incomplete input in the editor until the user decides. */
data class DestinationEdit(val enabled: Boolean, val address: String, val port: String) {
    val error: String? get() = when {
        !enabled -> null
        address.isBlank() && port.isBlank() -> "Укажите адрес или порт назначения."
        address.isNotBlank() && PolicyDestinationAddress.normalize(address.trim()) == null ->
            "Введите имя узла или IP без протокола, пути и порта."
        port.isNotBlank() && port.toIntOrNull()?.let { it in 1..65535 } != true -> "Порт должен быть от 1 до 65535."
        else -> null
    }

    fun redirect(): DestinationRedirect? {
        check(error == null)
        return if (!enabled) null else DestinationRedirect(address.trim().takeIf(String::isNotBlank), port.toIntOrNull())
    }
}

@Composable
fun DestinationRedirectEditor(
    draft: DestinationEdit,
    change: (DestinationEdit) -> Unit,
    editable: Boolean = true,
) {
    Column(Modifier.fillMaxWidth().testTag("redirect_editor"), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        InstrumentCheckLine(
            "Перенаправить назначение", draft.enabled, editable,
            Modifier.testTag("redirect_enabled")
        ) { change(draft.copy(enabled = it)) }
        if (draft.enabled) {
            Text(
                "После проверки условий выход подключится к новому адресу или порту. Пустое поле оставляет исходное значение.",
                style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
            )
            NetworkHostField(
                "Новый адрес или имя", draft.address, { if (editable) change(draft.copy(address = it)) },
                emptyHint = "Исходный адрес"
            )
            InstrumentNumberField(
                "Новый порт", draft.port, { if (editable) change(draft.copy(port = it)) },
                1..65535, modifier = Modifier.testTag("redirect_port"), initial = 443, emptyPrompt = "Исходный порт"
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
