package app.lernet.ui.expert

import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentField

import app.lernet.ui.controls.ExpertFormDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.routing.policy.PolicyHealthSettings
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
    ExpertFormDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.expert_health_title)) },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ExpertHint(R.string.expert_health_hint)
                InstrumentField(
                    minimum, { minimum = it }, Modifier.fillMaxWidth(),
                    enabled = !busy,
                    label = { Text(stringResource(R.string.expert_health_minimum)) },
                )
                InstrumentField(
                    maximum, { maximum = it }, Modifier.fillMaxWidth(),
                    enabled = !busy,
                    label = { Text(stringResource(R.string.expert_health_maximum)) },
                )
                InstrumentField(
                    timeout, { timeout = it }, Modifier.fillMaxWidth(),
                    enabled = !busy,
                    label = { Text(stringResource(R.string.expert_health_timeout)) },
                )
                InstrumentField(
                    failures, { failures = it }, Modifier.fillMaxWidth(),
                    enabled = !busy,
                    label = { Text(stringResource(R.string.expert_health_failures)) },
                )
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
                onClick = {
                    val requested = requireNotNull(next)
                    busy = true
                    error = null
                    scope.launch {
                        error = onCommit(requested)
                        busy = false
                        if (error == null) onDismiss()
                    }
                },
                enabled = next != null && !busy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
            ) {
                Text(stringResource(if (busy) R.string.expert_external_saving else R.string.expert_node_accept))
            }
        },
        dismissButton = { InstrumentAuxKey(onDismiss, enabled = !busy) { Text(stringResource(R.string.cancel)) } },
    )
}

internal fun expertHealthAfterEdit(
    minimum: String,
    maximum: String,
    timeout: String,
    failures: String,
): PolicyHealthSettings? {
    val settings = PolicyHealthSettings(
        expertIdleMilliseconds(minimum) ?: return null,
        expertIdleMilliseconds(maximum) ?: return null,
        expertIdleMilliseconds(timeout) ?: return null,
        failures.toIntOrNull() ?: return null,
    )
    return settings.takeIf { it.isValid() }
}
