package app.lernet.ui.controls

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import app.lernet.engine.policy.VpnStatus

/** The confirmation belongs to the session that was displayed when the power key was pressed. */
@Composable
fun confirmedSessionStop(status: VpnStatus, sourceId: String?, stop: () -> Unit): () -> Unit {
    var pending by remember(sourceId, status) { mutableStateOf(false) }
    if (pending) InstrumentDialog(onDismissRequest = { pending = false },
        title = { Text("Остановить VPN?") },
        text = { Text("Соединения, которые идут через этот VPN, могут прерваться.") },
        confirmButton = {
            SpringCommand("Отмена", "Остановить", true, { pending = false }) {
                if (pending) { pending = false; stop() }
            }
        })
    return { if (status == VpnStatus.ONLINE) pending = true else stop() }
}
