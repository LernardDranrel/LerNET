package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.RunMode
import app.lernet.engine.policy.QuickModeGate

/** The approval goes away with the panel, even if a worker is still reading the folder. */
@Composable
fun rememberQuickModeGate(owner: Any, expert: Boolean): QuickModeGate {
    val gate = remember(owner, expert) { QuickModeGate() }
    DisposableEffect(gate) { onDispose(gate::close) }
    val pending by gate.pending.collectAsState()
    if (!expert) {
        pending?.let { offer ->
            LaunchModeDialog(
                LaunchTarget(
                    offer.profile,
                    folder = offer.folder,
                    mode = offer.mode,
                    boost = offer.boost,
                ),
                dismiss = { gate.reply(offer, false) },
                confirm = { gate.reply(offer, true) },
                modifier = Modifier.testTag("quick_mode_change"),
                replacing = true,
            )
        }
    }
    return gate
}

/** Tell the user what the resolved member will actually start, before touching the current session. */
@Composable
fun LaunchModeDialog(
    target: LaunchTarget,
    dismiss: () -> Unit,
    confirm: () -> Unit,
    modifier: Modifier = Modifier,
    replacing: Boolean = false,
    requestRights: (() -> Unit)? = null,
) {
    val proxy = target.mode == RunMode.PROXY
    val action = if (proxy) "Включить прокси" else "Включить VPN"
    InstrumentDialog(
        onDismissRequest = dismiss,
        layout = DialogLayout(modifier = modifier),
        title = {
            Text(
                when {
                    requestRights != null -> "Для VPN нужны права"
                    replacing -> "Сменить режим?"
                    proxy -> "Кассета настроена на прокси"
                    else -> "Кассета настроена на VPN"
                }
            )
        },
        scroll = rememberScrollState(), text = {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text(listOfNotNull(target.folder, target.profile).joinToString("  /  "), style = MaterialTheme.typography.titleMedium)
                if (requestRights != null) {
                    Text("После перезапуска с правами нажми «Подключить».")
                }
                val impact = when {
                    !replacing -> ""
                    proxy -> "VPN отключится. "
                    else -> "Локальный прокси отключится. "
                }
                val traffic = if (requestRights == null) {
                    modeDescription(proxy, target.boost)
                } else {
                    "Прокси на один сеанс охватит только приложения с адресом $proxyAddress. Режим VPN в настройках сохранится."
                }
                Text(impact + traffic, Modifier.testTag("switch_impact"))
            }
        },
        confirmButton = {
            if (requestRights == null) {
                SpringCommand("Отмена", action, true, dismiss, confirm)
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    InstrumentAuxKey(confirm, Modifier.fillMaxWidth().testTag("one_session_proxy")) { Text(action) }
                    SpringCommand("Отмена", "Запросить права", true, dismiss, requestRights)
                }
            }
        },
    )
}

private val proxyAddress get() = "${LocalProxyAccess.HOST}:${LocalProxyAccess.USER_PORT}"

internal fun modeDescription(proxy: Boolean, boost: Boolean): String {
    val traffic = if (proxy) {
        "Через прокси пойдут только приложения, в которых указан $proxyAddress. " +
            "Остальной трафик останется без VPN LerNET."
    } else {
        "VPN применит сохранённые правила маршрутизации."
    }
    return if (boost) "$traffic В папке включён Boost." else traffic
}
