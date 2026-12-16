package app.lernet.ui.controls

import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.lernet.engine.policy.VpnStatus

/** The confirmation belongs to the session that was displayed when the power key was pressed. */
@Composable
fun confirmedSessionStop(status: VpnStatus, sessionId: Any, proxy: Boolean = false, stop: () -> Unit): () -> Unit {
    var pending by remember(sessionId, status, proxy) { mutableStateOf(false) }
    if (pending) {
        val decision = rememberDialogDecision(Triple(sessionId, status, proxy))
        val cancel = decision.once { pending = false }
        key(decision) {
            InstrumentDialog(
                onDismissRequest = cancel,
                title = { Text(if (proxy) "Остановить прокси?" else "Остановить VPN?") },
                scroll = rememberScrollState(), text = {
                    Text(
                        if (proxy) {
                            "Соединения приложений через этот прокси могут прерваться."
                        } else {
                            "Соединения, которые идут через этот VPN, могут прерваться."
                        }
                    )
                },
                confirmButton = {
                    SpringCommand("Отмена", "Остановить", true, cancel) {
                        if (pending && decision.close()) {
                            pending = false
                            stop()
                        }
                    }
                }
            )
        }
    }
    return { if (status == VpnStatus.ONLINE) pending = true else stop() }
}
