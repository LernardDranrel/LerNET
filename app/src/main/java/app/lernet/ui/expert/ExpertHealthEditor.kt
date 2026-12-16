package app.lernet.ui.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.routing.policy.PolicyHealthSettings
import app.lernet.ui.controls.DialogLayout
import app.lernet.ui.controls.HealthValueField
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.rememberExpertDismiss
import kotlinx.coroutines.launch

@Composable
internal fun ExpertHealthEditor(
    initial: PolicyHealthSettings,
    onDismiss: () -> Unit,
    onCommit: suspend (PolicyHealthSettings) -> String?,
) {
    var minimum by rememberSaveable(initial) { mutableStateOf(expertSecondsInput(initial.minimumIntervalMs)) }
    var maximum by rememberSaveable(initial) { mutableStateOf(expertSecondsInput(initial.maximumIntervalMs)) }
    var timeout by rememberSaveable(initial) { mutableStateOf(expertSecondsInput(initial.activeTimeoutMs)) }
    var failures by rememberSaveable(initial) { mutableStateOf(initial.failedChecksBeforeRecovery.toString()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val next = expertHealthAfterEdit(minimum, maximum, timeout, failures)
    val close = rememberExpertDismiss(next != initial, busy, onDismiss)
    InstrumentDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.expert_health_title)) },
        scroll = rememberScrollState(), layout = DialogLayout(viewport = Modifier.heightIn(max = 420.dp)),
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ExpertHint(R.string.expert_health_hint)
                HealthValueField(stringResource(R.string.expert_health_minimum), minimum, 60, true, !busy) { minimum = it }
                HealthValueField(stringResource(R.string.expert_health_maximum), maximum, 60, true, !busy) { maximum = it }
                HealthValueField(stringResource(R.string.expert_health_timeout), timeout, 15, true, !busy) { timeout = it }
                HealthValueField(stringResource(R.string.expert_health_failures), failures, 10, false, !busy) { failures = it }
                if (next == null) {
                    Text(
                        stringResource(R.string.expert_health_invalid),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            InstrumentCommand(
                onClick = save@{
                    if (busy) return@save
                    val requested = next ?: return@save
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            error = onCommit(requested)
                        } finally {
                            busy = false
                        }
                        if (error == null) onDismiss()
                    }
                },
                enabled = next != null && !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(if (busy) R.string.expert_external_saving else R.string.expert_node_accept))
            }
        },
        dismissButton = { InstrumentAuxKey(close, enabled = !busy) { Text(stringResource(R.string.cancel)) } },
    )
}

internal fun expertHealthAfterEdit(
    minimum: String,
    maximum: String,
    timeout: String,
    failures: String,
): PolicyHealthSettings? {
    val low = expertIdleMilliseconds(minimum)
    val high = expertIdleMilliseconds(maximum)
    val wait = expertIdleMilliseconds(timeout)
    val count = failures.toIntOrNull()
    if (low == null || high == null || wait == null || count == null) return null
    val settings = PolicyHealthSettings(low, high, wait, count)
    return settings.takeIf { it.isValid() }
}
