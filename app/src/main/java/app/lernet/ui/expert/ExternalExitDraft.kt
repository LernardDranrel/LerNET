package app.lernet.ui.expert

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.lernet.config.policy.ExternalExitKind
import app.lernet.config.policy.ExternalExitRequest
import app.lernet.config.transfer.TransferProfile

/** Draft fields stay untrimmed until submission. The password slot belongs only to the retained form. */
internal class ExternalExitDraft(
    kindState: MutableState<ExternalExitKind>,
    nameState: MutableState<String>,
    hostState: MutableState<String>,
    portState: MutableState<String>,
    portEditedState: MutableState<Boolean>,
    authenticatedState: MutableState<Boolean>,
    usernameState: MutableState<String>,
    passwordState: MutableState<String>,
    tlsState: MutableState<Boolean>,
) {
    var kind by kindState
    var name by nameState
    var host by hostState
    var port by portState
    var portEdited by portEditedState
    var authenticated by authenticatedState
    var username by usernameState
    var password by passwordState
    var tls by tlsState

    fun request() = ExternalExitRequest(
        kind = kind, name = name, host = host.trim(), port = port.toIntOrNull() ?: 0,
        username = if (authenticated) username else "", password = if (authenticated) password else "",
        tls = kind == ExternalExitKind.HTTP && tls,
    )

    fun changed(initial: ExternalExitRequest?): Boolean {
        val authChanged = authenticated != (initial?.username?.isNotEmpty() == true) ||
            username != initial?.username.orEmpty() ||
            password != initial?.password.orEmpty()
        val endpointChanged = host != initial?.host.orEmpty() || port != (initial?.port?.takeIf { it > 0 }?.toString() ?: "1080")
        return authChanged ||
            endpointChanged ||
            name != initial?.name.orEmpty() ||
            kind != (initial?.kind ?: ExternalExitKind.SOCKS5) ||
            tls != (initial?.tls == true)
    }

    fun select(choice: ExternalExitKind) {
        if (!portEdited) port = if (choice == ExternalExitKind.HTTP) "8080" else "1080"
        kind = choice
    }
}

@Composable
internal fun rememberExternalDraft(
    existing: TransferProfile?,
    initial: ExternalExitRequest?,
    formMemory: ExpertFormMemory,
): ExternalExitDraft = ExternalExitDraft(
    formMemory.rememberField(existing?.id) { initial?.kind ?: ExternalExitKind.SOCKS5 },
    formMemory.rememberField(existing?.id) { initial?.name.orEmpty() },
    formMemory.rememberField(existing?.id) { initial?.host.orEmpty() },
    formMemory.rememberField(existing?.id) { initial?.port?.takeIf { it > 0 }?.toString() ?: "1080" },
    formMemory.rememberField(existing?.id) { false },
    formMemory.rememberField(existing?.id) { initial?.username?.isNotEmpty() == true },
    formMemory.rememberField(existing?.id) { initial?.username.orEmpty() },
    remember(existing?.id) {
        formMemory.passwords.getOrPut(existing?.id ?: "new") { mutableStateOf(initial?.password.orEmpty()) }
    },
    formMemory.rememberField(existing?.id) { initial?.tls == true },
)
