package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.config.net.AppTraffic

/** Presentation only. Never put a binding or listener credentials into a saved report. */
enum class IpCheckPath(val title: String) {
    DEVICE("Через сеть устройства"),
    POLICY("По правилам Эксперта"),
    LISTENER("Через подключение LerNET"),
    WAIT("Подключение перестраивается"),
}

fun AppTraffic.Route.ipCheckPath(): IpCheckPath = when (this) {
    AppTraffic.Route.Direct -> IpCheckPath.DEVICE
    is AppTraffic.Route.Policy -> IpCheckPath.POLICY
    is AppTraffic.Route.Through -> IpCheckPath.LISTENER
    AppTraffic.Route.Closed -> IpCheckPath.WAIT
}

private const val IP_SERVICE_DISCLOSURE =
    "Сервис api.ipify.org увидит адрес выхода этого запроса. " +
        "Снимок сети, список программ и настройки останутся на устройстве."

@Composable
fun ObservationIpConsent(initial: AppTraffic.Binding, dismiss: () -> Unit, check: (AppTraffic.Binding) -> Unit) {
    // Capture the route on the original tap, even if a reconnect later uses the same port.
    val decision = rememberDialogDecision(initial)
    val cancel = decision.once(dismiss)
    val shown = AppTraffic.bindings.collectAsState().value
    val changed = initial !== shown
    val allowed = !changed && initial.route != AppTraffic.Route.Closed
    val path = shown.route.ipCheckPath()
    InstrumentDialog(onDismissRequest = cancel, title = { Text("Проверить внешний IP?") }, scroll = rememberScrollState(), text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(path.title, style = MaterialTheme.typography.titleMedium)
            if (changed) {
                Text(
                    "Путь изменился. Закройте это окно и заново выберите проверку IP, чтобы подтвердить новый путь.",
                    color = LightGuide.warning
                )
            } else if (shown.route == AppTraffic.Route.Closed) {
                Text("Подключение пока восстанавливается. Повторите проверку, когда оно будет готово.")
            } else {
                if (path == IpCheckPath.POLICY) {
                    Text("По вашей схеме запрос может пойти через выбранный выход или напрямую. Правило блокировки остановит его.")
                }
                Text(
                    IP_SERVICE_DISCLOSURE
                )
                Text("По одному адресу нельзя судить о пути всего трафика.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }, confirmButton = {
        InstrumentKey(onClick = {
            if (allowed && initial.current && decision.close()) {
                dismiss()
                check(initial)
            }
        }, modifier = Modifier.testTag("network-ip-confirm"), enabled = allowed) { Text("Проверить") }
    }, dismissButton = { InstrumentAuxKey(onClick = cancel, modifier = Modifier.testTag("network-ip-cancel")) { Text("Отмена") } })
}
