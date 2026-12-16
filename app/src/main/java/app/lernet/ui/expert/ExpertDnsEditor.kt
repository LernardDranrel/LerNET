package app.lernet.ui.expert

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import app.lernet.R
import app.lernet.routing.policy.PolicyDnsSettings
import app.lernet.ui.controls.ExpertDnsDialog
import app.lernet.ui.controls.ExpertDnsState
import app.lernet.ui.controls.rememberExpertDismiss
import app.lernet.ui.motion.rememberReduceMotion
import kotlinx.coroutines.launch

@Composable
internal fun ExpertDnsEditor(
    initial: PolicyDnsSettings,
    onDismiss: () -> Unit,
    formMemory: ExpertFormMemory = remember { ExpertFormMemory() },
    onCommit: suspend (PolicyDnsSettings) -> String?,
) {
    var mode by formMemory.rememberField(initial) { initial.mode }
    var server by formMemory.rememberField(initial) { initial.server }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    ExpertDnsDialog(
        ExpertDnsState(
            PolicyDnsSettings(mode, server),
            networkNote = stringResource(R.string.expert_dns_system_hint),
            platformNote = stringResource(R.string.expert_dns_legacy_android),
            saving = busy,
            failure = error,
            reducedMotion = rememberReduceMotion(),
        ),
        onChange = {
            mode = it.mode
            server = it.server
            error = null
        },
        onSave = { chosen ->
            busy = true
            error = null
            scope.launch {
                try {
                    error = onCommit(chosen)
                    if (error == null) onDismiss()
                } finally {
                    busy = false
                }
            }
        },
        onDismiss = rememberExpertDismiss(
            mode != initial.mode || server != initial.server, busy, onDismiss
        ),
    )
}
