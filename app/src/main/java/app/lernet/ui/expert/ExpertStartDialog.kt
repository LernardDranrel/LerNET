package app.lernet.ui.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import app.lernet.ui.controls.DialogLayout
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentCheckLine
import app.lernet.ui.controls.InstrumentCommand
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.vpn.expert.AndroidVpnUse

@Composable
internal fun ExpertStartDialog(
    request: ExpertStartRequest,
    visible: ExpertUiState,
    simpleActive: Boolean,
    keepVpn: Boolean,
    chooseVpn: (Boolean) -> Unit,
    actions: ExpertStartActions,
) {
    val handover = request.handover
    val current = request.matches(visible)
    val vpn = visible.environment?.vpn
    val occupied = vpn == AndroidVpnUse.OTHER
    var unavailable by remember(request, occupied) { mutableStateOf(false) }
    InstrumentDialog(
        onDismissRequest = actions.dismiss,
        title = { Text(stringResource(if (occupied) R.string.expert_vpn_settings_action else R.string.expert_start_confirm_title)) },
        scroll = rememberScrollState(), layout = DialogLayout(viewport = Modifier.testTag("expert_start_body")),
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!current) {
                    Text(stringResource(R.string.expert_start_changed), color = MaterialTheme.colorScheme.error)
                } else if (vpn?.startBlock != null) {
                    Text(stringResource(vpn.startBlock))
                    if (unavailable) Text(stringResource(R.string.expert_settings_missing), color = MaterialTheme.colorScheme.error)
                } else {
                    StartExplanation(request, simpleActive, keepVpn, chooseVpn)
                }
                if (current && vpn?.startBlock == null) ExpertHint(R.string.expert_start_environment_limit)
            }
        },
        confirmButton = {
            if (current && vpn == AndroidVpnUse.UNKNOWN) {
                InstrumentCommand(actions.retry, Modifier.testTag("expert_start_retry")) {
                    Text(stringResource(R.string.expert_vpn_retry))
                }
            } else if (current && occupied) {
                InstrumentCommand({ unavailable = !actions.openSettings() }, Modifier.testTag("expert_start_settings")) {
                    Text(stringResource(R.string.expert_vpn_settings_action))
                }
            } else {
                InstrumentCommand(actions.start, Modifier.testTag("expert_start_accept"), enabled = current) {
                    Text(stringResource(if (handover != null && keepVpn) R.string.expert_start_with_vpn else R.string.expert_start_action))
                }
            }
        },
        dismissButton = {
            InstrumentAuxKey(actions.dismiss, Modifier.testTag("expert_start_cancel")) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun StartExplanation(request: ExpertStartRequest, simpleActive: Boolean, keepVpn: Boolean, chooseVpn: (Boolean) -> Unit) {
    val handover = request.handover
    request.templateName?.let {
        Text(
            stringResource(R.string.expert_start_template, it),
            style = MaterialTheme.typography.titleMedium
        )
    }
    Text(stringResource(R.string.expert_start_confirm_body))
    handover?.let { selected ->
        InstrumentCheckLine(
            stringResource(R.string.expert_keep_vpn_option, selected.name), keepVpn,
            modifier = Modifier.testTag("expert_start_keep"), change = chooseVpn,
        )
        Text(stringResource(if (keepVpn) R.string.expert_keep_vpn_body else R.string.expert_direct_switch_body))
    }
    if (simpleActive && handover == null) Text(stringResource(R.string.expert_switch_body))
}
