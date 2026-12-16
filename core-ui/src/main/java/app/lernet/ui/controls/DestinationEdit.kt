package app.lernet.ui.controls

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
