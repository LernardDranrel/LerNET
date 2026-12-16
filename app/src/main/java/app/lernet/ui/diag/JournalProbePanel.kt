package app.lernet.ui.diag

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.engine.live.LiveConn
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.rememberDialogDecision
import app.lernet.ui.theme.LerNetOk

@Composable
internal fun JournalProbePanel(row: LiveConn, path: JournalPath?, ping: JournalPing?, onPing: (JournalProbe) -> Unit) {
    val owner = row.journalIdentity()
    val endpoint = owner.endpoint
    val target = remember(endpoint) { endpoint.tcpTarget() }
    val typed = if (path == null || target == null) null else JournalProbe(owner, path)
    var confirm by remember(typed) { mutableStateOf(false) }
    val result = ping?.takeIf { it.probe.owner == owner }
    val stage = if (result != null && result.probe != typed) JournalPingStage.CHANGED else result?.stage
    val checking = stage == JournalPingStage.CHECKING
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    if (typed != null) {
        ProbeTarget(row, typed)
        InstrumentKey(
            onClick = { if (typed.path.confirm) confirm = true else onPing(typed) }, enabled = !checking,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("journal_ping")
        ) {
            Text(stringResource(probeAction(checking, typed)))
        }
        if (confirm && typed.path.confirm) {
            JournalProbeConsent(typed, { confirm = false }, onPing)
        }
    } else {
        Text(
            stringResource(if (target == null) R.string.journal_tcp_unavailable else R.string.journal_path_unavailable),
            style = MaterialTheme.typography.bodySmall, color = muted
        )
    }
    if (stage != null && !checking) ProbeResult(stage, result)
}

@Composable
private fun ProbeTarget(row: LiveConn, typed: JournalProbe) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val endpoint = typed.owner.endpoint
    Text(
        stringResource(
            when (typed.path.channel) {
                JournalPath.Channel.LISTENER -> R.string.journal_current_endpoint
                JournalPath.Channel.DIRECT -> R.string.journal_direct_endpoint
                JournalPath.Channel.POLICY -> R.string.journal_policy_endpoint
            },
            endpoint.display
        ),
        style = MaterialTheme.typography.bodyMedium, color = muted
    )
    when {
        !row.transport.isNullOrBlank() && !row.transport.equals("tcp", true) ->
            Text(
                stringResource(R.string.journal_new_tcp, row.transport.orEmpty().uppercase()),
                style = MaterialTheme.typography.bodySmall, color = muted
            )
        !typed.path.confirm -> Text(
            stringResource(R.string.journal_tcp_hint),
            style = MaterialTheme.typography.bodySmall, color = muted
        )
    }
}

@Composable
private fun ProbeResult(stage: JournalPingStage, result: JournalPing?) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val message = when (stage) {
        JournalPingStage.ACCEPTED -> stringResource(R.string.diag_ping, requireNotNull(result?.elapsedMs))
        JournalPingStage.CHANGED -> stringResource(R.string.journal_path_changed)
        else -> stringResource(R.string.diag_ping_fail)
    }
    Text(
        message, Modifier.testTag("journal_ping_result"), style = MaterialTheme.typography.bodyMedium,
        color = when (stage) {
            JournalPingStage.ACCEPTED -> LerNetOk
            JournalPingStage.FAILED -> MaterialTheme.colorScheme.error
            else -> muted
        }
    )
}

@Composable
private fun JournalProbeConsent(probe: JournalProbe, dismiss: () -> Unit, onPing: (JournalProbe) -> Unit) {
    val policy = probe.path.channel == JournalPath.Channel.POLICY
    val decision = rememberDialogDecision(probe)
    val cancel = decision.once(dismiss)
    val accept = decision.once {
        dismiss()
        onPing(probe)
    }
    InstrumentDialog(
        onDismissRequest = cancel,
        title = { Text(stringResource(if (policy) R.string.journal_policy_title else R.string.journal_direct_title)) },
        scroll = rememberScrollState(), text = {
            Text(
                stringResource(
                    if (policy) R.string.journal_policy_warning else R.string.journal_direct_warning,
                    probe.owner.endpoint.display
                ),
                modifier = Modifier.testTag("journal_direct_warning")
            )
        },
        dismissButton = {
            InstrumentAuxKey(cancel, Modifier.testTag("journal_direct_cancel")) {
                Text(stringResource(R.string.cancel))
            }
        },
        confirmButton = {
            InstrumentKey(accept, Modifier.testTag("journal_direct_confirm")) {
                Text(stringResource(if (policy) R.string.journal_policy_confirm else R.string.journal_direct_confirm))
            }
        },
    )
}

private fun probeAction(checking: Boolean, typed: JournalProbe): Int = when {
    checking -> R.string.journal_tcp_wait
    typed.path.channel == JournalPath.Channel.DIRECT -> R.string.journal_direct_button
    typed.path.channel == JournalPath.Channel.POLICY -> R.string.journal_policy_button
    else -> R.string.journal_check
}
